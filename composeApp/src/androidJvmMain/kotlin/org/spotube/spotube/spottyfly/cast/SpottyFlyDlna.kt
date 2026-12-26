/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.cast

import kotlinx.coroutines.delay
import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

private const val TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
private const val RENDERING = "urn:schemas-upnp-org:service:RenderingControl:1"
private const val MANAGER = "urn:schemas-upnp-org:service:ConnectionManager:1"

internal data class DlnaDevice(
    val id: String,
    val name: String,
    val host: String,
    val transport: String,
    val rendering: String?,
    /** Maker and model, for the troubleshooting log. */
    val model: String = "",
    /** Where it says which formats it plays. */
    val manager: String? = null,
    /** Where the volume's scale is described. */
    val volumeScale: String? = null,
)

internal fun xmlEscape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    .replace("\"", "&quot;").replace("'", "&apos;")

private fun parse(xml: String): Element {
    // A device description has no business declaring entities; refuse rather than expand them.
    require("<!DOCTYPE" !in xml) { "Unexpected document type" }
    val factory = DocumentBuilderFactory.newInstance()
    factory.isNamespaceAware = true
    return factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray())).documentElement
}

private fun Element.all(name: String): List<Element> {
    val nodes = getElementsByTagNameNS("*", name)
    return (0 until nodes.length).map { nodes.item(it) as Element }
}

private fun Element.text(name: String) = all(name).firstOrNull()?.textContent?.trim()

/** The player described at [location], or null if it can't be told to play anything. */
internal fun dlnaDevice(description: String, location: String): DlnaDevice? {
    val root = parse(description)
    val base = URI(root.text("URLBase")?.ifBlank { null } ?: location)
    val host = URI(location).host
    fun control(type: String) = root.all("service")
        .firstOrNull { it.text("serviceType") == type }
        ?.text("controlURL")
        ?.let { base.resolve(it) }
        // Only ever talk to the device that answered.
        ?.takeIf { it.host == host }
        ?.toString()

    val transport = control(TRANSPORT) ?: return null
    return DlnaDevice(
        id = "dlna:" + (root.text("UDN") ?: location),
        name = root.text("friendlyName") ?: host,
        host = host,
        transport = transport,
        rendering = control(RENDERING),
        manager = control(MANAGER),
        volumeScale = root.all("service").firstOrNull { it.text("serviceType") == RENDERING }
            ?.text("SCPDURL")?.let { base.resolve(it) }?.takeIf { it.host == host }?.toString(),
        model = listOfNotNull(root.text("manufacturer"), root.text("modelName"), root.text("modelNumber")).joinToString(" "),
    )
}

/** Tells a DLNA player what to do, with the few actions every one of them has. */
internal class DlnaRenderer(
    private val client: HttpClient,
    private val device: DlnaDevice,
    override val localAddress: String,
) : SpottyFlyRenderer {

    private suspend fun call(
        url: String,
        service: String,
        action: String,
        arguments: String = "",
        instance: Boolean = true,
    ): Element {
        val body = """<?xml version="1.0" encoding="utf-8"?>""" +
            """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""" +
            """<s:Body><u:$action xmlns:u="$service">${if (instance) "<InstanceID>0</InstanceID>" else ""}$arguments</u:$action></s:Body></s:Envelope>"""
        val response = client.post(url) {
            header("SOAPAction", "\"$service#$action\"")
            header(HttpHeaders.ContentType, "text/xml; charset=\"utf-8\"")
            setBody(body)
        }
        check(response.status.value in 200..299) {
            val code = Regex("<errorCode>(\\d+)</errorCode>").find(response.bodyAsText())?.groupValues?.get(1)
            "$action was refused: ${response.status}, UPnP error ${code ?: "not given"}"
        }
        return parse(response.bodyAsText())
    }

    private suspend fun transport(action: String, arguments: String = "") =
        call(device.transport, TRANSPORT, action, arguments)

    // Many amps and TVs take MP3, AAC and FLAC but not the Opus that streaming services favour.
    override fun plays(contentType: String) = contentType !in setOf("audio/webm", "audio/ogg", "audio/opus")

    override val converts = true

    private var accepted: List<String>? = null

    override suspend fun formats(): List<String> = accepted ?: device.manager?.let { url ->
        val sink = call(url, MANAGER, "GetProtocolInfo", instance = false).text("Sink").orEmpty()
        // Entries are "http-get:*:audio/mpeg:extras".
        sink.split(',').mapNotNull { it.split(':').getOrNull(2)?.trim()?.lowercase() }.distinct().also {
            accepted = it
            Logger.withTag("SpottyFly").i { "The DLNA player says it plays: ${it.joinToString()}" }
        }
    }.orEmpty()

    private var lastHeard: String? = null

    /** How far in and how long, in seconds, when last heard while playing. */
    private var reached = 0
    private var length = 0

    override suspend fun load(url: String, contentType: String, title: String, artist: String, artwork: String?) {
        val art = artwork?.let { "<upnp:albumArtURI>${xmlEscape(it)}</upnp:albumArtURI>" }.orEmpty()
        val about = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" """ +
            """xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">""" +
            """<item id="0" parentID="-1" restricted="1"><dc:title>${xmlEscape(title)}</dc:title>""" +
            """<upnp:artist>${xmlEscape(artist)}</upnp:artist><dc:creator>${xmlEscape(artist)}</dc:creator>$art""" +
            """<upnp:class>object.item.audioItem.musicTrack</upnp:class>""" +
            """<res protocolInfo="http-get:*:$contentType:$DLNA_FEATURES">${xmlEscape(url)}</res></item></DIDL-Lite>"""
        reached = 0
        length = 0
        lastHeard = null
        Logger.withTag("SpottyFly").i { "DLNA player: ${device.name}, ${device.model}" }
        // Some players refuse a new song while one is still going.
        runCatching { stop() }
        transport(
            "SetAVTransportURI",
            "<CurrentURI>${xmlEscape(url)}</CurrentURI><CurrentURIMetaData>${xmlEscape(about)}</CurrentURIMetaData>",
        )
        // Some say yes and then keep what they had; playing that would be somebody else's music.
        val holding = runCatching { transport("GetMediaInfo").text("CurrentURI") }.getOrNull()
        check(holding.isNullOrBlank() || url.substringAfterLast('/') in holding) { "The player didn't take the song" }
        play()
        Logger.withTag("SpottyFly").i { "The DLNA player accepted the song and the order to play" }
    }

    override suspend fun play() {
        // "Transport is locked": busy with the song just given to it. Worth asking again.
        repeat(3) {
            try {
                transport("Play", "<Speed>1</Speed>")
                return
            } catch (e: IllegalStateException) {
                if ("UPnP error 705" !in e.message.orEmpty()) throw e
                delay(700)
            }
        }
        transport("Play", "<Speed>1</Speed>")
    }
    override suspend fun pause() { transport("Pause") }
    override suspend fun stop() { transport("Stop") }

    override suspend fun state(): SpottyFlyReceiverState {
        val info = transport("GetTransportInfo")
        val now = info.text("CurrentTransportState")
        val heard = "$now, ${info.text("CurrentTransportStatus")}"
        if (heard != lastHeard) {
            lastHeard = heard
            Logger.withTag("SpottyFly").i { "The DLNA player says $heard" }
        }
        return stateFor(now)
    }

    private suspend fun stateFor(transportState: String?) = when (transportState) {
        "PLAYING" -> {
            notePosition()
            SpottyFlyReceiverState.Playing
        }
        "PAUSED_PLAYBACK" -> SpottyFlyReceiverState.Paused
        "TRANSITIONING" -> SpottyFlyReceiverState.Loading
        // It says the same whether the song ran out or someone pressed stop on it. Only a song
        // that got near its end has finished; one stopped early mustn't bring on the next.
        else -> if (length > 0 && reached < length - NEAR_END) SpottyFlyReceiverState.Failed
        else SpottyFlyReceiverState.Idle
    }

    private suspend fun notePosition() {
        // Not every player can say, and then a stop counts as the end.
        val answer = runCatching { transport("GetPositionInfo") }.getOrNull() ?: return
        length = seconds(answer.text("TrackDuration"))
        reached = seconds(answer.text("RelTime"))
    }

    override suspend fun position() = if (reached == 0 && length == 0) null
    else SpottyFlyReceiverPosition(reached * 1000L, length * 1000L)

    override suspend fun seek(positionMs: Long) {
        val to = (positionMs / 1000).toInt()
        val time = "${to / 3600}:${(to / 60 % 60).toString().padStart(2, '0')}:${(to % 60).toString().padStart(2, '0')}"
        transport("Seek", "<Unit>REL_TIME</Unit><Target>$time</Target>")
        reached = to
    }

    private var loudest: Int? = null

    /** The top of its volume scale: often 100, but 32 or so on many radios. */
    private suspend fun loudest(): Int = loudest ?: (device.volumeScale?.let { url ->
        runCatching { volumeMaximum(client.get(url).bodyAsText()) }.getOrNull()
    } ?: 100).also {
        loudest = it
        Logger.withTag("SpottyFly").i { "The DLNA player's volume goes to $it" }
    }

    override suspend fun volumeTop(): Int = loudest()

    override suspend fun volume(): Int? = device.rendering?.let {
        val top = loudest()
        call(it, RENDERING, "GetVolume", "<Channel>Master</Channel>").text("CurrentVolume")?.toIntOrNull()
            ?.let { level -> (level * 100 + top / 2) / top }
    }

    override suspend fun setVolume(volume: Int) {
        val url = device.rendering ?: return
        val level = (volume * loudest() + 50) / 100
        call(url, RENDERING, "SetVolume", "<Channel>Master</Channel><DesiredVolume>$level</DesiredVolume>")
    }

    override suspend fun close() = Unit
}

private const val NEAR_END = 8

/** The maximum of the Volume variable in a RenderingControl description. */
internal fun volumeMaximum(description: String): Int? = parse(description).all("stateVariable")
    .firstOrNull { it.text("name") == "Volume" }?.text("maximum")?.toIntOrNull()?.takeIf { it > 0 }

/** "0:03:25" or "00:03:25.000" as seconds; 0 for anything else. */
internal fun seconds(time: String?): Int {
    val parts = time?.substringBefore('.')?.split(':')?.map { it.toIntOrNull() ?: return 0 } ?: return 0
    return parts.fold(0) { total, part -> total * 60 + part }
}

/** The address this phone would use to talk to [host]. */
internal fun addressToward(host: String): String = DatagramSocket().use {
    it.connect(InetAddress.getByName(host), 9)
    it.localAddress.hostAddress!!.substringBefore('%')
}

/** Finds DLNA players by asking the network, the way UPnP devices expect to be asked. */
class SpottyFlyDlnaFinder(private val client: HttpClient, private val waitMillis: Long = 2_500) : SpottyFlyReceiverFinder {
    override val prefix = "dlna:"
    private var devices: Map<String, DlnaDevice> = emptyMap()

    override suspend fun find(): List<SpottyFlyReceiver> {
        val found = locations().mapNotNull { location ->
            withTimeoutOrNull(3_000) {
                runCatching { dlnaDevice(client.get(location).bodyAsText(), location) }.getOrNull()
            }
        }.distinctBy { it.id }
        devices = found.associateBy { it.id }
        return found.map { SpottyFlyReceiver(it.id, it.name, "DLNA") }
    }

    private suspend fun locations(): Set<String> = withContext(Dispatchers.IO) {
        val found = linkedSetOf<String>()
        DatagramSocket().use { socket ->
            socket.soTimeout = 500
            val group = InetAddress.getByName("239.255.255.250")
            for (target in listOf("urn:schemas-upnp-org:device:MediaRenderer:1", TRANSPORT)) {
                val ask = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\nST: $target\r\n\r\n"
                val bytes = ask.toByteArray()
                socket.send(DatagramPacket(bytes, bytes.size, group, 1900))
            }
            val buffer = ByteArray(2048)
            val end = System.nanoTime() + waitMillis * 1_000_000
            while (System.nanoTime() < end) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val answer = String(packet.data, 0, packet.length)
                val location = answer.lineSequence().firstOrNull { it.startsWith("location:", ignoreCase = true) }
                    ?.substringAfter(':')?.trim() ?: continue
                // An answer may only point at whoever sent it.
                val uri = runCatching { URI(location) }.getOrNull() ?: continue
                if (uri.scheme == "http" && uri.host == packet.address.hostAddress) found += location
            }
        }
        found
    }

    override suspend fun open(id: String): SpottyFlyRenderer {
        val device = devices[id] ?: error("That player is no longer there")
        return DlnaRenderer(client, device, withContext(Dispatchers.IO) { addressToward(device.host) })
    }
}
