/*
 * Copyright (C) 2026 Kingkor Roy Tirtho and Spotube Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.spotube.spotube.modules.lyrics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsAttribution
import org.spotube.plugin_interfaces.plugin_apis.lyrics.hasWordTiming
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.spottyfly.spottyFlyLyricsTrack
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.settings.LYRICS_OFFSET_RANGE
import org.spotube.spotube.modules.settings.LYRICS_SIZE_RANGE
import org.spotube.spotube.modules.settings.LyricsSettings
import org.spotube.spotube.modules.settings.UserSettingsStore
import org.spotube.spotube.spottyfly.SpottyFlyLyrics
import org.spotube.spotube.spottyfly.SpottyFlySpeakers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * Where playback was at [mark]; the lyrics view extrapolates from it every frame, since the
 * players only report the position a few times a second.
 *
 * @property positionMs lyrics time at [mark] (playback position minus the user's offset).
 */
data class LyricsClockAnchor(
    val positionMs: Long = 0L,
    val mark: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow(),
    val playing: Boolean = false,
    val speed: Float = 1f,
) {
    /** Lyrics time now. */
    fun nowMs(): Long =
        if (!playing) positionMs
        else positionMs + (mark.elapsedNow().inWholeMilliseconds * speed).toLong()
}

data class LyricsUiState(
    /** Render model of the lyrics view (word-synced, line-synced, and/or plain lines). */
    val lines: List<LyricsViewLine> = emptyList(),
    val isSynced: Boolean = false,
    val isLoading: Boolean = false,
    val error: String? = null,
    val trackTitle: String = "",
    val trackArtists: String = "",
    val coverUrl: String = "",
    /** Line of [lines] the lyrics view follows (-1 for plain lyrics). */
    val focusIndex: Int = -1,
    /** Lines of [lines] being sung right now (overlapping lines are all live). */
    val activeIndices: Set<Int> = emptySet(),
    val hasWordTiming: Boolean = false,
    val songwriters: List<String> = emptyList(),
    val attribution: LyricsAttribution? = null,
    val settings: LyricsSettings = LyricsSettings(),
)

private data class LoadedLyrics(
    val lines: List<LyricsViewLine> = emptyList(),
    val isSynced: Boolean = false,
    val hasWordTiming: Boolean = false,
    val songwriters: List<String> = emptyList(),
    val attribution: LyricsAttribution? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
)

private data class TrackHeader(val title: String = "", val artists: String = "", val coverUrl: String = "")

class LyricsViewModel(
    private val pluginManager: PluginManager,
    private val audioPlayer: AudioPlayerInterface,
    private val audioPlayerQueue: AudioPlayerQueue,
    private val settingsStore: UserSettingsStore,
    private val sources: SpottyFlyLyrics,
    private val speakers: SpottyFlySpeakers) : ViewModel() {

    private val loaded = MutableStateFlow(LoadedLyrics())
    private val header = MutableStateFlow(TrackHeader())

    private val lyricsSettings = settingsStore.userSettings
        .map { it.lyrics }
        .distinctUntilChanged()

    /**
     * Lyrics time from the last report, offset by the user's setting. While casting, the phone's
     * player stands still and the place is the receiver's.
     */
    private val lyricsPosition =
        combine(audioPlayer.positionFlow, speakers.remote, lyricsSettings) { position, cast, settings ->
            (cast?.positionMs ?: position.inWholeMilliseconds) - settings.offsetMs
        }

    /** Clock anchor for frame-accurate highlighting; changes on each position report. */
    val clock: StateFlow<LyricsClockAnchor> = combine(
        lyricsPosition,
        audioPlayer.playerStateFlow,
        audioPlayer.playbackSpeedFlow,
        speakers.remote
    ) { position, state, speed, cast ->
        LyricsClockAnchor(
            positionMs = position,
            mark = TimeSource.Monotonic.markNow(),
            playing = cast?.let { it.playing && !it.loading } ?: (state == PlayerState.PLAYING),
            speed = speed.takeIf { it > 0f && cast == null } ?: 1f
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LyricsClockAnchor())

    private data class LyricsCursor(val focus: Int = -1, val active: Set<Int> = emptySet())

    // Only re-emits when the focused or active lines change, not on every position tick.
    private val cursor = combine(
        loaded.map { it.lines }.distinctUntilChanged(),
        lyricsPosition
    ) { lines, position -> LyricsCursor(lyricsFocusIndex(lines, position), lyricsActiveIndices(lines, position)) }
        .distinctUntilChanged()

    val uiState: StateFlow<LyricsUiState> = combine(
        loaded,
        header,
        lyricsSettings,
        cursor
    ) { lyrics, head, settings, cursor ->
        LyricsUiState(
            lines = lyrics.lines,
            isSynced = lyrics.isSynced,
            isLoading = lyrics.isLoading,
            error = lyrics.error,
            trackTitle = head.title,
            trackArtists = head.artists,
            coverUrl = head.coverUrl,
            focusIndex = cursor.focus,
            activeIndices = cursor.active,
            hasWordTiming = lyrics.hasWordTiming,
            songwriters = lyrics.songwriters,
            attribution = lyrics.attribution,
            settings = settings
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LyricsUiState())

    private var currentTrackId: String? = null

    /** Applies a change to the lyrics preferences (the toggles of the options sheet). */
    fun updateLyricsOptions(transform: LyricsSettings.() -> LyricsSettings) = updateLyricsSettings(transform)

    fun setSizePercent(percent: Int) = updateLyricsSettings {
        copy(sizePercent = percent.coerceIn(LYRICS_SIZE_RANGE))
    }

    fun setBlurInactiveLines(enabled: Boolean) = updateLyricsSettings { copy(blurInactiveLines = enabled) }

    fun setShowRomanization(enabled: Boolean) = updateLyricsSettings { copy(showRomanization = enabled) }

    fun setOffsetMs(offset: Int) = updateLyricsSettings {
        copy(offsetMs = offset.coerceIn(LYRICS_OFFSET_RANGE))
    }

    private fun updateLyricsSettings(transform: LyricsSettings.() -> LyricsSettings) {
        viewModelScope.launch {
            val current = settingsStore.userSettings.value
            val next = current.lyrics.transform()
            if (next != current.lyrics) settingsStore.updateSettings(current.copy(lyrics = next))
        }
    }

    fun loadLyrics(forceReload: Boolean = false) {
        viewModelScope.launch {
            // SpottyFly: songs on the phone have lyrics too.
            val track = spottyFlyLyricsTrack(audioPlayerQueue.currentQueueEntryFlow.value) ?: return@launch

            if (!forceReload && currentTrackId == track.id && loaded.value.lines.isNotEmpty()) {
                return@launch
            }

            // Another song's words must not show while this one's are fetched.
            if (currentTrackId != track.id) loaded.value = LoadedLyrics()
            currentTrackId = track.id
            loaded.update { it.copy(isLoading = true, error = null) }
            try {
                val lyrics = sources.fetch(track)
                // A newer track started while this one loaded: drop the stale answer.
                if (currentTrackId != track.id) return@launch
                val synced = lyrics?.syncedLyrics?.sortedBy { it.time }
                val lines = buildLyricsLines(
                    synced = synced,
                    plain = lyrics?.plainLyrics,
                    trackDurationMs = track.durationMs
                )
                loaded.value = LoadedLyrics(
                    lines = lines,
                    isSynced = lines.any { it is LyricsViewLine.Timed },
                    hasWordTiming = lyrics?.hasWordTiming == true,
                    songwriters = lyrics?.songwriters.orEmpty(),
                    attribution = lyrics?.attribution,
                )
            } catch (e: Exception) {
                loaded.update { it.copy(isLoading = false, error = e.message) }
            }
        }
    }

    init {
        viewModelScope.launch {
            audioPlayerQueue.currentQueueEntryFlow.collect { entry ->
                val track = spottyFlyLyricsTrack(entry)
                val trackId = track?.id
                if (entry != null) {
                    val local = entry as? QueueEntry.LocalTrack
                    header.value = TrackHeader(
                        title = track?.title ?: local?.name.orEmpty(),
                        artists = (track?.artists?.map { it.name } ?: local?.artists.orEmpty()).joinToString(", "),
                        coverUrl = (track?.album?.thumbnails ?: track?.thumbnails)
                            ?.firstOrNull()?.url ?: local?.art.orEmpty()
                    )
                }
                // Nothing to look up: don't leave the last song's words showing.
                if (trackId == null) {
                    currentTrackId = null
                    loaded.value = LoadedLyrics()
                }
                if (trackId != null && trackId != currentTrackId) {
                    loadLyrics()
                }
            }
        }
        // Switching or reordering the lyrics sources reloads the current track's lyrics.
        viewModelScope.launch {
            var first = true
            combine(pluginManager.selectedLyricsPlugin, sources.order) { plugin, order -> plugin to order }.collect {
                if (first) first = false else if (currentTrackId != null) loadLyrics(forceReload = true)
            }
        }
    }

    /** Seeks to lyrics time [timeMs] (the user's offset is added back). */
    fun seekToMs(timeMs: Long) {
        viewModelScope.launch {
            val offset = settingsStore.userSettings.value.lyrics.offsetMs
            val place = (timeMs + offset).coerceAtLeast(0)
            if (speakers.remote.value != null) speakers.launchSeek(place)
            else audioPlayer.seekTo(place.milliseconds)
        }
    }
}
