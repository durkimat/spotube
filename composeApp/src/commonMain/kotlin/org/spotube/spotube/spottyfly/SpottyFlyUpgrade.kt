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
    /** Downloads are set to Data saver, so nothing is made larger without being asked for. */
    fun savingData(): Boolean
    /** Swaps the download for [owned], keeping the old file unless all of the new one arrives. */
    suspend fun replace(track: MetadataTrack, have: DownloadedTrack, owned: SpottyFlyOwnedSong, mayPlace: () -> Boolean): Boolean
    /** Asks HolyArrs for the album the song is on. */
    suspend fun wish(track: MetadataTrack)
}

/** What has been done, for Library > HolyArrs. */
internal data class SpottyFlyUpgradeState(val replaced: Int = 0, val extraBytes: Long = 0, val lowSpace: Boolean = false)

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
 * lossy, or half as much again in bit rate. A little better isn't worth fetching again.
 */
internal fun spottyFlyIsBetter(have: DownloadedTrack, owned: SpottyFlyOwnedSong, durationMs: Long): Boolean {
    if (owned.bytes <= 0 || owned.bytes == have.sizeBytes) return false
    val old = spottyFlyFileCopy(have.contentType, have.sizeBytes, durationMs)
    if (old.codec == "flac" || old.codec == "wav") return false
    if (owned.copy.codec == "flac" || owned.copy.codec == "wav") return true
    val was = old.kbps ?: return false
    val now = owned.copy.kbps ?: return false
    return now * 2 >= was * 3
}

@Serializable
private data class Upgrades(
    /** Track id to how much more space its HolyArrs copy takes. */
    val replaced: Map<String, Long> = emptyMap(),
    /** Songs the listener asked for by hand, wanted whatever the switch says. */
    val wanted: Set<String> = emptySet(),
)

/** Room left on the phone below which nothing is replaced by something larger. */
private const val SPARE_BYTES = 1_000_000_000L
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
                if (ports.source(id) == HOLYARRS_ID) {
                    if (asked) change { it.copy(wanted = it.wanted - id) }
                    continue
                }
                if (kotlinx.atomicfu.locks.synchronized(lock) { id in seen } || id in ports.inUse()) continue
                val have = ports.have(track) ?: continue
                val owned = ports.owned(track)
                if (owned == null) {
                    if (!ports.holyReady()) return
                    looked(id)
                    continue
                }
                if (!spottyFlyIsBetter(have, owned, track.durationMs)) {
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
                // Looked at again at once: the song may have been started, or removed, while its copy came.
                val mayPlace = { id !in ports.inUse() && ports.downloads().any { it.id == id } && ports.mayRun() }
                if (ports.replace(track, have, owned, mayPlace)) {
                    change {
                        it.copy(replaced = it.replaced + (id to owned.bytes - have.sizeBytes), wanted = it.wanted - id)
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
            if (ports.source(track.id) == HOLYARRS_ID) continue
            val have = ports.have(track) ?: continue
            val owned = ports.owned(track)
            if (owned == null) missing += track
            else if (spottyFlyIsBetter(have, owned, track.durationMs)) {
                better += track
                extra += owned.bytes - have.sizeBytes
            }
        }
        return SpottyFlyUpgradeLook(better, missing, extra.coerceAtLeast(0))
    }

    fun mayRunNow() = ports.mayRun()

    /** Whether better copies are taken without being asked for. */
    fun byItself() = automatic.value && !ports.savingData()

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
