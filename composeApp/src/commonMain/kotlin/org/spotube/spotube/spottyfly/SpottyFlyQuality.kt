/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.audio.AudioQuality
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioStream

/** Turns off Spotube's codec and bitrate settings, which the levels below replace. */
internal const val SPOTTYFLY_LEVELS = true

/** How good a copy to look for. Codecs don't matter: the player handles them all. */
enum class SpottyFlyLevel(internal val lowest: Int, internal val highest: Int, val nominal: AudioQuality) {
    DataSaver(112_000, 170_000, AudioQuality.Lossy(128_000)),
    High(224_000, 330_000, AudioQuality.Lossy(320_000)),
    Lossless(0, 0, AudioQuality.Lossless(44_100, 2)),
}

/**
 * How well a copy suits a level: tier 0 meets it, 1 falls short, 2 is bigger than asked for.
 * Within a tier, a smaller distance is better.
 */
data class SpottyFlyRank(val tier: Int, val distance: Long)

internal fun spottyFlyRank(
    stream: AudioStream,
    level: SpottyFlyLevel,
    lossless: SpottyFlyLossless? = null,
): SpottyFlyRank = when (stream) {
    is AudioStream.Lossless ->
        // CD quality before hi-res, which is far bigger.
        if (level == SpottyFlyLevel.Lossless) {
            val rate = stream.sampleRate
            SpottyFlyRank(0, if (rate <= 48_000) 48_000L - rate else rate.toLong())
        } else SpottyFlyRank(
            // To be converted, it is as good as any, though a ready copy from the same source comes first.
            // Data saver still waits: it would be a lot to fetch.
            if (lossless == SpottyFlyLossless.Convert && level == SpottyFlyLevel.High) 0 else 2,
            10_000_000L + stream.sampleRate,
        )

    is AudioStream.Lossy -> {
        // Some sources count in kilobits.
        val bitrate = if (stream.bitrate < 2_000) stream.bitrate * 1_000L else stream.bitrate.toLong()
        when {
            level == SpottyFlyLevel.Lossless -> SpottyFlyRank(1, -bitrate)
            bitrate > level.highest -> SpottyFlyRank(2, bitrate)
            bitrate >= level.lowest -> SpottyFlyRank(0, level.highest - bitrate)
            else -> SpottyFlyRank(1, level.lowest - bitrate)
        }
    }
}

/**
 * How well the listener's own file suits a level. A song they own is what they want to hear, as good as
 * they chose to keep it, so it always will do. Only Data saver still means what it says: there a big
 * file is used when nobody else has the song.
 *
 * [lossless] is given for downloads, whose rules about lossless files hold for this one too.
 */
internal fun spottyFlyOwnRank(
    copy: SpottyFlyCopy,
    level: SpottyFlyLevel,
    lossless: SpottyFlyLossless? = null,
): SpottyFlyRank {
    if (lossless == SpottyFlyLossless.Keep && level != SpottyFlyLevel.Lossless && copy.isLossless) {
        return SpottyFlyRank(2, 10_000_000L)
    }
    if (level != SpottyFlyLevel.DataSaver) return SpottyFlyRank(0, 0)
    return spottyFlyRank(
        copy.kbps?.let { AudioStream.Lossy(url = "", codec = "", bitrate = it * 1_000, container = "") }
            ?: AudioStream.Lossless(url = "", codec = "", container = "", sampleRate = 44_100, channels = 2),
        level,
    )
}

/**
 * The best of one source's copies. For downloads [preferContainer] gets a head start between
 * copies of about the same size, as some file types keep their title and cover better.
 */
internal fun spottyFlyPick(
    streams: List<AudioStream>,
    level: SpottyFlyLevel,
    preferContainer: String? = null,
    lossless: SpottyFlyLossless? = null,
): Pair<AudioStream, SpottyFlyRank>? = streams
    .filterNot {
        lossless == SpottyFlyLossless.Skip && level != SpottyFlyLevel.Lossless && it is AudioStream.Lossless
    }
    .map { stream ->
        val rank = spottyFlyRank(stream, level, lossless)
        val preferred = stream is AudioStream.Lossy && stream.container.equals(preferContainer, ignoreCase = true)
        Triple(stream, rank, if (preferred) rank.distance - 48_000 else rank.distance)
    }
    .minWithOrNull(compareBy<Triple<AudioStream, SpottyFlyRank, Long>> { it.second.tier }.thenBy { it.third })
    ?.let { it.first to it.second }

/** Whether this is a copy stored without loss. */
internal val SpottyFlyCopy.isLossless: Boolean get() = codec == "flac" || codec == "wav" || codec == "alac"
