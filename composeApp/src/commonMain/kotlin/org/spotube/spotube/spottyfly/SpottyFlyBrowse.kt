/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.navigation.Routes

import androidx.compose.foundation.layout.size
import org.spotube.spotube.core.ui.theming.AppIcon
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.browse.MetadataBrowseGenre
import org.spotube.plugin_interfaces.plugin_apis.metadata.browse.MetadataBrowseSection
import org.spotube.spotube.modules.home.HomeScreenRepository
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.ArrowLeft3
import spotube.composeapp.generated.resources.*

private val TileColours = listOf(
    0xFFDC148C, 0xFF006450, 0xFF8400E7, 0xFF1E3264, 0xFFE8115B, 0xFF148A08, 0xFFBC5900, 0xFF477D95,
).map { Color(it) }

/** What Search shows before anything is typed: the plugin's categories as coloured tiles. */
@Composable
internal fun SpottyFlyBrowse(modifier: Modifier = Modifier) {
    val repository: HomeScreenRepository = koinInject()
    val service by koinInject<org.spotube.spotube.modules.plugin.PluginManager>().selectedMetadataPlugin.collectAsState()
    val navigation: org.spotube.spotube.core.navigation.NavigationCommands = koinInject()
    var genres by remember { mutableStateOf<List<MetadataBrowseGenre>>(emptyList()) }
    var asking by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var attempts by remember { mutableIntStateOf(0) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val prefs: SpottyFlyPrefs = koinInject()
    val pins by prefs.homeCategories.collectAsState()
    var held by remember { mutableStateOf<MetadataBrowseGenre?>(null) }
    fun onHome(genre: MetadataBrowseGenre) = pins.any { it.first == genre.id }
    held?.let { genre ->
        SpottyFlySheet(genre.name, { held = null }) {
            DeviceRow(
                stringResource(if (onHome(genre)) Res.string.spottyfly_home_remove else Res.string.spottyfly_home_add),
                null,
            ) {
                prefs.toggleHomeCategory(genre.id, genre.name)
                held = null
            }
        }
    }
    var sections by remember { mutableStateOf<List<MetadataBrowseSection>>(emptyList()) }

    suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").d(e) { "Couldn't load categories" }
        null
    }
    LaunchedEffect(attempts) {
        val answer = attempt { repository.genres().orEmpty() }
        failed = answer == null
        genres = answer.orEmpty().filter { spottyFlyPlayable(it.name) }
        asking = false
    }
    LaunchedEffect(openId, attempts) {
        sections = emptyList()
        val id = openId ?: return@LaunchedEffect
        sections = attempt { repository.list(id)?.items }.orEmpty()
            .filter { spottyFlyPlayable(it.title) && it.items.isNotEmpty() }
    }
    SpottyFlyBack(openId != null) { openId = null }
    if (spottyFlyOffline()) {
        Words(stringResource(Res.string.spottyfly_needs_connection), 16, modifier.padding(16.dp), lines = 4)
        return
    }

    SpottyFlyPagePull({ attempts++ }, modifier) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 12.dp, bottom = LocalAppShellBottomInset.current + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val open = genres.firstOrNull { it.id == openId }
        if (open != null) {
            item {
                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(Iconsax.ArrowLeft3, stringResource(Res.string.spottyfly_back)) { openId = null }
                    Words(open.name, 22, Modifier.weight(1f), FontWeight.ExtraBold)
                    SpottyFlySubChip(
                        stringResource(if (onHome(open)) Res.string.spottyfly_home_remove else Res.string.spottyfly_home_add),
                        onHome(open),
                    ) { prefs.toggleHomeCategory(open.id, open.name) }
                }
            }
            items(sections) { Shelf(it.title, it.items) }
        } else if (genres.isNotEmpty()) {
            item {
                Words(stringResource(Res.string.spottyfly_browse_all), 18, Modifier.padding(horizontal = 16.dp), FontWeight.ExtraBold)
                Words(
                    stringResource(Res.string.spottyfly_home_hint), 12, Modifier.padding(horizontal = 16.dp),
                    color = MillenniumTheme.colors.muted, lines = 2,
                )
            }
            items(genres.withIndex().chunked(2)) { pair ->
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { (index, genre) ->
                        Box(
                            Modifier.weight(1f).height(96.dp).clip(RoundedCornerShape(6.dp))
                                .background(TileColours[index % TileColours.size])
                                .combinedClickable(onClick = { openId = genre.id }, onLongClick = { held = genre })
                                .padding(12.dp),
                        ) {
                            Words(
                                genre.name,
                                17, weight = FontWeight.Bold, color = Color.White, lines = 2,
                            )
                            if (onHome(genre)) AppIcon(
                                SpottyFlyIcons.Pin, null, Modifier.align(Alignment.BottomEnd).size(16.dp), tint = Color.White,
                            )
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        } else if (!asking) {
            item {
                Words(
                    stringResource(
                        when {
                            service == null -> Res.string.spottyfly_search_phone
                            failed -> Res.string.spottyfly_browse_failed
                            else -> Res.string.spottyfly_no_plugin
                        }
                    ),
                    14, Modifier.padding(16.dp), color = MillenniumTheme.colors.muted, lines = 3,
                )
                if (service == null) SpottyFlyAction(
                    stringResource(Res.string.spottyfly_add_plugins), SpottyFlyIcons.Add, Modifier.padding(horizontal = 16.dp),
                ) { navigation.navigateTo(Routes.Plugins) }
            }
        }
    }
    }
}
