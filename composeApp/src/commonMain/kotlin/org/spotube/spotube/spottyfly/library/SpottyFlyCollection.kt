/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.library

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.spottyfly.HOLYARRS_ID
import org.spotube.spotube.spottyfly.ofHolyArrs
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

data class SourceStatus(val syncedAt: Long? = null, val songs: Int = 0, val failed: Boolean = false)

data class CollectionStatus(val syncing: Boolean = false, val sources: Map<String, SourceStatus> = emptyMap())


/**
 * The combined library kept on the phone. Screens read [current], which never touches the network;
 * [sync] is the only thing that does, and it only reads from the services.
 */
class SpottyFlyCollection(
    private val directory: Path,
    /** The ids of the plugins that feed the library, best first. */
    private val order: () -> List<String>,
    private val open: suspend (String) -> LibrarySource?,
    private val scope: CoroutineScope,
    /** Ids of songs already downloaded, which should stay the shown copy. */
    private val keepIds: () -> Set<String> = { emptySet() },
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val staleAfter: Duration = 6.hours,
    /** How a read of a source went, for its status light. */
    private val heard: (String, Exception?) -> Unit = { _, _ -> },
    /**
     * What the listener's own HolyArrs holds. Kept apart, as a whole household's music needn't be one
     * listener's library. Where they do want it in theirs, it is taken from here and not read twice.
     */
    val shelf: SpottyFlyCollection? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val syncing = Mutex()
    private val snapshots = HashMap<String, SourceLibrary>()
    private val loaded = CompletableDeferred<Unit>()

    private val _library = MutableStateFlow<CombinedLibrary?>(null)
    /** Null until at least one source has been read. */
    val library: StateFlow<CombinedLibrary?> = _library.asStateFlow()

    private val _status = MutableStateFlow(CollectionStatus())
    val status: StateFlow<CollectionStatus> = _status.asStateFlow()

    init {
        scope.launch {
            try {
                shelf?.loaded?.await()
                lock.withLock {
                    load()
                    publish()
                }
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    suspend fun current(): CombinedLibrary? {
        loaded.await()
        return _library.value
    }

    /** The library something is in: this one, or for what only HolyArrs has, [shelf]. */
    suspend fun holding(id: String): CombinedLibrary? =
        if (ofHolyArrs(id)) current()?.takeIf { it.knows(id) } ?: shelf?.current() else current()

    /** Call when the choice or order of sources changes. */
    suspend fun rebuild() {
        loaded.await()
        lock.withLock { publish() }
    }

    /**
     * Reads every source that is due. With [force] all of them are read; with [onlyNew], only those
     * never read before (for mobile data).
     */
    suspend fun sync(force: Boolean = false, onlyNew: Boolean = false) {
        loaded.await()
        // The shelf keeps itself up to date, and is only hurried when the listener asks.
        if (force && shelf != null && HOLYARRS_ID in order()) shelf.sync(force = true)
        syncing.withLock {
            val due = order().filter { shelf == null || it != HOLYARRS_ID }.filter { id ->
                val last = lock.withLock { snapshots[id]?.syncedAt }
                force || last == null || (!onlyNew && now() - last >= staleAfter.inWholeMilliseconds)
            }
            if (due.isEmpty()) return
            _status.update { it.copy(syncing = true) }
            try {
                due.forEach { read(it) }
            } finally {
                _status.update { it.copy(syncing = false) }
            }
        }
    }

    /** Reads one source again, after the listener has changed something on it. */
    fun refresh(sourceId: String) {
        scope.launch {
            loaded.await()
            syncing.withLock { if (sourceId in order()) read(sourceId) }
        }
    }

    private suspend fun read(sourceId: String) {
        try {
            val source = open(sourceId) ?: return
            val previous = lock.withLock { snapshots[sourceId] }
            // Counts only: a saved log says nothing about what is in the library.
            val log = Logger.withTag("SpottyFly")
            log.i { "Reading the library of $sourceId" }
            val started = now()
            val fresh = readLibrary(sourceId, source, previous, started)
            heard(sourceId, null)
            log.i {
                "Read the library of $sourceId in ${(now() - started) / 1000} s: ${fresh.liked.size} liked, " +
                    "${fresh.playlists.size} playlists (${fresh.playlists.sumOf { it.tracks.size }} songs), " +
                    "${fresh.albums.size} albums, ${fresh.artists.size} artists"
            }
            lock.withLock {
                snapshots[sourceId] = fresh
                save(fresh)
                publish()
            }
        } catch (e: CancellationException) {
            Logger.withTag("SpottyFly").i { "Stopped reading the library of $sourceId before the end" }
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't read the library of $sourceId" }
            heard(sourceId, e)
            _status.update { status ->
                val before = status.sources[sourceId] ?: SourceStatus()
                status.copy(sources = status.sources + (sourceId to before.copy(failed = true)))
            }
        }
    }

    /** Forgets a source's library, when its account signs out. */
    suspend fun remove(sourceId: String) {
        loaded.await()
        lock.withLock {
            snapshots -= sourceId
            fileSystem.delete(fileFor(sourceId), mustExist = false)
            _status.update { it.copy(sources = it.sources - sourceId) }
            publish()
        }
    }

    /** Reflects a like the listener has just made or removed on [sourceId] itself. */
    suspend fun setLiked(sourceId: String, ids: List<String>, liked: Boolean) {
        loaded.await()
        lock.withLock {
            val snapshot = snapshots[sourceId] ?: return
            val changed = if (liked) {
                val known = _library.value
                val added = ids.filter { id -> snapshot.liked.none { it.id == id } }
                    .mapNotNull { known?.track(it) }
                snapshot.copy(liked = added + snapshot.liked)
            } else {
                snapshot.copy(liked = snapshot.liked.filterNot { it.id in ids })
            }
            snapshots[sourceId] = changed
            save(changed)
            publish()
        }
    }

    private fun publish() {
        val used = order().mapNotNull {
            if (shelf != null && it == HOLYARRS_ID) shelf.library.value?.sources?.firstOrNull() else snapshots[it]
        }
        _library.value = if (used.isEmpty()) null else CombinedLibrary(used, keepIds())
        _status.update { status ->
            status.copy(sources = snapshots.mapValues { (_, library) ->
                SourceStatus(library.syncedAt, songCount(library))
            })
        }
    }

    private fun songCount(library: SourceLibrary) = (
        library.liked.asSequence() +
            library.playlists.asSequence().flatMap { it.tracks } +
            library.albums.asSequence().flatMap { it.tracks }
        ).map { it.id }.distinct().count()

    /** How much room the saved details of one library take. */
    fun sizeOnDisk(sourceId: String): Long =
        runCatching { fileSystem.metadataOrNull(fileFor(sourceId))?.size }.getOrNull() ?: 0L

    private fun fileFor(sourceId: String): Path =
        directory / "${sourceId.encodeUtf8().sha256().hex().take(16)}.json"

    private fun save(library: SourceLibrary) {
        try {
            fileSystem.createDirectories(directory)
            val file = fileFor(library.sourceId)
            val temporary = directory / "${file.name}.tmp"
            fileSystem.write(temporary) { writeUtf8(json.encodeToString(SourceLibrary.serializer(), library)) }
            fileSystem.atomicMove(temporary, file)
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't save the library" }
        }
    }

    private fun load() {
        if (!fileSystem.exists(directory)) return
        fileSystem.list(directory).filter { it.name.endsWith(".json") }.forEach { file ->
            try {
                val library = json.decodeFromString(SourceLibrary.serializer(), fileSystem.read(file) { readUtf8() })
                snapshots[library.sourceId] = library
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "Ignoring a damaged library file" }
            }
        }
    }
}

/** A page of a list that is already in memory. */
internal fun <T> pageOf(items: List<T>, strategy: PaginationStrategy?, size: Int): PaginationResult<T> {
    val (offset, limit) = when (strategy) {
        is PaginationStrategy.Offset -> strategy.offset to strategy.limit
        is PaginationStrategy.Page -> (strategy.page - 1).coerceAtLeast(0) * strategy.pageSize to strategy.pageSize
        else -> 0 to size
    }
    val end = (offset + limit).coerceAtMost(items.size)
    return PaginationResult(
        items = if (offset >= end) emptyList() else items.subList(offset, end),
        totalCount = items.size,
        nextPagination = if (end < items.size) PaginationStrategy.Offset(end, limit) else null,
    )
}

