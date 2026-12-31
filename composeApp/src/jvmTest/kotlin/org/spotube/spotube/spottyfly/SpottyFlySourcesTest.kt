package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioSource
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioStream
import org.spotube.plugin_interfaces.plugin_apis.audio.StreamProtocol
import org.spotube.spotube.core.server.FakeAudioAPI
import org.spotube.spotube.core.server.FakeAudioPluginService
import org.spotube.spotube.core.server.FakeAudioPluginSource
import org.spotube.spotube.core.server.FakeStreamingAudioPlayerQueue
import org.spotube.spotube.core.server.FakeTrackSourceRepository
import org.spotube.spotube.core.server.FakeUserSettingsSource
import org.spotube.spotube.core.server.StreamRequest
import org.spotube.spotube.core.server.StreamingUrlRepository
import org.spotube.spotube.core.ui.component.previewTracks
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpottyFlySourcesTest {
    private val track = previewTracks().first()

    private fun lossy(url: String, kbps: Int, container: String = "webm") =
        AudioStream.Lossy(url = url, codec = "opus", bitrate = kbps * 1000, container = container)
    private fun flac(url: String, rate: Int = 44_100) =
        AudioStream.Lossless(url = url, codec = "flac", container = "flac", sampleRate = rate, channels = 2)

    private fun source(name: String, vararg streams: AudioStream) = FakeAudioPluginService(
        name,
        FakeAudioAPI(onGetStreamsByTrack = {
            listOf(AudioSource.Streamed(name, "t", "a", null, emptyList(), null, 1f, streams.toList()))
        }),
    )

    private var level = SpottyFlyLevel.High
    private var refetch = true

    private fun sources(vararg others: FakeAudioPluginService) = SpottyFlySources(
        saved = { null },
        backups = { others.map { it.pluginId } },
        services = { ids -> ids.map { id -> others.first { it.pluginId == id } } },
        levelFor = { level },
        mayRefetch = { refetch },
    )

    private suspend fun url(sources: SpottyFlySources, main: FakeAudioPluginService) = StreamingUrlRepository(
        pluginManager = FakeAudioPluginSource(main),
        audioPlayerQueue = FakeStreamingAudioPlayerQueue(),
        matchedTracksRepository = FakeTrackSourceRepository(),
        settingsRepository = FakeUserSettingsSource(),
        sources = sources,
    ).resolveStreamInfo(track)?.url

    @BeforeTest
    fun setup() {
        startKoin { modules(module { factory { (tag: String?) -> Logger.withTag(tag ?: "test") } }) }
    }

    @AfterTest
    fun teardown() = stopKoin()

    @Test
    fun aLaterSourceWithTheQualityBeatsAnEarlierOneWithout() = runTest {
        val first = source("first", lossy("first128", 128))
        val second = source("second", lossy("second256", 256), lossy("second96", 96))
        assertEquals("second256", url(sources(second), first))
    }

    private fun slow(millis: Long, name: String, vararg streams: AudioStream) = FakeAudioPluginService(
        name,
        FakeAudioAPI(onGetStreamsByTrack = {
            delay(millis)
            listOf(AudioSource.Streamed(name, "t", "a", null, emptyList(), null, 1f, streams.toList()))
        }),
    )

    @Test
    fun aSlowSourceIsNotWaitedForOnceThereIsSomethingToPlay() = runTest {
        val first = source("first", lossy("first128", 128))
        assertEquals("first128", url(sources(slow(18_000, "second", lossy("second256", 256))), first))
    }

    @Test
    fun aPromptBetterCopyIsStillTaken() = runTest {
        val first = source("first", lossy("first128", 128))
        assertEquals("second256", url(sources(slow(1_000, "second", lossy("second256", 256))), first))
    }

    @Test
    fun withNothingToPlayASlowSourceIsWaitedFor() = runTest {
        val first = FakeAudioPluginService("first", FakeAudioAPI(onGetStreamsByTrack = { emptyList() }))
        assertEquals("second256", url(sources(slow(18_000, "second", lossy("second256", 256))), first))
    }

    @Test
    fun aStationWithNoArtistIsNeverSwappedForSomethingOfTheSameName() = runTest {
        val station = track.copy(id = "abcdefghijk", artists = emptyList())
        val lookalike = source("lookalike", lossy("other", 256))
        suspend fun play(main: FakeAudioPluginService) = StreamingUrlRepository(
            pluginManager = FakeAudioPluginSource(main),
            audioPlayerQueue = FakeStreamingAudioPlayerQueue(),
            matchedTracksRepository = FakeTrackSourceRepository(),
            settingsRepository = FakeUserSettingsSource(),
            sources = sources(),
        ).resolveStreamInfo(station)?.url
        assertEquals(null, play(lookalike))
        assertEquals("real", play(source("abcdefghijk", lossy("real", 128))))
    }

    @Test
    fun theOrderDecidesBetweenSourcesThatBothMeetIt() = runTest {
        var asked = 0
        val first = source("first", lossy("first256", 256))
        val second = FakeAudioPluginService("second", FakeAudioAPI(onGetStreamsByTrack = { asked++; emptyList() }))
        assertEquals("first256", url(sources(second), first))
        assertEquals(0, asked)
    }

    @Test
    fun withNothingAtTheLevelTheBestBelowIsUsedAndBiggerIsLast() = runTest {
        val flacOnly = source("flac", flac("big"))
        val low = source("low", lossy("low96", 96), lossy("low160", 160))
        val lower = source("lower", lossy("other192", 192))
        // The order of the sources comes before how far below they are.
        assertEquals("low160", url(sources(low, lower), flacOnly))
        assertEquals("big", url(sources(), flacOnly))
    }

    @Test
    fun losslessTakesCdQualityFromWhicheverSourceHasIt() = runTest {
        level = SpottyFlyLevel.Lossless
        val first = source("first", lossy("first320", 320))
        val second = source("second", flac("hires", 192_000), flac("cd"))
        assertEquals("cd", url(sources(second), first))
        assertEquals("first320", url(sources(), first))
    }

    @Test
    fun dataSaverAvoidsLargerCopies() = runTest {
        level = SpottyFlyLevel.DataSaver
        val first = source("first", lossy("big", 256), lossy("tiny", 48), lossy("saver", 128))
        assertEquals("saver", url(sources(), first))
    }

    @Test
    fun aRefusedSourceGivesWayToAnother() = runTest {
        val first = source("first", lossy("first", 256))
        val second = source("second", lossy("second", 256))
        val sources = sources(second)
        assertEquals("first", url(sources, first))
        sources.failed(track.id)
        assertEquals("second", url(sources, first))
    }

    @Test
    fun aHandPickedVersionStaysOnTheMainSource() = runTest {
        val first = source("first", lossy("mine", 128))
        val second = source("second", lossy("better", 256))
        val sources = sources(second)
        sources.pin(track.id)
        assertEquals("mine", url(sources, first))
    }

    @Test
    fun cachedSongsAreFetchedAgainOnlyForBetterQualityAndOnAFreeConnection() = runTest {
        val sources = sources()
        assertEquals(false, sources.isCachedBelow("old"))
        level = SpottyFlyLevel.Lossless
        assertEquals(true, sources.isCachedBelow("old"))
        url(sources, source("first", flac("cd")))
        sources.stored(track.id)
        assertEquals(false, sources.isCachedBelow(track.id))
        refetch = false
        assertEquals(false, sources.isCachedBelow("old"))
    }

    @Test
    fun bitratesInKilobitsAreUnderstood() {
        val small = AudioStream.Lossy(url = "u", codec = "mp3", bitrate = 256, container = "mp3")
        assertEquals(0, spottyFlyRank(small, SpottyFlyLevel.High).tier)
        // For downloads, a file type that keeps its tags wins between copies of about the same size.
        val picked = spottyFlyPick(listOf(lossy("webm", 160), lossy("m4a", 128, "mp4")), SpottyFlyLevel.High, "mp4")
        assertEquals("m4a", picked?.first?.url)
    }

    private fun silent(name: String) = FakeAudioPluginService(
        name,
        FakeAudioAPI(onGetStreamsByTrack = { kotlinx.coroutines.awaitCancellation() }),
    )

    @Test
    fun aSilentFirstSourceDoesNotHoldUpTheNext() = runTest {
        val second = source("second", lossy("second256", 256))
        assertEquals("second256", url(sources(second), silent("first")))
        assertTrue(testScheduler.currentTime < 7_000, "took ${testScheduler.currentTime}")
    }

    @Test
    fun aSilentSourceInTheMiddleDoesNotHoldUpTheLast() = runTest {
        val silent = silent("second")
        val third = source("third", lossy("third256", 256))
        assertEquals("third256", url(sources(silent, third), source("first")))
        assertTrue(testScheduler.currentTime < 7_000, "took ${testScheduler.currentTime}")
    }

    @Test
    fun aSlowFirstSourceWithAMatchStillWinsIfNothingElseHasTheSong() = runTest {
        val first = FakeAudioPluginService("first", FakeAudioAPI(onGetStreamsByTrack = {
            delay(12_000)
            listOf(AudioSource.Streamed("first", "t", "a", null, emptyList(), null, 1f, listOf(lossy("late", 256))))
        }))
        assertEquals("late", url(sources(source("second")), first))
    }

    @Test
    fun playingADownloadKeepsWhichSourceLastSuppliedTheSong() {
        val sources = sources()
        sources.supplying(track.id, SpottyFlyCopy("first", 128, "opus"))
        sources.playingDownload(track.id)
        assertEquals("first", sources.copies.value[track.id]?.pluginId)
        assertEquals(setOf(track.id), sources.fromDownload.value)
        // Streamed again: no longer from the download.
        sources.supplying(track.id, SpottyFlyCopy("second", 96, "opus"))
        assertEquals(emptySet(), sources.fromDownload.value)
    }

    @Test
    fun theSourceTheListenerChoseWinsOverABetterOne() = runTest {
        val second = source("second", lossy("second96", 96))
        val sources = sources(second)
        sources.use(track.id, "second")
        assertEquals("second96", url(sources, source("first", lossy("first256", 256))))
        assertEquals(SpottyFlyCopy("second", 96, "opus"), sources.copies.value[track.id])
    }

    @Test
    fun aDownloadNotesWhatItWasFetchedFrom() = runTest {
        val sources = sources()
        val repository = StreamingUrlRepository(
            pluginManager = FakeAudioPluginSource(source("first", lossy("first128", 128))),
            audioPlayerQueue = FakeStreamingAudioPlayerQueue(),
            matchedTracksRepository = FakeTrackSourceRepository(),
            settingsRepository = FakeUserSettingsSource(),
            sources = sources,
        )
        val settings = FakeUserSettingsSource().userSettings.value
        val request = StreamRequest(settings.downloadMusicFormat, settings.downloadMusicQuality, progressiveOnly = false)

        repository.resolveStreamInfo(track, request = request)
        assertEquals(null, sources.kept.value[track.id])
        repository.resolveStreamInfo(track, request = request.copy(keep = true))
        assertEquals(SpottyFlyCopy("first", 128, "opus"), sources.kept.value[track.id])
    }

    @Test
    fun aDownloadThatWasRefusedIsAskedOfTheNextSource() = runTest {
        val second = source("second", lossy("second256", 256))
        val repository = StreamingUrlRepository(
            pluginManager = FakeAudioPluginSource(source("first", lossy("first256", 256))),
            audioPlayerQueue = FakeStreamingAudioPlayerQueue(),
            matchedTracksRepository = FakeTrackSourceRepository(),
            settingsRepository = FakeUserSettingsSource(),
            sources = sources(second),
        )
        val settings = FakeUserSettingsSource().userSettings.value
        val request = StreamRequest(settings.downloadMusicFormat, settings.downloadMusicQuality, progressiveOnly = false)

        assertEquals("first256", repository.resolveStreamInfo(track, request = request)?.url)
        assertEquals("first", repository.sourceOf(track.id))
        repository.sourceFailed(track.id)
        assertEquals("second256", repository.resolveStreamInfo(track, request = request)?.url)
        assertEquals("second", repository.sourceOf(track.id))
    }

    @Test
    fun aDownloadTakesASongInPiecesWhenThatIsAllThereIs() = runTest {
        val inPieces = AudioStream.Lossy(
            url = "pieces.m3u8", codec = "mp3", bitrate = 256_000, container = "mp3", protocol = StreamProtocol.HLS,
        )
        val repository = StreamingUrlRepository(
            pluginManager = FakeAudioPluginSource(source("first", inPieces)),
            audioPlayerQueue = FakeStreamingAudioPlayerQueue(),
            matchedTracksRepository = FakeTrackSourceRepository(),
            settingsRepository = FakeUserSettingsSource(),
            sources = sources(),
        )
        val settings = FakeUserSettingsSource().userSettings.value
        val request = StreamRequest(settings.downloadMusicFormat, settings.downloadMusicQuality, progressiveOnly = true)

        assertEquals(null, repository.resolveStreamInfo(track, request = request))
        assertEquals(StreamProtocol.HLS, repository.resolveStreamInfo(track, request = request.copy(pieces = true))?.protocol)
    }

    @Test
    fun aChosenSourceWithoutTheSongFallsBack() = runTest {
        val gone = FakeAudioPluginService("second", FakeAudioAPI(onGetStreamsByTrack = { emptyList() }))
        val sources = sources(gone)
        sources.use(track.id, "second")
        assertEquals("first256", url(sources, source("first", lossy("first256", 256))))
    }

    /** A song the listener's own HolyArrs holds, or doesn't, beside [others]. */
    private inner class WithHolyArrs(
        private val main: FakeAudioPluginService, vararg others: FakeAudioPluginService,
        saved: List<SpottyFlySource>? = null,
    ) {
        var held: SpottyFlyCopy? = null
        val sources = SpottyFlySources(
            saved = { saved }, backups = { others.map { it.pluginId } },
            services = { ids -> ids.map { id -> others.first { it.pluginId == id } } },
            levelFor = { level }, holyArrs = { true },
        )

        suspend fun url() = StreamingUrlRepository(
            pluginManager = FakeAudioPluginSource(main),
            audioPlayerQueue = FakeStreamingAudioPlayerQueue(),
            matchedTracksRepository = FakeTrackSourceRepository(),
            settingsRepository = FakeUserSettingsSource(),
            sources = sources,
            owned = { held?.let { SpottyFlyOwnedSong("own", it, "flac") } },
        ).resolveStreamInfo(track)?.url
    }

    private val ownFlac = SpottyFlyCopy(HOLYARRS_ID, null, "flac")
    private val ownSmall = SpottyFlyCopy(HOLYARRS_ID, 192, "mp3")

    @Test
    fun aSongTheListenerOwnsIsUsedWhateverItsFile() = runTest {
        var asked = 0
        val holy = WithHolyArrs(FakeAudioPluginService("main", FakeAudioAPI(onGetStreamsByTrack = { asked++; emptyList() })))
        for (wanted in listOf(SpottyFlyLevel.High, SpottyFlyLevel.Lossless)) for (file in listOf(ownFlac, ownSmall)) {
            level = wanted
            holy.held = file
            assertEquals("own", holy.url())
        }
        assertEquals(0, asked)
        assertEquals(HOLYARRS_ID, holy.sources.copies.value[track.id]?.pluginId)
    }

    @Test
    fun aSongThatHasSinceComeToHolyArrsIsTakenFromThere() = runTest {
        val holy = WithHolyArrs(source("main", lossy("main256", 256)))
        assertEquals("main256", holy.url())
        assertEquals(SpottyFlyOutcome.Nothing, holy.sources.tried.value[track.id]?.first()?.outcome)
        holy.held = ownFlac
        assertEquals("own", holy.url())
    }

    @Test
    fun dataSaverUsesALargeOwnFileOnlyWhenNobodyElseHasTheSong() = runTest {
        level = SpottyFlyLevel.DataSaver
        val holy = WithHolyArrs(slow(12_000, "main", lossy("main128", 128)))
        holy.held = ownFlac
        assertEquals("main128", holy.url())
        val alone = WithHolyArrs(FakeAudioPluginService("main", FakeAudioAPI(onGetStreamsByTrack = { emptyList() })))
        alone.held = ownFlac
        assertEquals("own", alone.url())
    }

    @Test
    fun holyArrsIsAskedWhereTheListenerPutIt() = runTest {
        val main = source("main", lossy("main256", 256))
        fun saved(on: Boolean) = listOf(SpottyFlySource("main", true), SpottyFlySource(HOLYARRS_ID, on))
        assertEquals("main256", WithHolyArrs(main, saved = saved(true)).also { it.held = ownFlac }.url())
        val gone = FakeAudioPluginService("main", FakeAudioAPI(onGetStreamsByTrack = { emptyList() }))
        assertEquals("own", WithHolyArrs(gone, saved = saved(true)).also { it.held = ownFlac }.url())
        assertEquals(null, WithHolyArrs(gone, saved = saved(false)).also { it.held = ownFlac }.url())
    }

    @Test
    fun aSongFromItsOwnListIsAskedOfHolyArrsFirstWhereverItIs() = runTest {
        val main = source("main", lossy("main256", 256))
        fun ids(on: Boolean) = listOf(SpottyFlySource("main", true), SpottyFlySource(HOLYARRS_ID, on))
        suspend fun asked(id: String, on: Boolean) =
            WithHolyArrs(main, saved = ids(on)).sources.candidates(id, main).map { it.id }
        assertEquals(listOf("main", HOLYARRS_ID), asked("other", true))
        assertEquals(listOf(HOLYARRS_ID, "main"), asked("$HOLYARRS_ID:song:1:1:1:1", true))
        assertEquals(listOf("main"), asked("$HOLYARRS_ID:song:1:1:1:1", false))
    }

    @Test
    fun holyArrsKeepsItsPlaceAmongThePlugins() {
        val plugins = listOf("c", "a", "b").map { SpottyFlySource(it, true) }
        fun ids(saved: List<SpottyFlySource>?, first: Boolean) = placeHolyArrs(plugins, saved, first).map { it.id }
        assertEquals(listOf(HOLYARRS_ID, "c", "a", "b"), ids(null, true))
        assertEquals(SpottyFlySource(HOLYARRS_ID, false), placeHolyArrs(plugins, null, false).last())
        // One that is no longer installed doesn't count towards its place.
        val saved = listOf("gone", "a", HOLYARRS_ID, "b", "c").map { SpottyFlySource(it, true) }
        assertEquals(listOf("c", HOLYARRS_ID, "a", "b"), ids(saved, true))
    }
}
