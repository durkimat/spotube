/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Severity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import okio.buffer
import okio.use
import kotlin.time.Clock

/**
 * Keeps the app's own messages in a small rolling file, so that they can be saved and looked at when
 * something goes wrong. Each line is cleaned by [spottyFlyRedact] before it is written.
 */
class SpottyFlyLog(
    private val dir: Path,
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
    private val limit: Long = 400_000,
) : LogWriter() {
    private val log = dir / "log.txt"
    private val older = dir / "log.old.txt"
    private val crashed = dir / "crash.txt"
    private val waiting = Channel<Any>(capacity = 1_000, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        scope.launch {
            for (item in waiting) {
                if (item is String) runCatching { append(item) }
                if (item is CompletableDeferred<*>) @Suppress("UNCHECKED_CAST") (item as CompletableDeferred<Unit>).complete(Unit)
            }
        }
    }

    override fun isLoggable(tag: String, severity: Severity) = severity >= Severity.Info

    override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
        waiting.trySend(line(severity.name.take(1), tag, message, throwable))
    }

    /** Written straight away: the app is about to stop. */
    fun crash(error: Throwable) {
        runCatching {
            FileSystem.SYSTEM.createDirectories(dir)
            FileSystem.SYSTEM.write(crashed) { writeUtf8(line("CRASH", "app", "The app stopped", error, 80)) }
        }
    }

    /** Everything held, oldest first, under [header]. */
    suspend fun export(header: String): String {
        val written = CompletableDeferred<Unit>()
        waiting.trySend(written)
        withTimeoutOrNull(2_000) { written.await() }
        val parts = listOf(older, log).mapNotNull(::read).joinToString("")
        val crash = read(crashed)?.let { "\n--- Last crash ---\n$it" }.orEmpty()
        return "$header\n\n$parts$crash"
    }

    private fun read(file: Path): String? =
        runCatching { FileSystem.SYSTEM.read(file) { readUtf8() } }.getOrNull()

    private fun line(level: String, tag: String, message: String, error: Throwable?, depth: Int = 30): String {
        val trace = error?.let { "\n" + shortened(it.stackTraceToString(), depth) }.orEmpty()
        return spottyFlyRedact("${Clock.System.now()} $level $tag: $message$trace") + "\n"
    }

    /** The top of a stack trace, and the top of each cause under it, which is often what matters. */
    private fun shortened(trace: String, depth: Int): String {
        var left = depth
        return trace.lineSequence().filter { it.isNotBlank() }.filter { line ->
            if (line.startsWith("Caused by")) left = 6
            left-- > 0
        }.joinToString("\n")
    }

    private fun append(text: String) {
        val files = FileSystem.SYSTEM
        files.createDirectories(dir)
        if ((files.metadataOrNull(log)?.size ?: 0) > limit) files.atomicMove(log, older)
        files.appendingSink(log).buffer().use { it.writeUtf8(text) }
    }
}

private val credential = Regex(
    """((?:access[_-]?|refresh[_-]?)?token|api[_-]?key|authorization|password|passwd|secret|cookie)""" +
        """(["']?\s*[=:]\s*["']?)(?:(?:bearer|basic|mediabrowser)\s+)?[^\s"'&,;}\]]+""",
    RegexOption.IGNORE_CASE,
)
private val bearer = Regex("""\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{8,}""", RegexOption.IGNORE_CASE)
private val jwt = Regex("""eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
private val address = Regex("""\b([a-zA-Z][a-zA-Z0-9+.-]*)://([^\s/"'<>?#]*)([^\s"'<>?#]*)([?#][^\s"'<>]*)?""")
private val unresolved = Regex("""(resolve host\s+)"[^"]+"""", RegexOption.IGNORE_CASE)
private val connecting = Regex("""(connect to )([^\s/]+)/""", RegexOption.IGNORE_CASE)
private val ipv4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
private val home = Regex("""(/home/|/Users/|[A-Z]:\\Users\\)[^/\\\s]+""")

/** Addresses that mean nothing outside the house, and help to see what went wrong. */
private fun isLocal(host: String): Boolean {
    if (host == "localhost" || host == "0.0.0.0") return true
    val parts = host.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4) return false
    val (a, b) = parts
    return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254) ||
        (a == 239)
}

/** Takes out what shouldn't be passed on: passwords, keys, server names and the like. */
internal fun spottyFlyRedact(text: String): String = text
    .replace(address) { found ->
        val (scheme, authority, path, query) = found.destructured
        if (scheme == "file" || scheme == "content") return@replace "$scheme://<removed>"
        val server = authority.substringAfterLast('@')
        val host = server.substringBeforeLast(':', server)
        val port = server.removePrefix(host)
        val shownPath = path.split('/').joinToString("/") { if (it.length >= 40) "<long>" else it }
            .replace(Regex("""/cast/[^/]+"""), "/cast/<token>")
        "$scheme://${if (isLocal(host)) host else "<server>"}$port$shownPath" + if (query.isEmpty()) "" else "?<removed>"
    }
    .replace(jwt, "<removed>")
    .replace(credential) { "${it.groupValues[1]}${it.groupValues[2]}<removed>" }
    .replace(bearer) { "${it.groupValues[1]} <removed>" }
    .replace(email, "<email>")
    .replace(unresolved) { "${it.groupValues[1]}\"<server>\"" }
    .replace(connecting) { "${it.groupValues[1]}${if (isLocal(it.groupValues[2])) it.groupValues[2] else "<server>"}/" }
    .replace(ipv4) { if (isLocal(it.value)) it.value else "<address>" }
    .replace(home) { "${it.groupValues[1]}<user>" }
