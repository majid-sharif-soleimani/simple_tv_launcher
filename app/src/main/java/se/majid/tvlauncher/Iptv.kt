package se.majid.tvlauncher

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.zip.GZIPInputStream

/** One IPTV channel as shown on the home-screen row. */
data class Channel(
    val name: String,
    val url: String,
    val logo: String = "",
    val group: String = "",
    val userAgent: String = "",
    val referrer: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("url", url)
        .put("logo", logo)
        .put("group", group)
        .put("ua", userAgent)
        .put("ref", referrer)

    companion object {
        fun fromJson(o: JSONObject): Channel? {
            val url = o.optString("url").trim()
            if (url.isEmpty()) return null
            return Channel(
                name = o.optString("name").ifBlank { url },
                url = url,
                logo = o.optString("logo"),
                group = o.optString("group"),
                userAgent = o.optString("ua"),
                referrer = o.optString("ref")
            )
        }
    }
}

/** Downloads and parses M3U playlists (e.g. the iptv-org country lists). */
object M3u {

    private const val MAX_BYTES = 12 * 1024 * 1024
    private const val BROWSER_UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    /** Blocking; call from a background thread. Throws on network/HTTP errors. */
    fun fetch(playlistUrl: String): List<Channel> {
        var url = playlistUrl.trim()
        var redirects = 0
        while (true) {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", BROWSER_UA)
            conn.setRequestProperty("Accept-Encoding", "gzip")
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank() || ++redirects > 5) {
                    throw IllegalStateException("HTTP $code")
                }
                url = URI(url).resolve(location).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("HTTP $code")
            }
            val raw = if (conn.contentEncoding?.contains("gzip", true) == true) {
                GZIPInputStream(conn.inputStream)
            } else {
                conn.inputStream
            }
            val text = BufferedReader(InputStreamReader(raw, Charsets.UTF_8)).use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(8192)
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    sb.append(buf, 0, n)
                    if (sb.length > MAX_BYTES) break
                }
                sb.toString()
            }
            conn.disconnect()
            return parse(text, url)
        }
    }

    fun parse(text: String, baseUrl: String = ""): List<Channel> {
        val result = ArrayList<Channel>()
        val seen = HashSet<String>()
        var name = ""
        var logo = ""
        var group = ""
        var userAgent = ""
        var referrer = ""

        fun reset() {
            name = ""; logo = ""; group = ""; userAgent = ""; referrer = ""
        }

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim().trimStart('\uFEFF')
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF", true) -> {
                    reset()
                    logo = attr(line, "tvg-logo")
                    group = attr(line, "group-title")
                    name = displayName(line)
                }
                line.startsWith("#EXTVLCOPT:", true) -> {
                    val opt = line.substringAfter(':')
                    when {
                        opt.startsWith("http-user-agent=", true) ->
                            userAgent = opt.substringAfter('=').trim()
                        opt.startsWith("http-referrer=", true) ->
                            referrer = opt.substringAfter('=').trim()
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    var streamUrl = line
                    var ua = userAgent
                    var ref = referrer
                    // Pipe format: url|User-Agent=...&Referer=...
                    val pipe = streamUrl.indexOf('|')
                    if (pipe >= 0) {
                        val headers = streamUrl.substring(pipe + 1)
                        streamUrl = streamUrl.substring(0, pipe)
                        for (part in headers.split('&')) {
                            val k = part.substringBefore('=').trim().lowercase()
                            val v = part.substringAfter('=', "").trim()
                            if (k == "user-agent") ua = v
                            if (k == "referer" || k == "referrer") ref = v
                        }
                    }
                    streamUrl = resolve(baseUrl, streamUrl.trim())
                    if (streamUrl.isNotEmpty() && seen.add(streamUrl)) {
                        result.add(
                            Channel(
                                name = name.ifBlank { fallbackName(streamUrl) },
                                url = streamUrl,
                                logo = logo,
                                group = group,
                                userAgent = ua,
                                referrer = ref
                            )
                        )
                    }
                    reset()
                }
            }
        }
        return result
    }

    private fun attr(line: String, key: String): String {
        val idx = line.indexOf("$key=\"", ignoreCase = true)
        if (idx < 0) return ""
        val start = idx + key.length + 2
        val end = line.indexOf('"', start)
        return if (end < 0) "" else line.substring(start, end).trim()
    }

    /** Channel name is the part after the first comma that is outside quotes. */
    private fun displayName(line: String): String {
        var inQuotes = false
        for (i in line.indices) {
            val c = line[i]
            if (c == '"') inQuotes = !inQuotes
            if (c == ',' && !inQuotes) return line.substring(i + 1).trim()
        }
        return ""
    }

    private fun resolve(baseUrl: String, url: String): String {
        if (url.startsWith("http://", true) || url.startsWith("https://", true) ||
            url.startsWith("rtsp://", true) || url.startsWith("rtmp://", true)
        ) return url
        if (baseUrl.isBlank()) return url
        return try {
            URI(baseUrl).resolve(url).toString()
        } catch (e: Exception) {
            url
        }
    }

    private fun fallbackName(url: String): String = try {
        val uri = URI(url)
        uri.host ?: url
    } catch (e: Exception) {
        url
    }
}
