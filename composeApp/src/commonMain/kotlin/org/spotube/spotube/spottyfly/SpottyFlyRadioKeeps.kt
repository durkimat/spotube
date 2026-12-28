/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.plugin_interfaces.plugin_apis.scrobble.ScrobbleTrack

/** The playlist that songs liked while heard on the radio go into, apart in case a match is wrong. */
const val RADIO_PLAYLIST_ID = OWN_PLAYLIST_PREFIX + "radio"

/**
 * What the listener does to keep a song heard on the radio. Keeping one (liking it, adding it to a
 * playlist, downloading it) is also the only thing that sends it to the scrobbling service: merely
 * hearing it says nothing about their taste.
 */
internal class SpottyFlyRadioKeeps(
    private val history: SpottyFlyHistory,
    private val playlists: SpottyFlyPlaylists,
    private val source: suspend (String) -> String,
    /** Hands a listen to the scrobbling service; false when there is none to take it. */
    private val send: suspend (ScrobbleTrack) -> Boolean,
    private val onAir: SpottyFlyOnAir?,
) {
    /** The hearing of [track] on [station] just now, noted at once if it hadn't counted yet. */
    suspend fun heard(track: MetadataTrack, station: String, said: String): Play =
        history.add(HeardSong(track), station, said)

    suspend fun like(play: Play, name: String) {
        val song = history.history.value.songs[play.song] ?: return
        val track = song.track ?: return
        playlists.addTo(RADIO_PLAYLIST_ID, name, OwnSong(track, source(track.id), play.station, play.at, play.said))
        kept(play)
    }

    suspend fun unlike(trackId: String) {
        playlists.replace(RADIO_PLAYLIST_ID, trackId, null)
    }

    /** The listener has added or downloaded it: sent once, dated when it was heard. */
    suspend fun kept(play: Play) {
        if (play.station.isEmpty()) return
        // Looked up again, so that two actions on one hearing send one listen.
        val now = history.history.value.plays.firstOrNull { it.at == play.at } ?: return
        if (now.sent) return
        val track = history.history.value.songs[now.song]?.track ?: return
        val listen = ScrobbleTrack(
            timestamp = now.at / 1000,
            trackId = track.id,
            artistId = track.artists.firstOrNull()?.id.orEmpty(),
            albumId = track.album?.id,
            trackName = track.title,
            artistName = track.artists.joinToString(", ") { it.name },
            albumName = track.album?.title,
            streamingProvider = RADIO_SOURCE_ID,
            durationMs = track.durationMs,
        )
        if (send(listen)) history.sent(now.at)
    }

    /** "Which song was it?": [right] is null for none of those offered. */
    suspend fun correct(wrong: String, said: String, right: MetadataTrack?) {
        val song = right?.let { HeardSong(it) }
        playlists.find(RADIO_PLAYLIST_ID)?.songs?.firstOrNull { it.track.id == wrong }?.let { liked ->
            playlists.replace(
                RADIO_PLAYLIST_ID, wrong,
                right?.let { liked.copy(track = it, source = source(it.id)) },
            )
        }
        history.correct(wrong, said, song)
        onAir?.correct(said, right)
    }
}
