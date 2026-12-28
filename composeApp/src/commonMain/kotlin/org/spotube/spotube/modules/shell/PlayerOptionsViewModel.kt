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

package org.spotube.spotube.modules.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioSource
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioStream
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.server.CacheEntry
import org.spotube.spotube.core.server.CacheManager
import org.spotube.spotube.core.server.StreamingUrlRepository
import org.spotube.spotube.core.server.TrackSourceRepository
import org.spotube.spotube.core.server.normalizeManifestUrl
import org.spotube.spotube.core.server.selectPreferredAudioStream
import org.spotube.spotube.modules.plugin.AudioPluginSource
import org.spotube.spotube.modules.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.StringResource
import spotube.composeapp.generated.resources.Res
import spotube.composeapp.generated.resources.player_track_details_load_failed
import spotube.composeapp.generated.resources.player_track_details_no_cached_source
import spotube.composeapp.generated.resources.player_track_details_streams_not_cached

data class PlayerTrackDetails(
    val track: MetadataTrack,
    val matchedSource: AudioSource.Basic? = null,
    val streams: List<AudioStream> = emptyList(),
    /** Stream picked by the current streaming format/quality preference. */
    val preferredStream: AudioStream? = null,
    /** URL currently used for playback, read from the playback URL cache. */
    val activeStreamUrl: String? = null,
    /** Whether the active URL matches what the current preferences select. */
    val activeStreamMatchesPreference: Boolean? = null,
    val localCacheEntry: CacheEntry? = null,
    val isLoading: Boolean = false,
    /** Raw error message (e.g. from an exception); takes precedence over [errorRes]. */
    val error: String? = null,
    /** Localized error to show when [error] is null. */
    val errorRes: StringResource? = null)

data class PlayerOptionsUiState(
    val isMoreOptionsMenuOpen: Boolean = false,
    val isMoreOptionsSheetOpen: Boolean = false,
    val isSleepTimerDialogOpen: Boolean = false,
    val isEqualizerOpen: Boolean = false,
    val sleepTimerMinutes: String = "30",
    val sleepTimerRemainingMs: Long? = null,
    val sleepAtEndOfSong: Boolean = false,
    val trackDetails: PlayerTrackDetails? = null)

private const val FADE_MILLIS = 20_000L

// Short enough to be unheard, long enough that the next song can't start first.
private val END_OF_SONG_MARGIN = 400.milliseconds
private val END_OF_SONG_CHECK = 150.milliseconds

class PlayerOptionsViewModel(
    private val audioPlayer: AudioPlayerInterface,
    private val audioPlayerQueue: AudioPlayerQueue,
    private val matchedTracksRepository: TrackSourceRepository,
    private val streamingUrlRepository: StreamingUrlRepository,
    private val cacheManager: CacheManager,
    private val settingsRepository: SettingsRepository,
    private val pluginManager: AudioPluginSource,
    /** SpottyFly: shaking for more time, and fading out. */
    private val sleepExtras: org.spotube.spotube.spottyfly.SpottyFlySleepExtras) : ViewModel() {
    private val _uiState = MutableStateFlow(PlayerOptionsUiState())
    val uiState: StateFlow<PlayerOptionsUiState> = _uiState.asStateFlow()

    private var sleepTimerJob: Job? = null
    // The volume before a fade began, to put back.
    private var faded: Float? = null
    private var trackDetailsJob: Job? = null

    fun showMoreOptionsMenu() {
        _uiState.update {
            it.copy(isMoreOptionsMenuOpen = true, isMoreOptionsSheetOpen = false)
        }
    }

    fun dismissMoreOptionsMenu() {
        _uiState.update { it.copy(isMoreOptionsMenuOpen = false) }
    }

    fun showMoreOptionsSheet() {
        _uiState.update {
            it.copy(isMoreOptionsSheetOpen = true, isMoreOptionsMenuOpen = false)
        }
    }

    fun dismissMoreOptionsSheet() {
        _uiState.update { it.copy(isMoreOptionsSheetOpen = false) }
    }

    fun showSleepTimerDialog() {
        _uiState.update { it.copy(isSleepTimerDialogOpen = true) }
    }

    fun dismissSleepTimerDialog() {
        _uiState.update { it.copy(isSleepTimerDialogOpen = false) }
    }

    fun showEqualizer() {
        _uiState.update { it.copy(isEqualizerOpen = true) }
    }

    fun dismissEqualizer() {
        _uiState.update { it.copy(isEqualizerOpen = false) }
    }

    fun updateSleepTimerMinutes(minutes: String) {
        if (minutes.all(Char::isDigit)) {
            _uiState.update { it.copy(sleepTimerMinutes = minutes) }
        }
    }

    fun startSleepTimer() {
        val minutes = _uiState.value.sleepTimerMinutes.toLongOrNull()
            ?.takeIf { it in 1..600 } ?: return
        val durationMs = minutes * MILLIS_PER_MINUTE

        stopSleepTimer()
        _uiState.update { it.copy(sleepAtEndOfSong = false) }
        sleepTimerJob = viewModelScope.launch {
            var remainingMs = durationMs
            while (remainingMs > 0L) {
                _uiState.update { it.copy(sleepTimerRemainingMs = remainingMs) }
                fade(remainingMs)
                val tickMs = minOf(remainingMs, MILLIS_PER_SECOND)
                delay(tickMs.milliseconds)
                remainingMs -= tickMs
            }
            runCatching { audioPlayer.pause() }
            unfade()
            _uiState.update { it.copy(sleepTimerRemainingMs = null, isSleepTimerDialogOpen = false) }
        }
    }

    /** Turns the sound down over the last seconds, if wanted. */
    private suspend fun fade(leftMs: Long) {
        if (!sleepExtras.fade || leftMs > FADE_MILLIS) return unfade()
        val full = faded ?: audioPlayer.volumeFlow.value.also { faded = it }
        runCatching { audioPlayer.setVolume(full * (leftMs.toFloat() / FADE_MILLIS).coerceIn(0.1f, 1f)) }
    }

    private suspend fun unfade() {
        val full = faded ?: return
        faded = null
        runCatching { audioPlayer.setVolume(full) }
    }

    private fun stopSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        if (faded != null) viewModelScope.launch { unfade() }
    }

    /**
     * Pauses as the song playing now finishes, rather than after a set time, or at [endMs] into it:
     * the end of a chapter.
     */
    fun sleepAtEndOfSong(endMs: Long? = null) {
        fun playing() = audioPlayerQueue.currentQueueEntryFlow.value?.let {
            (it as? QueueEntry.StreamingTrack)?.track?.id ?: it.url
        }
        val song = playing() ?: return
        stopSleepTimer()
        _uiState.update { it.copy(sleepAtEndOfSong = true, sleepTimerRemainingMs = null) }
        sleepTimerJob = viewModelScope.launch {
            while (true) {
                if (playing() != song) {
                    // The next song got in first: leave it paused at its start.
                    runCatching { audioPlayer.pause(); audioPlayer.seekTo(Duration.ZERO) }
                    break
                }
                val length = audioPlayer.durationFlow.value
                val left = (endMs?.milliseconds ?: length) - audioPlayer.positionFlow.value
                if (length > Duration.ZERO) {
                    fade(left.inWholeMilliseconds.coerceAtLeast(0L))
                    _uiState.update { it.copy(sleepTimerRemainingMs = left.inWholeMilliseconds.coerceAtLeast(0L)) }
                    if (left <= END_OF_SONG_MARGIN) {
                        runCatching { audioPlayer.pause() }
                        break
                    }
                }
                delay(END_OF_SONG_CHECK)
            }
            unfade()
            _uiState.update {
                it.copy(sleepAtEndOfSong = false, sleepTimerRemainingMs = null, isSleepTimerDialogOpen = false)
            }
        }
    }

    fun cancelSleepTimer() {
        stopSleepTimer()
        _uiState.update { it.copy(sleepTimerRemainingMs = null, sleepAtEndOfSong = false) }
    }

    fun showTrackDetails() {
        val track = (audioPlayerQueue.currentQueueEntryFlow.value as? QueueEntry.StreamingTrack)
            ?.track ?: return
        trackDetailsJob?.cancel()
        _uiState.update {
            it.copy(
                trackDetails = PlayerTrackDetails(track = track, isLoading = true))
        }
        trackDetailsJob = viewModelScope.launch {
            runCatching {
                val settings = settingsRepository.userSettings.value
                withContext(Dispatchers.IO) {
                    val pluginId = pluginManager.selectedAudioPlugin.value?.pluginId
                    val matchedSource = pluginId?.let { matchedTracksRepository.getTrackSource(track, it) }
                    val cachedStream = streamingUrlRepository.getCachedStreamUrlEntry(track.id)
                    val localCacheEntry = if (settings.enableMusicCaching) {
                        cacheManager.findCachedEntry(track.id)?.second
                    } else {
                        null
                    }
                    val cachedStreamSource = cachedStream?.source?.takeIf {
                        matchedSource == null || it.id == matchedSource.id
                    }

                    val source = matchedSource ?: cachedStreamSource?.toBasic()
                    val streams = cachedStreamSource?.streams.orEmpty()
                    val preferredStream = selectPreferredAudioStream(
                        streams = streams,
                        preferredFormat = settings.streamingMusicFormat,
                        preferredQuality = settings.streamingMusicQuality)
                    val activeStreamUrl = if (cachedStreamSource != null) cachedStream.url else null
                    val activeStreamMatchesPreference = when {
                        activeStreamUrl == null || preferredStream == null -> null
                        else -> activeStreamUrl == normalizeManifestUrl(
                            url = preferredStream.url,
                            protocol = preferredStream.protocol)
                    }

                    PlayerTrackDetails(
                        track = track,
                        matchedSource = source,
                        streams = streams,
                        preferredStream = preferredStream,
                        activeStreamUrl = activeStreamUrl,
                        activeStreamMatchesPreference = activeStreamMatchesPreference,
                        localCacheEntry = localCacheEntry,
                        errorRes = when {
                            source == null && localCacheEntry == null ->
                                Res.string.player_track_details_no_cached_source
                            streams.isEmpty() && localCacheEntry == null ->
                                Res.string.player_track_details_streams_not_cached
                            else -> null
                        })
                }
            }.onSuccess { details ->
                _uiState.update { current ->
                    if (current.trackDetails?.track?.id == track.id) {
                        current.copy(trackDetails = details)
                    } else current
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                _uiState.update { current ->
                    if (current.trackDetails?.track?.id == track.id) {
                        current.copy(
                            trackDetails = PlayerTrackDetails(
                                track = track,
                                isLoading = false,
                                error = error.message,
                                errorRes = Res.string.player_track_details_load_failed))
                    } else current
                }
            }
        }
    }

    fun dismissTrackDetails() {
        trackDetailsJob?.cancel()
        trackDetailsJob = null
        _uiState.update { it.copy(trackDetails = null) }
    }

    override fun onCleared() {
        sleepTimerJob?.cancel()
        trackDetailsJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val MILLIS_PER_SECOND = 1_000L
        private const val MILLIS_PER_MINUTE = 60_000L
    }
}
