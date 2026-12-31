/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.spotube.plugin_interfaces.plugin_apis.metadata.browse.MetadataBrowseItem
import org.spotube.plugin_interfaces.plugin_apis.metadata.browse.MetadataBrowseSection
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.spotube.core.zipline.PluginService
import org.spotube.spotube.core.zipline.PluginServiceScope

/** A row from a service's own Home, or from one of its categories. */
internal data class HomeRow(
    val title: String,
    val source: String,
    val items: List<MetadataBrowseItem>,
    val genre: String = "",
    /** How to ask the service for the rest of the row, where it can be. */
    val more: String? = null,
    /** The row a service puts forward; it has no title of its own. */
    val featured: Boolean = false,
)

/** [rows] is null until asked. */
internal data class HomeRows(
    val rows: List<HomeRow>? = null,
    val loading: Boolean = false,
    /** What went wrong, when nothing at all could be had. */
    val error: String? = null,
)

internal val MetadataBrowseItem.browseId: String
    get() = when (this) {
        is MetadataBrowseItem.Album -> data.id
        is MetadataBrowseItem.Playlist -> data.id
        is MetadataBrowseItem.Artist -> data.id
        is MetadataBrowseItem.Track -> data.id
        is MetadataBrowseItem.User -> data.id
    }

private val MetadataBrowseItem.called: String
    get() = when (this) {
        is MetadataBrowseItem.Album -> "a ${data.title} ${data.artists.firstOrNull()?.name.orEmpty()}"
        is MetadataBrowseItem.Playlist -> "p ${data.title}"
        is MetadataBrowseItem.Artist -> "r ${data.name}"
        is MetadataBrowseItem.Track -> "t ${data.title} ${data.artists.firstOrNull()?.name.orEmpty()}"
        is MetadataBrowseItem.User -> "u ${data.username}"
    }.lowercase()

/** A thing in a section, and the service that sent it. */
internal data class HomeItem(val source: String, val item: MetadataBrowseItem)

/** A thing or a row from each in turn; the same thing from two services is listed once. */
internal fun combined(rows: List<List<HomeRow>>): List<HomeItem> =
    inTurn(rows.map { found -> found.flatMap { row -> row.items.map { HomeItem(row.source, it) } } })
        .distinctBy { it.item.called }

/** The rows of one name from one service: what is ticked, and moved between sections. */
internal data class HomeFeed(
    val key: String, val source: String, val rows: List<HomeRow>, val section: String, val usual: String, val on: Boolean,
)

/** The services' rows as the listener has arranged them; those Home has its own of are left out. */
internal fun homeFeeds(rows: List<HomeRow>, layout: HomeLayout): List<HomeFeed> =
    rows.groupBy { rowKey(it.source, it.title, it.featured) }.mapNotNull { (key, same) ->
        val row = same.first()
        val section = sectionOfRow(layout, row.source, row.title, row.featured) ?: return@mapNotNull null
        val usual = usualSection(row.title, row.featured) ?: return@mapNotNull null
        HomeFeed(key, row.source, same, section, usual, rowOn(layout, row.source, row.title, row.featured))
    }

private const val PATIENCE_MS = 20_000L
/** How many pages of a service's Home are read: enough for every section to be filled. */
private const val PAGES = 6

/**
 * Categories and suggested rows from every service that is on, a row or a thing from each in turn. A service
 * that fails or hangs is left out, and never holds the others up for long.
 */
internal class SpottyFlyHomeSources(
    private val sources: suspend () -> List<PluginService>,
    private val call: suspend (suspend () -> Any?) -> Any?,
    private val foreign: SpottyFlyForeign?,
    private val scope: CoroutineScope,
) {
    private val _suggestions = MutableStateFlow(HomeRows())
    val suggestions: StateFlow<HomeRows> = _suggestions.asStateFlow()

    /** By category name, in small letters. */
    private val _categories = MutableStateFlow<Map<String, HomeRows>>(emptyMap())
    val categories: StateFlow<Map<String, HomeRows>> = _categories.asStateFlow()

    private val _names = MutableStateFlow<List<String>>(emptyList())
    val names: StateFlow<List<String>> = _names.asStateFlow()

    private val lock = Mutex()
    private var signature = ""

    /**
     * The only way a plugin is called from here. The order matters: [call] changes thread, and the plugin may only
     * be touched on its own, which [PluginService.use] sees to. The other way about crashes the app.
     */
    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> inside(service: PluginService, block: suspend PluginServiceScope.() -> T): T =
        call { service.use(block) } as T

    /** Each service's answer, or null for one that didn't give one; and the first thing that went wrong. */
    private suspend fun <T> each(block: suspend (PluginService) -> T): Pair<List<Pair<PluginService, T>>, String?> =
        coroutineScope {
            var failed: String? = null
            val answers = sources().map { service ->
                async {
                    try {
                        withTimeoutOrNull(PATIENCE_MS) { service to block(service) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Logger.withTag("SpottyFly").d(e) { "A source had nothing for Home" }
                        failed = failed ?: e.message.orEmpty()
                        null
                    }
                }
            }.awaitAll().filterNotNull()
            answers to failed
        }

    private fun rows(service: PluginService, genre: String, sections: List<MetadataBrowseSection>): List<HomeRow> =
        sections.filter { spottyFlyPlayable(it.title) && !isVideoRow(it.title) && it.items.isNotEmpty() }
            .map { HomeRow(it.title, service.pluginId, it.items, genre, it.moreLink) }
            .onEach { remember(service, it.items) }

    private fun remember(service: PluginService, items: List<MetadataBrowseItem>) {
        foreign?.noteSongs(items.filterIsInstance<MetadataBrowseItem.Track>().map { it.data }, service.pluginId)
        foreign?.note(
            items.flatMap { item ->
                when (item) {
                    // A song is played, not opened, but its album and artists can be.
                    is MetadataBrowseItem.Track -> listOfNotNull(item.data.album?.id) + item.data.artists.map { it.id }
                    is MetadataBrowseItem.User -> emptyList()
                    else -> listOf(item.browseId)
                }
            },
            service.pluginId,
        )
    }

    /** Asks again when the services, or who is signed in to them, have changed since last time, or if [force]. */
    fun load(force: Boolean = false) {
        scope.launch {
            lock.withLock {
                val now = sources().joinToString { "${it.pluginId}:${it.loggedInFlow.value}" }
                if (!force && now == signature && _suggestions.value.rows != null) return@withLock
                if (now != signature) {
                    _categories.value = emptyMap()
                    _names.value = emptyList()
                }
                signature = now
                if (force) _categories.value = emptyMap()
                _suggestions.update { it.copy(loading = true, error = null) }
                val next = HashMap<String, Pair<String, PaginationStrategy>>()
                val (answers, failed) = each { service ->
                    inside(service) {
                        val featured = runCatchingNotCancelled { metadataBrowseAPI.featured() }.orEmpty()
                        val genre = metadataBrowseAPI.genres().firstOrNull()?.id
                        val page = genre?.let { metadataBrowseAPI.list(it, null) }
                        val first = if (featured.isEmpty()) emptyList()
                        else listOf(HomeRow("", service.pluginId, featured, featured = true)).also { remember(service, featured) }
                        val after = page?.nextPagination?.let { genre to it }
                        first + rows(service, genre.orEmpty(), page?.items.orEmpty()) to after
                    }
                }
                // Noted here, one at a time: each service answers on a thread of its own.
                answers.forEach { (service, answer) -> answer.second?.let { next[service.pluginId] = it } }
                var found = inTurn(answers.map { it.second.first })
                // The first time, what there is shows at once; after that Home changes only when all is in.
                val growing = _suggestions.value.rows.isNullOrEmpty()
                if (growing) _suggestions.value = HomeRows(found, error = failed.takeIf { found.isEmpty() })
                var pages = 1
                while (next.isNotEmpty() && pages++ < PAGES) {
                    val wanted = next.toMap()
                    next.clear()
                    val (more, _) = each { service ->
                        val (genre, page) = wanted[service.pluginId] ?: return@each null
                        val result = inside(service) { metadataBrowseAPI.list(genre, page) }
                        rows(service, genre, result.items) to result.nextPagination?.let { genre to it }
                    }
                    more.forEach { (service, answer) -> answer?.second?.let { next[service.pluginId] = it } }
                    found = found + inTurn(more.mapNotNull { it.second?.first })
                    if (growing && found.isNotEmpty()) _suggestions.value = HomeRows(found)
                }
                _suggestions.value = HomeRows(found, error = failed.takeIf { found.isEmpty() })
            }
        }
    }

    private val _namesAsked = MutableStateFlow(false)
    val namesAsked: StateFlow<Boolean> = _namesAsked.asStateFlow()

    /** Reads a category again, on the listener's pull. */
    fun reloadCategory(name: String) {
        _categories.update { it - name.lowercase() }
        loadCategory(name)
    }

    /** Every category any service has, for adding one. */
    fun loadNames() {
        scope.launch {
            val (answers, _) = each { service -> inside(service) { metadataBrowseAPI.genres() } }
            _names.value = inTurn(answers.map { it.second }).map { it.name }
                .filter { spottyFlyPlayable(it) && !isVideoRow(it) }.distinctBy { it.lowercase() }
            _namesAsked.value = true
        }
    }

    fun loadCategory(name: String) {
        val key = name.lowercase()
        if (_categories.value[key] != null) return
        _categories.update { it + (key to HomeRows(loading = true)) }
        scope.launch {
            val (answers, failed) = each { service ->
                inside(service) {
                    val genre = metadataBrowseAPI.genres().firstOrNull { it.name.equals(name, true) }?.id
                        ?: return@inside emptyList()
                    rows(service, genre, metadataBrowseAPI.list(genre, null).items)
                }
            }
            val found = inTurn(answers.map { it.second })
            _categories.update { it + (key to HomeRows(found, error = failed.takeIf { found.isEmpty() })) }
        }
    }

    /** Everything in [row], a page at a time through [more]; null when the service can't be asked. */
    suspend fun rest(row: HomeRow, page: PaginationStrategy?): Pair<List<MetadataBrowseItem>, PaginationStrategy?>? {
        val link = row.more ?: return null
        val service = sources().firstOrNull { it.pluginId == row.source } ?: return null
        return runCatchingNotCancelled {
            val result = inside(service) { metadataBrowseAPI.sublist(row.genre, link, page) }
            remember(service, result.items)
            result.items to result.nextPagination
        }
    }
}

internal suspend fun <T> runCatchingNotCancelled(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Logger.withTag("SpottyFly").d(e) { "A source couldn't answer" }
    null
}
