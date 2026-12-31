/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.navigation.Routes

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.ArrowLeft3
import spotube.composeapp.generated.resources.*

private val TileColours = listOf(
    0xFFDC148C, 0xFF006450, 0xFF8400E7, 0xFF1E3264, 0xFFE8115B, 0xFF148A08, 0xFFBC5900, 0xFF477D95,
).map { Color(it) }

/** What Search shows before anything is typed: [above], then every service's categories as coloured tiles. */
@Composable
internal fun SpottyFlyBrowse(modifier: Modifier = Modifier, above: LazyListScope.() -> Unit = {}) {
    val sources: SpottyFlyHomeSources = koinInject()
    val service by koinInject<org.spotube.spotube.modules.plugin.PluginManager>().selectedMetadataPlugin.collectAsState()
    val navigation: org.spotube.spotube.core.navigation.NavigationCommands = koinInject()
    val genres by sources.names.collectAsState()
    val asked by sources.namesAsked.collectAsState()
    val categories by sources.categories.collectAsState()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val offline = spottyFlyOffline()

    LaunchedEffect(service, offline) { if (!offline) sources.loadNames() }
    LaunchedEffect(open, service) { open?.let(sources::loadCategory) }
    SpottyFlyBack(open != null) { open = null }

    SpottyFlyPagePull({ sources.loadNames(); open?.let(sources::reloadCategory) }, modifier) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val name = open
        if (name != null) {
            item {
                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(Iconsax.ArrowLeft3, stringResource(Res.string.spottyfly_back)) { open = null }
                    Words(name, 22, Modifier.weight(1f), FontWeight.ExtraBold)
                }
            }
            val found = categories[name.lowercase()]
            val rows = found?.rows.orEmpty()
            items(rows) { Shelf(it.title, it.items, it.source) }
            if (rows.isEmpty()) item {
                Words(
                    stringResource(
                        if (found == null || found.loading) Res.string.spottyfly_searching
                        else Res.string.spottyfly_browse_failed
                    ),
                    14, Modifier.padding(16.dp), color = MillenniumTheme.colors.muted, lines = 3,
                )
            }
        } else {
            above()
            if (offline) item {
                Words(
                    stringResource(Res.string.spottyfly_search_offline), 14, Modifier.padding(16.dp),
                    color = MillenniumTheme.colors.muted, lines = 3,
                )
            } else if (genres.isNotEmpty()) {
                item {
                    Words(stringResource(Res.string.spottyfly_browse_all), 18, Modifier.padding(horizontal = 16.dp), FontWeight.ExtraBold)
                }
                items(genres.withIndex().chunked(2)) { pair ->
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEach { (index, genre) ->
                            Box(
                                Modifier.weight(1f).height(96.dp).clip(RoundedCornerShape(6.dp))
                                    .background(TileColours[index % TileColours.size])
                                    .clickable { open = genre }
                                    .padding(12.dp),
                            ) {
                                Words(genre, 17, weight = FontWeight.Bold, color = Color.White, lines = 2)
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else if (service == null || asked) {
                item {
                    Words(
                        stringResource(if (service == null) Res.string.spottyfly_search_phone else Res.string.spottyfly_no_plugin),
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
}
