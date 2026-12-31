/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.staticCompositionLocalOf
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.modules.downloads.DownloadItem
import org.spotube.spotube.modules.downloads.DownloadStatus
import kotlin.time.Clock

/** The kinds of list that have a download switch. */
@Serializable
enum class SpottyFlyListKind { Playlist, Album, LikedSongs }

@Serializable
data class SpottyFlyListId(val kind: SpottyFlyListKind, val id: String)

/** A list whose switch is on, with every song it has been seen to hold. */
@Serializable
data class SpottyFlyMarkedList(
    val list: SpottyFlyListId,
    val tracks: List<MetadataTrack>,
    val title: String = "",
    val image: String = "",
)

enum class SpottyFlyWait { None, Connection, Wifi, Space }

/** What has gone wrong with one song, kept so it isn't started over each time the app opens. */
@Serializable
data class SpottyFlyFailure(
    /** How many times every source has been tried without getting it. */
    val rounds: Int = 0,
    val retryAt: Long = 0,
    val reason: String = "",
    /** The listener has asked for this one not to be downloaded. */
    val leftOut: Boolean = false,
)

@Serializable
private data class SpottyFlyFailures(
    /** The sources in use when these failed: with different ones they are worth trying again. */
    val sources: String = "",
    val songs: Map<String, SpottyFlyFailure> = emptyMap(),
)

/** Which list the page on screen is showing, if it has a download switch. */
val LocalSpottyFlyList = staticCompositionLocalOf<SpottyFlyListId?> { null }

data class SpottyFlyListProgress(
    val done: Int = 0,
    val total: Int = 0,
    val failed: Int = 0,
    val waiting: SpottyFlyWait = SpottyFlyWait.None,
    /** Songs the listener has asked not to have. They are in [total] and never in [done]. */
    val leftOut: Int = 0,
    /** Songs HolyArrs has been asked for. They are not in [failed]. */
    val awaited: Int = 0,
)

/** What the downloader needs from the rest of the app, kept narrow so it can be tested. */
interface SpottyFlyDownloadPorts {
    val downloads: Flow<List<DownloadItem>>
    val network: StateFlow<NetworkStatus>
    val allowMobileData: StateFlow<Boolean>
    fun isMetered(): Boolean
    /** Downloads have no more room. */
    suspend fun full(): Boolean = false
    /** Lets the engine start what it has been holding back for want of room. */
    fun resume() = Unit
    fun enqueue(track: MetadataTrack)
    fun cancel(downloadId: String)

    /** Where [track] is saved, or null if it isn't. */
    suspend fun locate(track: MetadataTrack): String?
    suspend fun delete(location: String)
    fun forget(trackIds: Set<String>)

    /** A download of this song failed, so another source should be tried if there is one. */
    fun sourceFailed(trackId: String)

    /** Songs that have been asked for from HolyArrs and will come in their own time. */
    fun awaited(): Set<String> = emptySet()

    /** Which sources downloads can come from just now, or blank while that isn't known yet. */
    fun sourcesSignature(): String = ""

    /** The whole of a list as it is now, or empty if it can't be read. */
    suspend fun fetch(list: SpottyFlyListId): List<MetadataTrack>

    /** Keeps the phone working, with a notification; null when there is nothing left to do. */
    fun showWork(done: Int, total: Int?)
}

/**
 * Keeps every switched-on list downloaded. What is left to do is worked out from the saved lists
 * and the files on the phone, so it carries on after the app is closed and reopened.
 */
class SpottyFlyDownloader(
    dir: Path,
    private val ports: SpottyFlyDownloadPorts,
    private val scope: CoroutineScope,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val file = dir / "download_lists.json"
    private val failuresFile = dir / "download_failures.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(SpottyFlyMarkedList.serializer())
    private val lock = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private val _lists = MutableStateFlow(load())
    val lists: StateFlow<List<SpottyFlyMarkedList>> = _lists.asStateFlow()

    private val _progress = MutableStateFlow<Map<SpottyFlyListId, SpottyFlyListProgress>>(emptyMap())
    val progress: StateFlow<Map<SpottyFlyListId, SpottyFlyListProgress>> = _progress.asStateFlow()

    /** Songs of switched-on lists still to come, and those given up on. */
    private val _pending = MutableStateFlow<Set<String>>(emptySet())
    val pending: StateFlow<Set<String>> = _pending.asStateFlow()
    private val _failed = MutableStateFlow<Set<String>>(emptySet())
    val failed: StateFlow<Set<String>> = _failed.asStateFlow()

    private var failures = loadFailures()

    /** Why the last try of a song still missing didn't work. */
    private val _reasons = MutableStateFlow(failures.songs.filterValues { it.rounds > 0 }.mapValues { it.value.reason })
    val reasons: StateFlow<Map<String, String>> = _reasons.asStateFlow()

    /** Songs the listener has asked for not to be downloaded. */
    private val _leftOut = MutableStateFlow(failures.songs.filterValues { it.leftOut }.keys.toSet())
    val leftOut: StateFlow<Set<String>> = _leftOut.asStateFlow()

    /** Songs no source could supply, now being waited for from HolyArrs. They are in [pending] too. */
    private val _awaited = MutableStateFlow<Set<String>>(emptySet())
    val awaited: StateFlow<Set<String>> = _awaited.asStateFlow()

    private val refreshing = Mutex()

    private var items: List<DownloadItem> = emptyList()
    /** Songs downloaded one at a time, counted until the last of them is finished. */
    private val singles = HashSet<String>()
    private val saved = HashSet<String>()
    /** Songs already looked for on the phone; a long list is too costly to search every few seconds. */
    private val checked = HashSet<String>()
    private val requested = HashMap<String, Long>()
    private var refreshedAt = 0L
    /** Rounds of checking lists, one after another, in which one couldn't be read. */
    private var failedRounds = 0

    /** Called before [start], once, when favourites first become the phone's own. */
    fun likedSongsBecomeAccountLikes() {
        if (_lists.value.none { it.list.kind == SpottyFlyListKind.LikedSongs }) return
        store(_lists.value.map {
            if (it.list.kind == SpottyFlyListKind.LikedSongs) {
                it.copy(list = SpottyFlyListId(SpottyFlyListKind.LikedSongs, ACCOUNT_LIKES_ID))
            } else it
        })
    }

    fun start() {
        scope.launch {
            ports.downloads.collect {
                observe(it)
                wake.trySend(Unit)
            }
        }
        scope.launch { ports.network.collect { if (it == NetworkStatus.Online) refreshedAt = 0L; wake.trySend(Unit) } }
        scope.launch { ports.allowMobileData.collect { wake.trySend(Unit) } }
        scope.launch {
            while (true) {
                try {
                    step()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.withTag("SpottyFly").w(e) { "Downloading paused by a fault" }
                }
                withTimeoutOrNull(TICK_MILLIS) { wake.receive() }
            }
        }
    }

    internal suspend fun observe(downloads: List<DownloadItem>) {
        lock.withLock { items = downloads }
    }

    suspend fun turnOn(list: SpottyFlyListId, shown: List<MetadataTrack>, title: String = "", image: String = "") {
        lock.withLock {
            if (_lists.value.none { it.list == list }) {
                store(_lists.value + SpottyFlyMarkedList(list, shown.distinctBy { it.id }, title, image))
            }
            refreshedAt = 0L
        }
        wake.trySend(Unit)
    }

    /** Adds songs seen in a list whose switch is on. Songs that have left it are kept. */
    suspend fun addSongs(list: SpottyFlyListId, tracks: List<MetadataTrack>) {
        lock.withLock { merge(list, tracks) }
        wake.trySend(Unit)
    }

    /** Keeps the name and picture shown in the library up to date. */
    suspend fun describe(list: SpottyFlyListId, title: String, image: String) {
        lock.withLock {
            val marked = _lists.value.firstOrNull { it.list == list } ?: return
            if (title.isBlank() || (marked.title == title && marked.image == image)) return
            store(_lists.value.map { if (it.list == list) it.copy(title = title, image = image) else it })
        }
    }

    /** How many files switching [list] off would delete. */
    suspend fun removable(list: SpottyFlyListId): Int = lock.withLock { filesOnlyIn(list).values.toSet().size }

    suspend fun turnOff(list: SpottyFlyListId) {
        lock.withLock {
            val marked = _lists.value.firstOrNull { it.list == list } ?: return
            val doomed = filesOnlyIn(list)
            val elsewhere = _lists.value.filter { it.list != list }.flatMap { it.tracks }.mapTo(HashSet()) { it.id }
            val dropped = marked.tracks.mapTo(HashSet()) { it.id } - elsewhere
            store(_lists.value.filter { it.list != list })
            // Finished entries go too, or they would later pass for files that are still there.
            val (stale, others) = items.partition { it.track?.id in dropped }
            stale.forEach { ports.cancel(it.id) }
            items = others
            doomed.values.toSet().forEach { ports.delete(it) }
            ports.forget(dropped)
            saved -= dropped
            checked -= dropped
            dropped.forEach { requested -= it }
            forgetFailures(dropped)
            _progress.update { it - list }
        }
        wake.trySend(Unit)
    }

    fun launchTurnOff(list: SpottyFlyListId) {
        scope.launch { turnOff(list) }
    }

    /** Whether a song removed now could be fetched again straight away. */
    /** The library on the phone has changed, so switched-on lists are worth reading again. */
    fun libraryChanged() {
        refreshedAt = 0L
        wake.trySend(Unit)
    }

    fun canFetchNow(): Boolean = ports.network.value == NetworkStatus.Online &&
        (!ports.isMetered() || ports.allowMobileData.value)

    /** Fetches a list's songs afresh, for instance after choosing better quality. */
    suspend fun redownload(list: SpottyFlyListId) {
        // Never delete what can't be replaced.
        if (!canFetchNow() || ports.full()) return
        val marked = _lists.value.firstOrNull { it.list == list } ?: return
        turnOff(list)
        turnOn(list, marked.tracks, marked.title, marked.image)
    }

    fun launchRedownload(list: SpottyFlyListId) {
        scope.launch { redownload(list) }
    }

    /** Reads every switched-on list again. How many songs are new, or null with no connection. */
    suspend fun checkNow(): Int? {
        if (ports.network.value != NetworkStatus.Online) return null
        val found = refresh(now = true)
        wake.trySend(Unit)
        return found
    }

    suspend fun retryFailed() {
        lock.withLock { keepFailures(failures.songs.filterValues { it.leftOut }) }
        _failed.value = emptySet()
        wake.trySend(Unit)
    }

    /** Tries one song again, however often it has failed, or takes back having left it out. */
    suspend fun retry(trackId: String) {
        lock.withLock { forgetFailures(setOf(trackId)) }
        _failed.update { it - trackId }
        wake.trySend(Unit)
    }

    /** Stops trying to download a song. It stays in its lists. */
    suspend fun leaveOut(trackId: String) {
        lock.withLock {
            keepFailures(failures.songs + (trackId to SpottyFlyFailure(leftOut = true)))
            requested -= trackId
            val (stale, others) = items.partition { it.track?.id == trackId && it.status != DownloadStatus.Completed }
            stale.forEach { ports.cancel(it.id) }
            items = others
        }
        _failed.update { it - trackId }
        _pending.update { it - trackId }
        wake.trySend(Unit)
    }

    fun launchLeaveOut(trackId: String) {
        scope.launch { leaveOut(trackId) }
    }

    fun launchRetry(trackId: String) {
        scope.launch { retry(trackId) }
    }

    /** Track id to file, for files no other switched-on list needs. */
    private suspend fun filesOnlyIn(list: SpottyFlyListId): Map<String, String> {
        val marked = _lists.value.firstOrNull { it.list == list } ?: return emptyMap()
        val kept = _lists.value.filter { it.list != list }.flatMap { it.tracks }
            .mapNotNullTo(HashSet()) { ports.locate(it) }
        return marked.tracks.mapNotNull { track ->
            ports.locate(track)?.takeIf { it !in kept }?.let { track.id to it }
        }.toMap()
    }

    internal suspend fun step() {
        refresh()
        lock.withLock {
            val wanted = _lists.value.flatMap { it.tracks }.distinctBy { it.id }
            for (track in wanted) if (checked.add(track.id) && ports.locate(track) != null) saved += track.id
            val online = ports.network.value == NetworkStatus.Online
            val waiting = when {
                !online -> SpottyFlyWait.Connection
                ports.isMetered() && !ports.allowMobileData.value -> SpottyFlyWait.Wifi
                ports.full() -> SpottyFlyWait.Space
                else -> SpottyFlyWait.None
            }
            if (waiting != SpottyFlyWait.Space) ports.resume()
            val ids = wanted.mapTo(HashSet()) { it.id }
            noticeSources()
            settle(ids, online)
            val expected = ports.awaited()
            // Only once the usual sources have failed: until then they may well be quicker.
            val awaited = ids.filterTo(HashSet()) { id ->
                id in expected && id !in saved && failures.songs[id]?.let { it.rounds > 0 && !it.leftOut } == true
            }
            fun lost(id: String) = givenUpOn(id) && id !in awaited
            if (waiting == SpottyFlyWait.Space) {
                // What is on its way may finish; nothing more is started.
            } else if (waiting != SpottyFlyWait.None) {
                // Stop what is running rather than let it carry on over mobile data.
                items.filter { it.track?.id in requested && it.isWaiting() }.forEach { ports.cancel(it.id) }
                requested.clear()
            } else {
                var busy = (items.filter { it.isWaiting() }.mapNotNull { it.track?.id } + requested.keys).toSet().size
                for (track in wanted) {
                    if (busy >= AT_ONCE) break
                    val id = track.id
                    if (id in saved || id in requested || id in awaited) continue
                    val failure = failures.songs[id]
                    if (failure != null && (failure.leftOut || failure.retryAt > now())) continue
                    if (items.any { it.track?.id == id && it.isWaiting() }) continue
                    requested[id] = now()
                    ports.enqueue(track)
                    busy++
                }
            }
            val out = failures.songs.filterValues { it.leftOut }.keys
            _progress.value = _lists.value.associate { marked ->
                marked.list to SpottyFlyListProgress(
                    done = marked.tracks.count { it.id in saved },
                    total = marked.tracks.size,
                    failed = marked.tracks.count { it.id !in saved && lost(it.id) },
                    waiting = waiting,
                    leftOut = marked.tracks.count { it.id !in saved && it.id in out },
                    awaited = marked.tracks.count { it.id in awaited },
                )
            }
            val missing = wanted.filter { it.id !in saved && it.id !in out }.map { it.id }
            val (givenUp, coming) = missing.partition { lost(it) }
            _awaited.value = awaited
            _failed.value = givenUp.toSet()
            _pending.value = coming.toSet()
            showProgress(
                ids, saved = wanted.count { it.id in saved }, total = wanted.count { it.id in saved || it.id !in out },
                left = if (waiting == SpottyFlyWait.None) coming.count { it !in awaited } else 0,
                held = waiting == SpottyFlyWait.Space,
            )
        }
    }

    /** One notification for everything on its way: switched-on lists and songs picked one at a time. */
    private fun showProgress(listed: Set<String>, saved: Int, total: Int, left: Int, held: Boolean) {
        val others = items.filter { it.track?.id !in listed }
        // One held back for want of room isn't work going on.
        val busy = others.filter { it.isWaiting() && !(held && it.status == DownloadStatus.Queued) }
        if (busy.isEmpty()) singles.clear() else singles += busy.map { it.id }
        if (left == 0 && busy.isEmpty()) {
            ports.showWork(0, null)
            return
        }
        val finished = others.count { it.id in singles && !it.isWaiting() }
        // Lists that are complete or held back don't belong in the count.
        val listDone = if (left > 0) saved else 0
        val listTotal = if (left > 0) total else 0
        ports.showWork(listDone + finished, listTotal + singles.size)
    }

    /** Reads what has happened to the downloads we asked for. */
    private fun settle(wanted: Set<String>, online: Boolean) {
        for (item in items) {
            val id = item.track?.id?.takeIf { it in wanted } ?: continue
            when (item.status) {
                DownloadStatus.Completed -> {
                    saved += id
                    requested -= id
                    forgetFailures(setOf(id))
                }
                is DownloadStatus.Failed, DownloadStatus.Cancelled -> if (requested.remove(id) != null) {
                    // Losing the signal is not the song's fault, so it doesn't use up a try.
                    if (online && item.status is DownloadStatus.Failed) {
                        ports.sourceFailed(id)
                        val rounds = (failures.songs[id]?.rounds ?: 0) + 1
                        val wait = RETRY_AFTER.getOrElse(rounds - 1) { GIVEN_UP_RETRY_MILLIS }
                        val failure = SpottyFlyFailure(rounds, now() + wait, item.errorMessage ?: "")
                        keepFailures(failures.songs + (id to failure))
                    }
                    ports.cancel(item.id)
                }
                else -> Unit
            }
        }
        // A request the download engine lost track of would otherwise hold its place for ever.
        requested.entries.removeAll { (id, at) -> now() - at > LOST_MILLIS && items.none { it.track?.id == id } }
    }

    private suspend fun refresh(now: Boolean = false): Int = refreshing.withLock {
        if (_lists.value.isEmpty() || ports.network.value != NetworkStatus.Online) return 0
        if (!now && refreshedAt != 0L && now() - refreshedAt < REFRESH_MILLIS) return 0
        refreshedAt = now()
        var found = 0
        var failed = false
        for (marked in _lists.value) {
            val tracks = try {
                ports.fetch(marked.list)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").d(e) { "Couldn't check a list for new songs" }
                failed = true
                continue
            }
            found += lock.withLock { merge(marked.list, tracks) }
        }
        if (failed) {
            // Often just a plugin still starting, so try again soon; but a list the service now in use
            // can't read would otherwise be asked for over and over, so wait twice as long each time.
            val wait = (FIRST_RETRY_MILLIS shl failedRounds.coerceAtMost(12)).coerceAtMost(REFRESH_MILLIS)
            failedRounds++
            refreshedAt = now() - REFRESH_MILLIS + wait
        } else {
            failedRounds = 0
        }
        found
    }

    /** Adds to [list] what it doesn't hold yet, and says how many songs that was. */
    private fun merge(list: SpottyFlyListId, tracks: List<MetadataTrack>): Int {
        val marked = _lists.value.firstOrNull { it.list == list } ?: return 0
        val known = marked.tracks.mapTo(HashSet()) { it.id }
        val fresh = tracks.distinctBy { it.id }.filter { it.id !in known }
        if (fresh.isEmpty()) return 0
        store(_lists.value.map { if (it.list == list) it.copy(tracks = it.tracks + fresh) else it })
        return fresh.size
    }

    private fun givenUpOn(id: String) = (failures.songs[id]?.rounds ?: 0) >= MAX_ATTEMPTS

    /** With different sources to ask, what failed before is worth another go straight away. */
    private fun noticeSources() {
        val now = ports.sourcesSignature()
        if (now.isBlank() || now == failures.sources) return
        val songs = if (failures.sources.isBlank()) failures.songs else failures.songs.filterValues { it.leftOut }
        keepFailures(songs, now)
    }

    private fun forgetFailures(ids: Set<String>) {
        if (ids.any { it in failures.songs }) keepFailures(failures.songs - ids)
    }

    private fun keepFailures(songs: Map<String, SpottyFlyFailure>, sources: String = failures.sources) {
        failures = SpottyFlyFailures(sources, songs)
        _reasons.value = songs.filterValues { it.rounds > 0 }.mapValues { it.value.reason }
        _leftOut.value = songs.filterValues { it.leftOut }.keys.toSet()
        write(failuresFile, json.encodeToString(SpottyFlyFailures.serializer(), failures))
    }

    private fun loadFailures(): SpottyFlyFailures = try {
        if (fileSystem.exists(failuresFile)) {
            json.decodeFromString(SpottyFlyFailures.serializer(), fileSystem.read(failuresFile) { readUtf8() })
        } else SpottyFlyFailures()
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w(e) { "Couldn't read which downloads failed" }
        SpottyFlyFailures()
    }

    private fun DownloadItem.isWaiting() = status == DownloadStatus.Queued || status == DownloadStatus.Downloading

    private fun store(value: List<SpottyFlyMarkedList>) {
        _lists.value = value
        write(file, json.encodeToString(serializer, value))
    }

    private fun write(to: Path, text: String) {
        try {
            fileSystem.createDirectories(to.parent!!)
            val temporary = to.parent!! / "${to.name}.tmp"
            fileSystem.write(temporary) { writeUtf8(text) }
            fileSystem.atomicMove(temporary, to)
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't save ${to.name}" }
        }
    }

    private fun load(): List<SpottyFlyMarkedList> = try {
        if (fileSystem.exists(file)) json.decodeFromString(serializer, fileSystem.read(file) { readUtf8() })
        else emptyList()
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w(e) { "Couldn't read the download switches" }
        emptyList()
    }

    companion object {
        /** Fewer than the engine allows: several songs at once seem to get refused. */
        const val AT_ONCE = 2
        /** Rounds of every source before a song is left for the listener to sort out. */
        const val MAX_ATTEMPTS = 3
        const val FIRST_RETRY_MILLIS = 15_000L
        private val RETRY_AFTER = listOf(60_000L, 30 * 60_000L)
        const val GIVEN_UP_RETRY_MILLIS = 7 * 24 * 60 * 60_000L
        private const val LOST_MILLIS = 30_000L
        private const val REFRESH_MILLIS = 3 * 60 * 60_000L
        private const val TICK_MILLIS = 3_000L
    }
}
