package com.jelan.gaspass

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class OmdownException(message: String, val statusCode: Int = 500) : Exception(message)

data class MediaFile(val url: String, val type: String, val name: String)

data class MediaFormat(
    val id: String,
    val label: String,
    val subtitle: String,
    val kind: String,
    val ext: String,
    val sizeText: String?,
    val downloadUrl: String?,
    val archive: String?,
    val files: List<MediaFile>
) {
    val direct: Boolean get() = downloadUrl != null && archive == null
}

data class MediaInfo(
    val platform: String,
    val title: String,
    val thumbnail: String?,
    val author: String?,
    val authorAvatar: String?,
    val music: String?,
    val duration: String?,
    val views: String?,
    val likes: String?,
    val comments: String?,
    val shares: String?,
    val formats: List<MediaFormat>,
    val cookie: String
)

/**
 * Port dari omdown-fixed (Mujotz) ke Kotlin.
 * Mereverse Next.js server action milik omdown.site.
 */
object OmdownClient {

    private const val BASE_URL = "https://www.omdown.site"
    private const val LOCALE = "id"
    private const val ACTION_FALLBACK = "70516a7ceba440173e417c61be9db79a38ee7b121d"
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    const val ORIGIN = BASE_URL
    const val REFERER = "$BASE_URL/$LOCALE"

    @Volatile
    private var actionId = ACTION_FALLBACK

    private class Http(val status: Int, val body: String, val headers: Map<String, List<String>>)

    private fun http(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        timeoutMs: Int = 30000
    ): Http {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status >= 400) conn.errorStream else conn.inputStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val h = HashMap<String, List<String>>()
            conn.headerFields.forEach { (k, v) -> if (k != null) h[k.lowercase()] = v }
            return Http(status, text, h)
        } finally {
            conn.disconnect()
        }
    }

    private fun statusFromMessage(msg: String): Int = when {
        Regex("batas permintaan|rate.?limit|too many|terlalu banyak|coba lagi dalam", RegexOption.IGNORE_CASE).containsMatchIn(msg) -> 429
        Regex("akses ditolak|access forbidden|forbidden|origin tidak valid", RegexOption.IGNORE_CASE).containsMatchIn(msg) -> 403
        Regex("tidak ditemukan|tidak ada|dihapus|not found|404", RegexOption.IGNORE_CASE).containsMatchIn(msg) -> 404
        Regex("tidak didukung|tidak valid|format tautan|wajib diisi|belum berupa|invalid|unsupported", RegexOption.IGNORE_CASE).containsMatchIn(msg) -> 400
        else -> 500
    }

    private fun readCookies(h: Http): String {
        val jar = LinkedHashMap<String, String>()
        h.headers["set-cookie"]?.forEach { item ->
            val pair = item.substringBefore(';')
            val i = pair.indexOf('=')
            if (i > 0) jar[pair.substring(0, i)] = pair.substring(i + 1)
        }
        return jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun discoverAction(): String? {
        val page = http(
            "$BASE_URL/$LOCALE",
            headers = mapOf("User-Agent" to USER_AGENT, "Accept" to "text/html,application/xhtml+xml")
        )
        if (page.status >= 400) throw OmdownException("Gagal membuka halaman omdown (HTTP ${page.status}).", page.status)
        val chunks = Regex("/_next/static/chunks/[A-Za-z0-9_.-]+\\.js").findAll(page.body).map { it.value }.toSet()
        val re = Regex("createServerReference\\)\\(\"([0-9a-f]{42})\"[^)]*resolveMediaAction")
        for (chunk in chunks) {
            val script = try {
                val r = http(BASE_URL + chunk, headers = mapOf("User-Agent" to USER_AGENT))
                if (r.status < 400) r.body else ""
            } catch (e: Exception) {
                ""
            }
            val m = re.find(script)
            if (m != null) {
                actionId = m.groupValues[1]
                return actionId
            }
        }
        return null
    }

    // ------------------------------------------------------------ flight parser

    private fun parseFlight(body: String): JSONObject? {
        val rows = HashMap<String, String>()
        var pos = 0
        val rowRe = Regex("^([0-9a-f]+):")
        while (pos < body.length) {
            if (body[pos] == ':') {
                val le = body.indexOf('\n', pos)
                pos = if (le == -1) body.length else le + 1
                continue
            }
            val m = rowRe.find(body.substring(pos)) ?: break
            val id = m.groupValues[1]
            val tagIdx = pos + m.value.length
            val tag = if (tagIdx < body.length) body[tagIdx] else ' '
            if (tag == 'T') {
                val comma = body.indexOf(',', tagIdx)
                val len = body.substring(tagIdx + 1, comma).toInt(16)
                val end = minOf(body.length, comma + 1 + len)
                rows[id] = body.substring(comma + 1, end)
                pos = comma + 1 + len
            } else {
                val le = body.indexOf('\n', pos)
                val end = if (le == -1) body.length else le
                rows[id] = body.substring(tagIdx, end)
                pos = end + 1
            }
        }
        val resultId = rows.entries.firstOrNull { it.value.startsWith("{\"success\"") }?.key ?: return null
        val raw = JSONObject(rows[resultId]!!)
        return resolve(raw, rows) as JSONObject
    }

    private fun resolve(value: Any?, rows: Map<String, String>): Any? {
        return when (value) {
            is String -> when {
                value == "\$undefined" || value == "\$null" -> JSONObject.NULL
                Regex("^\\$[0-9a-f]+$").matches(value) -> rows[value.substring(1)] ?: value
                else -> value
            }
            is JSONArray -> {
                for (i in 0 until value.length()) value.put(i, resolve(value.get(i), rows))
                value
            }
            is JSONObject -> {
                val keys = value.keys().asSequence().toList()
                for (k in keys) value.put(k, resolve(value.get(k), rows))
                value
            }
            else -> value
        }
    }

    // ------------------------------------------------------------ helpers

    private fun abs(v: String?): String? = when {
        v.isNullOrBlank() -> null
        v.startsWith("/") -> BASE_URL + v
        else -> v
    }

    private fun JSONObject.str(vararg keys: String): String? {
        for (k in keys) {
            if (!has(k) || isNull(k)) continue
            val v = get(k)
            val s = when (v) {
                is String -> v
                is Number -> v.toString()
                else -> null
            }
            if (!s.isNullOrBlank()) return s
        }
        return null
    }

    /** Cari key di data, lalu di data.stats / data.statistics. */
    private fun JSONObject.stat(vararg keys: String): String? {
        str(*keys)?.let { return it }
        for (nest in listOf("stats", "statistics", "meta")) {
            optJSONObject(nest)?.str(*keys)?.let { return it }
        }
        return null
    }

    private fun compact(raw: String?): String? {
        if (raw == null) return null
        val n = raw.replace(",", "").toDoubleOrNull() ?: return raw
        return when {
            n >= 1_000_000_000 -> trimZero(n / 1_000_000_000) + "B"
            n >= 1_000_000 -> trimZero(n / 1_000_000) + "M"
            n >= 1_000 -> trimZero(n / 1_000) + "K"
            else -> n.toLong().toString()
        }
    }

    private fun trimZero(d: Double): String {
        val s = String.format(java.util.Locale.US, "%.1f", d)
        return s.removeSuffix(".0")
    }

    private fun duration(raw: String?): String? {
        if (raw == null) return null
        if (raw.contains(":")) return raw
        val sec = raw.toDoubleOrNull()?.toLong() ?: return raw
        if (sec <= 0) return null
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    private fun sizeText(f: JSONObject): String? {
        f.str("sizeLabel", "sizeText", "fileSizeLabel", "formattedSize")?.let { return it }
        val n = f.str("size", "fileSize", "filesize", "bytes")?.toDoubleOrNull() ?: return null
        if (n <= 0) return null
        return when {
            n >= 1024 * 1024 * 1024 -> String.format(java.util.Locale.US, "%.2f GB", n / (1024.0 * 1024 * 1024))
            n >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.2f MB", n / (1024.0 * 1024))
            else -> String.format(java.util.Locale.US, "%.2f KB", n / 1024.0)
        }
    }

    private fun safeName(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|]+"), "_").replace(Regex("\\s+"), " ").trim().take(80).ifEmpty { "omdown" }

    // ------------------------------------------------------------ main

    fun resolveMedia(input: String): MediaInfo {
        var url = input.trim()
        val found = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(url)
        url = when {
            found != null -> found.value
            url.isNotEmpty() && !Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url) -> "https://$url"
            else -> url
        }
        if (url.isEmpty()) throw OmdownException("Masukkan URL terlebih dahulu", 400)
        try {
            URL(url)
        } catch (e: Exception) {
            throw OmdownException("URL tidak valid. Tempel tautan publik yang lengkap.", 400)
        }

        for (attempt in 0..1) {
            val res = http(
                "$BASE_URL/$LOCALE",
                method = "POST",
                headers = mapOf(
                    "User-Agent" to USER_AGENT,
                    "Content-Type" to "text/plain;charset=UTF-8",
                    "Accept" to "text/x-component",
                    "Accept-Language" to "id-ID,id;q=0.9,en;q=0.8",
                    "Next-Action" to actionId,
                    "Origin" to ORIGIN,
                    "Referer" to REFERER
                ),
                body = JSONArray().put(url).put("").put(LOCALE).toString()
            )
            val missing = res.headers["x-nextjs-action-not-found"]?.firstOrNull() == "1" ||
                Regex("Server action not found", RegexOption.IGNORE_CASE).containsMatchIn(res.body)
            if (missing && attempt == 0) {
                if (discoverAction() != null) continue
                throw OmdownException("Server action omdown tidak ditemukan. Website mungkin sedang diperbarui.")
            }
            if (res.status >= 400 && !res.body.contains("\"success\"")) {
                throw OmdownException("Omdown membalas HTTP ${res.status}.", res.status)
            }

            val flight = try {
                parseFlight(res.body)
            } catch (e: Exception) {
                null
            } ?: throw OmdownException("Respons mesin omdown tidak dapat dibaca. Coba lagi.")

            if (!flight.optBoolean("success", false)) {
                val err = flight.str("error") ?: "Gagal mengambil media."
                throw OmdownException(err, statusFromMessage(err))
            }
            val data = flight.optJSONObject("data")
            if (data == null || (data.optJSONArray("formats") == null && data.optJSONArray("slides") == null)) {
                throw OmdownException("Media tidak ditemukan atau tidak memiliki data unduhan.", 404)
            }
            return buildInfo(data, readCookies(res))
        }
        throw OmdownException("Gagal memanggil mesin omdown.")
    }

    private fun buildInfo(data: JSONObject, cookie: String): MediaInfo {
        val rawFormats = data.optJSONArray("formats") ?: JSONArray()
        val rawSlides = data.optJSONArray("slides") ?: JSONArray()
        val title = data.str("title") ?: "omdown"
        val base = safeName(title)

        // slides -> files
        val slideFiles = ArrayList<MediaFile>()
        for (i in 0 until rawSlides.length()) {
            val s = rawSlides.optJSONObject(i) ?: continue
            val u = abs(s.str("url", "previewUrl", "thumbnailUrl")) ?: continue
            val type = s.str("type") ?: "image"
            val ext = if (type == "video") "mp4" else if (u.substringBefore('?').endsWith(".png")) "png" else "jpg"
            slideFiles.add(MediaFile(u, type, "$base-${i + 1}.$ext"))
        }

        val parsed = ArrayList<JSONObject>()
        for (i in 0 until rawFormats.length()) rawFormats.optJSONObject(i)?.let { parsed.add(it) }
        fun isDirect(f: JSONObject) = Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(abs(f.str("downloadUrl")) ?: "")
        val directAudio = parsed.filter { it.str("kind") == "audio" && isDirect(it) }

        val formats = ArrayList<MediaFormat>()
        for (f in parsed) {
            val id = f.str("id") ?: continue
            val dl = abs(f.str("downloadUrl"))
            val kind = f.str("kind") ?: "video"
            val ext = (f.str("ext") ?: when (kind) {
                "audio" -> "mp3"
                "image" -> "jpg"
                else -> "mp4"
            }).removePrefix(".")
            val sub = f.str("description", "quality", "subtitle") ?: ""
            var archive: String? = null
            var files: List<MediaFile> = emptyList()
            var direct: String? = if (dl != null && Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(dl)) dl else null

            if (id == "all-slides" || dl == "all-slides") {
                archive = "slides"
                val list = ArrayList(slideFiles)
                val audioCount = Regex("(\\d+)\\s*(?:lagu|audio|mp3|musik|music)", RegexOption.IGNORE_CASE)
                    .find(sub)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                directAudio.take(audioCount).forEachIndexed { n, a ->
                    list.add(MediaFile(abs(a.str("downloadUrl"))!!, "audio", "$base-audio${n + 1}.mp3"))
                }
                files = list
                direct = null
            } else if (id == "all-playlist" || dl == "all-playlist") {
                archive = "playlist"
                files = directAudio.mapIndexed { n, a ->
                    MediaFile(abs(a.str("downloadUrl"))!!, "audio", "${safeName(a.str("label") ?: base)}-${n + 1}.mp3")
                }
                direct = null
            }

            formats.add(
                MediaFormat(
                    id = id,
                    label = f.str("label") ?: id,
                    subtitle = sub,
                    kind = kind,
                    ext = ext,
                    sizeText = sizeText(f),
                    downloadUrl = abs(direct),
                    archive = archive,
                    files = files
                )
            )
        }

        // kalau server hanya mengirim slides tanpa format arsip
        if (formats.none { it.archive != null } && slideFiles.isNotEmpty() && formats.none { it.direct }) {
            formats.add(
                MediaFormat("all-slides", "Semua Foto (${slideFiles.size})", "Kualitas Asli", "image", "jpg", null, null, "slides", slideFiles)
            )
        }
        if (formats.isEmpty()) throw OmdownException("Media tidak memiliki format yang bisa diunduh.", 404)

        val authorName = data.str("author", "authorName", "uploader", "username")
        val handle = data.str("authorUsername", "authorHandle", "authorId", "uniqueId")
        val authorLine = when {
            authorName != null && handle != null && !authorName.contains(handle) ->
                "$authorName (@${handle.removePrefix("@")})"
            else -> authorName ?: handle?.let { "@" + it.removePrefix("@") }
        }

        return MediaInfo(
            platform = data.str("platform") ?: "Media",
            title = title,
            thumbnail = abs(data.str("thumbnail", "thumbnailUrl", "cover", "coverUrl", "previewUrl", "image"))
                ?: slideFiles.firstOrNull { it.type != "audio" }?.url,
            author = authorLine,
            authorAvatar = abs(data.str("authorAvatar", "avatar", "avatarUrl")),
            music = data.str("music", "musicTitle", "sound", "soundTitle", "audioTitle"),
            duration = duration(data.str("duration", "durationText", "durationSec")),
            views = compact(data.stat("views", "viewCount", "playCount", "plays")),
            likes = compact(data.stat("likes", "likeCount", "diggCount")),
            comments = compact(data.stat("comments", "commentCount")),
            shares = compact(data.stat("shares", "shareCount")),
            formats = formats,
            cookie = cookie
        )
    }
}
