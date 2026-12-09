package com.muvio.player.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.TimeUnit

data class DlnaDevice(
    val name: String,
    val location: String,
    val controlUrl: String,
)

object DlnaCaster {
    private const val SSDP_HOST = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val AV_TRANSPORT_NS = "urn:schemas-upnp-org:service:AVTransport:1"
    private val SEARCH_TARGETS = listOf(
        "urn:schemas-upnp-org:service:AVTransport:1",
        "urn:schemas-upnp-org:device:MediaRenderer:1",
    )
    private val locationRegex = Regex("""(?im)^location\s*:\s*(.+)$""")
    private val xmlMediaType = "text/xml; charset=utf-8".toMediaType()

    private val dlnaClient by lazy {
        CatalogEngine.httpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    fun discover(timeoutMs: Long = 1800L): List<DlnaDevice> {
        val locations = LinkedHashSet<String>()
        runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = 250
                val group = InetAddress.getByName(SSDP_HOST)
                for (st in SEARCH_TARGETS) {
                    val payload = buildString {
                        append("M-SEARCH * HTTP/1.1\r\n")
                        append("HOST: $SSDP_HOST:$SSDP_PORT\r\n")
                        append("MAN: \"ssdp:discover\"\r\n")
                        append("MX: 2\r\n")
                        append("ST: $st\r\n\r\n")
                    }.toByteArray(Charsets.US_ASCII)
                    runCatching {
                        socket.send(DatagramPacket(payload, payload.size, group, SSDP_PORT))
                    }
                }
                val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(500L)
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: Exception) {
                        break
                    }
                    val resp = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val loc = locationRegex.find(resp)?.groupValues?.get(1)?.trim().orEmpty()
                    if (loc.startsWith("http://", true) || loc.startsWith("https://", true)) {
                        locations.add(loc)
                    }
                }
            }
        }

        val devices = mutableListOf<DlnaDevice>()
        val seenControl = HashSet<String>()
        for (loc in locations) {
            val xml = runCatching {
                val req = Request.Builder()
                    .url(loc)
                    .header("User-Agent", "Vesper-DLNA/1.0")
                    .build()
                dlnaClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")
            if (xml.isBlank()) continue
            val dev = parseDescription(xml, loc) ?: continue
            if (seenControl.add(dev.controlUrl)) {
                devices.add(dev)
            }
        }
        return devices
    }

    internal fun parseDescription(xml: String, location: String): DlnaDevice? = runCatching {
        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
        parser.setInput(StringReader(xml))
        var friendlyName = ""
        var inService = false
        var serviceType = ""
        var controlPath = ""
        var matchedControl = ""
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "friendlyName" -> if (friendlyName.isEmpty()) friendlyName = parser.nextText().trim()
                        "service" -> {
                            inService = true
                            serviceType = ""
                            controlPath = ""
                        }
                        "serviceType" -> if (inService) serviceType = parser.nextText().trim()
                        "controlURL" -> if (inService) controlPath = parser.nextText().trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "service" && inService) {
                        inService = false
                        if (serviceType.contains("AVTransport:") && controlPath.isNotEmpty() && matchedControl.isEmpty()) {
                            matchedControl = controlPath
                        }
                    }
                }
            }
            event = parser.next()
        }
        if (matchedControl.isEmpty()) return null
        val resolved = URI(location).resolve(matchedControl).toString()
        val host = runCatching { URI(location).host }.getOrNull().orEmpty().ifEmpty { "DLNA 设备" }
        DlnaDevice(
            name = friendlyName.ifEmpty { "电视/盒子 ($host)" },
            location = location,
            controlUrl = resolved,
        )
    }.getOrNull()

    fun cast(device: DlnaDevice, mediaUrl: String, title: String) {
        val clean = CatalogEngine.httpUrl(mediaUrl)
        require(clean.isNotEmpty()) { "投屏仅支持 HTTP / HTTPS 在线视频流地址" }
        val host = runCatching { URI(clean).host }.getOrNull().orEmpty()
        require(host !in setOf("127.0.0.1", "localhost", "::1")) { "本地地址无法投屏到局域网电视" }

        val safeUrl = escapeXml(clean)
        val meta = escapeXml(buildDidl(clean, title))
        val setWithMeta = runCatching {
            soapCall(
                device.controlUrl,
                "SetAVTransportURI",
                "<InstanceID>0</InstanceID><CurrentURI>$safeUrl</CurrentURI><CurrentURIMetaData>$meta</CurrentURIMetaData>",
            )
        }
        if (setWithMeta.isFailure) {
            soapCall(
                device.controlUrl,
                "SetAVTransportURI",
                "<InstanceID>0</InstanceID><CurrentURI>$safeUrl</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>",
            )
        }
        soapCall(
            device.controlUrl,
            "Play",
            "<InstanceID>0</InstanceID><Speed>1</Speed>",
        )
    }

    private fun soapCall(controlUrl: String, action: String, bodyXml: String) {
        val envelope = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
            append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" ")
            append("s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">")
            append("<s:Body><u:$action xmlns:u=\"$AV_TRANSPORT_NS\">")
            append(bodyXml)
            append("</u:$action></s:Body></s:Envelope>")
        }
        val req = Request.Builder()
            .url(controlUrl)
            .header("SOAPAction", "\"$AV_TRANSPORT_NS#$action\"")
            .header("User-Agent", "Vesper-DLNA/1.0")
            .post(envelope.toRequestBody(xmlMediaType))
            .build()
        dlnaClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("设备返回 HTTP ${resp.code}")
            }
        }
    }

    private fun buildDidl(url: String, title: String): String {
        val lower = runCatching { URI(url).path.orEmpty().lowercase() }.getOrDefault("")
        val mime = if (lower.contains(".m3u8")) "application/vnd.apple.mpegurl" else "video/mp4"
        return buildString {
            append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" ")
            append("xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
            append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">")
            append("<item id=\"0\" parentID=\"-1\" restricted=\"1\">")
            append("<dc:title>${escapeXml(title.ifBlank { "Vesper Video" })}</dc:title>")
            append("<upnp:class>object.item.videoItem</upnp:class>")
            append("<res protocolInfo=\"http-get:*:$mime:*\">${escapeXml(url)}</res>")
            append("</item></DIDL-Lite>")
        }
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
