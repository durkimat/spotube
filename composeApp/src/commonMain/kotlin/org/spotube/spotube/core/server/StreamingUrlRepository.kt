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

package org.spotube.spotube.core.server

import org.spotube.spotube.spottyfly.HOLYARRS_ID
import org.spotube.spotube.spottyfly.SpottyFlySources
import org.spotube.spotube.spottyfly.SpottyFlyOffer
import org.spotube.spotube.spottyfly.spottyFlyPick
import io.github.reactivecircus.cache4k.Cache
import org.spotube.spotube.core.diagnostics.Breadcrumbs
import org.spotube.spotube.spottyfly.isLossless
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioSource
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioFormat
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioQuality
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioStream
import org.spotube.plugin_interfaces.plugin_apis.audio.StreamProtocol
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.di.injectLogger
import org.spotube.spotube.modules.plugin.AudioPluginSource
import org.spotube.spotube.modules.settings.UserSettingsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

data class CachedStreamUrl(
    val url: String,
    val protocol: StreamProtocol,
    val expiresAtMs: Long,
    val container: String,
    val codec: String,
    val source: AudioSource.Streamed? = null,
    val selectedStream: AudioStream? = null,
    val preferredFormat: AudioFormat,
    val preferredQuality: AudioQuality,
    // The id of the audio plugin that produced this entry. Guards against a stale entry
    // (e.g. a YouTube video URL) being served after the user switches to a different
    // audio plugin, which would otherwise play back completely unrelated content.
    val pluginId: String)

private data class CachedAlternatives(
    val pluginId: String,
    val sources: List<AudioSource>)

/**
 * Stream preferences for callers other than playback. The downloader passes the user's *download*
 * format/quality and needs a file it can fetch with plain HTTP, so DASH/HLS manifests are excluded.
 * Such requests bypass the playback stream-URL cache in both directions.
 */
data class StreamRequest(
    val format: AudioFormat,
    val quality: AudioQuality,
    val progressiveOnly: Boolean,
    /** If set, only streams in one of these containers will do. */
    val containers: Set<String>? = null,
    /** SpottyFly: the file is kept as a download, so note where it came from. */
    val keep: Boolean = false,
    /** SpottyFly: a song in pieces (HLS) will do too, as the caller can join it. */
    val pieces: Boolean = false)

data class StreamInfo(
    val url: String,
    val protocol: StreamProtocol,
    val codec: String,
    val container: String)

class StreamingUrlRepository(
    private val pluginManager: AudioPluginSource,
    private val audioPlayerQueue: AudioPlayerQueue,
    private val matchedTracksRepository: TrackSourceRepository,
    private val settingsRepository: UserSettingsSource,
    private val streamUrlCacheTtlMs: Long = 20.minutes.inWholeMilliseconds,
    private val sources: SpottyFlySources? = null,
    private val collection: org.spotube.spotube.spottyfly.library.SpottyFlyCollection? = null,
    /** SpottyFly: finds a song in the listener's own HolyArrs library. */
    private val owned: (suspend (MetadataTrack) -> org.spotube.spotube.spottyfly.SpottyFlyOwnedSong?)? = null,
    /** SpottyFly: whether that library answered when last asked. */
    private val ownedThere: () -> Boolean = { true },
    /** SpottyFly: whether SoundCloud may only supply a song from its artist's own account. */
    private val soundCloudArtistsOnly: () -> Boolean = { true }) : KoinComponent {

    private data class InFlightKey(
        val trackId: String,
        val preferredFormat: AudioFormat,
        val preferredQuality: AudioQuality,
        val pluginId: String
    )

    private val logger by injectLogger<StreamingUrlRepository>()
    private val streamUrlCacheMutex = Mutex()
    // Keep hot playback and diagnostics entries without retaining every track played this session.
    private val streamUrlCache = Cache.Builder<String, CachedStreamUrl>().maximumCacheSize(128).build()
    private val alternativesCache = Cache.Builder<String, CachedAlternatives>().maximumCacheSize(64).build()
    private val inFlightMutex = Mutex()
    private val inFlightResolutions = mutableMapOf<InFlightKey, CompletableDeferred<StreamInfo?>>()

    suspend fun resolveStreamInfo(
        trackId: String,
        forceRefresh: Boolean = false
    ): StreamInfo? {
        val queueEntry = audioPlayerQueue.queueFlow.value.firstOrNull {
            it is QueueEntry.StreamingTrack && it.track.id == trackId
        } as QueueEntry.StreamingTrack?

        if (queueEntry == null) {
            logger.v { "Track $trackId is not present in current queue" }
            return null
        }
        return resolveStreamInfo(queueEntry.track, forceRefresh)
    }

    suspend fun resolveStreamInfo(
        track: MetadataTrack,
        forceRefresh: Boolean = false,
        request: StreamRequest? = null
    ): StreamInfo? {
        val trackId = track.id
        val settings = settingsRepository.userSettings.value
        val preferredFormat = request?.format ?: settings.streamingMusicFormat
        val preferredQuality = request?.quality ?: settings.streamingMusicQuality
        // The URL cache holds what *playback* resolved; a download with other prefs must not
        // read it, nor replace it with a stream playback didn't ask for.
        val useUrlCache = request == null

        // A built-in audio plugin is always selected, so null means plugins are still loading.
        // The player requests the restored queue's track right at startup; failing that request
        // leaves the item permanently failed (AVPlayer), so wait for the plugin instead.
        val audioPlugin = pluginManager.selectedAudioPlugin.value
            ?: withTimeoutOrNull(AUDIO_PLUGIN_LOAD_TIMEOUT) {
                logger.i { "[Resolve $trackId] waiting for the audio plugin to load" }
                pluginManager.selectedAudioPlugin.filterNotNull().first()
            }
        if (audioPlugin == null) {
            logger.w { "No audio plugin selected while resolving stream for track $trackId" }
            return null
        }

        val sources = sources ?: return resolveWith(audioPlugin, track, forceRefresh, request)
        if (sources.offline()) return null
        return resolveByLevel(sources, audioPlugin, track, forceRefresh, request)
    }

    /** [source] and [stream] are a plugin's; a file from the listener's own library has neither. */
    private class Found(
        val info: StreamInfo,
        val copy: org.spotube.spotube.spottyfly.SpottyFlyCopy,
        val willDo: Boolean,
        val source: AudioSource.Streamed? = null,
        val stream: AudioStream? = null)

    private fun AudioStream.willDo(): Boolean = when (this) {
        is AudioStream.Lossless -> true
        // Some sources count in kilobits.
        is AudioStream.Lossy -> (if (bitrate < 2_000) bitrate * 1_000 else bitrate) >= PLAYABLE_BITRATE
    }

    /** SpottyFly: the quality asked for picks the copy, and the user's source order breaks ties. */
    private suspend fun resolveByLevel(
        sources: SpottyFlySources,
        main: org.spotube.spotube.core.zipline.PluginService,
        track: MetadataTrack,
        forceRefresh: Boolean,
        request: StreamRequest?
    ): StreamInfo? = sources.turnFor(track.id).withLock {
        val trackId = track.id
        val settings = settingsRepository.userSettings.value
        val level = sources.level(download = request != null)
        // Only downloads have rules about lossless files.
        val lossless = if (request?.keep == true) sources.lossless() else null
        val format = request?.format ?: settings.streamingMusicFormat
        val candidates = sources.candidates(trackId, main)
        if (request == null && !forceRefresh) {
            val cached = getCachedStreamUrlEntry(trackId)
            if (cached != null && cached.preferredQuality == level.nominal &&
                cached.expiresAtMs > Clock.System.now().toEpochMilliseconds() &&
                candidates.any { it.id == cached.pluginId }
            ) return@withLock StreamInfo(cached.url, cached.protocol, cached.codec, cached.container)
        }

        // Someone is waiting to hear it: a fair copy now beats a slightly better one later.
        val grace = when {
            request != null -> null
            level == org.spotube.spotube.spottyfly.SpottyFlyLevel.Lossless -> LOSSLESS_GRACE_MILLIS
            else -> GRACE_MILLIS
        }
        val offer = sources.choose(trackId, level, candidates, grace, { found: Found -> found.willDo }) { supplier ->
            val plugin = supplier.plugin ?: return@choose askOwned(sources, track, level, lossless, request)
            var chosen: Triple<AudioSource.Streamed, AudioStream, org.spotube.spotube.spottyfly.SpottyFlyRank>? = null
            var answered = false
            // An error is not the same as not having the song.
            var broke = false
            fun noted(outcome: org.spotube.spotube.spottyfly.SpottyFlyOutcome) {
                if (request == null) sources.note(trackId, plugin.pluginId, outcome)
            }
            noted(org.spotube.spotube.spottyfly.SpottyFlyOutcome.Asking)
            val info = try {
                withTimeoutOrNull(BACKUP_SOURCE_TIMEOUT) {
                    resolveUncached(
                        // Only the main source's matches are remembered, so another can't overwrite a choice.
                        matches = if (plugin.pluginId == main.pluginId) matchedTracksRepository else NoTrackSources,
                        // A service that holds this song itself is given its own copy of it.
                        track = collection?.current()?.copyFrom(trackId, plugin.pluginId) ?: track,
                        trackId = trackId,
                        audioPlugin = plugin,
                        preferredFormat = format,
                        preferredQuality = level.nominal,
                        useUrlCache = false,
                        select = { source, origin ->
                            val streams = source.streams.filter {
                                (request?.progressiveOnly != true || it.protocol == StreamProtocol.PROGRESSIVE ||
                                    (request.pieces && it.protocol == StreamProtocol.HLS)) &&
                                    request.allows(it)
                            }
                            // A whole file is the surer thing, so pieces only where they are better.
                            val whole = spottyFlyPick(
                                streams.filter { request?.pieces != true || it.protocol == StreamProtocol.PROGRESSIVE },
                                level, request?.format?.container, lossless,
                            )
                            val any = spottyFlyPick(streams, level, request?.format?.container, lossless)
                            val picked = whole?.takeIf { any == null || it.second.tier <= any.second.tier } ?: any
                            logger.i {
                                "[Resolve $trackId] ${plugin.pluginId} ($origin) offers for $level: " +
                                    streams.joinToString("; ") { it.describeForLog() } +
                                    " -> ${picked?.first?.describeForLog()} tier=${picked?.second?.tier}"
                            }
                            chosen = picked?.let { Triple(source, it.first, it.second) }
                            picked?.first
                        },
                        onError = { broke = true },
                    ).also { answered = true }
                }.also {
                    noted(
                        when {
                            it != null -> org.spotube.spotube.spottyfly.SpottyFlyOutcome.Found
                            broke -> org.spotube.spotube.spottyfly.SpottyFlyOutcome.Failed
                            answered -> org.spotube.spotube.spottyfly.SpottyFlyOutcome.Nothing
                            else -> org.spotube.spotube.spottyfly.SpottyFlyOutcome.Slow
                        }
                    )
                }
            } catch (e: CancellationException) {
                noted(org.spotube.spotube.spottyfly.SpottyFlyOutcome.Slow)
                throw e
            } catch (e: Exception) {
                noted(org.spotube.spotube.spottyfly.SpottyFlyOutcome.Failed)
                logger.w(e) { "[Resolve $trackId] source ${plugin.pluginId} failed" }
                null
            }
            val (source, stream, rank) = chosen ?: return@choose null
            info?.let {
                val copy = stream.toCopy(plugin.pluginId).copy(codec = it.codec)
                SpottyFlyOffer(Found(it, copy, stream.willDo(), source, stream), rank, plugin.pluginId)
            }
        } ?: return@withLock null

        val found = offer.value
        if (request == null) {
            sources.supplying(trackId, found.copy)
            cacheStreamInfo(trackId, found.info, format, level.nominal, found.source, found.stream, offer.pluginId)
        }
        if (request?.keep == true) {
            sources.keeping(trackId, found.copy)
        }
        found.info
    }

    /** SpottyFly: [track] from the listener's own library, if it is there to be had. */
    private suspend fun askOwned(
        sources: SpottyFlySources,
        track: MetadataTrack,
        level: org.spotube.spotube.spottyfly.SpottyFlyLevel,
        lossless: org.spotube.spotube.spottyfly.SpottyFlyLossless?,
        request: StreamRequest?
    ): SpottyFlyOffer<Found>? {
        val find = owned ?: return null
        fun noted(outcome: org.spotube.spotube.spottyfly.SpottyFlyOutcome) {
            if (request == null) sources.note(track.id, HOLYARRS_ID, outcome)
        }
        noted(org.spotube.spotube.spottyfly.SpottyFlyOutcome.Asking)
        val song = try {
            find(track)
        } catch (e: CancellationException) {
            noted(org.spotube.spotube.spottyfly.SpottyFlyOutcome.Slow)
            throw e
        }
        noted(
            when {
                song != null -> org.spotube.spotube.spottyfly.SpottyFlyOutcome.Found
                ownedThere() -> org.spotube.spotube.spottyfly.SpottyFlyOutcome.Nothing
                else -> org.spotube.spotube.spottyfly.SpottyFlyOutcome.Failed
            }
        )
        if (song == null || request?.containers?.contains(song.container) == false) return null
        if (lossless == org.spotube.spotube.spottyfly.SpottyFlyLossless.Skip &&
            level != org.spotube.spotube.spottyfly.SpottyFlyLevel.Lossless && song.copy.isLossless
        ) return null
        val rank = org.spotube.spotube.spottyfly.spottyFlyOwnRank(song.copy, level, lossless)
        logger.i { "[Resolve ${track.id}] HolyArrs has it: ${song.copy.codec} ${song.copy.kbps ?: "lossless"} tier=${rank.tier}" }
        val info = StreamInfo(song.url, StreamProtocol.PROGRESSIVE, song.copy.codec ?: song.container, song.container)
        // One too big for Data saver waits until the others have all had their say.
        val willDo = rank.tier == 0
        return SpottyFlyOffer(Found(info, song.copy, willDo), rank, HOLYARRS_ID)
    }

    private fun AudioStream.toCopy(pluginId: String) = org.spotube.spotube.spottyfly.SpottyFlyCopy(
        pluginId,
        // Some sources count in kilobits.
        (this as? AudioStream.Lossy)?.let { if (it.bitrate < 2_000) it.bitrate else it.bitrate / 1_000 }
    )

    /** SpottyFly: the sources a listener can pick between for a song. */
    suspend fun copySources(): List<org.spotube.spotube.spottyfly.SpottyFlySupplier> {
        val main = pluginManager.selectedAudioPlugin.value ?: return emptyList()
        return sources?.everyone(main) ?: listOf(org.spotube.spotube.spottyfly.SpottyFlySupplier(main.pluginId, main))
    }

    /** SpottyFly: what [supplier] holds of [track], without changing what plays. Throws if it can't be asked. */
    suspend fun copyFrom(
        track: MetadataTrack,
        supplier: org.spotube.spotube.spottyfly.SpottyFlySupplier,
    ): org.spotube.spotube.spottyfly.SpottyFlyCopy? {
        val plugin = supplier.plugin ?: return owned?.invoke(track)?.copy.also {
            if (it == null && !ownedThere()) error("HolyArrs could not be asked")
        }
        val level = sources?.level(download = false) ?: return null
        val main = pluginManager.selectedAudioPlugin.value ?: return null
        var chosen: AudioStream? = null
        var broke = false
        withTimeoutOrNull(BACKUP_SOURCE_TIMEOUT) {
            resolveUncached(
                matches = if (plugin.pluginId == main.pluginId) matchedTracksRepository else NoTrackSources,
                track = collection?.current()?.copyFrom(track.id, plugin.pluginId) ?: track,
                trackId = track.id,
                audioPlugin = plugin,
                preferredFormat = settingsRepository.userSettings.value.streamingMusicFormat,
                preferredQuality = level.nominal,
                useUrlCache = false,
                select = { source, _ -> spottyFlyPick(source.streams, level, null)?.first.also { chosen = it } },
                onError = { broke = true },
            )
        } ?: run { broke = broke || chosen == null }
        chosen?.let { return it.toCopy(plugin.pluginId) }
        if (broke) error("${plugin.pluginId} could not be asked")
        return null
    }

    /** SpottyFly: the download of [trackId] was made smaller, to AAC at [bitrate]. */
    fun convertedDownload(trackId: String, bitrate: Int?) {
        sources?.converted(trackId, bitrate)
    }

    /** SpottyFly: the song is being read from the phone's own download. */
    fun usingDownload(trackId: String) {
        sources?.playingDownload(trackId)
    }

    /** SpottyFly: the cached copy is poorer than what is now wanted and can be fetched again. */
    fun isCachedBelowWanted(trackId: String): Boolean = sources?.isCachedBelow(trackId) == true

    /**
     * SpottyFly: the song was picked from HolyArrs, HolyArrs can supply it, and the cached copy of
     * [cachedBytes] isn't that file: it came from another source while HolyArrs couldn't.
     */
    suspend fun isCachedElsewhere(trackId: String, cachedBytes: Long): Boolean {
        if (!org.spotube.spotube.spottyfly.ofHolyArrs(trackId)) return false
        val track = audioPlayerQueue.queueFlow.value
            .firstNotNullOfOrNull { (it as? QueueEntry.StreamingTrack)?.track?.takeIf { one -> one.id == trackId } }
            ?: return false
        val song = owned?.invoke(track) ?: return false
        return song.bytes > 0 && song.bytes != cachedBytes && sources?.mayReplace(trackId, song.copy) == true
    }

    private suspend fun resolveWith(
        audioPlugin: org.spotube.spotube.core.zipline.PluginService,
        track: MetadataTrack,
        forceRefresh: Boolean,
        request: StreamRequest?
    ): StreamInfo? {
        val trackId = track.id
        val settings = settingsRepository.userSettings.value
        val preferredFormat = request?.format ?: settings.streamingMusicFormat
        val preferredQuality = request?.quality ?: settings.streamingMusicQuality
        val useUrlCache = request == null
        logger.i {
            "[Resolve $trackId] '${track.title}' plugin=${audioPlugin.pluginId} forceRefresh=$forceRefresh " +
                "prefs: format=${preferredFormat.codec}/${preferredFormat.container} quality=$preferredQuality " +
                if (request == null) "(streaming settings)" else "(caller request, progressiveOnly=${request.progressiveOnly})"
        }

        fun select(stream: AudioSource.Streamed, origin: String): AudioStream? {
            val candidates = if (request?.progressiveOnly == true) {
                stream.streams.filter { it.protocol == StreamProtocol.PROGRESSIVE }.also { kept ->
                    if (kept.size != stream.streams.size) logger.i {
                        "[Resolve $trackId] dropped ${stream.streams.size - kept.size} manifest (DASH/HLS) candidates; " +
                            "caller needs a directly downloadable file"
                    }
                }
            } else {
                stream.streams
            }
            return selectPreferredAudioStream(candidates.filter { request.allows(it) }, preferredFormat, preferredQuality)
                .also { logSelection(trackId, origin, candidates, preferredFormat, preferredQuality, it) }
        }

        if (useUrlCache && !forceRefresh) {
            getCachedStreamUrl(trackId, preferredFormat, preferredQuality, audioPlugin.pluginId)?.let { cached ->
                logger.i {
                    "[Resolve $trackId] cache hit: codec=${cached.codec} container=${cached.container} " +
                        "protocol=${cached.protocol} ${urlSummary(cached.url)}"
                }
                return cached
            }

            // Single-flight deduplication: concurrent callers (e.g. player HEAD + GET probes, or
            // TrackPreloader + player) share one upstream resolution instead of triggering duplicate
            // NewPipe/plugin extractions.
            val key = InFlightKey(trackId, preferredFormat, preferredQuality, audioPlugin.pluginId)
            while (true) {
                currentCoroutineContext().ensureActive()
                val existing: CompletableDeferred<StreamInfo?>?
                val created: CompletableDeferred<StreamInfo?>?
                inFlightMutex.withLock {
                    val current = inFlightResolutions[key]
                    if (current != null) {
                        existing = current
                        created = null
                    } else {
                        existing = null
                        created = CompletableDeferred<StreamInfo?>().also { inFlightResolutions[key] = it }
                    }
                }
                if (existing != null) {
                    logger.d { "[Resolve $trackId] joining in-flight resolution" }
                    try {
                        return existing.await()
                    } catch (e: CancellationException) {
                        // If *we* were cancelled, propagate; if only the leader was cancelled, retry.
                        currentCoroutineContext().ensureActive()
                        continue
                    }
                }
                val deferred = created!!
                try {
                    val result = resolveUncached(
                        matches = matchedTracksRepository,
                        track = track,
                        audioPlugin = audioPlugin,
                        preferredFormat = preferredFormat,
                        preferredQuality = preferredQuality,
                        useUrlCache = true,
                        select = ::select)
                    noteResolved(trackId, audioPlugin.pluginId, result)
                    deferred.complete(result)
                    return result
                } catch (e: CancellationException) {
                    deferred.completeExceptionally(e)
                    throw e
                } catch (e: Throwable) {
                    deferred.complete(null)
                    throw e
                } finally {
                    inFlightMutex.withLock {
                        if (inFlightResolutions[key] === deferred) {
                            inFlightResolutions.remove(key)
                        }
                    }
                }
            }
        }

        return resolveUncached(
            matches = matchedTracksRepository,
            track = track,
            audioPlugin = audioPlugin,
            preferredFormat = preferredFormat,
            preferredQuality = preferredQuality,
            useUrlCache = useUrlCache,
            select = ::select).also { noteResolved(trackId, audioPlugin.pluginId, it) }
    }

    private fun noteResolved(trackId: String, pluginId: String, info: StreamInfo?) {
        if (info == null) {
            Breadcrumbs.playback("No stream found", "track" to trackId, "plugin" to pluginId)
        } else {
            Breadcrumbs.playback("Stream resolved", "track" to trackId, "plugin" to pluginId,
                "protocol" to info.protocol, "codec" to info.codec, "container" to info.container)
        }
    }

    private suspend fun resolveUncached(
        matches: TrackSourceRepository,
        track: MetadataTrack,
        audioPlugin: org.spotube.spotube.core.zipline.PluginService,
        preferredFormat: AudioFormat,
        preferredQuality: AudioQuality,
        useUrlCache: Boolean,
        select: (AudioSource.Streamed, String) -> AudioStream?,
        trackId: String = track.id,
        onError: () -> Unit = {},
    ): StreamInfo? {
        // SpottyFly: a match made before the stricter SoundCloud rule is looked for again; one picked by hand stays.
        val source = matches.getTrackSource(track, audioPlugin.pluginId)?.takeIf {
            it.confidence >= 1f || org.spotube.spotube.spottyfly.isFromTheRightUploader(
                track, it, audioPlugin.pluginId, soundCloudArtistsOnly(),
            )
        }

        if (source != null) {
            logger.d { "Attempting stream resolution for track $trackId using cached source" }
            val stream = runCatching {
                audioPlugin.use {
                    audioAPI.getStreamsOfAudioSource(source)
                        .firstOrNull()
                }
            }.getOrElse { throwable ->
                if (throwable is CancellationException) throw throwable
                logger.w(throwable) { "Failed to resolve audio stream for track $trackId using matched source" }
                null
            }

            if (stream != null) {
                logger.d { "Resolved stream for track $trackId using cached source" }
                val resolvedStream = select(stream, "matched source ${source.id}")
                if (resolvedStream != null) {
                    val info = resolvedStream.toStreamInfo()
                    if (useUrlCache) {
                        cacheStreamInfo(trackId, info, preferredFormat, preferredQuality, stream, resolvedStream, audioPlugin.pluginId)
                    }
                    return info
                }
            }

            logger.d { "Cached source did not provide a stream for track $trackId; falling back to track lookup" }
        }

        logger.d { "Attempting stream resolution for track $trackId using track lookup" }
        val sources = runCatching {
            audioPlugin.use {
                audioAPI.getStreamsByTrack(track)
            }
        }.getOrElse { throwable ->
            if (throwable is CancellationException) throw throwable
            logger.w(throwable) { "Failed to resolve audio stream for track $trackId" }
            onError()
            return null
        }

        if (sources.isEmpty()) {
            logger.w { "No stream candidates found for track $trackId" }
            return null
        }

        cacheAlternatives(trackId, sources, audioPlugin.pluginId)

        // SpottyFly: a search answers even when it hasn't got the song, so only results that name it are played.
        val matching = sources.filter {
            org.spotube.spotube.spottyfly.isTheSong(track, it) && org.spotube.spotube.spottyfly.isFromTheRightUploader(
                track, it, audioPlugin.pluginId, soundCloudArtistsOnly(),
            )
        }
        if (matching.size < sources.size) logger.i {
            "[Resolve $trackId] ${audioPlugin.pluginId}: ${sources.size - matching.size} of ${sources.size} " +
                "results are not this song"
        }

        // A result can turn out to be unavailable, so go down the list until one plays.
        for (candidate in matching) {
            val stream = try {
                audioPlugin.use {
                    when (candidate) {
                        is AudioSource.Streamed -> candidate
                        is AudioSource.Basic -> audioAPI.getStreamsOfAudioSource(candidate).firstOrNull()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w(e) { "Result ${candidate.id} can't be played for track $trackId; trying the next" }
                onError()
                null
            } ?: continue

            val resolvedStream = select(stream, "track lookup -> ${stream.id}") ?: continue
            // Remembered only once it has proved playable.
            matches.saveTrackSource(
                track,
                when (candidate) {
                    is AudioSource.Streamed -> candidate.toBasic()
                    is AudioSource.Basic -> candidate
                },
                audioPlugin.pluginId,
            )
            logger.d { "Resolved stream for track $trackId via track lookup" }
            val info = resolvedStream.toStreamInfo()
            if (useUrlCache) {
                cacheStreamInfo(trackId, info, preferredFormat, preferredQuality, stream, resolvedStream, audioPlugin.pluginId)
            }
            return info
        }
        logger.w { "No stream candidates found for track $trackId" }
        return null
    }

    /** Logs every candidate with its ranking key so it's obvious *why* a stream won. */
    private fun logSelection(
        trackId: String,
        origin: String,
        streams: List<AudioStream>,
        preferredFormat: AudioFormat,
        preferredQuality: AudioQuality,
        selected: AudioStream?) {
        logger.i {
            "[Resolve $trackId] selecting from ${streams.size} candidates ($origin), " +
                "want ${preferredFormat.codec}/${preferredFormat.container} $preferredQuality " +
                "(rank key = formatMismatch, qualityTypeMismatch, qualityDistance, channelDistance; " +
                "lowest wins):\n" +
                streams.joinToString("\n") { stream ->
                    val marker = if (stream === selected) "  -> " else "     "
                    "$marker${stream.describeForLog()} key=(${formatMismatchCount(stream, preferredFormat)}, " +
                        "${if (stream.matchesQualityType(preferredQuality)) 0 else 1}, " +
                        "${stream.qualityDistance(preferredQuality).let { if (it == Long.MAX_VALUE) "inf" else "$it" }}, " +
                        "${stream.channelDistance(preferredQuality)}) ${urlSummary(stream.url)}"
                }
        }
        when {
            selected == null -> logger.w { "[Resolve $trackId] no stream selected" }
            formatMismatchCount(selected, preferredFormat) > 0 -> logger.w {
                "[Resolve $trackId] FORMAT FALLBACK: wanted ${preferredFormat.codec}/${preferredFormat.container}, " +
                    "got ${selected.codec}/${selected.container} (${selected.protocol})"
            }
            selected.qualityDistance(preferredQuality) != 0L -> logger.w {
                "[Resolve $trackId] QUALITY FALLBACK: wanted $preferredQuality, got ${selected.describeForLog()}"
            }
        }
    }

    private fun AudioStream.toStreamInfo() = StreamInfo(
        url = normalizeManifestUrl(url, protocol),
        protocol = protocol,
        codec = codec,
        container = container)

    private suspend fun getCachedStreamUrl(
        trackId: String,
        preferredFormat: AudioFormat,
        preferredQuality: AudioQuality,
        pluginId: String): StreamInfo? {
        val now = Clock.System.now().toEpochMilliseconds()
        return streamUrlCacheMutex.withLock {
            val cached = streamUrlCache.get(trackId) ?: return@withLock null
            if (cached.pluginId != pluginId) {
                logger.v { "Cached stream URL for track $trackId belongs to a different plugin; ignoring" }
                return@withLock null
            }
            if (cached.preferredFormat != preferredFormat || cached.preferredQuality != preferredQuality) {
                return@withLock null
            }
            if (cached.expiresAtMs <= now) {
                logger.v { "Cached stream URL expired for track $trackId" }
                return@withLock null
            }
            StreamInfo(cached.url, cached.protocol, cached.codec, cached.container)
        }
    }

    private suspend fun cacheStreamInfo(
        trackId: String,
        info: StreamInfo,
        preferredFormat: AudioFormat,
        preferredQuality: AudioQuality,
        source: AudioSource.Streamed?,
        selectedStream: AudioStream?,
        pluginId: String) {
        val now = Clock.System.now().toEpochMilliseconds()
        val defaultExpiry = now + streamUrlCacheTtlMs
        val urlExpiry = extractStreamUrlExpiryMs(info.url)?.let { it - URL_EXPIRY_SAFETY_MARGIN_MS }
        val expiresAtMs = if (urlExpiry != null && urlExpiry > now) {
            minOf(defaultExpiry, urlExpiry)
        } else {
            defaultExpiry
        }
        streamUrlCacheMutex.withLock {
            streamUrlCache.put(trackId, CachedStreamUrl(
                url = info.url,
                protocol = info.protocol,
                expiresAtMs = expiresAtMs,
                container = info.container,
                codec = info.codec,
                source = source,
                selectedStream = selectedStream,
                preferredFormat = preferredFormat,
                preferredQuality = preferredQuality,
                pluginId = pluginId))
        }
    }

    suspend fun invalidateCachedStreamUrl(trackId: String, url: String? = null) {
        streamUrlCacheMutex.withLock {
            val cached = streamUrlCache.get(trackId) ?: return@withLock
            if (url == null || cached.url == url) {
                streamUrlCache.invalidate(trackId)
                logger.v { "Invalidated cached stream URL for track $trackId" }
            }
        }
        // Stream metadata is part of the same URL-cache entry and is removed with it.
    }

    /** Returns cached alternatives only if they were produced by [pluginId]. */
    suspend fun getCachedAlternatives(trackId: String, pluginId: String): List<AudioSource>? {
        val cached = alternativesCache.get(trackId) ?: return null
        if (cached.pluginId != pluginId) {
            logger.v { "Cached alternatives for track $trackId belong to a different plugin; ignoring" }
            return null
        }
        return cached.sources
    }

    suspend fun cacheAlternatives(trackId: String, sources: List<AudioSource>, pluginId: String) {
        alternativesCache.put(trackId, CachedAlternatives(pluginId, sources))
        logger.v { "Cached ${sources.size} alternative sources for track $trackId" }
    }

    /** Returns stream details from the existing playback URL cache; never fetches them. */
    suspend fun getCachedStreamUrlEntry(trackId: String): CachedStreamUrl? {
        val now = Clock.System.now().toEpochMilliseconds()
        return streamUrlCacheMutex.withLock {
            val entry = streamUrlCache.get(trackId) ?: return@withLock null
            if (entry.expiresAtMs <= now) {
                logger.v { "Returning expired stream details for track $trackId" }
            }
            entry
        }
    }

    /** SpottyFly: the source last asked to supply [trackId]. */
    fun sourceOf(trackId: String): String? = sources?.usedFor(trackId)

    /** The audio we resolved for [trackId] was refused, so another source should have a go. */
    fun sourceFailed(trackId: String) {
        sources?.failed(trackId)
    }

    suspend fun invalidateCachedAlternatives(trackId: String) {
        sources?.pin(trackId)
        alternativesCache.invalidate(trackId)
    }

}

/**
 * Resolves a stream URL to an absolute URL. Relative manifest paths (DASH/HLS) are
 * resolved against the YouTube origin; progressive URLs are returned unchanged.
 */
private val AUDIO_PLUGIN_LOAD_TIMEOUT = 30.seconds
private val BACKUP_SOURCE_TIMEOUT = 45.seconds
private const val GRACE_MILLIS = 1_500L
private const val LOSSLESS_GRACE_MILLIS = 4_000L
private const val PLAYABLE_BITRATE = 112_000

private object NoTrackSources : TrackSourceRepository {
    override suspend fun getTrackSource(track: MetadataTrack, pluginId: String): AudioSource.Basic? = null
    override suspend fun saveTrackSource(track: MetadataTrack, source: AudioSource.Basic, pluginId: String) = Unit
}
private val URL_EXPIRY_SAFETY_MARGIN_MS = 2.minutes.inWholeMilliseconds
private val EXPIRE_QUERY_REGEX = Regex("""(?:[?&])expire=(\d{9,12})(?:&|$)""")

/**
 * Extracts an explicit Unix-epoch expiry timestamp (in ms) from query parameters such as
 * YouTube's `expire=1735689600`. Returns null if absent or unparsable.
 */
internal fun extractStreamUrlExpiryMs(url: String): Long? {
    val seconds = EXPIRE_QUERY_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return null
    return seconds * 1_000L
}

internal fun normalizeManifestUrl(url: String, protocol: StreamProtocol): String {
    if (url.startsWith("http")) return url
    return when (protocol) {
        StreamProtocol.DASH, StreamProtocol.HLS -> "https://www.youtube.com$url"
        StreamProtocol.PROGRESSIVE -> url
    }
}

private fun StreamRequest?.allows(stream: AudioStream): Boolean =
    this?.containers?.let { stream.container.lowercase() in it } ?: true

/**
 * Selects the available stream closest to the user's preferred format and quality. Every
 * platform's player (ExoPlayer on Android, the Rust engine on desktop, VLC on iOS) handles
 * progressive, DASH and HLS streams, so nothing is ruled out up front.
 */
internal fun selectPreferredAudioStream(
    streams: List<AudioStream>,
    preferredFormat: AudioFormat,
    preferredQuality: AudioQuality): AudioStream? = streams.minWithOrNull(
    compareBy<AudioStream> { stream ->
        formatMismatchCount(stream, preferredFormat)
    }.thenBy { stream ->
        if (stream.matchesQualityType(preferredQuality)) 0 else 1
    }.thenBy { stream ->
        stream.qualityDistance(preferredQuality)
    }.thenBy { stream ->
        stream.channelDistance(preferredQuality)
    }
)

private fun formatMismatchCount(stream: AudioStream, preferredFormat: AudioFormat): Int =
    (if (stream.codec.equals(preferredFormat.codec, ignoreCase = true)) 0 else 1) +
        (if (stream.container.equals(preferredFormat.container, ignoreCase = true)) 0 else 1)

private fun AudioStream.matchesQualityType(preferredQuality: AudioQuality): Boolean = when (this) {
    is AudioStream.Lossy -> preferredQuality is AudioQuality.Lossy
    is AudioStream.Lossless -> preferredQuality is AudioQuality.Lossless
}

private fun AudioStream.qualityDistance(preferredQuality: AudioQuality): Long = when {
    this is AudioStream.Lossy && preferredQuality is AudioQuality.Lossy ->
        abs(bitrate.toLong() - preferredQuality.bitrate.toLong())

    this is AudioStream.Lossless && preferredQuality is AudioQuality.Lossless ->
        abs(sampleRate.toLong() - preferredQuality.sampleRate.toLong())

    else -> Long.MAX_VALUE
}

private fun AudioStream.channelDistance(preferredQuality: AudioQuality): Int = when {
    this is AudioStream.Lossless && preferredQuality is AudioQuality.Lossless ->
        abs(channels - preferredQuality.channels)

    else -> 0
}

internal fun AudioStream.describeForLog(): String = when (this) {
    is AudioStream.Lossy -> "lossy codec=$codec container=$container bitrate=$bitrate protocol=$protocol"
    is AudioStream.Lossless ->
        "lossless codec=$codec container=$container sampleRate=$sampleRate channels=$channels protocol=$protocol"
}

/**
 * Host plus the query params that identify a YouTube stream (itag, mime, clen = byte size, dur),
 * instead of the full signed URL.
 */
internal fun urlSummary(url: String): String = runCatching {
    val parsed = io.ktor.http.Url(url)
    val keys = listOf("itag", "mime", "clen", "dur")
    val params = keys.mapNotNull { key -> parsed.parameters[key]?.let { "$key=$it" } }
    "url=${parsed.host}${parsed.encodedPath.take(40)}" + if (params.isEmpty()) "" else " ${params.joinToString(" ")}"
}.getOrDefault("url=<unparseable ${url.substringBefore('?').take(60)}>")
