/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.modules.artist.ArtistRepository
import spotube.composeapp.generated.resources.*

/**
 * Everything below the player's controls: what's up next, the artist, the song and more to play.
 * Each card appears only when there is something to put in it.
 */
@Composable
internal fun SpottyFlyPlayerInfo(canControl: Boolean, onQueue: () -> Unit, onOpen: (Routes) -> Unit) {
    val queue: AudioPlayerQueue = koinInject()
    val entries by queue.queueFlow.collectAsState()
    val current by queue.currentQueueEntryFlow.collectAsState()

    UpNext(queue, entries, current, canControl, onQueue)

    val track = (current as? QueueEntry.StreamingTrack)?.track ?: return
    if (canControl) {
        val radio: SpottyFlyRadio = koinInject()
        Box(
            Modifier.fillMaxWidth().clip(CircleShape).background(MillenniumTheme.colors.raised)
                .clickable { radio.start(track) }.padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) { Words(stringResource(Res.string.spottyfly_radio_from_song), 14, weight = FontWeight.Bold) }
    }
    val artist = track.artists.firstOrNull() ?: return
    val prefs: SpottyFlyPrefs = koinInject()
    val network: NetworkMonitor = koinInject()
    val repository: ArtistRepository = koinInject()
    val about: SpottyFlyAbout = koinInject()
    val lookUp by prefs.onlineInfo.collectAsState()
    val status by network.status.collectAsState()
    val offlineMode by prefs.offline.collectAsState()
    val online = status == NetworkStatus.Online && !offlineMode

    var found by remember(artist.id) { mutableStateOf<ArtistExtras?>(null) }
    var biography by remember(artist.id, artist.name) { mutableStateOf<String?>(null) }
    var story by remember(track.id) { mutableStateOf<String?>(null) }
    var credits by remember(track.id) { mutableStateOf<List<SpottyFlyCredit>>(emptyList()) }

    LaunchedEffect(artist.id, online) {
        if (online && artist.id.isNotBlank()) found = repository.extras(artist.id)
    }
    LaunchedEffect(artist.name, online, lookUp) {
        biography = if (online && lookUp) about.artist(artist.name) else null
    }
    LaunchedEffect(track.id, online, lookUp) {
        if (!online || !lookUp) {
            story = null
            credits = emptyList()
            return@LaunchedEffect
        }
        story = about.song(track.title, artist.name)
        credits = about.credits(track.isrcCode, track.title, artist.name)
    }

    AboutArtist(
        artist.name, found?.detail, found?.albums?.firstOrNull()?.thumbnails?.firstOrNull()?.url, biography,
    ) { if (artist.id.isNotBlank()) onOpen(Routes.Artist(artist.id)) }
    found?.let { MoreBy(queue, artist.name, track, it, canControl, onOpen) }
    story?.let { Card(stringResource(Res.string.spottyfly_about_song)) { Story(it, "Wikipedia") } }
    Credits(track, credits)
    found?.related?.takeIf { it.isNotEmpty() }?.let { related ->
        Card(stringResource(Res.string.spottyfly_fans_like)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(related) { other ->
                    Column(
                        Modifier.width(96.dp).clickable { onOpen(Routes.Artist(other.id)) },
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Cover(other.thumbnails.firstOrNull()?.url, Modifier.size(96.dp), CircleShape)
                        Words(other.name, 12, weight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

private data class ArtistExtras(
    val detail: MetadataArtist.Detailed?,
    val songs: List<MetadataTrack>,
    val albums: List<MetadataAlbum.Detailed>,
    val related: List<MetadataArtist.Basic>,
)

/** The artist page in one go, or piece by piece from a music service that can't do that. */
private suspend fun ArtistRepository.extras(id: String): ArtistExtras {
    runCatching { artistOverview(id) }.getOrNull()?.let {
        return ArtistExtras(it.artist, it.top10Tracks, it.albums.items, it.relatedArtists.items)
    }
    return ArtistExtras(
        null,
        runCatching { topTracks(id) }.getOrNull().orEmpty(),
        runCatching { albums(id)?.items }.getOrNull().orEmpty(),
        runCatching { relatedArtists(id)?.items }.getOrNull().orEmpty(),
    )
}

@Composable
private fun Card(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().playerGlass(RoundedCornerShape(18.dp), MillenniumTheme.colors.raised)
            .clip(RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Words(title, 16, weight = FontWeight.ExtraBold, lines = 2)
        content()
    }
}

/** A long piece of text, a few lines until it is tapped. */
@Composable
private fun Story(text: String, source: String?) {
    var open by remember(text) { mutableStateOf(false) }
    Column(Modifier.clickable { open = !open }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Words(text, 13, lines = if (open) Int.MAX_VALUE else 4)
        val more = stringResource(if (open) Res.string.spottyfly_show_less else Res.string.spottyfly_show_more)
        Words(listOfNotNull(more, source).joinToString("  •  "), 11, color = MillenniumTheme.colors.muted)
    }
}

@Composable
private fun SongLine(image: String?, title: String, subtitle: String, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = onClick != null) { onClick?.invoke() },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(image, Modifier.size(44.dp))
        Column(Modifier.weight(1f)) {
            Words(title, 14, weight = FontWeight.Medium)
            Words(subtitle, 12, color = MillenniumTheme.colors.muted)
        }
    }
}

@Composable
private fun UpNext(
    queue: AudioPlayerQueue,
    entries: List<QueueEntry>,
    current: QueueEntry?,
    canControl: Boolean,
    onQueue: () -> Unit,
) {
    val at = entries.indexOfFirst { it === current }.takeIf { it >= 0 } ?: entries.indexOf(current)
    if (at < 0 || at >= entries.lastIndex) return
    val scope = rememberCoroutineScope()
    Card(stringResource(Res.string.spottyfly_up_next)) {
        entries.drop(at + 1).take(3).forEachIndexed { offset, entry ->
            val (title, subtitle) = when (entry) {
                is QueueEntry.StreamingTrack -> entry.track.title to entry.track.artists.joinToString { it.name }
                is QueueEntry.LocalTrack -> entry.name to ""
            }
            SongLine(
                entry.artworkUrl ?: entry.artworkModel as? String, title, subtitle,
                if (canControl) ({ scope.launch { queue.jumpTo(at + 1 + offset) }; Unit }) else null,
            )
        }
        Words(
            stringResource(Res.string.spottyfly_open_queue), 13,
            Modifier.clickable(onClick = onQueue).padding(vertical = 4.dp), FontWeight.Bold,
        )
    }
}

@Composable
private fun AboutArtist(name: String, detail: MetadataArtist.Detailed?, fallback: String?, biography: String?, onOpen: () -> Unit) {
    val text = detail?.biography?.takeIf { it.isNotBlank() } ?: biography
    val image = detail?.thumbnails?.maxByOrNull { it.width * it.height }?.url ?: fallback
    if (image == null && text == null) return
    Card(stringResource(Res.string.spottyfly_about_artist)) {
        Cover(image, Modifier.fillMaxWidth().aspectRatio(1.8f).clickable(onClick = onOpen), RoundedCornerShape(8.dp))
        Words(name, 18, Modifier.clickable(onClick = onOpen), FontWeight.Bold)
        val facts = listOfNotNull(
            detail?.followersCount?.takeIf { it > 0 }?.let {
                stringResource(Res.string.spottyfly_followers, spottyFlyCount(it))
            },
            detail?.genres?.take(3)?.joinToString()?.ifBlank { null },
        )
        if (facts.isNotEmpty()) Words(facts.joinToString("  •  "), 12, color = MillenniumTheme.colors.muted, lines = 2)
        if (text != null) Story(text, "Wikipedia".takeIf { text == biography })
    }
}

/** 1234567 as "1,234,567". */
internal fun spottyFlyCount(value: Int): String =
    value.toString().reversed().chunked(3).joinToString(",").reversed()

@Composable
private fun MoreBy(
    queue: AudioPlayerQueue,
    name: String,
    playing: MetadataTrack,
    extras: ArtistExtras,
    canControl: Boolean,
    onOpen: (Routes) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val songs = extras.songs.filter { it.id != playing.id }.take(5)
    val albums = extras.albums
    if (songs.isEmpty() && albums.isEmpty()) return
    Card(stringResource(Res.string.spottyfly_more_by, name)) {
        songs.forEachIndexed { index, song ->
            val entry = { QueueEntry.StreamingTrack(track = song, url = "") }
            SpottyFlySwipeToQueue(canControl, { scope.launch { queue.addToQueue(entry()) } }) {
                SongLine(
                    song.album?.thumbnails?.firstOrNull()?.url ?: song.thumbnails?.firstOrNull()?.url,
                    song.title, song.album?.title.orEmpty(),
                    if (canControl) ({
                        scope.launch {
                            queue.load(
                                entries = songs.map { QueueEntry.StreamingTrack(track = it, url = "") },
                                autoPlay = true,
                                startPosition = index,
                                collectionEntry = null,
                            )
                        }
                        Unit
                    }) else null,
                )
            }
        }
        if (albums.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(albums) { album ->
                Column(
                    Modifier.width(112.dp).clickable { onOpen(Routes.Album(album.id)) },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Cover(album.thumbnails.firstOrNull()?.url, Modifier.size(112.dp))
                    Words(album.title, 12, weight = FontWeight.Medium)
                    Words(album.releaseDate?.take(4).orEmpty(), 11, color = MillenniumTheme.colors.muted)
                }
            }
        }
    }
}

@Composable
private fun Credits(track: MetadataTrack, found: List<SpottyFlyCredit>) {
    val rows = buildList {
        add(SpottyFlyCredit(stringResource(Res.string.spottyfly_performed_by), track.artists.map { it.name }))
        addAll(found)
        track.album?.releaseDate?.takeIf { it.isNotBlank() }?.let {
            add(SpottyFlyCredit(stringResource(Res.string.spottyfly_released), listOf(it)))
        }
    }
    var open by remember(track.id) { mutableStateOf(false) }
    Card(stringResource(Res.string.spottyfly_credits)) {
        (if (open) rows else rows.take(5)).forEach { credit ->
            Column {
                Words(credit.names.joinToString(), 14, weight = FontWeight.Medium, lines = 3)
                Words(credit.role, 12, color = MillenniumTheme.colors.muted)
            }
        }
        if (rows.size > 5) Words(
            stringResource(if (open) Res.string.spottyfly_show_less else Res.string.spottyfly_show_more), 13,
            Modifier.clickable { open = !open }, FontWeight.Bold,
        )
        if (found.isNotEmpty()) Words("MusicBrainz", 11, color = MillenniumTheme.colors.muted)
    }
}
