/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.plugin.AI_DJ_PLUGIN
import kotlinx.coroutines.flow.filterNotNull
import org.spotube.spotube.core.i18n.getStringArray
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import org.spotube.spotube.modules.settings.downloadFolderPath
import org.spotube.spotube.modules.downloads.DownloadedTracks
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.spotube.spotube.modules.search.SearchRepository
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.PlayerState
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.flow.collectLatest
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastFormat
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastChoices
import org.spotube.spotube.modules.settings.sections.streamingFormatPresets
import org.spotube.spotube.modules.settings.SettingsRepository
import org.spotube.spotube.core.server.StreamRequest
import org.spotube.spotube.core.server.StreamingUrlRepository
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.spottyfly.library.spottyFlyCollection
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.analysis.TrackAnalysisRepository
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import org.spotube.spotube.core.db.Database
import kotlinx.coroutines.launch
import org.spotube.spotube.core.network.HttpClientFactory
import org.spotube.spotube.core.server.CacheManager
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.spotube.spotube.modules.downloads.DownloadManager
import okio.Path.Companion.toPath
import io.ktor.client.plugins.HttpTimeout
import co.touchlab.kermit.Logger
import org.koin.dsl.module
import org.spotube.spotube.spottyfly.library.libraryOrder
import okio.FileSystem
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.spotube.spotube.modules.album.AlbumRepository
import org.spotube.spotube.modules.playlist.PlaylistRepository
import org.spotube.spotube.core.audioplayer.QueueCollectionEntry
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastPlatform
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastRelay
import org.spotube.spotube.spottyfly.cast.SpottyFlyDirectSpeakers
import org.spotube.spotube.core.paths.Paths

val spottyFlyModule = module {
    single(createdAtStart = true) {
        // In every log, so that a saved one says which build it came from.
        Logger.withTag("SpottyFly").also { it.i { "SpottyFly build $SPOTTYFLY_BUILD" } }
    }
    single(createdAtStart = true) {
        val shelves = SpottyFlyShelves("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath())
        val queue = get<AudioPlayerQueue>()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            queue.currentCollectionEntryFlow.collect { entry -> if (entry != null) shelves.played(entry) }
        }
        shelves
    }
    single {
        SpottyFlyRadio(get(), get(), get(), get(), CoroutineScope(SupervisorJob() + Dispatchers.Default), get())
    }
    single { SpottyFlyBrainzSignIn(get(), get(), get(), CoroutineScope(SupervisorJob() + Dispatchers.Default)) }
    single {
        val database = get<Database>()
        SpottyFlySuggestions(get(), get(), get(), get()) {
            database.pluginsDataStore.data.first().asMap().entries
                .any { it.key.name == "$BRAINZ_ID:lb_creds" && parseListener(it.value as? String ?: "") != null }
        }
    }
    single { SpottyFlyAbout(get<HttpClientFactory>().default) }
    single {
        val prefs = get<SpottyFlyPrefs>()
        val device = getOrNull<SpottyFlyDevice>()
        val queue = get<AudioPlayerQueue>()
        val episodes = get<SpottyFlyEpisodes>()
        SpottyFlyAutoDownload(
            get(), episodes,
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            allowed = { device?.isMetered() != true || prefs.mobileDownloads.value },
            playing = { queue.currentQueueEntryFlow.value?.url?.let(episodes::webAddress) },
            full = { get<SpottyFlySpace>().check() != null },
            background = getOrNull<SpottyFlyBackground>(),
            anyNetwork = prefs.mobileDownloads,
        )
    }
    single(createdAtStart = true) {
        SpottyFlyAudiobookshelf(
            // A chapter can be long, so only connecting is given a limit.
            get<HttpClientFactory>().create { install(HttpTimeout) { connectTimeoutMillis = 15_000 } },
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly/audiobookshelf.json".toPath(),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }
    single {
        val episodes = get<SpottyFlyEpisodes>()
        SpottyFlyBroadcast(
            get<HttpClientFactory>().default, "${get<Paths>().getApplicationDataDirPath()}/spottyfly/broadcast.json".toPath(),
            webAddress = episodes::webAddress,
            index = get(),
        )
    }
    single {
        SpottyFlyPodcastIndex(
            get<HttpClientFactory>().default, "${get<Paths>().getApplicationDataDirPath()}/spottyfly/podcastindex.json".toPath(),
        )
    }
    single {
        val prefs = get<SpottyFlyPrefs>()
        val device = getOrNull<SpottyFlyDevice>()
        val koin = this
        SpottyFlyEpisodes(
            // Episodes are long, so only connecting is given a limit.
            get<HttpClientFactory>().create { install(HttpTimeout) { connectTimeoutMillis = 15_000 } },
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly/episodes".toPath(),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            allowed = { device?.isMetered() != true || prefs.mobileDownloads.value },
            relayed = get<SpottyFlyAudiobookshelf>()::playAddress,
            unrelayed = get<SpottyFlyAudiobookshelf>()::chapterAddress,
            room = { koin.get<SpottyFlySpace>().check() == null },
            dismissed = { id, urls -> koin.get<SpottyFlyBroadcast>().skip(id, urls) },
        )
    }
    single {
        val prefs = get<SpottyFlyPrefs>()
        val speakers = get<SpottyFlySpeakers>()
        val player = get<AudioPlayerInterface>()
        val queue = get<AudioPlayerQueue>()
        SpottyFlyTuner(
            state = player.playerStateFlow,
            duck = player::setDuck,
            load = { queue.load(listOf(it), autoPlay = true) },
            current = { queue.currentQueueEntryFlow.value?.url },
            enabled = { prefs.tuningNoise.value },
            elsewhere = { speakers.state.value.activeSpeaker != null },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        )
    }
    single { SpottyFlyPrefs("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()) }
    single {
        val prefs = get<SpottyFlyPrefs>()
        val device = getOrNull<SpottyFlyDevice>()
        val files = get<DownloadedTracks>()
        val settings = get<SettingsRepository>()
        val paths = get<Paths>()
        val episodes = get<SpottyFlyEpisodes>()
        SpottyFlySpace(
            limit = { prefs.downloadSpace.value },
            // Music, podcasts and books together.
            used = { files.totalBytes() + episodes.bytes() },
            free = { device?.freeBytes(settings.userSettings.value.downloadFolderPath(paths)) },
        )
    }
    single {
        val prefs = get<SpottyFlyPrefs>()
        SpottyFlyShrink(getOrNull<SpottyFlyConverter>(), { prefs.levels.value[2] }, { prefs.lossless.value })
    }
    single(createdAtStart = true) {
        val dir = "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        SpottyFlyCovers.dir = dir / "covers"
        val index = SpottyFlyDownloadIndex(dir, get<DownloadManager>().downloadsFlow, scope)
        val network = get<NetworkMonitor>()
        val client = get<HttpClientFactory>().default
        // Also catches up on songs downloaded before covers were kept, once there's a connection.
        scope.launch {
            combine(index.tracks, network.status) { tracks, status -> tracks to status }.collect { (tracks, status) ->
                if (status == NetworkStatus.Online) SpottyFlyCovers.save(tracks, client)
            }
        }
        index
    }
    single {
        val factory = get<HttpClientFactory>()
        SpottyFlyTailnet(getOrNull<SpottyFlyTailnetEngine>()) { proxy ->
            factory.createProxied(proxy) { install(HttpTimeout) { connectTimeoutMillis = 4_000 } }
        }
    }
    single {
        val network = get<NetworkMonitor>()
        SpottyFlyHolyArrs(
            // Songs are long, so only connecting is given a limit.
            get<HttpClientFactory>().create { install(HttpTimeout) { connectTimeoutMillis = 4_000 } },
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath(),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            online = { network.isOnline },
            away = get(),
        )
    }
    single(createdAtStart = true) {
        val prefs = get<SpottyFlyPrefs>()
        val holyArrs = get<SpottyFlyHolyArrs>()
        val index = get<SpottyFlyDownloadIndex>()
        SpottyFlyUpgrader(
            AppUpgradePorts(this),
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath(),
            prefs.holyUpgrades,
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
        ).also {
            it.start(
                changes = listOf(index.tracks, get<AudioPlayerQueue>().currentQueueEntryFlow),
                again = listOf(
                    prefs.levels.map { it[2] }.distinctUntilChanged(), prefs.lossless, prefs.downloadSpace,
                    prefs.holyUpgrades, holyArrs.reachable, get<NetworkMonitor>().status,
                    // Something may have arrived.
                    holyArrs.wishes.map { wishes -> wishes.map { wish -> wish.id to (wish.stage to wish.held) } }
                        .distinctUntilChanged(),
                ),
            )
        }
    }
    single(createdAtStart = true) {
        SpottyFlyHolyArrsFeed(
            get(), get(), get(), get(), get<NetworkMonitor>().status,
            { get() }, { get() }, CoroutineScope(SupervisorJob() + Dispatchers.Default),
        ).also { it.start() }
    }
    single { SpottyFlyHistory("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()) }
    single { SpottyFlyHistoryRequest() }
    single { SpottyFlyBlend() }
    single {
        val scope = this
        val plugins = get<PluginManager>()
        val history = get<SpottyFlyHistory>()
        val favourites = get<SpottyFlyFavourites>()
        val downloads = get<SpottyFlyDownloadIndex>()
        val collection = get<SpottyFlyCollection>()
        val network = get<NetworkMonitor>()
        val player = get<AudioPlayerInterface>()
        val speakers = get<SpottyFlySpeakers>()
        fun online() = network.status.value == NetworkStatus.Online
        val ai = get<SpottyFlyAi>()
        fun noted(answer: AiAnswer) = answer.also {
            val health = scope.get<SpottyFlyHealth>()
            fun failed(why: String) = health.failed(AI_DJ_PLUGIN.id, HealthAspect.Server, why)
            when ((answer as? AiAnswer.Failed)?.problem) {
                null -> health.worked(AI_DJ_PLUGIN.id, HealthAspect.Server)
                AiProblem.Refused -> failed("The AI service refused the key")
                AiProblem.NoCredit -> failed("The account has no credit")
                AiProblem.Busy -> failed("429: the AI service is busy")
                AiProblem.Unreachable -> failed("The AI service is unreachable")
                AiProblem.NotSetUp, AiProblem.Unclear -> Unit
            }
        }
        SpottyFlyDj(
            ai = { ask -> noted(ai.ask(ask)) },
            // With no connection nothing is asked, and nothing is blamed.
            writer = { writing -> if (online()) noted(ai.write(writing)) else AiAnswer.Failed(AiProblem.NotSetUp) },
            find = { wanted ->
                val search = scope.get<SearchRepository>()
                suspend fun look(query: String) = matchSong(wanted, search.searchTracks(query).items.map { it.data })
                try {
                    // Some catalogues only search titles, so that is tried on its own too.
                    look("${wanted.title} ${wanted.artist}") ?: look(wanted.title)
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            },
            dir = "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath(),
            queue = get(),
            pool = {
                val library = collection.current()?.sources.orEmpty().flatMap { source ->
                    source.liked + source.playlists.flatMap { it.tracks } + source.albums.flatMap { it.tracks }
                }
                val all = djPool(history.history.value, favourites.tracks.value, library + downloads.tracks.value)
                // With no connection, only what is on the phone.
                if (online()) all else downloads.tracks.value.mapTo(HashSet()) { it.id }.let { here ->
                    all.filter { it.track.id in here }
                }
            },
            fresh = { seeds -> if (online()) scope.get<SpottyFlySuggestions>().like(seeds, 20) else emptyList() },
            playable = { track ->
                downloads.tracks.value.any { it.id == track.id } ||
                    scope.get<StreamingUrlRepository>().resolveStreamInfo(track) != null
            },
            pools = { DJ_POOLS.mapValues { getStringArray(it.value) } },
            voice = getOrNull(),
            packs = getOrNull(),
            duck = player::setDuck,
            elsewhere = { speakers.state.value.activeSpeaker != null },
            notChosen = { scope.get<SpottyFlyChoices>().skipNext() },
            tempos = {
                scope.get<TrackAnalysisRepository>().tempos().entries
                    .filter { it.key.startsWith("stream:") }.associate { it.key.removePrefix("stream:") to it.value }
            },
            blend = get(),
            playOrPause = {
                if (player.playerStateFlow.value == PlayerState.PLAYING) player.pause() else player.play()
            },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        )
    }
    single {
        SpottyFlyAi(get<HttpClientFactory>().default, "${get<Paths>().getApplicationDataDirPath()}/spottyfly/aidj.json".toPath())
    }
    single(createdAtStart = true) {
        val http = get<HttpClientFactory>().default
        val search = get<SearchRepository>()
        suspend fun look(wanted: Wanted, query: String) =
            matchSong(wanted, search.searchTracks(query).items.map { it.data })
        SpottyFlyOnAir(
            get<AudioPlayerQueue>().currentQueueEntryFlow,
            get<AudioPlayerInterface>().streamTextFlow,
            ask = { link -> runCatching { http.get(link) { header(HttpHeaders.UserAgent, "SpottyFly") }.bodyAsText() }.getOrNull() },
            // Some catalogues only search titles, so that is tried on its own too.
            find = { wanted -> look(wanted, "${wanted.title} ${wanted.artist}") ?: look(wanted, wanted.title) },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            playing = get<AudioPlayerInterface>().playerStateFlow.map { it == PlayerState.PLAYING },
        ).also { it.start() }
    }
    single(createdAtStart = true) {
        val player = get<AudioPlayerInterface>()
        val sources = get<SpottyFlySources>()
        SpottyFlyRecorder(
            get<AudioPlayerQueue>().currentQueueEntryFlow,
            get<SpottyFlyOnAir>().now,
            combine(player.playerStateFlow, get<SpottyFlySpeakers>().remote) { state, speaker ->
                speaker?.playing ?: (state == PlayerState.PLAYING)
            },
            get(),
            source = { id -> (sources.kept.value[id] ?: sources.copies.value[id])?.pluginId.orEmpty() },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        ).also { it.start() }
    }
    single {
        val sourceOf = get<SpottyFlySourceOf>()
        val scrobbler = get<org.spotube.spotube.modules.plugin.ScrobblePluginSource>()
        val listens = get<SpottyFlyListens>()
        SpottyFlyRadioKeeps(
            get(), get(),
            source = { sourceOf(it) },
            send = { listen ->
                val plugin = scrobbler.selectedScrobblePlugin.value
                if (plugin != null) listens.add(plugin.pluginId, listen)
                plugin != null
            },
            onAir = get(),
        )
    }
    single { SpottyFlyBackupServices(get()) }
    single {
        val network = get<NetworkMonitor>()
        SpottyFlyHealth(online = { network.isOnline })
    }
    single {
        SpottyFlyChecks(
            get(), get(), get<HttpClientFactory>().default, CoroutineScope(SupervisorJob() + Dispatchers.Default),
            get(), get(), get(), get(), get(), get(), get(),
        )
    }
    single(createdAtStart = true) {
        val network = get<NetworkMonitor>()
        SpottyFlyListens(
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly/unsent_listens.json".toPath(),
            online = { network.isOnline },
            status = network.status,
            plugin = get<org.spotube.spotube.modules.plugin.ScrobblePluginSource>().selectedScrobblePlugin,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        ).also { it.start() }
    }
    single {
        val database = get<Database>()
        val koin = this
        SpottyFlyForYou(
            get<HttpClientFactory>().default,
            { database.pluginsDataStore.data.first() },
            get(), get(), get(),
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly/foryou.json".toPath(),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            noted = { id, title ->
                koin.get<SpottyFlyChoices>().skipNext()
                koin.get<SpottyFlyPlayed>().note(Played(PlayedKind.Mix, id, title))
            },
        )
    }
    single(createdAtStart = true) {
        SpottyFlyPlaceKeeper(get(), get(), get(), get<SpottyFlySpeakers>().remote, CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { it.start() }
    }
    single(createdAtStart = true) {
        SpottyFlyListeningService(get(), get(), get(), CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { it.start() }
    }
    single<SpottyFlySleepExtras> { SpottyFlyPhoneSleepExtras(get()) }
    single(createdAtStart = true) { spottyFlyCollection() }
    single { SpottyFlySwitch(get(), get(), get(), get(), get(), CoroutineScope(SupervisorJob() + Dispatchers.Main), get()) }
    single(createdAtStart = true) {
        val network = get<NetworkMonitor>()
        val lyrics = SpottyFlyLyrics(
            get(), get(), get(),
            SpottyFlyLyricsStore("${get<Paths>().getApplicationDataDirPath()}/spottyfly/lyrics".toPath()),
        ) { network.isOnline }
        val index = get<SpottyFlyDownloadIndex>()
        // Words are saved for downloaded songs as covers are.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            combine(index.tracks, network.status) { tracks, status -> tracks to status }.collectLatest { (tracks, status) ->
                if (status == NetworkStatus.Online) lyrics.keep(tracks)
            }
        }
        lyrics
    }
    single {
        val prefs = get<SpottyFlyPrefs>()
        val extras = get<SpottyFlyBackupServices>()
        val network = get<NetworkMonitor>()
        val device = getOrNull<SpottyFlyDevice>()
        val holyArrs = get<SpottyFlyHolyArrs>()
        val health = get<SpottyFlyHealth>()
        SpottyFlySources(
            heard = { id, ok ->
                if (ok) health.worked(id, HealthAspect.Playback)
                else health.failed(id, HealthAspect.Playback, "A song couldn't be played")
            },
            saved = { prefs.sources.value },
            backups = { prefs.backupSources.value },
            services = extras::get,
            levelFor = { download ->
                val (wifi, mobile, downloads) = prefs.levels.value
                if (download) downloads else if (device?.isMetered() == true) mobile else wifi
            },
            mayRefetch = { network.status.value == NetworkStatus.Online && device?.isMetered() != true },
            holyArrs = { holyArrs.account.value.ready },
            dir = "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath(),
            offline = { !network.isOnline },
        ).also { sources ->
            sources.lossless = { prefs.lossless.value }
            val cache = get<CacheManager>()
            CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { cache.committed.collect(sources::stored) }
            val marker = "${get<Paths>().getApplicationDataDirPath()}/spottyfly/checked_matches".toPath()
            val plugins = get<org.spotube.spotube.modules.plugin.PluginManager>()
            CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
                val main = plugins.selectedAudioPlugin.filterNotNull().first()
                forgetUncheckedSongs(marker, sources.copies.value, main.pluginId, cache::invalidateCacheEntry)
            }
            // Audio kept from SoundCloud may be anyone's upload: it goes when the stricter rule starts, or restarts.
            val strict = "${get<Paths>().getApplicationDataDirPath()}/spottyfly/soundcloud_checked".toPath()
            CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
                prefs.soundCloudArtistsOnly.collect { on ->
                    forgetSoundCloudSongs(strict, on, sources.copies.value) { id ->
                        cache.invalidateCacheEntry(id)
                        get<StreamingUrlRepository>().invalidateCachedStreamUrl(id)
                    }
                }
            }
        }
    }
    single {
        val prefs = get<SpottyFlyPrefs>()
        val queue = get<AudioPlayerQueue>()
        val streams = get<StreamingUrlRepository>()
        val settings = get<SettingsRepository>()
        SpottyFlySpeakers(
            SpottyFlyMusicAssistant(get<HttpClientFactory>().default) { prefs.musicAssistant.value },
            get<SpottyFlyBroadcast>().let { broadcast ->
                val episodes = get<SpottyFlyEpisodes>()
                val shelf = get<SpottyFlyAudiobookshelf>()
                AppPhonePlayer(
                    get(), get(), leftAt = { url -> broadcast.place(url)?.takeIf { !it.finished }?.positionMs ?: 0 },
                    // A chapter from the listener's own server is cast by way of this phone, which signs in for it.
                    webAddress = { address -> episodes.webAddress(address).let { shelf.playAddress(it) ?: it } },
                )
            },
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            direct = getOrNull<SpottyFlyCastPlatform>()?.let { platform ->
                // Songs are long, so only connecting is given a limit.
                val client = get<HttpClientFactory>().create { install(HttpTimeout) { connectTimeoutMillis = 10_000 } }
                SpottyFlyDirectSpeakers(
                    platform, SpottyFlyCastRelay(client), CoroutineScope(SupervisorJob() + Dispatchers.Default),
                    plainCopy = { source -> plainCopy(source, queue, streams, settings) },
                    wholeFiles = platform.wholeFiles(client),
                    choices = object : SpottyFlyCastChoices {
                        override fun get(player: String) =
                            SpottyFlyCastFormat.entries.firstOrNull { it.name == prefs.castFormat(player) }
                        override fun set(player: String, format: SpottyFlyCastFormat) =
                            prefs.setCastFormat(player, format.name)
                        override fun level(player: String) = prefs.castFormat("volume:$player")?.toIntOrNull()
                        override fun setLevel(player: String, level: Int) =
                            prefs.setCastFormat("volume:$player", level.toString())
                    },
                )
            },
            assistantReady = { prefs.musicAssistant.value.let { it.first.isNotBlank() && it.second.isNotBlank() } },
        )
    }
    single {
        SpottyFlyUpdater(
            get<HttpClientFactory>().default,
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly/update".toPath(),
        )
    }
    single(createdAtStart = true) {
        // Liked Songs is now this phone's own list, empty to start with: a download switch that was
        // on for it moves to the accounts' likes, so that nothing already downloaded is deleted.
        val first = get<SpottyFlyFavourites>().isNew
        SpottyFlyDownloader(
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath(),
            AppDownloadPorts(this),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
        ).also {
            if (first) it.likedSongsBecomeAccountLikes()
            it.start()
        }
    }
    single { SpottyFlyFavourites("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()) }
    single { SpottyFlyPlaylists("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()) }
    single(createdAtStart = true) {
        val scope = this
        SpottyFlySync(
            get(),
            PluginSyncService(
                get(), get(), { scope.get<org.spotube.spotube.modules.library.LibraryRepository>() }, get(),
            ),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
        ).also { it.start() }
    }
    single {
        val collection = get<org.spotube.spotube.spottyfly.library.SpottyFlyCollection>()
        val plugins = get<org.spotube.spotube.modules.plugin.PluginManager>()
        SpottyFlySourceOf({ collection.current() }, { plugins.selectedMetadataPlugin.value?.pluginId })
    }
    single {
        val prefs = get<SpottyFlyPrefs>()
        val data = get<Paths>().getApplicationDataDirPath()
        val forYouFile = "$data/spottyfly/foryou.json".toPath()
        SpottyFlyHomeStore("$data/spottyfly".toPath(), FileSystem.SYSTEM) {
            // What was on Home before it could be arranged is carried over, once.
            val mine = runCatching { FileSystem.SYSTEM.read(forYouFile) { readUtf8() } }.getOrDefault("")
            HomeLayout(
                categories = prefs.homeCategories.value.map { it.second },
                hidden = if (onlyMixes(mine)) setOf(HOME_SUGGESTIONS) else emptySet(),
            )
        }
    }
    single(createdAtStart = true) {
        val shelves = get<SpottyFlyShelves>()
        SpottyFlyPlayed("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()) { shelves.state.value.recents }
    }
    single {
        val played = get<SpottyFlyPlayed>()
        val shelves = get<SpottyFlyShelves>()
        val own = get<SpottyFlyPlaylists>()
        val koin = this
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        SpottyFlyChoices(
            played,
            list = { entry -> listPlayed(entry, shelves, own, { koin.get() }, { koin.get() }) },
            station = ::isLiveRadio,
            origin = { url -> koin.get<SpottyFlyBroadcast>().originOf(url) },
            launch = { block -> scope.launch { block() } },
        )
    }
    single {
        val plugins = get<PluginManager>()
        val services = get<SpottyFlyBackupServices>()
        SpottyFlyForeign(
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath(),
            selected = { plugins.selectedMetadataPlugin.value?.pluginId },
            start = { id ->
                (plugins.state.value as? PluginManagerStates.Data)?.plugins?.firstOrNull { it.id == id }
                    ?.let { services.one(it) }
            },
        )
    }
    single {
        val plugins = get<PluginManager>()
        SpottyFlyHomeSources(
            sources = spottyFlyServices(),
            call = { block -> plugins.withScope { block() } },
            foreign = get(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }
    single {
        val plugins = get<PluginManager>()
        val collection = get<SpottyFlyCollection>()
        SpottyFlySearcher(
            sources = spottyFlyServices(),
            call = { block -> plugins.withScope { block() } },
            library = { collection.current() },
            foreign = get(),
            // One thread of its own, as each service's answer is added to the same list.
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
        )
    }
    single { SpottyFlyProfile("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()) }
    single { SpottyFlySourcePictures("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()) }
}

/** The music services that are switched on, best first, started. */
private fun org.koin.core.scope.Scope.spottyFlyServices(): suspend () -> List<org.spotube.spotube.core.zipline.PluginService> {
    val plugins = get<PluginManager>()
    val services = get<SpottyFlyBackupServices>()
    val prefs = get<SpottyFlyPrefs>()
    return {
        val state = plugins.state.value as? PluginManagerStates.Data
        val selected = plugins.selectedMetadataPlugin.value
        if (state == null) listOfNotNull(selected) else {
            val installed = state.on.filter { PluginAbility.METADATA in it.abilities }
            libraryOrder(selected?.pluginId, prefs.librarySources.value, installed.mapTo(HashSet()) { it.id })
                .mapNotNull { id ->
                    // The one being browsed is already running.
                    selected?.takeIf { it.pluginId == id }
                        ?: installed.firstOrNull { it.id == id }?.let { services.one(it) }
                }
        }
    }
}

/** The upstream address of the queued song behind [source], in a format nearly every player takes. */
private suspend fun plainCopy(
    source: String,
    queue: AudioPlayerQueue,
    streams: StreamingUrlRepository,
    settings: SettingsRepository,
): String? {
    val track = queue.queueFlow.value.filterIsInstance<QueueEntry.StreamingTrack>()
        .firstOrNull { source.endsWith("/stream/${it.track.id}") }?.track ?: return null
    val request = StreamRequest(
        format = streamingFormatPresets.first { it.container == "mp4" },
        quality = settings.userSettings.value.streamingMusicQuality,
        progressiveOnly = true,
        containers = setOf("mp4", "m4a", "aac", "mp3", "mpeg", "flac", "wav"),
    )
    // A source now and then comes back empty once and answers the next time.
    return (streams.resolveStreamInfo(track, request = request)
        ?: streams.resolveStreamInfo(track, request = request))?.url
}

/** Whether "only my mixes" was chosen on the old Home. */
internal fun onlyMixes(forYouSaved: String): Boolean =
    Regex("\"hideShared\"\\s*:\\s*true").containsMatchIn(forYouSaved) && "\"listener\"" in forYouSaved

/** The name and picture of a list that was just put in the queue. */
private suspend fun listPlayed(
    entry: QueueCollectionEntry,
    shelves: SpottyFlyShelves,
    own: SpottyFlyPlaylists,
    playlists: () -> PlaylistRepository,
    albums: () -> AlbumRepository,
): SpottyFlyItem? {
    val id = when (entry) {
        QueueCollectionEntry.SavedTracks -> return SpottyFlyItem(SpottyFlyItemKind.Liked, "")
        is QueueCollectionEntry.Playlist -> entry.id
        is QueueCollectionEntry.Album -> entry.id
    }
    val album = entry is QueueCollectionEntry.Album
    own.find(id)?.let {
        val playlist = it.asPlaylist(own, null)
        return SpottyFlyItem(SpottyFlyItemKind.Playlist, id, playlist.title, playlist.thumbnails.firstOrNull()?.url.orEmpty())
    }
    val state = shelves.state.value
    (state.seen + state.recents).firstOrNull { it.id == id && it.title.isNotBlank() }?.let { return it }
    return runCatchingNotCancelled {
        if (album) albums().getAlbumInfo(id)?.first?.let {
            SpottyFlyItem(SpottyFlyItemKind.Album, id, it.title, it.thumbnails.firstOrNull()?.url.orEmpty())
        } else playlists().getPlaylistInfo(id)?.first?.let {
            SpottyFlyItem(SpottyFlyItemKind.Playlist, id, it.title, it.thumbnails.firstOrNull()?.url.orEmpty())
        }
    }
}
