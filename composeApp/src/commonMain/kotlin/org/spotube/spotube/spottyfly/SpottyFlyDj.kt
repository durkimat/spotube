/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import co.touchlab.kermit.Logger
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry

/** The phone reading the DJ's lines aloud. */
interface SpottyFlyVoice {
    /** Returns once it has been said; false when the phone couldn't. */
    suspend fun say(text: String, style: SpottyFlyVoiceStyle): Boolean
    fun stop()
    /** Lets go of anything large held ready while the DJ was on. */
    fun rest() {}
}

/**
 * How a line is to sound: the accent asked for where the phone has it, [variant] to pick among voices, pitch and
 * speed, what each sentence in turn multiplies both by, and whether it moves from ear to ear.
 */
data class SpottyFlyVoiceStyle(
    val country: String, val variant: Int, val pitch: Float, val speed: Float, val swing: List<Float>, val drifts: Boolean,
    /** How much faster than spoken it is played, as a tape would be: that shrinks the speaker, and buzzes. */
    val windUp: Float = 1f,
    /** Song and artist names that may be in the line. */
    val names: List<String> = emptyList(),
    /** The DJ's own downloaded voice, used instead of the phone's once it is there. */
    val own: OwnVoice? = null,
)

/** Seconds that songs blend into each other for while the DJ is on; 0 when it is off. */
class SpottyFlyBlend {
    val seconds = MutableStateFlow(0)
}

private const val BLEND_SECONDS = 6
/** How long into a blend the DJ waits, so as not to talk over the song going out. */
private val AFTER_BLEND = 4.seconds

/** How loud the music stays under the DJ. */
private const val UNDER = 0.18f

internal data class DjState(
    val on: Boolean = false,
    /** The DJ has said hello and is waiting to hear what is wanted; nothing of its own is playing yet. */
    val greeting: Boolean = false,
    val busy: Boolean = false,
    val character: DjCharacter = DjCharacter.Fly,
    /** Whether the DJ's studio is on the screen. */
    val open: Boolean = false,
    val mood: DjMood? = null,
    val talking: Boolean = false,
    val brief: Boolean = false,
    /** Whether the DJ may drop in on other screens. */
    val visits: Boolean = true,
    val theme: DjTheme? = null,
    /** Which song of the run is playing, from 1, and how many it has; 0 before it is known. */
    val at: Int = 0,
    val of: Int = 0,
    val line: String = "",
    /** There is too little to make a run from. */
    val tooFew: Boolean = false,
    /** Runs were made, but nothing in them could be played. */
    val stuck: Boolean = false,
    /** The line is shown but wasn't said: no voice, or the sound is on a speaker the voice can't reach. */
    val silent: Boolean = false,
    /** A request is being thought about. */
    val asking: Boolean = false,
    /** Why the last request came to nothing. */
    val askProblem: AiProblem? = null,
    /** The last request's songs couldn't be found. */
    val askEmpty: Boolean = false,
)

@Serializable
private data class DjKept(
    val character: String = "", val brief: Boolean = false, val used: List<String> = emptyList(),
    /** Songs the listener said never to play. */
    val banned: List<String> = emptyList(),
    /** Set since The Fly became the resident: a choice made before then is dropped. */
    val resident: Boolean = false,
    val visits: Boolean = true,
    /** The written lines last said. */
    val recent: List<String> = emptyList(),
)

private val CHECK_TIMEOUT = 20.seconds
/** How many of a request's songs are looked for at once, so the first can start while the rest are found. */
private const val AT_ONCE = 4
/** How many of the listener's songs a request takes with it. */
private const val FAVOURITES_SENT = 60

/** A spread of what the listener likes: liked and most played first, then others to show the range. */
internal fun djFavourites(pool: List<DjSong>, random: Random): List<String> {
    val known = pool.filter { it.liked || it.plays > 0 }.shuffled(random).sortedByDescending { it.plays }
    val chosen = (known.take(FAVOURITES_SENT * 2 / 3) + pool.shuffled(random)).distinctBy { it.track.id }
    return chosen.take(FAVOURITES_SENT).map { song ->
        "${song.track.artists.firstOrNull()?.name.orEmpty()} - ${spokenTitle(song.track.title)}"
    }
}
private const val TRIES = 4
/** How many of a request's songs are remembered, so that asking for more doesn't bring them again. */
private const val ASKED_REMEMBERED = 60

/** Those of [songs] that can be played, asked all at once; one that takes too long counts as one that can't. */
internal suspend fun playableOf(songs: List<DjSong>, playable: suspend (MetadataTrack) -> Boolean): List<DjSong> =
    coroutineScope {
        songs.map { song ->
            async {
                song.takeIf {
                    try {
                        withTimeoutOrNull(CHECK_TIMEOUT) { playable(it.track) } == true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        false
                    }
                }
            }
        }.awaitAll().filterNotNull()
    }

private class Planned(val run: DjRun, var announced: Boolean = false)

/**
 * A disc jockey made on the phone: it chooses runs of songs around an idea, puts them in the queue and says a few
 * words as each run starts. Nothing is sent anywhere.
 */
internal class SpottyFlyDj(
    dir: Path,
    private val queue: AudioPlayerQueue,
    private val pool: suspend () -> List<DjSong>,
    /** Songs like these from a source, for something new; empty with no connection. */
    private val fresh: suspend (List<MetadataTrack>) -> List<MetadataTrack>,
    /** Whether any source can actually play a song, or it is on the phone. */
    private val playable: suspend (MetadataTrack) -> Boolean,
    private val pools: suspend () -> Map<String, List<String>>,
    private val voice: SpottyFlyVoice?,
    private val duck: suspend (Float) -> Unit,
    /** Whether the music is coming out of something other than this phone. */
    private val elsewhere: () -> Boolean,
    /** Said before the DJ loads the queue, so that it isn't taken for the listener's choice. */
    private val notChosen: () -> Unit,
    /** The measured tempo of songs, by id. */
    private val tempos: suspend () -> Map<String, Double>,
    private val blend: SpottyFlyBlend,
    /** Plays or pauses the music. */
    private val playOrPause: suspend () -> Unit,
    private val scope: CoroutineScope,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val random: Random = Random.Default,
    /** Turns a request into songs; null when there is nothing to ask. */
    private val ai: (suspend (AiAsk) -> AiAnswer)? = null,
    /** A song by its name, from the listener's sources. */
    private val find: suspend (Wanted) -> MetadataTrack? = { null },
    /** Downloaded voices; null where there can be none. */
    private val packs: SpottyFlyVoicePacks? = null,
    /** Writes fresh lines for changes of song; null where there is nothing to ask. */
    private val writer: (suspend (DjWriting) -> AiAnswer)? = null,
) {
    private val file = dir / "dj.json"
    private var kept = runCatching { Json.decodeFromString<DjKept>(fileSystem.read(file) { readUtf8() }) }
        .getOrDefault(DjKept())

    private val _state = MutableStateFlow(
        DjState(
            character = DjCharacter.entries.firstOrNull { kept.resident && it.key == kept.character } ?: DjCharacter.Fly,
            brief = kept.brief,
            visits = kept.visits,
        )
    )
    val state: StateFlow<DjState> = _state.asStateFlow()

    init {
        tidyVoices()
    }

    private fun tidyVoices() {
        packs?.tidy(wanted = _state.value.character.own != null)
    }

    private var lines: DjLines? = null
    private val banned = kept.banned.toMutableSet()
    /** Said at the start of the next song, before what would be said anyway. */
    private var preface: String? = null
    private var songs: List<DjSong> = emptyList()
    private val plan = mutableListOf<Planned>()
    private val played = mutableSetOf<String>()
    /** Songs no source could play, left alone until the app is next started. */
    private val unplayable = mutableSetOf<String>()
    private val themes = ArrayDeque<DjTheme>()
    /** The song last spoken over, so that it is only introduced once. */
    private var introduced: String? = null
    /** Whether the player has reached one of the DJ's songs since it last filled the queue. */
    private var reached = false
    /** The request being thought about or played in. */
    private var requesting: Job? = null
    /** Set to [requesting] while its later songs are still being found, so no other set is added meanwhile. */
    private var filling: Job? = null
    /** What the listener last asked for in words, which holds until they ask for something else. */
    private var standing: String? = null
    /** What [standing] has had, as "artist - title". */
    private val askedSoFar = ArrayDeque<String>()
    private var watching: Job? = null
    private var talking: Job? = null
    /** Lines written for changes of song, by [change]; each is said once. */
    private val written = mutableMapOf<String, String>()
    private val writing = mutableListOf<Job>()
    /** The written lines last said, so that they aren't written again. */
    private val recent = ArrayDeque(kept.recent)
    private val changing = Mutex()

    private suspend fun lines(): DjLines = lines ?: DjLines(pools(), kept.used, random).also { lines = it }

    private fun now() = Clock.System.now().toEpochMilliseconds()

    fun open() = _state.update { it.copy(open = true) }

    fun close() = _state.update { it.copy(open = false, greeting = false) }

    /** Says hello and asks what is wanted. Whatever is playing is left as it is. */
    fun greet() = change {
        if (_state.value.on) return@change
        dropRequest()
        _state.update { it.copy(greeting = true, tooFew = false, stuck = false) }
        val lines = lines()
        val line = listOfNotNull(lines.pick("${_state.value.character.key}_hello"), lines.pick("ask_mood")).joinToString(" ")
        _state.update { it.copy(line = line) }
        speak(line)
        keep()
    }

    fun playPause() {
        scope.launch { playOrPause() }
    }

    /** On to the next song. */
    fun skip() = change {
        val waiting = queue.getQueue()
        val here = waiting.indexOf(queue.getCurrentQueueEntry())
        if (here >= 0 && here < waiting.lastIndex) queue.jumpTo(here + 1)
    }

    /** Back to the song before, where the queue still has it. */
    fun previous() = change {
        val waiting = queue.getQueue()
        val here = waiting.indexOf(queue.getCurrentQueueEntry())
        if (here > 0) queue.jumpTo(here - 1)
    }

    fun setVisits(visits: Boolean) {
        _state.update { it.copy(visits = visits) }
        keep()
    }

    /** What is asked for follows the song playing; asking again lets go of it. */
    fun ask(mood: DjMood) {
        dropRequest()
        setMood(mood)
    }

    private fun setMood(mood: DjMood) = change {
        if (!_state.value.on) return@change
        if (_state.value.mood == mood) {
            _state.update { it.copy(mood = null) }
            answer("mood_off")
            return@change
        }
        _state.update { it.copy(busy = true) }
        songs = pool()
        val run = asked(mood)
        _state.update { it.copy(busy = false) }
        if (run == null) {
            answer(
                when (mood) {
                    DjMood.Older, DjMood.Newer -> "dunno_dates"
                    DjMood.Livelier, DjMood.Chilled -> "dunno_tempo"
                    DjMood.More -> "dunno_more"
                }
            )
            return@change
        }
        _state.update { it.copy(mood = mood) }
        following(run)
        answer("mood_${mood.theme.key}")
    }

    /** Skips the song playing, and never plays it again. */
    fun notThisOne() = change {
        if (!_state.value.on) return@change
        val entry = queue.getCurrentQueueEntry() as? QueueEntry.StreamingTrack ?: return@change
        val id = entry.track.id
        banned += id
        keep()
        var waiting = queue.getQueue()
        if (waiting.indexOf(entry) == waiting.lastIndex) {
            songs = pool()
            next()?.let { run ->
                prepare(run.theme, listOfNotNull(plan.lastOrNull()?.run?.songs?.lastOrNull()) + run.songs)
                plan += Planned(run)
                queue.addAllToQueue(entries(run))
            }
            waiting = queue.getQueue()
        }
        // The run no longer counts it, or losing two would look like the listener putting something else on.
        plan.forEachIndexed { at, planned ->
            if (planned.run.songs.any { it.track.id == id }) {
                plan[at] = Planned(planned.run.copy(songs = planned.run.songs.filterNot { it.track.id == id }), planned.announced)
            }
        }
        preface = lines().pick("not_this")
        val here = waiting.indexOf(entry)
        if (here >= 0 && here < waiting.lastIndex) {
            queue.jumpTo(here + 1)
            queue.removeFromQueue(entry)
        }
    }

    private suspend fun answer(pool: String) {
        val line = lines().pick(pool) ?: return
        _state.update { it.copy(line = line) }
        speak(line)
        keep()
    }

    private suspend fun asked(mood: DjMood): DjRun? {
        val current = (queue.getCurrentQueueEntry() as? QueueEntry.StreamingTrack)?.track
        val pool = songs.filterNot { it.track.id in unplayable || it.track.id in banned }
        var run = moodRun(mood, pool, current, played, tempos(), random)
        // More of this is also a chance to bring in something new.
        if (mood == DjMood.More && current != null) {
            val have = pool.mapTo(HashSet()) { spokenTitle(it.track.title).lowercase() }
            val found = fresh(listOf(current))
                .filterNot { spokenTitle(it.title).lowercase() in have || it.id in banned }
                .shuffled(random).take(2).map { DjSong(it) }
            val all = (run?.songs.orEmpty().take(DJ_RUN - found.size) + found).shuffled(random)
            if (all.size >= 2) run = DjRun(DjTheme.More, all, mapOf("artist" to current.artists.firstOrNull()?.name.orEmpty()))
        }
        run ?: return null
        val good = playableOf(run.songs, playable)
        if (good.size < 2) return null
        played += good.map { it.track.id }
        return run.copy(songs = good)
    }

    /** Puts [run] after the song playing, in place of what was to come. */
    private suspend fun following(run: DjRun) {
        val current = queue.getCurrentQueueEntry()
        val waiting = queue.getQueue()
        val here = waiting.indexOf(current)
        if (here < 0) return
        val kept = waiting.take(here + 1).mapNotNullTo(HashSet()) { (it as? QueueEntry.StreamingTrack)?.track?.id }
        // What has played of the DJ's runs stays in the plan, so that the queue is still known as the DJ's.
        val before = plan.mapNotNull { planned ->
            val songs = planned.run.songs.filter { it.track.id in kept }
            songs.takeIf { it.isNotEmpty() }?.let { Planned(planned.run.copy(songs = it), announced = true) }
        }
        plan.clear()
        plan += before
        plan += Planned(run)
        prepare(run.theme, listOfNotNull((current as? QueueEntry.StreamingTrack)?.track?.let(::DjSong)) + run.songs)
        waiting.drop(here + 1).forEach { queue.removeFromQueue(it) }
        queue.addAllToQueue(entries(run))
    }

    /** Starts a set of the DJ's own choosing, or one to suit [mood] where enough is known to make it. */
    fun start(mood: DjMood? = null) {
        dropRequest()
        opening(mood)
    }

    private fun opening(mood: DjMood?) = change {
        _state.update { it.copy(greeting = false, busy = true, tooFew = false, stuck = false, mood = null, line = "") }
        lines()
        songs = pool()
        played.clear()
        val suited = mood?.let { asked(it) }
        if (suited != null) _state.update { it.copy(mood = mood) }
        val run = suited ?: next()
        if (run == null) {
            val stuck = played.isNotEmpty()
            _state.update { it.copy(busy = false, tooFew = !stuck, stuck = stuck) }
            return@change
        }
        _state.update { it.copy(on = true, busy = false) }
        queue.setEndlessPlaybackSuppressed(true)
        blend.seconds.value = BLEND_SECONDS
        begin(run, hello = true)
        watch()
    }

    /**
     * Plays what the listener asked for in their own words, in place of what was on. Only the queue is changed under
     * the lock: asking and looking take a while, and the buttons must go on working.
     */
    fun request(words: String) {
        val ask = words.trim()
        val asker = ai ?: return
        if (ask.isEmpty() || _state.value.asking) return
        requesting?.cancel()
        _state.update { it.copy(asking = true, askProblem = null, askEmpty = false, tooFew = false, stuck = false) }
        requesting = scope.launch {
            try {
                lines()
                songs = pool()
                val hour = Instant.fromEpochMilliseconds(now()).toLocalDateTime(TimeZone.currentSystemDefault()).hour
                when (val answer = asker(AiAsk(ask, djFavourites(songs, random), hour))) {
                    is AiAnswer.Failed -> _state.update { it.copy(askProblem = answer.problem) }
                    is AiAnswer.Songs -> playAsked(ask, answer.songs)
                    // Lines are only asked for by [prepare].
                    is AiAnswer.Lines -> _state.update { it.copy(askProblem = AiProblem.Unclear) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "The request couldn't be played" }
                _state.update { it.copy(askEmpty = true) }
            } finally {
                // One that was called off leaves the state to whoever did so.
                if (isActive) _state.update { it.copy(asking = false) }
            }
        }
    }

    /** Those of [wanted] that can be found and played. */
    private suspend fun ready(wanted: List<Wanted>): List<DjSong> {
        val library = songs.associateBy { it.track.id }
        suspend fun songFor(one: Wanted): DjSong? {
            val track = matchSong(one, songs.map { it.track }) ?: find(one) ?: return null
            if (track.id in banned) return null
            return library[track.id] ?: DjSong(track)
        }
        return coroutineScope {
            val found = wanted.map { async { songFor(it) } }.awaitAll().filterNotNull().distinctBy { it.track.id }
            playableOf(found, playable)
        }
    }

    private fun named(song: DjSong) =
        "${song.track.artists.firstOrNull()?.name.orEmpty()} - ${spokenTitle(song.track.title)}"

    private fun hadAsked(songs: List<DjSong>) {
        songs.forEach { askedSoFar.addLast(named(it)) }
        while (askedSoFar.size > ASKED_REMEMBERED) askedSoFar.removeFirst()
    }

    private suspend fun playAsked(words: String, wanted: List<Wanted>) {
        val batches = wanted.chunked(AT_ONCE).toMutableList()
        val first = mutableListOf<DjSong>()
        while (first.size < 2 && batches.isNotEmpty()) first += ready(batches.removeAt(0))
        if (first.isEmpty()) {
            _state.update { it.copy(askEmpty = true) }
            return
        }
        var run = DjRun(DjTheme.Asked, first.distinctBy { it.track.id })
        changing.withLock {
            watching?.cancel()
            filling = currentCoroutineContext()[Job].takeIf { batches.isNotEmpty() }
            standing = words
            askedSoFar.clear()
            hadAsked(run.songs)
            _state.update { it.copy(on = true, greeting = false, mood = null, asking = false) }
            queue.setEndlessPlaybackSuppressed(true)
            blend.seconds.value = BLEND_SECONDS
            played += run.songs.map { it.track.id }
            begin(run, preface = lines().pick("ask_yes"))
            watch()
        }
        for (batch in batches) {
            val found = ready(batch)
            val going = changing.withLock {
                // Stopped, or something else put on, while they were being found.
                val at = plan.indexOfFirst { it.run.theme == DjTheme.Asked }
                if (!_state.value.on || at < 0) return@withLock false
                val more = found.filter { song -> run.songs.none { it.track.id == song.track.id } }
                if (more.isNotEmpty()) {
                    played += more.map { it.track.id }
                    hadAsked(more)
                    // What the plan says now, less anything turned down since.
                    val planned = plan[at]
                    run = run.copy(songs = planned.run.songs + more)
                    queue.addAllToQueue(entries(run.copy(songs = more)))
                    prepare(run.theme, listOfNotNull(planned.run.songs.lastOrNull()) + more)
                    plan[at] = Planned(run, planned.announced)
                    _state.update { it.copy(of = run.songs.size) }
                }
                true
            }
            if (!going) return
        }
    }

    /** Lets a request go, when the listener asks for something else instead. */
    private fun dropRequest() {
        requesting?.cancel()
        standing = null
        _state.update { it.copy(asking = false, askProblem = null, askEmpty = false) }
    }

    /**
     * Asks for more of what was asked for, as the set runs low. The DJ's own ideas are only the fallback, for when
     * nothing new comes back.
     */
    private fun askForMore(words: String) {
        val asker = ai ?: return
        requesting = scope.launch {
            val found = try {
                songs = pool()
                val hour = Instant.fromEpochMilliseconds(now()).toLocalDateTime(TimeZone.currentSystemDefault()).hour
                val answer = asker(AiAsk(words, djFavourites(songs, random), hour, played = askedSoFar.toList()))
                val had = askedSoFar.mapTo(HashSet()) { it.lowercase() }
                (answer as? AiAnswer.Songs)?.let { ready(it.songs) }.orEmpty()
                    .filter { it.track.id !in played && named(it).lowercase() !in had }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "No more could be had for the request" }
                emptyList()
            }
            changing.withLock {
                if (!_state.value.on || standing != words) return@withLock
                val run = if (found.isEmpty()) next() ?: return@withLock else DjRun(DjTheme.Asked, found)
                if (found.isNotEmpty()) {
                    played += found.map { it.track.id }
                    hadAsked(found)
                }
                prepare(run.theme, listOfNotNull(plan.lastOrNull()?.run?.songs?.lastOrNull()) + run.songs)
                plan += Planned(run)
                queue.addAllToQueue(entries(run))
            }
        }
        filling = requesting
    }

    fun somethingElse() {
        dropRequest()
        changeSet()
    }

    private fun changeSet() = change {
        if (!_state.value.on) return@change
        val answer = lines().pick("${_state.value.character.key}_else")
        songs = pool()
        _state.update { it.copy(mood = null) }
        val run = next() ?: return@change
        watching?.cancel()
        begin(run, preface = answer)
        watch()
    }

    fun sayAgain() {
        val line = _state.value.line
        if (line.isNotEmpty()) speak(line)
    }

    fun stop() {
        dropRequest()
        watching?.cancel()
        talking?.cancel()
        voice?.stop()
        voice?.rest()
        plan.clear()
        forgetWritten()
        queue.setEndlessPlaybackSuppressed(false)
        blend.seconds.value = 0
        _state.update {
            it.copy(on = false, open = false, greeting = false, busy = false, theme = null, mood = null, line = "", at = 0, of = 0)
        }
    }

    fun choose(character: DjCharacter) = change {
        // The one being left counts as used up to now.
        if (_state.value.character.own != null) packs?.touch()
        if (_state.value.character != character) forgetWritten()
        _state.update { it.copy(character = character) }
        tidyVoices()
        val sample = lines().pick("${character.key}_sample") ?: return@change
        if (_state.value.on) _state.update { it.copy(line = sample) }
        speak(sample)
        keep()
    }

    fun setBrief(brief: Boolean) = change {
        if (brief == _state.value.brief) return@change
        _state.update { it.copy(brief = brief) }
        val answer = lines().pick(if (brief) "less_on" else "less_off")
        if (_state.value.on && answer != null) {
            _state.update { it.copy(line = answer) }
            speak(answer)
        }
        keep()
    }

    private fun change(block: suspend () -> Unit) {
        scope.launch {
            changing.withLock {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.withTag("SpottyFly").w(e) { "The DJ stumbled" }
                    _state.update { it.copy(busy = false) }
                }
            }
        }
    }

    /** The next run, holding only what can be played. Another is made when too little of one can. */
    private suspend fun next(): DjRun? {
        val hour = Instant.fromEpochMilliseconds(now()).toLocalDateTime(TimeZone.currentSystemDefault()).hour
        _state.value.mood?.let { mood ->
            asked(mood)?.let { return it }
            // Nothing left that fits: the DJ goes back to its own ideas.
            _state.update { it.copy(mood = null) }
        }
        repeat(TRIES) {
            val pool = songs.filterNot { it.track.id in unplayable || it.track.id in banned }
            val run = newOnes() ?: djRun(pool, themes.toList(), played, now(), hour, random) ?: return null
            themes.addLast(run.theme)
            while (themes.size > 6) themes.removeFirst()
            played += run.songs.map { it.track.id }
            val good = playableOf(run.songs, playable)
            // When none of them can, it is more likely the connection than the songs.
            if (good.isNotEmpty()) unplayable += (run.songs - good.toSet()).map { it.track.id }
            if (good.size >= 2) return DjRun(run.theme, good, run.values)
        }
        return null
    }

    /** Now and then, but never twice close together, songs the listener hasn't got. */
    private suspend fun newOnes(): DjRun? {
        if (DjTheme.Fresh in themes || plan.isEmpty() || random.nextInt(6) != 0) return null
        val seed = songs.filter { it.plays > 0 || it.liked }.ifEmpty { songs }.randomOrNull(random) ?: return null
        val artist = seed.track.artists.firstOrNull()?.name ?: return null
        val have = songs.mapTo(HashSet()) { spokenTitle(it.track.title).lowercase() }
        val found = fresh(listOf(seed.track)).filterNot { spokenTitle(it.title).lowercase() in have }
            .shuffled(random).take(DJ_RUN)
        if (found.size < 3) return null
        return DjRun(DjTheme.Fresh, found.map { DjSong(it) }, mapOf("artist" to artist))
    }

    private fun entries(run: DjRun) = run.songs.map { QueueEntry.StreamingTrack(track = it.track, url = "") }

    /** Replaces the queue with [run] and introduces it. */
    private suspend fun begin(run: DjRun, hello: Boolean = false, preface: String? = null) {
        forgetWritten()
        plan.clear()
        plan += Planned(run, announced = true)
        prepare(run.theme, run.songs)
        reached = false
        introduced = run.songs.first().track.id
        val line = link(run, hello, preface)
        _state.update { it.copy(theme = run.theme, line = line, at = 1, of = run.songs.size) }
        // Quietened before the first note.
        if (speaks()) duck(UNDER)
        notChosen()
        queue.load(entries = entries(run), autoPlay = true, startPosition = 0, collectionEntry = null)
        speak(line)
        keep()
    }

    private suspend fun link(run: DjRun, hello: Boolean = false, preface: String? = null): String {
        val first = run.songs.first()
        val months = if (first.lastAt == 0L) 0 else ((now() - first.lastAt) / (30L * 86_400_000L)).toInt()
        val facts = DjFacts(
            song = spokenTitle(first.track.title),
            artist = first.track.artists.firstOrNull()?.name.orEmpty(),
            plays = first.plays, months = months, liked = first.liked,
        )
        return lines().link(run, _state.value.character, facts, hello, _state.value.brief, preface)
    }

    private suspend fun between(run: DjRun, place: Int): String {
        val next = run.songs[place].track
        // The one before it in the set, which isn't what played if the listener skipped about.
        val last = run.songs.getOrNull(place - 1)?.track
        return lines().between(
            _state.value.character,
            song = spokenTitle(next.title), artist = next.artists.firstOrNull()?.name.orEmpty(),
            last = last?.let { spokenTitle(it.title) },
            lastArtist = last?.artists?.firstOrNull()?.name,
        )
    }

    private fun watch() {
        watching = scope.launch {
            queue.currentQueueEntryFlow.collect { entry ->
                val id = (entry as? QueueEntry.StreamingTrack)?.track?.id
                val at = plan.indexOfFirst { planned -> planned.run.songs.any { it.track.id == id } }
                // A song the listener slips in is fine; a queue that no longer holds the DJ's songs means
                // something else was put on, and the DJ bows out.
                val queued = queue.queueFlow.value.mapNotNullTo(HashSet()) { (it as? QueueEntry.StreamingTrack)?.track?.id }
                if (reached && entry != null && plan.none { planned -> planned.run.songs.count { it.track.id in queued } >= planned.run.songs.size - 1 }) {
                    stop()
                    return@collect
                }
                if (at < 0) return@collect
                reached = true
                val planned = plan[at]
                val place = planned.run.songs.indexOfFirst { it.track.id == id }
                _state.update { it.copy(theme = planned.run.theme, at = place + 1, of = planned.run.songs.size) }
                val starting = !planned.announced
                planned.announced = true
                if (id != introduced) {
                    introduced = id
                    val before = if (place > 0) planned.run.songs[place - 1]
                    else plan.getOrNull(at - 1)?.run?.songs?.lastOrNull()
                    // A written line, where one has arrived in time. Talking less means only as a set starts.
                    val fresh = before?.takeIf { !_state.value.brief }
                        ?.let { written.remove(change(it, planned.run.songs[place])) }
                        ?.also(::remember)
                    val said = fresh ?: when {
                        starting -> link(planned.run)
                        !_state.value.brief -> between(planned.run, place)
                        else -> null
                    }
                    val line = listOfNotNull(preface, said).joinToString(" ")
                    preface = null
                    if (line.isNotEmpty()) {
                        _state.update { it.copy(line = line) }
                        speak(line, after = AFTER_BLEND)
                        keep()
                    }
                }
                val waiting = queue.queueFlow.value
                val here = waiting.indexOfFirst { (it as? QueueEntry.StreamingTrack)?.track?.id == id }
                val words = standing
                val last = filling?.isActive != true && at == plan.lastIndex && here >= 0
                if (last && words != null && waiting.size - here <= 3) {
                    // Asked early: the answer and the looking take a moment.
                    askForMore(words)
                } else if (last && words == null && waiting.size - here <= 2) {
                    songs = pool()
                    next()?.let { run ->
                        prepare(run.theme, listOfNotNull(plan.lastOrNull()?.run?.songs?.lastOrNull()) + run.songs)
                        plan += Planned(run)
                        queue.addAllToQueue(entries(run))
                    }
                }
            }
        }
    }

    private fun speaks() = voice != null && !elsewhere()

    private fun change(from: DjSong, to: DjSong) = "${from.track.id}>${to.track.id}"

    /** Has lines written for the changes along [songs], without anything waiting for them. */
    private fun prepare(theme: DjTheme, songs: List<DjSong>) {
        val ask = writer ?: return
        if (songs.size < 2 || _state.value.brief || !speaks()) return
        val character = _state.value.character
        writing.removeAll { !it.isActive }
        writing += scope.launch {
            try {
                val measured = tempos()
                val changes = songs.zipWithNext { from, to -> DjChange(from, to, changeNotes(from, to, measured)) }
                val hour = Instant.fromEpochMilliseconds(now()).toLocalDateTime(TimeZone.currentSystemDefault()).hour
                val answer = ask(DjWriting(character, theme.key, changes, recent.toList(), hour))
                if (answer !is AiAnswer.Lines || _state.value.character != character) return@launch
                changes.zip(answer.lines).forEach { (one, line) ->
                    val names = listOf(one.from, one.to).flatMap { song ->
                        listOf(song.track.title, spokenTitle(song.track.title)) + song.track.artists.map { it.name }
                    }
                    if (fitToSay(line, names)) written[change(one.from, one.to)] = line
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w { "Couldn't get fresh lines: ${e::class.simpleName}" }
            }
        }
    }

    private fun remember(line: String) {
        recent.addLast(line)
        while (recent.size > RECENT_LINES) recent.removeFirst()
    }

    private fun forgetWritten() {
        writing.forEach { it.cancel() }
        writing.clear()
        written.clear()
    }

    private fun speak(line: String, after: Duration = Duration.ZERO) {
        val before = talking
        val character = _state.value.character
        talking = scope.launch {
            voice?.stop()
            before?.cancelAndJoin()
            if (!speaks()) {
                _state.update { it.copy(silent = true) }
                return@launch
            }
            try {
                delay(after)
                duck(UNDER)
                _state.update { it.copy(talking = true) }
                val said = voice?.say(
                    line,
                    SpottyFlyVoiceStyle(
                        character.country, character.ordinal, character.pitch, character.speed, character.swing,
                        character.drifts, character.windUp,
                        // Said more slowly, so that they can be caught.
                        names = plan.flatMap { it.run.songs }.flatMap { song ->
                            listOf(spokenTitle(song.track.title), song.track.artists.firstOrNull()?.name.orEmpty())
                        },
                        own = character.own,
                    ),
                ) == true
                _state.update { it.copy(silent = !said) }
            } finally {
                _state.update { it.copy(talking = false) }
                if (!_state.value.on && !_state.value.greeting) voice?.rest()
                // Also when cut off, so the music is never left quiet.
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { duck(1f) }
            }
        }
    }

    private fun keep() {
        kept = DjKept(
            _state.value.character.key, _state.value.brief, lines?.used ?: kept.used, banned.toList(), resident = true, visits = _state.value.visits,
            recent = recent.toList(),
        )
        runCatching {
            file.parent?.let(fileSystem::createDirectories)
            fileSystem.write(file) { writeUtf8(Json.encodeToString(DjKept.serializer(), kept)) }
        }.onFailure { Logger.withTag("SpottyFly").w(it) { "Couldn't save the DJ's memory" } }
    }
}

private const val RECENT_LINES = 12
/** Beats a minute between two songs before one is called faster or slower. */
private const val TELLING_TEMPO = 8

/** How [to] differs from [from], where both are known well enough to say. */
internal fun changeNotes(from: DjSong, to: DjSong, tempos: Map<String, Double>): List<String> = buildList {
    val was = tempos[from.track.id]
    val now = tempos[to.track.id]
    if (was != null && now != null) {
        if (now - was >= TELLING_TEMPO) add("faster") else if (was - now >= TELLING_TEMPO) add("slower")
    }
    fun year(song: DjSong) =
        song.track.album?.releaseDate?.take(4)?.toIntOrNull()?.takeIf { it in 1900..2100 }
    val first = year(from)
    val second = year(to)
    if (first != null && second != null) {
        if (second - first >= 5) add("newer") else if (first - second >= 5) add("older")
    }
}

/** What the DJ may play: everything heard, liked, downloaded or in a library, with what is known about each. */
internal fun djPool(history: History, liked: List<MetadataTrack>, others: List<MetadataTrack>): List<DjSong> {
    val zone = TimeZone.currentSystemDefault()
    val plays = history.plays.groupBy { it.song }
    val likedIds = liked.mapTo(HashSet()) { it.id }
    val heard = history.songs.values.mapNotNull { it.track }
    return (heard + liked + others).distinctBy { it.id }.map { track ->
        val mine = plays[track.id].orEmpty()
        DjSong(
            track = track,
            plays = mine.size,
            lastAt = mine.maxOfOrNull { it.at } ?: 0,
            liked = track.id in likedIds,
            hours = mine.map { Instant.fromEpochMilliseconds(it.at).toLocalDateTime(zone).hour },
        )
    }.distinctBy { spokenTitle(it.track.title).lowercase() + "|" + it.track.artists.firstOrNull()?.name?.lowercase() }
}
