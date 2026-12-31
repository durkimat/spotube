/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.saved_tracks.SAVED_TRACKS_COLLECTION_ID
import compose.icons.FeatherIcons
import compose.icons.feathericons.Smartphone
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.mp.KoinPlatformTools
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.spotube.spotube.modules.plugin.builtInPluginLogo
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import spotube.composeapp.generated.resources.*

private const val WING = "M0 0 C 24 -30 78 -58 122 -52 C 158 -46 162 -10 132 6 C 96 26 34 16 0 0 Z"

/** SpottyFly's own note with wings: the same drawing as the launcher icon's one-colour layer. */
private val OwnMark: ImageVector by lazy { ownMark(Color.White, Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0.6f)) }

/** [frame] is how much of the 512 square drawing is shown; under about 440 the wing tips are cut off. */
private fun ownMark(
    note: Color, leftWing: Color, rightWing: Color, frame: Float = 320f,
    /** The point of the drawing put in the middle: by default the insect's head, which suits the cropped badge. */
    centreX: Float = 256f, centreY: Float = 304f,
): ImageVector {
    val ink = SolidColor(note)
    // Framed on the drawing itself, without the margin a launcher icon needs.
    return ImageVector.Builder("SpottyFly", 24.dp, 24.dp, frame, frame).apply {
        addGroup(translationX = frame / 2 - centreX, translationY = frame / 2 - centreY)
        addGroup(rotate = 8f, pivotX = 256f, pivotY = 312f)
        for ((x, turn, wing) in listOf(Triple(196f, 24f, leftWing), Triple(316f, -24f, rightWing))) {
            addGroup(rotate = turn, scaleX = if (x < 256f) -1.05f else 1.05f, scaleY = 1.05f, translationX = x, translationY = 290f)
            addPath(addPathNodes(WING), fill = SolidColor(wing))
            clearGroup()
        }
        addPath(addPathNodes("M299 108 a12 12 0 0 1 24 0 L323 296 a12 12 0 0 1 -24 0 Z"), fill = ink)
        addPath(addPathNodes("M311 98 C 318 136 392 144 386 208 C 385 222 380 232 372 240 C 376 196 346 180 311 178 Z"), fill = ink)
        addPath(addPathNodes("M182 312 a74 74 0 1 0 148 0 a74 74 0 1 0 -148 0 Z M201.0 302 a19 19 0 1 0 38 0 a19 19 0 1 0 -38 0 Z M245.0 302 a19 19 0 1 0 38 0 a19 19 0 1 0 -38 0 Z"), fill = ink, pathFillType = PathFillType.EvenOdd)
        clearGroup()
        clearGroup()
    }.build()
}

/** The app's icon in soft tints of the chosen accent colour, filling a round [modifier]. */
@Composable
internal fun SpottyFlyTintedMark(modifier: Modifier = Modifier) {
    val accent = MillenniumTheme.colors.accent
    val mark = remember(accent) {
        ownMark(
            lerp(accent, Color.Black, 0.4f), lerp(accent, Color.White, 0.3f), accent, frame = 450f,
            // Shown whole, so centred on the whole drawing, flag and all.
            centreX = 262f, centreY = 252f,
        )
    }
    Box(modifier.background(lerp(accent, Color.White, 0.82f)), contentAlignment = Alignment.Center) {
        Image(mark, null, Modifier.fillMaxSize(0.96f))
    }
}

/** Stands for a file on this phone, which no source holds. */
internal const val PHONE_SOURCE_ID = "phone"

/** Marks a song heard on the radio. */
internal const val RADIO_SOURCE_ID = "radio"

/** Where something lives, as a small round mark beside it. */
@Composable
internal fun SpottyFlySourceBadge(sourceId: String, modifier: Modifier = Modifier, size: Dp = 14.dp) {
    if (sourceId.isBlank()) return
    val pictures: SpottyFlySourcePictures = koinInject()
    val paths by pictures.paths.collectAsState()
    val name = when (sourceId) {
        OWN_SOURCE_ID -> stringResource(Res.string.spottyfly_yours)
        RADIO_SOURCE_ID -> stringResource(Res.string.spottyfly_tab_radio)
        FREE_BOOKS_ID -> FREE_BOOKS_NAME
        else -> pluginName(sourceId)
    }
    val chosen = pictures.pathFor(paths, sourceId)
    val round = modifier.size(size).clip(CircleShape).semantics { contentDescription = name.orEmpty() }
    when {
        sourceId == PHONE_SOURCE_ID -> Box(round.background(Color(0xFF3B6EA8)), contentAlignment = Alignment.Center) {
            AppIcon(FeatherIcons.Smartphone, null, Modifier.size(size * 0.66f), tint = Color.White)
        }
        chosen != null -> AsyncImage(chosen, null, round, contentScale = ContentScale.Fit)
        sourceId == OWN_SOURCE_ID -> Box(round.background(Color(0xFF121212)), contentAlignment = Alignment.Center) {
            AppIcon(OwnMark, null, Modifier.size(size * 0.85f), tint = MillenniumTheme.colors.accent)
        }
        sourceId == RADIO_SOURCE_ID -> Box(round.background(MillenniumTheme.colors.accent), contentAlignment = Alignment.Center) {
            AppIcon(SpottyFlyIcons.Radio, null, Modifier.size(size * 0.72f), tint = MillenniumTheme.colors.background)
        }
        sourceId == FREE_BOOKS_ID -> Box(round.background(MillenniumTheme.colors.accent), contentAlignment = Alignment.Center) {
            AppIcon(SpottyFlyIcons.Book, null, Modifier.size(size * 0.72f), tint = MillenniumTheme.colors.background)
        }
        // Our own mark for Spotify: a green S in a green ring on black.
        name?.contains("spotify", ignoreCase = true) == true ->
            Letter("S", Color(0xFF3DDC5A), Color.Black, size, round.border(size / 12, Color(0xFF3DDC5A), CircleShape))
        builtInLogo(sourceId) != null ->
            Image(painterResource(builtInLogo(sourceId)!!), null, round, contentScale = ContentScale.Crop)
        else -> {
            val plugins: PluginManager = koinInject()
            val logo = remember(sourceId, name) { plugins.logoPathFor(sourceId)?.toString() }
            if (logo != null) AsyncImage(logo, null, round, contentScale = ContentScale.Crop)
            else Letter(
                name?.take(1)?.uppercase() ?: "?", MillenniumTheme.colors.background, MillenniumTheme.colors.muted,
                size, round,
            )
        }
    }
}

@Composable
private fun Letter(letter: String, colour: Color, back: Color, size: Dp, modifier: Modifier) {
    Box(modifier.background(back), contentAlignment = Alignment.Center) {
        val text = with(LocalDensity.current) { (size * 0.68f).toSp() }
        BasicText(
            letter,
            style = TextStyle(
                color = colour, fontSize = text, lineHeight = text, fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
            ),
        )
    }
}

/** The logo of a source that comes with the app, which has none on disk. */
@Composable
private fun builtInLogo(sourceId: String): DrawableResource? {
    if (sourceId == HOLYARRS_ID) return Res.drawable.plugin_logo_holyarrs
    if (sourceId == SHELF_SOURCE_ID) return Res.drawable.plugin_logo_audiobookshelf
    val plugins: PluginManager = koinInject()
    val state by plugins.state.collectAsState()
    return (state as? PluginManagerStates.Data)?.plugins?.firstOrNull { it.id == sourceId }?.let(::builtInPluginLogo)
}

/** A source's name, or null when it isn't installed any more. */
@Composable
internal fun pluginName(sourceId: String): String? {
    if (sourceId == HOLYARRS_ID) return HOLYARRS_NAME
    if (sourceId == SHELF_SOURCE_ID) return SHELF_NAME
    val plugins: PluginManager = koinInject()
    val state by plugins.state.collectAsState()
    return (state as? PluginManagerStates.Data)?.plugins?.firstOrNull { it.id == sourceId }?.name
}

/** The source a song is from: the one holding this very copy, else the one being browsed. */
@Composable
internal fun songSource(track: MetadataTrack): String {
    val collection: SpottyFlyCollection = koinInject()
    val plugins: PluginManager = koinInject()
    val library by collection.library.collectAsState()
    val catalogue by plugins.selectedMetadataPlugin.collectAsState()
    return remember(track.id, library, catalogue) { library.holderOf(track.id) ?: catalogue?.pluginId.orEmpty() }
}

/** Marks the free audiobooks, read by LibriVox volunteers. */
internal const val FREE_BOOKS_ID = "librivox"
internal const val FREE_BOOKS_NAME = "LibriVox"

/**
 * The source of a playlist, album or artist shown by its id: the one in the library that holds it,
 * else the service being browsed, which is where it was found.
 */
@Composable
internal fun spottyFlyListSource(id: String, onPhone: Boolean = false): String {
    if (onPhone) return PHONE_SOURCE_ID
    if (isOwnPlaylist(id)) {
        val made: SpottyFlyPlaylists = koinInject()
        val all by made.playlists.collectAsState()
        return all.firstOrNull { it.id == id }?.link?.pluginId ?: OWN_SOURCE_ID
    }
    if (id == SAVED_TRACKS_COLLECTION_ID || id == "saved_tracks") return OWN_SOURCE_ID
    if (ofHolyArrs(id)) return HOLYARRS_ID
    val collection: SpottyFlyCollection = koinInject()
    val plugins: PluginManager = koinInject()
    val library by collection.library.collectAsState()
    val catalogue by plugins.selectedMetadataPlugin.collectAsState()
    return library?.holderOfList(id)
        ?: library?.sources?.firstOrNull { held -> held.playlists.any { it.playlist.id == id } }?.sourceId
        // Found on Home under another service than the one being browsed.
        ?: KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<SpottyFlyForeign>()?.sourceOf(id)
        ?: catalogue?.pluginId.orEmpty()
}

/** The mark of the thing [item] stands for, where rows and tiles have no source of their own. */
@Composable
internal fun SpottyFlyItemBadge(item: SpottyFlyItem, modifier: Modifier = Modifier, size: Dp = 12.dp) {
    val onPhone = item.kind == SpottyFlyItemKind.LocalPlaylist || item.kind == SpottyFlyItemKind.LocalAlbum ||
        item.kind == SpottyFlyItemKind.LocalArtist
    SpottyFlySourceBadge(spottyFlyListSource(item.id, onPhone), modifier, size)
}

@Composable
internal fun SpottyFlySongBadge(track: MetadataTrack) {
    if (LocalSpottyFly.current == null) return
    SpottyFlySourceBadge(audioSource(track), Modifier.padding(end = 4.dp), 13.dp)
}

/**
 * The source of the sound itself, which need not be the one that lists the song: what the
 * download was fetched from, else what last played it, else the source holding this very copy.
 * That last is never assumed for a download: a library that lists a song (Spotify, say) need not be
 * where its sound came from. Blank, and so no mark, until a source is known.
 */
internal fun spottyFlyAudioSource(downloaded: Boolean, kept: String?, played: String?, owner: String?): String =
    kept?.takeIf { downloaded && it.isNotBlank() } ?: played?.takeIf { it.isNotBlank() } ?: owner.takeUnless { downloaded }.orEmpty()

@Composable
internal fun audioSource(track: MetadataTrack): String {
    val collection: SpottyFlyCollection = koinInject()
    val sources: SpottyFlySources = koinInject()
    val library by collection.library.collectAsState()
    val kept by sources.kept.collectAsState()
    val copies by sources.copies.collectAsState()
    val downloaded = rememberDownloaded(track)
    return spottyFlyAudioSource(downloaded, kept[track.id]?.pluginId, copies[track.id]?.pluginId, library.holderOf(track.id))
}

/** Lets each source's mark be replaced with a PNG of the listener's choosing. */
@Composable
internal fun SpottyFlyBadgeSheet(onDismiss: () -> Unit) {
    val pictures: SpottyFlySourcePictures = koinInject()
    val plugins: PluginManager = koinInject()
    val state by plugins.state.collectAsState()
    val paths by pictures.paths.collectAsState()
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf<String?>(null) }
    var refused by remember { mutableStateOf(false) }
    val picker = rememberFilePickerLauncher(type = FileKitType.File("png")) { file ->
        val source = choosing ?: return@rememberFilePickerLauncher
        if (file != null) scope.launch {
            refused = !runCatching { pictures.set(source, file.readBytes()) }.getOrDefault(false)
        }
    }
    val holyArrs by koinInject<SpottyFlyHolyArrs>().account.collectAsState()
    val shelf by koinInject<SpottyFlyAudiobookshelf>().account.collectAsState()
    val sources = listOf(OWN_SOURCE_ID to stringResource(Res.string.spottyfly_yours)) +
        listOf(RADIO_SOURCE_ID to stringResource(Res.string.spottyfly_tab_radio)) +
        listOf(FREE_BOOKS_ID to FREE_BOOKS_NAME) +
        listOf(HOLYARRS_ID to HOLYARRS_NAME).filter { holyArrs.ready } +
        listOf(SHELF_SOURCE_ID to SHELF_NAME).filter { shelf.signedIn } +
        (state as? PluginManagerStates.Data)?.plugins.orEmpty().map { it.id to it.name }
    SpottyFlySheet(stringResource(Res.string.spottyfly_badges_title), onDismiss) {
        Words(
            stringResource(if (refused) Res.string.spottyfly_badges_refused else Res.string.spottyfly_badges_about), 13,
            color = MillenniumTheme.colors.muted, lines = 4,
        )
        sources.forEach { (id, name) ->
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SpottyFlySourceBadge(id, size = 28.dp)
                Words(name, 15, Modifier.weight(1f), FontWeight.Medium)
                if (pictures.pathFor(paths, id) != null) {
                    FilterChip(stringResource(Res.string.spottyfly_badges_reset), false) { pictures.reset(id) }
                }
                FilterChip(stringResource(Res.string.spottyfly_badges_choose), false) {
                    choosing = id
                    picker.launch()
                }
            }
        }
    }
}
