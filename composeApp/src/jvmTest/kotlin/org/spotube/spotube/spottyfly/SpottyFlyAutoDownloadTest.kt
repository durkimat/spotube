package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyAutoDownloadTest {
    private val folder = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "sf-auto-${kotlin.random.Random.nextLong()}"
    private val feed = "https://example.org/feed"

    /** The newest of the feed, which the tests move on. */
    private var newest = 3
    private var allowed = true
    private val client = HttpClient(MockEngine { request ->
        if (request.url.toString() == feed) respond(
            "<rss><channel>" + (newest downTo 1).joinToString("") {
                "<item><title>E$it</title><pubDate>Mon, $it Jan 2026 06:00:00 +0000</pubDate>" +
                    "<enclosure url=\"https://example.org/$it.mp3\"/></item>"
            } + "</channel></rss>",
        ) else respond("sound")
    })
    private lateinit var broadcast: SpottyFlyBroadcast
    private val saving = SpottyFlyEpisodes(
        client, folder, CoroutineScope(Dispatchers.Default),
        dismissed = { id, urls -> broadcast.skip(id, urls) },
    )
    private val auto: SpottyFlyAutoDownload

    init {
        broadcast = SpottyFlyBroadcast(client, folder / "broadcast.json", webAddress = saving::webAddress)
        auto = SpottyFlyAutoDownload(broadcast, saving, CoroutineScope(Dispatchers.Default), allowed = { allowed })
        broadcast.toggle(Show("Show", "", feed))
    }

    private fun have() = saving.kept.value.map { it.title }.sorted()
    private fun url(n: Int) = "https://example.org/$n.mp3"
    private fun run() = runBlocking { auto.run() }

    @Test
    fun theNewestAreKeptAndOlderOnesTidiedAway() {
        broadcast.autoKeep(feed, 2, tidy = true)
        run()
        assertEquals(listOf("E2", "E3"), have())
        newest = 4
        run()
        assertEquals(listOf("E3", "E4"), have())
    }

    @Test
    fun withoutTidyingTheyAddUp() {
        broadcast.autoKeep(feed, 1, tidy = false)
        run()
        newest = 4
        run()
        assertEquals(listOf("E3", "E4"), have())
    }

    @Test
    fun whatTheListenerChoseStaysAndWhatTheyRemovedStaysAway() {
        broadcast.autoKeep(feed, 2, tidy = true)
        run()
        // Asked for by hand, one already there is theirs from then on.
        saving.keep(Origin(false, feed, "Show", ""), Episode("E2", url(2), 0), 1)
        saving.remove(setOf(url(3)))
        run()
        assertEquals(listOf("E2"), have())
        newest = 5
        run()
        assertEquals(listOf("E2", "E4", "E5"), have())
    }

    @Test
    fun onePartHeardIsNotTidiedAndNothingHappensWhenNotAllowed() {
        broadcast.autoKeep(feed, 1, tidy = true)
        run()
        broadcast.playing(Origin(false, feed, "Show", "", urls = listOf(url(3))))
        broadcast.reached(url(3), "E3", 100_000, 1_000_000)
        newest = 4
        allowed = false
        run()
        assertEquals(listOf("E3"), have())
        allowed = true
        run()
        assertEquals(listOf("E3", "E4"), have())
    }
}
