package com.jelan.gaspass

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Port Kotlin dari scraper "rip-linkvertise-bypass" (Razeerh).
 * Menyelesaikan link Work.ink, Lootlabs/Lootlink/Lootdest, LockR dan AdMaven langsung
 * di dalam aplikasi lewat resolver https://rip.linkvertise.lol/ (api.linkvertise.lol),
 * lengkap dengan penyelesaian tantangan Royal-Guard (proof-of-work SHA-256) otomatis.
 * Pengguna tidak pernah dibawa keluar ke web apa pun.
 */
object RipResolver {

    private const val SITE_URL = "https://rip.linkvertise.lol"
    private const val API_BASE = "https://api.linkvertise.lol"
    private const val DEFAULT_TIMEOUT_MS = 90_000L
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val MAX_API_REDIRECTS = 8
    private const val MAX_API_ATTEMPTS = 3
    private const val MAX_SOURCE_REDIRECTS = 6
    private const val MAX_BODY_BYTES = 1024 * 1024
    private const val MAX_POW_NONCE = 20_000_000L

    private val USER_AGENTS = listOf(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36",
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    )

    private val HTTP_REGEX = Regex("^https?://", RegexOption.IGNORE_CASE)
    // Toleran terhadap variasi markup (urutan atribut, tanda kutip tunggal/ganda, spasi).
    private val POW_SPEC_REGEX = Regex(
        "<script\\b[^>]*\\bid=[\"']rg-pow[\"'][^>]*>([\\s\\S]*?)</script>",
        RegexOption.IGNORE_CASE
    )
    private val CSRF_INPUT_REGEX = Regex("<input\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ATTR_NAME_REGEX = Regex("\\bname=[\"']rg_csrf[\"']", RegexOption.IGNORE_CASE)
    private val ATTR_VALUE_REGEX = Regex("\\bvalue=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

    /** Kegagalan dari satu panggilan resolver. */
    private class EngineError(
        val code: String,
        val message: String,
        val status: Int,
        val retryable: Boolean
    )

    private class EngineOut(val result: String?, val error: EngineError?)

    private class Reply(
        val status: Int,
        val contentType: String,
        val location: String?,
        val conn: HttpURLConnection
    )

    private class Challenge(val spec: JSONObject, val csrf: String)

    private class Session {
        val cookies = LinkedHashMap<String, String>()
        val userAgent: String = USER_AGENTS.random()

        fun header(): String = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

        fun absorb(conn: HttpURLConnection) {
            val fields = conn.headerFields ?: return
            for ((key, values) in fields) {
                if (key == null || !key.equals("Set-Cookie", ignoreCase = true) || values == null) continue
                for (raw in values) {
                    val first = raw.split(';')[0]
                    val idx = first.indexOf('=')
                    if (idx <= 0) continue
                    val name = first.substring(0, idx).trim()
                    val value = first.substring(idx + 1).trim()
                    if (name.isEmpty()) continue
                    if (value.isEmpty()) cookies.remove(name) else cookies[name] = value
                }
            }
        }
    }

    // ---------------------------------------------------------------- public API

    /**
     * Mengembalikan URL tujuan hasil bypass, atau melempar [BypassException] dengan pesan yang
     * bisa langsung ditampilkan ke pengguna.
     */
    fun resolve(href: String): String {
        try {
            var target = href
            var out = requestEngine(Session(), target)

            // Kalau resolver menolak URL asli, coba lagi dengan tujuan redirect HTTP-nya
            // (mis. short link yang mengarah ke domain Loot/Work.ink sebenarnya).
            if (out.result == null && out.error?.code == "UNSUPPORTED_URL") {
                val redirected = followSourceRedirects(href)
                if (redirected != null && redirected != href) {
                    target = redirected
                    out = requestEngine(Session(), target)
                }
            }

            val result = out.result
            if (result == null) {
                val err = out.error
                throw BypassException(
                    userMessage(err),
                    err?.status ?: 500
                )
            }
            if (!HTTP_REGEX.containsMatchIn(result) || result.any { it.isWhitespace() }) {
                throw BypassException("Layanan bypass mengembalikan link yang tidak valid", 502)
            }
            if (result.equals(href, ignoreCase = true) || result.equals(target, ignoreCase = true)) {
                throw BypassException("Link ini belum bisa dibuka oleh layanan bypass", 422)
            }
            return result
        } catch (e: BypassException) {
            throw e
        } catch (e: Exception) {
            throw BypassException("Gagal memproses bypass link: ${e.message ?: "kesalahan tak dikenal"}", 500)
        }
    }

    private fun userMessage(err: EngineError?): String = when (err?.code) {
        null -> "Gagal memproses bypass link"
        "UNSUPPORTED_URL" -> "Link ini belum didukung oleh layanan bypass"
        "ENGINE_TIMEOUT" -> "Layanan bypass timeout, coba lagi"
        "NETWORK_ERROR" -> err.message
        "HTTP_429" -> "Layanan bypass sedang sibuk, coba lagi sebentar lagi"
        "HTTP_403" -> "Akses ke layanan bypass ditolak, coba lagi nanti"
        else -> err.message
    }

    // ---------------------------------------------------------------- engine

    private fun requestEngine(session: Session, targetUrl: String): EngineOut {
        var last: EngineOut? = null
        for (attempt in 1..MAX_API_ATTEMPTS) {
            last = callEngineOnce(session, targetUrl)
            if (last.result != null) break
            if (last.error?.retryable != true) break
            if (attempt >= MAX_API_ATTEMPTS) break
            try {
                Thread.sleep(1200)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        return last ?: EngineOut(null, EngineError("EMPTY_RESULT", "Gagal memproses bypass link", 500, false))
    }

    private fun fail(code: String, message: String, status: Int, retryable: Boolean = false) =
        EngineOut(null, EngineError(code, message, status, retryable))

    private fun apiUrlFor(targetUrl: String): String =
        "$API_BASE/backend/bypass?url=${enc(targetUrl)}&verbose=true"

    private fun callEngineOnce(session: Session, targetUrl: String): EngineOut {
        val apiUrl = apiUrlFor(targetUrl)
        val deadline = System.currentTimeMillis() + DEFAULT_TIMEOUT_MS
        var currentUrl = apiUrl

        try {
            for (hop in 0..MAX_API_REDIRECTS) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) {
                    return fail("ENGINE_TIMEOUT", "Resolver timed out", 504, true)
                }

                val reply = open(
                    currentUrl, "GET", session,
                    mapOf(
                        "Accept" to "text/html,application/xhtml+xml,text/event-stream,application/json;q=0.9,*/*;q=0.8",
                        "Referer" to "$SITE_URL/"
                    ),
                    null, remaining
                )
                val conn = reply.conn
                try {
                    session.absorb(conn)

                    // Redirect dari resolver
                    if (isRedirect(reply.status)) {
                        val next = resolveLocation(currentUrl, reply.location)
                            ?: return fail("HTTP_ERROR", "Resolver mengembalikan redirect yang tidak valid", 502)
                        currentUrl = next
                        continue
                    }

                    when {
                        reply.status == 429 || reply.status >= 500 -> {
                            return fail(
                                "HTTP_${reply.status}",
                                "Resolver returned HTTP ${reply.status}",
                                reply.status, true
                            )
                        }
                        reply.status == 403 -> {
                            return fail("HTTP_403", "Resolver access was forbidden", 403, false)
                        }
                        reply.status != 200 -> {
                            return fail("HTTP_ERROR", "Unexpected resolver status: HTTP ${reply.status}", reply.status)
                        }
                    }

                    val type = reply.contentType.lowercase()
                    when {
                        type.contains("text/event-stream") -> return readSse(conn)

                        type.contains("application/json") -> {
                            return parseJson(readBody(conn, MAX_BODY_BYTES))
                        }

                        type.contains("text/html") -> {
                            val html = readBody(conn, MAX_BODY_BYTES)
                            val challenge = extractChallenge(html)
                                ?: return fail(
                                    "UNEXPECTED_HTML",
                                    "Resolver mengembalikan halaman HTML yang tidak dikenal",
                                    502, true
                                )

                            val pow = solveProofOfWork(challenge.spec, deadline)
                            val form = listOf(
                                "rg_pow_prefix" to challenge.spec.optString("prefix", ""),
                                "rg_pow_exp" to jsString(challenge.spec.opt("exp")),
                                "rg_pow_diff" to numString(pow.difficulty),
                                "rg_pow_sig" to challenge.spec.optString("sig", ""),
                                "rg_pow_nonce" to pow.nonce.toString(),
                                "rg_csrf" to challenge.csrf
                            ).joinToString("&") { "${enc(it.first)}=${enc(it.second)}" }

                            val postRemaining = deadline - System.currentTimeMillis()
                            if (postRemaining <= 0) {
                                return fail("ENGINE_TIMEOUT", "Resolver timed out", 504, true)
                            }
                            val post = open(
                                apiUrl, "POST", session,
                                mapOf(
                                    "Accept" to "text/html,text/event-stream,application/json;q=0.9,*/*;q=0.8",
                                    "Content-Type" to "application/x-www-form-urlencoded",
                                    "Referer" to apiUrl
                                ),
                                form, postRemaining
                            )
                            try {
                                session.absorb(post.conn)
                                if (isRedirect(post.status) && post.location != null) {
                                    val next = resolveLocation(apiUrl, post.location)
                                        ?: return fail(
                                            "CHALLENGE_FAILED",
                                            "Royal-Guard menerima proof tetapi redirect tidak valid",
                                            502, true
                                        )
                                    currentUrl = next
                                    continue
                                }
                                if (post.status == 200) {
                                    currentUrl = apiUrl
                                    continue
                                }
                                return fail(
                                    "CHALLENGE_FAILED",
                                    "Royal-Guard menolak proof (HTTP ${post.status})",
                                    post.status, true
                                )
                            } finally {
                                post.conn.disconnect()
                            }
                        }

                        else -> {
                            return fail(
                                "UNEXPECTED_CONTENT",
                                "Resolver returned unsupported content type: ${reply.contentType.ifEmpty { "unknown" }}",
                                502
                            )
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            }
            return fail("TOO_MANY_REDIRECTS", "Resolver redirect limit exceeded", 508)
        } catch (e: java.net.UnknownHostException) {
            return fail("NETWORK_ERROR", "Tidak ada koneksi internet", 503, true)
        } catch (e: java.net.SocketTimeoutException) {
            return fail("ENGINE_TIMEOUT", "Koneksi timeout, coba lagi", 504, true)
        } catch (e: java.io.IOException) {
            return fail("NETWORK_ERROR", "Gagal terhubung: ${e.message ?: "kesalahan jaringan"}", 503, true)
        } catch (e: PowTimeout) {
            return fail("ENGINE_TIMEOUT", "Royal-Guard proof-of-work timed out", 504, true)
        } catch (e: BypassException) {
            return fail("CHALLENGE_FAILED", e.message ?: "Royal-Guard gagal", e.statusCode, false)
        }
    }

    // ---------------------------------------------------------------- stream / json

    /** Membaca stream SSE dan berhenti begitu ada hasil sukses / error dari resolver. */
    private fun readSse(conn: HttpURLConnection): EngineOut {
        val stream = conn.inputStream
            ?: return fail("EMPTY_RESULT", "Resolver mengembalikan stream kosong", 502, true)

        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            while (true) {
                val raw = reader.readLine() ?: break
                val line = raw.trimEnd('\r')
                if (line.isEmpty() || line.startsWith(":")) continue
                if (!line.startsWith("data:")) continue

                val payload = line.substring(5).trim()
                if (payload.isEmpty() || payload == "[DONE]") continue

                val data = try {
                    JSONObject(payload)
                } catch (_: Exception) {
                    continue
                }

                val status = data.optString("status", "")
                if (status == "success" && data.opt("success") != false) {
                    val res = jsString(data.opt("result")).trim()
                    if (res.isNotEmpty()) return EngineOut(res, null)
                } else if (status == "error") {
                    val msg = jsString(data.opt("result")).ifBlank { jsString(data.opt("message")) }
                        .ifBlank { "Bypass failed" }.trim()
                    return EngineOut(null, classifyError(msg))
                }
            }
        }

        return fail(
            "EMPTY_RESULT",
            "Resolver menutup stream sebelum memberi link tujuan",
            502, true
        )
    }

    private fun parseJson(body: String): EngineOut {
        val data = try {
            JSONObject(body.trim())
        } catch (_: Exception) {
            null
        }

        if (data != null) {
            val res = jsString(data.opt("result")).trim()
            if (data.opt("success") == true && res.isNotEmpty()) return EngineOut(res, null)
            if (data.opt("success") == false || res.isNotEmpty()) {
                val msg = res.ifEmpty { jsString(data.opt("message")).ifBlank { "Bypass failed" } }
                return EngineOut(null, classifyError(msg))
            }
        }
        return fail("EMPTY_RESULT", "Resolver mengembalikan respons kosong", 502)
    }

    private fun classifyError(message: String): EngineError {
        val text = message.trim().ifEmpty { "Bypass failed" }
        val lower = text.lowercase()
        return when {
            lower.contains("unsupported") ->
                EngineError("UNSUPPORTED_URL", text, 422, false)
            lower.contains("timeout") || lower.contains("timed out") ->
                EngineError("ENGINE_TIMEOUT", text, 504, true)
            lower.contains("empty") || lower.contains("no result") ->
                EngineError("EMPTY_RESULT", text, 404, true)
            else -> EngineError("BYPASS_FAILED", text, 422, false)
        }
    }

    // ---------------------------------------------------------------- Royal-Guard PoW

    private class PowTimeout : Exception()

    private class PowResult(val nonce: Long, val difficulty: Double)

    private fun extractChallenge(html: String): Challenge? {
        val spec = POW_SPEC_REGEX.find(html)?.groupValues?.get(1) ?: return null
        var csrf: String? = null
        for (m in CSRF_INPUT_REGEX.findAll(html)) {
            if (!ATTR_NAME_REGEX.containsMatchIn(m.value)) continue
            csrf = ATTR_VALUE_REGEX.find(m.value)?.groupValues?.get(1)
            if (csrf != null) break
        }
        if (csrf == null) return null
        val json = try {
            JSONObject(spec.trim())
        } catch (_: Exception) {
            return null
        }
        if (json.optString("prefix", "").isEmpty()) return null
        return Challenge(json, csrf!!)
    }

    private fun solveProofOfWork(spec: JSONObject, deadline: Long): PowResult {
        val prefix = spec.optString("prefix", "")
        if (prefix.isEmpty()) throw BypassException("Royal-Guard challenge tidak punya prefix", 502)

        val parsed = jsString(spec.opt("diff")).trim().toDoubleOrNull()
        val difficulty = if (parsed != null && parsed.isFinite() && parsed > 0) parsed else 4.5
        val bits = Math.round(difficulty * 4).toInt()

        val digest = MessageDigest.getInstance("SHA-256")
        val prefixBytes = "$prefix:".toByteArray(Charsets.UTF_8)
        var nonce = 0L

        while (true) {
            if ((nonce and 0x3fffL) == 0L && System.currentTimeMillis() >= deadline) throw PowTimeout()

            digest.reset()
            digest.update(prefixBytes)
            digest.update(nonce.toString().toByteArray(Charsets.UTF_8))
            val hash = digest.digest()

            if (leadingBitsAreZero(hash, bits)) {
                return PowResult(nonce, difficulty)
            }

            nonce += 1
            if (nonce > MAX_POW_NONCE) {
                throw BypassException("Royal-Guard proof-of-work melebihi batas nonce", 504)
            }
        }
    }

    /**
     * Setara dengan versi JS (ambil ceil(bits/4) karakter hex pertama, geser kanan sisa bit,
     * harus 0): artinya `bits` bit pertama dari hash semuanya nol.
     */
    private fun leadingBitsAreZero(hash: ByteArray, bits: Int): Boolean {
        var remaining = bits
        var i = 0
        while (remaining > 0 && i < hash.size) {
            val b = hash[i].toInt() and 0xff
            if (remaining >= 8) {
                if (b != 0) return false
                remaining -= 8
            } else {
                if ((b ushr (8 - remaining)) != 0) return false
                remaining = 0
            }
            i++
        }
        return true
    }

    // ---------------------------------------------------------------- source redirect

    /** Ikuti redirect HTTP link asal (tanpa body) dan kembalikan URL akhirnya. */
    private fun followSourceRedirects(startUrl: String): String? {
        var current = startUrl
        try {
            for (i in 0..MAX_SOURCE_REDIRECTS) {
                val conn = URL(current).openConnection() as HttpURLConnection
                try {
                    conn.requestMethod = "GET"
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 15_000
                    conn.setRequestProperty("User-Agent", USER_AGENTS[0])
                    conn.setRequestProperty("Accept", "text/html,*/*;q=0.8")
                    val status = conn.responseCode
                    if (!isRedirect(status)) return current
                    val next = resolveLocation(current, conn.getHeaderField("Location")) ?: return current
                    current = next
                } finally {
                    conn.disconnect()
                }
            }
        } catch (_: Exception) {
            return null
        }
        return current
    }

    // ---------------------------------------------------------------- HTTP helpers

    private fun open(
        urlStr: String,
        method: String,
        session: Session,
        extra: Map<String, String>,
        body: String?,
        remainingMs: Long
    ): Reply {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        try {
            val timeout = remainingMs.coerceIn(1_000L, DEFAULT_TIMEOUT_MS).toInt()
            conn.requestMethod = method
            conn.instanceFollowRedirects = false
            conn.connectTimeout = minOf(CONNECT_TIMEOUT_MS, timeout)
            conn.readTimeout = timeout
            conn.setRequestProperty("User-Agent", session.userAgent)
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.setRequestProperty("Origin", API_BASE)
            conn.setRequestProperty("Referer", "$SITE_URL/")
            val cookie = session.header()
            if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", cookie)
            for ((k, v) in extra) conn.setRequestProperty(k, v)

            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }

            val status = conn.responseCode
            return Reply(
                status = status,
                contentType = conn.contentType ?: "",
                location = conn.getHeaderField("Location"),
                conn = conn
            )
        } catch (e: Exception) {
            conn.disconnect()
            throw e
        }
    }

    private fun readBody(conn: HttpURLConnection, maxBytes: Int): String {
        val stream = (if (conn.responseCode >= 400) conn.errorStream else conn.inputStream) ?: return ""
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        stream.use { s ->
            while (out.size() < maxBytes) {
                val n = s.read(buf, 0, minOf(buf.size, maxBytes - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
        }
        return out.toString("UTF-8")
    }

    private fun isRedirect(status: Int): Boolean =
        status == 301 || status == 302 || status == 303 || status == 307 || status == 308

    private fun resolveLocation(base: String, location: String?): String? {
        if (location.isNullOrBlank()) return null
        return try {
            URI(base).resolve(location.trim()).toString().takeIf { HTTP_REGEX.containsMatchIn(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** Meniru String(value) di JS: angka bulat tidak diberi ".0". */
    private fun jsString(v: Any?): String = when (v) {
        null, JSONObject.NULL -> ""
        is Double -> numString(v)
        is Float -> numString(v.toDouble())
        else -> v.toString()
    }

    private fun numString(d: Double): String =
        if (d.isFinite() && d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()
}
