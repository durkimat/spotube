/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

private val credential = Regex(
    """((?:access[_-]?|refresh[_-]?)?token|api[_-]?key|authorization|password|passwd|secret|cookie)""" +
        """(["']?\s*[=:]\s*["']?)(?:(?:bearer|basic|mediabrowser)\s+)?[^\s"'&,;}\]]+""",
    RegexOption.IGNORE_CASE,
)
private val bearer = Regex("""\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{8,}""", RegexOption.IGNORE_CASE)
/** What stands between this phone's own relays and the other apps on it. */
private val relay = Regex("""(127\.0\.0\.1(?::\d+)?)/[0-9a-f]{32}/""")
private val jwt = Regex("""eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
private val address = Regex("""\b([a-zA-Z][a-zA-Z0-9+.-]*)://([^\s/"'<>?#]*)([^\s"'<>?#]*)([?#][^\s"'<>]*)?""")
private val named = Regex("""(\bhost=)([^\s,;<]+)""")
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
    .replace(relay) { "${it.groupValues[1]}/<token>/" }
    .replace(jwt, "<removed>")
    .replace(credential) { "${it.groupValues[1]}${it.groupValues[2]}<removed>" }
    .replace(bearer) { "${it.groupValues[1]} <removed>" }
    .replace(email, "<email>")
    .replace(unresolved) { "${it.groupValues[1]}\"<server>\"" }
    .replace(connecting) { "${it.groupValues[1]}${if (isLocal(it.groupValues[2])) it.groupValues[2] else "<server>"}/" }
    .replace(named) { "${it.groupValues[1]}${if (isLocal(it.groupValues[2])) it.groupValues[2] else "<server>"}" }
    .replace(ipv4) { if (isLocal(it.value)) it.value else "<address>" }
    .replace(home) { "${it.groupValues[1]}<user>" }
