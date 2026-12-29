/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.modules.downloads.DownloadedTrack

/** What the upgrader needs from the rest of the app. */
internal interface SpottyFlyUpgradePorts {
    /** Every song this app has downloaded. */
    fun downloads(): List<MetadataTrack>
    suspend fun have(track: MetadataTrack): DownloadedTrack?
    /** The source a download was fetched from, or null if that isn't known. */
    fun source(trackId: String): String?
    /** HolyArrs' own file of the song, however good, or null. */
    suspend fun owned(track: MetadataTrack): SpottyFlyOwnedSong?
    /** HolyArrs is set up and answering. */
    fun holyReady(): Boolean
    /** Connected, and not in a way that is paid for by the amount. */
    fun mayRun(): Boolean
    /** Songs the player has open, whose files must stay as they are. */
    fun inUse(): Set<String>
    fun freeBytes(location: String): Long?
    /** The quality downloads are set to. */
    fun level(): SpottyFlyLevel
    /** What is done with songs that only come in lossless. */
    fun lossless(): SpottyFlyLossless
    /** Downloads have no more room. */
    suspend fun full(): Boolean
    /**
     * Swaps the download for [owned], keeping the old file unless all of the new one arrives.
     * The size of the new file, or null if it was left as it was.
     */
    suspend fun replace(track: MetadataTrack, have: DownloadedTrack, owned: SpottyFlyOwnedSong, mayPlace: () -> Boolean): Long?
    /** Whether the downloaded file is stored without loss. */
    fun isLossless(have: DownloadedTrack, durationMs: Long): Boolean
    /** Swaps the download for a copy of itself at [bitrate]. False if it was left as it was. */
    suspend fun convert(track: MetadataTrack, have: DownloadedTrack, bitrate: Int, mayPlace: () -> Boolean): Boolean
    /** Asks HolyArrs for the album the song is on. */
    suspend fun wish(track: MetadataTrack)
}

/** What has been done, for Library > HolyArrs. */
internal data class SpottyFlyUpgradeState(val replaced: Int = 0, val extraBytes: Long = 0, val lowSpace: Boolean = false)

/** The lossless downloads that could be made smaller. */
internal class SpottyFlyConvertible(val tracks: List<MetadataTrack>, val frees: Long, val bitrate: Int)

/** How far making them smaller has got. */
internal data class SpottyFlyConverting(val done: Int, val total: Int, val running: Boolean, val left: Int = 0)

/** What asking for HolyArrs copies of some songs would do. */
internal class SpottyFlyUpgradeLook(
    val better: List<MetadataTrack>,
    val missing: List<MetadataTrack>,
    /** How much more space the [better] copies take. */
    val extraBytes: Long = 0,
) {
    /** How many albums would have to be asked for to get [missing]. */
    val albums = missing.mapNotNull { track ->
        val album = track.album?.title?.lowercase()?.trim()
        if (album.isNullOrEmpty()) null
        else album to (track.album?.artists?.firstOrNull() ?: track.artists.firstOrNull())?.name?.lowercase()
    }.distinct().size
}

/**
 * Whether HolyArrs' copy is clearly the better one, and so worth the space: lossless in place of
 * lossy, or half as much again in bit rate. A little better isn't worth fetching again. A lossless
 * copy that would be converted on arrival is judged on what it would become.
 */
internal fun spottyFlyIsBetter(
    have: DownloadedTrack,
    owned: SpottyFlyOwnedSong,
    durationMs: Long,
    level: SpottyFlyLevel = SpottyFlyLevel.High,
    choice: SpottyFlyLossless = SpottyFlyLossless.Convert,
): Boolean {
    if (owned.bytes <= 0 || owned.bytes == have.sizeBytes) return false
    val old = spottyFlyFileCopy(have.contentType, have.sizeBytes, durationMs)
    if (old.isLossless) return false
    val bitrate = level.bitrate
    if (owned.copy.isLossless && bitrate == null) return true
    // One already converted would only come out the same again.
    if (owned.copy.isLossless && (have.converted || choice != SpottyFlyLossless.Convert)) return false
    val was = old.kbps ?: return false
    val now = (if (owned.copy.isLossless) bitrate!! / 1_000 else owned.copy.kbps) ?: return false
    return now * 2 >= was * 3
}

/** About how large the download of [owned] will end up. */
internal fun spottyFlyExpectedBytes(owned: SpottyFlyOwnedSong, durationMs: Long, level: SpottyFlyLevel): Long {
    val bitrate = level.bitrate
    return if (owned.copy.isLossless && bitrate != null && durationMs > 0) durationMs * bitrate / 8_000
    else owned.bytes
}

@Serializable
private data class Upgrades(
    /** Track id to how much more space its HolyArrs copy takes. */
    val replaced: Map<String, Long> = emptyMap(),
    /** Songs the listener asked for by hand, wanted whatever the switch says. */
    val wanted: Set<String> = emptySet(),
)

private const val SETTLE_MILLIS = 5_000L
private const val AGAIN_MILLIS = 6 * 60 * 60_000L

/**
 * Replaces downloads with HolyArrs' copies where those are clearly better: by itself while
 * [automatic] is on, and for whatever the listener asks for by hand.
 */
internal class SpottyFlyUpgrader(
    private val ports: SpottyFlyUpgradePorts,
    dir: Path,
    private val automatic: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private val file = dir / "holyarrs_upgrades.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val log = Logger.withTag("SpottyFly")
    private val lock = kotlinx.atomicfu.locks.SynchronizedObject()

    private var held: Upgrades = runCatching {
        json.decodeFromString(Upgrades.serializer(), fileSystem.read(file) { readUtf8() })
    }.getOrDefault(Upgrades())

    /** Songs already looked at, so they aren't asked about again until something changes. */
    private val seen = HashSet<String>()
    private var lowSpace = false
    private val passing = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private val _state = MutableStateFlow(summary())
    val state: StateFlow<SpottyFlyUpgradeState> = _state.asStateFlow()

    /** [again] says HolyArrs may answer differently now; [changes] only that there may be work. */
    fun start(changes: List<Flow<*>>, again: List<Flow<*>>) {
        changes.forEach { flow -> scope.launch { flow.collect { nudge() } } }
        again.forEach { flow ->
            scope.launch {
                flow.collect {
                    lookAgain()
                    nudge()
                }
            }
        }
        scope.launch {
            while (true) {
                if (withTimeoutOrNull(AGAIN_MILLIS) { wake.receive() } == null) lookAgain()
                // Several things change at once, and nobody is waiting.
                delay(SETTLE_MILLIS)
                try {
                    pass()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.w { "Replacing downloads stopped: ${e::class.simpleName}" }
                }
            }
        }
    }

    fun nudge() {
        wake.trySend(Unit)
    }

    private fun lookAgain() = kotlinx.atomicfu.locks.synchronized(lock) { seen.clear() }

    /** Goes once through the downloads. */
    suspend fun pass(): Unit = passing.withLock {
        try {
            val downloads = ports.downloads()
            for (track in downloads) {
                val id = track.id
                if (!ports.holyReady() || !ports.mayRun()) return
                val asked = id in held.wanted
                if (!asked && !byItself()) continue
                if (kotlinx.atomicfu.locks.synchronized(lock) { id in seen } || id in ports.inUse()) continue
                val have = ports.have(track) ?: continue
                if (ports.source(id) == HOLYARRS_ID && !mayFetchOriginal(have)) {
                    if (asked) change { it.copy(wanted = it.wanted - id) }
                    continue
                }
                val owned = ports.owned(track)
                if (owned == null) {
                    if (!ports.holyReady()) return
                    looked(id)
                    continue
                }
                if (!spottyFlyIsBetter(have, owned, track.durationMs, ports.level(), ports.lossless())) {
                    looked(id)
                    if (asked) change { it.copy(wanted = it.wanted - id) }
                    continue
                }
                val free = ports.freeBytes(have.location)
                // The old file is only deleted afterwards, so there has to be room for both.
                if (free != null && free - owned.bytes < SPARE_BYTES) {
                    lowSpace = true
                    return
                }
                lowSpace = false
                if (ports.full()) return
                // Looked at again at once: the song may have been started, or removed, while its copy came.
                val mayPlace = { id !in ports.inUse() && ports.downloads().any { it.id == id } && ports.mayRun() }
                val size = ports.replace(track, have, owned, mayPlace)
                if (size != null) {
                    change {
                        it.copy(replaced = it.replaced + (id to size - have.sizeBytes), wanted = it.wanted - id)
                    }
                } else if (id !in ports.inUse()) looked(id)
            }
            lowSpace = false
        } finally {
            _state.value = summary()
        }
    }

    private fun looked(id: String) = kotlinx.atomicfu.locks.synchronized(lock) { seen += id }

    /** What asking for copies of [tracks] would do. Those not downloaded, or HolyArrs' already, don't count. */
    suspend fun look(tracks: List<MetadataTrack>): SpottyFlyUpgradeLook {
        val better = ArrayList<MetadataTrack>()
        val missing = ArrayList<MetadataTrack>()
        var extra = 0L
        for (track in tracks.distinctBy { it.id }) {
            val have = ports.have(track) ?: continue
            if (ports.source(track.id) == HOLYARRS_ID && !mayFetchOriginal(have)) continue
            val owned = ports.owned(track)
            if (owned == null) missing += track
            else if (spottyFlyIsBetter(have, owned, track.durationMs, ports.level(), ports.lossless())) {
                better += track
                extra += spottyFlyExpectedBytes(owned, track.durationMs, ports.level()) - have.sizeBytes
            }
        }
        return SpottyFlyUpgradeLook(better, missing, extra.coerceAtLeast(0))
    }

    fun mayRunNow() = ports.mayRun()

    /** Whether better copies are taken without being asked for. */
    fun byItself() = automatic.value && ports.level() != SpottyFlyLevel.DataSaver

    /** A converted file may be fetched again as it was, once Lossless is asked for. */
    private fun mayFetchOriginal(have: DownloadedTrack) = have.converted && ports.level() == SpottyFlyLevel.Lossless

    /** Every lossless download there is, unless downloads are meant to be lossless. */
    suspend fun convertible(): SpottyFlyConvertible? {
        val bitrate = ports.level().bitrate ?: return null
        val files = HashSet<String>()
        val tracks = ArrayList<MetadataTrack>()
        var frees = 0L
        for (track in ports.downloads()) {
            val have = ports.have(track) ?: continue
            if (!ports.isLossless(have, track.durationMs) || !files.add(have.location)) continue
            tracks += track
            // With no length there is no telling what it will come to.
            if (track.durationMs > 0) frees += (have.sizeBytes - track.durationMs * bitrate / 8_000).coerceAtLeast(0)
        }
        return SpottyFlyConvertible(tracks, frees, bitrate)
    }

    private val _converting = MutableStateFlow<SpottyFlyConverting?>(null)

    /** Null until making downloads smaller has been asked for. */
    val converting: StateFlow<SpottyFlyConverting?> = _converting.asStateFlow()

    /** Makes [songs] smaller, carrying on whatever becomes of the screen that asked for it. */
    fun launchConvert(songs: SpottyFlyConvertible) {
        if (_converting.value?.running == true) return
        _converting.value = SpottyFlyConverting(0, songs.tracks.size, true)
        scope.launch { convert(songs) }
    }

    /** One at a time, and never while a download is being swapped for another. */
    suspend fun convert(songs: SpottyFlyConvertible): Unit = passing.withLock {
        var left = 0
        try {
            songs.tracks.forEachIndexed { at, track ->
                _converting.value = SpottyFlyConverting(at, songs.tracks.size, true)
                val have = ports.have(track) ?: return@forEachIndexed
                if (!ports.isLossless(have, track.durationMs)) return@forEachIndexed
                val mayPlace = { track.id !in ports.inUse() && ports.downloads().any { it.id == track.id } }
                if (!mayPlace() || !ports.convert(track, have, songs.bitrate, mayPlace)) left++
            }
        } finally {
            _converting.value = SpottyFlyConverting(songs.tracks.size, songs.tracks.size, false, left)
        }
    }

    /** [take], carried through whatever becomes of the screen that asked for it. */
    fun launchTake(look: SpottyFlyUpgradeLook) {
        scope.launch { take(look) }
    }

    /** Replaces what [look] found better, and asks HolyArrs for the rest. */
    suspend fun take(look: SpottyFlyUpgradeLook) {
        val ids = (look.better + look.missing).map { it.id }.toSet()
        change { it.copy(wanted = it.wanted + ids) }
        kotlinx.atomicfu.locks.synchronized(lock) { seen.removeAll(ids) }
        look.missing.forEach { ports.wish(it) }
        nudge()
    }

    private fun summary(): SpottyFlyUpgradeState {
        val downloaded = ports.downloads().mapTo(HashSet()) { it.id }
        val standing = held.replaced.filterKeys { it in downloaded && ports.source(it) == HOLYARRS_ID }
        return SpottyFlyUpgradeState(standing.size, standing.values.sum(), lowSpace && byItself())
    }

    private fun change(to: (Upgrades) -> Upgrades) = kotlinx.atomicfu.locks.synchronized(lock) {
        held = to(held)
        try {
            fileSystem.createDirectories(file.parent!!)
            val temporary = file.parent!! / "holyarrs_upgrades.json.tmp"
            fileSystem.write(temporary) { writeUtf8(json.encodeToString(Upgrades.serializer(), held)) }
            fileSystem.atomicMove(temporary, file)
        } catch (e: Exception) {
            log.w(e) { "Couldn't save what has been replaced" }
        }
    }
}
