/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package org.spotube.spotube.spottyfly.library

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import okio.Path.Companion.toPath
import org.koin.core.scope.Scope
import org.spotube.spotube.core.network.HttpClientFactory
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.core.paths.Paths
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.spotube.spotube.spottyfly.SpottyFlyBackupServices
import org.spotube.spotube.spottyfly.SpottyFlyCovers
import org.spotube.spotube.spottyfly.SpottyFlyDevice
import org.spotube.spotube.spottyfly.SpottyFlyDownloadIndex
import org.spotube.spotube.spottyfly.SpottyFlyDownloader
import org.spotube.spotube.spottyfly.HOLYARRS_ID
import org.spotube.spotube.spottyfly.SpottyFlyHolyArrs
import org.spotube.spotube.spottyfly.SpottyFlyPrefs
import org.spotube.spotube.spottyfly.keepHolyArrsShelf
import org.spotube.spotube.spottyfly.placeHolyArrs
import org.spotube.spotube.spottyfly.SpottyFlySource
import org.spotube.spotube.spottyfly.SpottyFlyHealth
import org.spotube.spotube.spottyfly.HealthAspect
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The selected library leads the plugins, then the others switched on, in the listener's order.
 * HolyArrs, once [holyArrs] is set up, is wherever the listener put it, and off until they do.
 */
internal fun libraryOrder(
    selected: String?, saved: List<SpottyFlySource>?, installed: Set<String>, holyArrs: Boolean = false,
): List<String> {
    val plugins = (listOfNotNull(selected) + saved.orEmpty().filter { it.on }.map { it.id })
        .distinct().filter { it in installed }.map { SpottyFlySource(it, true) }
    return (if (holyArrs) placeHolyArrs(plugins, saved, first = false) else plugins).filter { it.on }.map { it.id }
}

internal fun Scope.spottyFlyCollection(): SpottyFlyCollection {
    val plugins = get<PluginManager>()
    val prefs = get<SpottyFlyPrefs>()
    val services = get<SpottyFlyBackupServices>()
    val network = get<NetworkMonitor>()
    val device = getOrNull<SpottyFlyDevice>()
    // Looked up when first used: it needs the player, which needs this library.
    val index by lazy { get<SpottyFlyDownloadIndex>() }
    val client = get<HttpClientFactory>().default
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val holyArrs = get<SpottyFlyHolyArrs>()

    fun order(): List<String> {
        val state = plugins.state.value as? PluginManagerStates.Data ?: return prefs.libraryOrder
        return libraryOrder(
            state.selectedPlugins[PluginAbility.METADATA]?.id,
            prefs.librarySources.value,
            state.plugins.filter { PluginAbility.METADATA in it.abilities }.mapTo(HashSet()) { it.id },
            holyArrs.account.value.ready,
        )
    }

    val base = "${get<Paths>().getApplicationDataDirPath()}/spottyfly"
    val shelf = SpottyFlyCollection(
        directory = "$base/holyarrs_library".toPath(),
        order = { if (holyArrs.account.value.ready) listOf(HOLYARRS_ID) else emptyList() },
        open = { holyArrs.library() },
        scope = scope,
        staleAfter = 1.hours,
    )
    scope.keepHolyArrsShelf(holyArrs, shelf) { device?.isMetered() == true }

    val collection = SpottyFlyCollection(
        directory = "$base/library".toPath(),
        order = ::order,
        open = { id ->
            (plugins.state.value as? PluginManagerStates.Data)?.plugins?.firstOrNull { it.id == id }
                ?.let { services.one(it) }?.let { PluginLibrarySource(plugins, it) }
        },
        scope = scope,
        keepIds = { index.tracks.value.mapTo(HashSet()) { it.id } },
        shelf = shelf,
        heard = { id, failure ->
            val health = get<SpottyFlyHealth>()
            if (failure == null) health.worked(id, HealthAspect.Library)
            else health.failed(id, HealthAspect.Library, failure.message.orEmpty())
        },
    )

    suspend fun sync(force: Boolean = false) {
        if (network.status.value != NetworkStatus.Online) return
        // On mobile data only a library never read before is worth the listener's allowance.
        collection.sync(force = force, onlyNew = !force && device?.isMetered() == true)
    }

    scope.launch {
        combine(
            plugins.state.filterNotNull().map { it as? PluginManagerStates.Data }.filterNotNull(),
            prefs.librarySources,
            network.status,
            // Signing in to the selected service is a reason to read it straight away.
            plugins.selectedMetadataPlugin.flatMapLatest { it?.loggedInFlow ?: flowOf(false) },
            holyArrs.account.map { it.ready }.distinctUntilChanged(),
        ) { _, _, status, signedIn, _ -> Triple(order(), status, signedIn) }
            .distinctUntilChanged()
            .collectLatest { (order, _, _) ->
                prefs.libraryOrder = order
                collection.rebuild()
                // Gives a plugin that has just started time to restore its sign-in.
                delay(5.seconds)
                sync()
                while (true) {
                    delay(15.minutes)
                    sync()
                }
            }
    }
    // What HolyArrs holds has been read again, by the shelf.
    scope.launch { shelf.library.collect { if (HOLYARRS_ID in order()) collection.rebuild() } }
    // Switched-on downloads follow their lists as soon as a sync changes them.
    scope.launch {
        merge(collection.library, shelf.library).filterNotNull().collect { get<SpottyFlyDownloader>().libraryChanged() }
    }
    // Covers, so that the library has its pictures with no signal.
    for (source in listOf(collection, shelf)) scope.launch {
        combine(source.library, network.status) { library, status -> library to status }
            .collectLatest { (library, status) ->
                if (library == null || status != NetworkStatus.Online || device?.isMetered() == true) return@collectLatest
                val images = library.playlists.map { it.playlist.thumbnails } +
                    library.albums.map { it.album.thumbnails } +
                    library.artists.map { it.thumbnails }
                SpottyFlyCovers.saveAll(images.mapNotNull { list -> list.maxByOrNull { it.width * it.height }?.url }, client)
                SpottyFlyCovers.save(library.liked, client)
            }
    }
    return collection
}
