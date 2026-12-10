package com.jelan.gaspass

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class BypassException(message: String, val statusCode: Int = 500) : Exception(message)

data class ProviderInfo(
    val provider: String,
    val hostname: String,
    val matchedDomain: String?,
    val slug: String?
)

data class BypassResult(
    val status: Int,
    val input: String,
    val url: String,
    val message: String?,
    val provider: ProviderInfo,
    // Semua link tujuan yang ditemukan pada respons (url selalu ada di posisi pertama).
    // Biasanya cuma 1 (kasus normal), tapi beberapa provider (mis. sub2unlock/link2unlock)
    // bisa membalas lebih dari satu link sekaligus (YouTube + Instagram + dst).
    val urls: List<String> = listOf(url)
)

/**
 * Port dari skiplink.js (Skip Link Bypass Scraper by XvnSynC).
 * Memakai layanan https://sannxyz.my.id/ untuk memproses link, dan RipResolver
 * (rip.linkvertise.lol) untuk Loot/Work.ink/Lockr/AdMaven.
 */
object Bypasser {

    private const val BASE_URL = "https://sannxyz.my.id/"
    private const val PROCESS_URL = "https://sannxyz.my.id/process"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    // Provider yang diselesaikan langsung di dalam aplikasi lewat RipResolver
    // (port scraper rip-linkvertise-bypass): Lootlabs/Lootlink/Lootdest, Work.ink, LockR, AdMaven.
    // Linkvertise sengaja tidak dimasukkan, tetap lewat sannxyz.

    /** Rule domain: provider id, kata kunci label host, dan akhiran domain. */
    private class RipRule(val id: String, val labels: List<String>, val suffixes: List<String>)

    private val RIP_RULES: List<RipRule> = listOf(
        RipRule("lootlabs", listOf("lootlabs", "loot-labs"), listOf("lootlabs.gg")),
        RipRule("lootlink", listOf("lootlink", "loot-link", "lootlinks", "loot-links"), listOf("loot-link.com", "loot-links.com")),
        RipRule("lootdest", listOf("lootdest", "loot-dest"), listOf("lootdest.org")),
        RipRule("workink", emptyList(), listOf("work.ink", "workink.net")),
        RipRule("lockr", emptyList(), listOf("lockr.so", "lockr.net")),
        RipRule("admaven", emptyList(), listOf("free-content.pro", "free-content.net", "admaven.com", "admaven.co"))
    )

    private val HTTP_REGEX = Regex("^https?://", RegexOption.IGNORE_CASE)

    private val PROVIDERS: List<Pair<String, List<String>>> = listOf(
        "sfl" to listOf("sfl.gl", "sfl.ink", "sfl.io", "sfl.xyz"),
        "movelink" to listOf("movelink.id", "movelink.my.id", "movelink.site", "movelink.xyz", "movelink.co"),
        "safelink" to listOf("safelink.id", "safelink.my.id", "safelinku.com", "safelinkblogger.com"),
        "ouo" to listOf("ouo.io", "ouo.press"),
        "shrink" to listOf("shrinkme.io", "shrinkearn.com", "shrinke.me"),
        "linkvertise" to listOf("linkvertise.com", "link-to.net", "link-hub.net", "link-target.net"),
        "shorte" to listOf("sh.st", "gestyy.com", "corneey.com"),
        "adfly" to listOf("adf.ly", "j.gs", "q.gs", "u.bb"),
        "cuty" to listOf("cuty.io", "cutty.app"),
        "exe" to listOf("exe.io", "exey.io"),
        "fc" to listOf("fc.lc", "fc-lc.xyz"),
        "gplinks" to listOf("gplinks.co"),
        "shorte_st" to listOf("shorte.st"),
        "sub4unlock" to listOf("sub4unlock.com", "sub2unlock.com", "sub2unlock.net"),
        "bitly" to listOf("bit.ly"),
        "tinyurl" to listOf("tinyurl.com"),
        "mboost" to listOf("mboost.me")
    )

    private class HttpResult(val status: Int, val body: String, val setCookies: List<String>)

    private class Extracted(
        val url: String?,
        val urls: List<String>,
        val message: String?,
        val serverOk: Boolean?
    )

    // ---------------------------------------------------------------- public API

    fun bypass(rawInput: String): BypassResult {
        val (href, info) = inspectUrl(rawInput)

        // Urutan layanan: provider Loot/Work.ink/Lockr/AdMaven lewat RIP resolver dulu,
        // provider lain (termasuk SFL dan Linkvertise) lewat sannxyz dulu. Kalau layanan utama
        // gagal, otomatis dicoba layanan cadangan supaya tidak berhenti di satu server saja.
        val ripFirst = isRipProvider(info.provider)
        val order = if (ripFirst) listOf(true, false) else listOf(false, true)

        var firstError: BypassException? = null
        for (useRip in order) {
            try {
                return if (useRip) bypassViaRip(href, info) else bypassViaSannxyzRetry(href, info)
            } catch (e: BypassException) {
                if (firstError == null) firstError = e
            }
        }
        throw firstError ?: BypassException("Gagal memproses bypass link", 500)
    }

    /**
     * sannxyz kadang membalas "Tautan tidak dapat diproses saat ini" (ok=false) untuk
     * permintaan yang sebenarnya valid — terutama kalau sesi (cookie+csrf) masih baru banget,
     * misalnya tepat setelah aplikasi baru diinstal. Sesi yang "baru lahir" dan langsung dipakai
     * kirim request keliatan seperti bot di mata server, jadi kita JANGAN buang sesi itu dan
     * minta sesi baru lagi tiap retry (itu malah bikin selalu kena tolak). Sesi yang sudah ada
     * dipakai ulang selama masih valid; sesi baru cuma diambil kalau belum ada / kedaluwarsa /
     * server bilang csrf-nya memang tidak valid.
     */
    private fun bypassViaSannxyzRetry(href: String, info: ProviderInfo): BypassResult {
        var lastError: BypassException? = null
        for (attempt in 1..3) {
            try {
                val session = SannxyzSession.obtain(forceRefresh = attempt > 1 && lastError?.statusCode == 502)
                return bypassViaSannxyz(href, info, session)
            } catch (e: BypassException) {
                lastError = e
                // csrf/cookie beneran basi -> buang sesi supaya percobaan berikut ambil yang baru
                if (e.statusCode == 502 || e.statusCode == 403) SannxyzSession.invalidate()
                if (attempt == 3) break
                try {
                    // Jeda lebih panjang & TIDAK mengambil sesi baru di antara percobaan,
                    // supaya sesi yang sama "mengendap" dulu sebelum dicoba lagi.
                    Thread.sleep(1500L * attempt)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        throw lastError ?: BypassException("Gagal memproses bypass link", 500)
    }

    /**
     * Panggil ini sedini mungkin (mis. saat MainActivity dibuka) supaya ada jeda waktu
     * antara "sesi dibuat" dan "sesi dipakai", bukan dipakai milidetik setelah dibuat.
     * Aman dipanggil dari thread background, cukup sekali, boleh berkali-kali (no-op
     * kalau sesi masih fresh).
     */
    fun warmUp() {
        try {
            SannxyzSession.obtain(forceRefresh = false)
        } catch (_: Exception) {
            // Diamkan; bypass asli nanti yang akan coba ambil sesi lagi kalau perlu.
        }
    }

    /** Sesi (cookie + token csrf) sannxyz, dipakai ulang antar-percobaan & antar-permintaan. */
    private object SannxyzSession {
        private const val TTL_MS = 8 * 60 * 1000L
        data class Data(val cookie: String, val csrfName: String, val csrfHash: String, val fetchedAt: Long)

        @Volatile private var cached: Data? = null

        @Synchronized
        fun obtain(forceRefresh: Boolean): Data {
            val now = System.currentTimeMillis()
            val current = cached
            if (!forceRefresh && current != null && now - current.fetchedAt < TTL_MS) return current

            val page = request(
                BASE_URL, "GET",
                mapOf(
                    "User-Agent" to UA,
                    "Accept-Language" to "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7",
                    "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                ),
                null, 20000
            )
            if (page.status < 200 || page.status >= 400) {
                throw BypassException("Gagal memuat halaman awal (HTTP ${page.status})", page.status)
            }
            val cookieHeader = buildCookieHeader(page.setCookies)
            val (csrfName, csrfHash) = extractCsrf(page.body)
            if (csrfHash.isEmpty()) {
                throw BypassException("Token CSRF tidak ditemukan pada halaman", 502)
            }
            val fresh = Data(cookieHeader, csrfName, csrfHash, now)
            cached = fresh
            return fresh
        }

        @Synchronized
        fun invalidate() {
            cached = null
        }
    }

    // ---------------------------------------------------------------- RIP resolver

    private fun isRipProvider(provider: String): Boolean = RIP_RULES.any { it.id == provider }

    private fun matchRipRule(host: String): Pair<String, String>? {
        val labels = host.split('.')
        for (rule in RIP_RULES) {
            for (suffix in rule.suffixes) {
                if (host == suffix || host.endsWith(".$suffix")) return rule.id to suffix
            }
            for (key in rule.labels) {
                if (labels.contains(key)) return rule.id to host
            }
        }
        return null
    }

    private fun bypassViaRip(href: String, info: ProviderInfo): BypassResult {
        val target = RipResolver.resolve(href)
        return BypassResult(
            status = 200,
            input = href,
            url = target,
            message = null,
            provider = info
        )
    }

    // ---------------------------------------------------------------- sannxyz.my.id

    private fun bypassViaSannxyz(href: String, info: ProviderInfo, session: SannxyzSession.Data): BypassResult {
        val commonHeaders = mapOf(
            "User-Agent" to UA,
            "Accept-Language" to "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7"
        )

        // Sesi (cookie + token CSRF) dipakai ulang dari cache -- lihat SannxyzSession.
        val cookieHeader = session.cookie
        val csrfName = session.csrfName
        val csrfHash = session.csrfHash

        // Kirim URL ke endpoint proses
        val form = "${enc(csrfName)}=${enc(csrfHash)}&url=${enc(href)}"
        val postHeaders = HashMap<String, String>(commonHeaders)
        postHeaders["Accept"] = "application/json, text/plain, */*"
        postHeaders["Content-Type"] = "application/x-www-form-urlencoded; charset=UTF-8"
        postHeaders["X-Requested-With"] = "XMLHttpRequest"
        postHeaders["Origin"] = "https://sannxyz.my.id"
        postHeaders["Referer"] = BASE_URL
        if (cookieHeader.isNotEmpty()) postHeaders["Cookie"] = cookieHeader

        val res = request(PROCESS_URL, "POST", postHeaders, form, 40000)
        val extracted = extractSkipLink(res.body)

        if (res.status >= 400 || extracted.serverOk == false) {
            val code = if (res.status >= 400) res.status else 400
            throw BypassException(extracted.message ?: "Permintaan gagal (HTTP ${res.status})", code)
        }

        val target = extracted.url
            ?: throw BypassException("Link tujuan tidak ditemukan pada respons", 404)

        // target selalu diletakkan pertama, baru diikuti link lain (kalau ada) yang
        // ditemukan di respons, supaya urutan konsisten dan tidak ada duplikat.
        val allUrls = LinkedHashSet<String>()
        allUrls.add(target)
        allUrls.addAll(extracted.urls)

        return BypassResult(
            status = if (res.status == 0) 200 else res.status,
            input = href,
            url = target,
            message = extracted.message,
            provider = info,
            urls = allUrls.toList()
        )
    }

    // ---------------------------------------------------------------- URL handling

    private fun normalizeUrl(raw: String): String {
        var trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        // Kalau yang ditempel berisi teks lain di samping link, ambil linknya saja
        if (trimmed.any { it.isWhitespace() }) {
            Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(trimmed)?.let { trimmed = it.value }
        }
        if (HTTP_REGEX.containsMatchIn(trimmed)) return trimmed
        return "https://$trimmed"
    }

    private fun detectProvider(hostname: String): Pair<String, String?> {
        val host = hostname.lowercase().removePrefix("www.")
        if (host.isEmpty()) return "unknown" to null

        matchRipRule(host)?.let { return it }

        for ((provider, domains) in PROVIDERS) {
            for (domain in domains) {
                if (host == domain || host.endsWith(".$domain")) return provider to domain
            }
        }
        val parts = host.split('.')
        val baseName = if (parts.size > 1) parts[0] else host
        return (if (baseName.isEmpty()) "unknown" else baseName) to host
    }

    private fun inspectUrl(rawInput: String): Pair<String, ProviderInfo> {
        val normalized = normalizeUrl(rawInput)
        if (normalized.isEmpty()) {
            throw BypassException("Input URL skip link kosong atau tidak valid", 400)
        }

        val parsed = try {
            URL(normalized)
        } catch (e: Exception) {
            throw BypassException("Format URL tidak valid", 400)
        }

        val protocol = parsed.protocol?.lowercase()
        val hostname = parsed.host?.lowercase().orEmpty()
        if ((protocol != "http" && protocol != "https") || !hostname.contains('.')) {
            throw BypassException("Format URL tidak valid", 400)
        }

        val (provider, matched) = detectProvider(hostname)
        val slug = parsed.path.orEmpty().trim('/').ifEmpty { null }

        return parsed.toString() to ProviderInfo(provider, hostname, matched, slug)
    }

    // ---------------------------------------------------------------- HTTP

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun request(
        urlStr: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
        timeoutMs: Int
    ): HttpResult {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            for ((k, v) in headers) conn.setRequestProperty(k, v)

            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }

            val status = conn.responseCode
            val stream = if (status >= 400) conn.errorStream else conn.inputStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""

            val cookies = ArrayList<String>()
            conn.headerFields?.forEach { (key, values) ->
                if (key != null && key.equals("Set-Cookie", ignoreCase = true) && values != null) {
                    cookies.addAll(values)
                }
            }
            return HttpResult(status, text, cookies)
        } catch (e: java.net.UnknownHostException) {
            throw BypassException("Tidak ada koneksi internet", 503)
        } catch (e: java.net.SocketTimeoutException) {
            throw BypassException("Koneksi timeout, coba lagi", 504)
        } catch (e: java.io.IOException) {
            throw BypassException("Gagal terhubung: ${e.message ?: "kesalahan jaringan"}", 503)
        } finally {
            conn.disconnect()
        }
    }

    private fun buildCookieHeader(setCookies: List<String>): String {
        val map = LinkedHashMap<String, String>()
        for (entry in setCookies) {
            val pair = entry.split(';')[0].trim()
            val idx = pair.indexOf('=')
            if (idx > 0) map[pair.substring(0, idx).trim()] = pair.substring(idx + 1).trim()
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    // ---------------------------------------------------------------- parsing

    private fun extractCsrf(html: String): Pair<String, String> {
        val inputRegex = Regex("<input[^>]*>", RegexOption.IGNORE_CASE)
        val nameRegex = Regex("name=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
        val valueRegex = Regex("value=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)

        for (m in inputRegex.findAll(html)) {
            val tag = m.value
            val name = nameRegex.find(tag)?.groupValues?.get(1) ?: continue
            if (!name.contains("csrf", ignoreCase = true)) continue
            val value = valueRegex.find(tag)?.groupValues?.get(1) ?: continue
            if (value.isNotEmpty()) return name to value
        }
        return "csrf_test_name" to ""
    }

    private fun stripTags(str: String): String {
        return str
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun isIgnoredHost(u: String): Boolean =
        u.contains("sannxyz.my.id") || u.contains("sfl.gl")

    private fun extractUrlsFromText(text: String): List<String> {
        val seen = LinkedHashSet<String>()
        val regex = Regex("https?://[^\\s\"'<>\\\\)]+", RegexOption.IGNORE_CASE)
        for (m in regex.findAll(text)) {
            val cleaned = m.value.trimEnd('.', ',', ';')
            if (!isIgnoredHost(cleaned)) seen.add(cleaned)
        }
        return seen.toList()
    }

    /**
     * Kumpulkan SEMUA link tujuan dari sepotong HTML/teks (bukan cuma yang pertama ketemu),
     * supaya provider yang membalas beberapa link sekaligus (mis. YouTube + Instagram +
     * link cadangan) tetap ketemu semuanya, bukan cuma satu.
     * Urutan: href="..." dulu, lalu data-url/data-link/dst, lalu sisanya dari teks biasa.
     * Dedup dengan LinkedHashSet supaya urutan kemunculan pertama tetap dipertahankan.
     */
    private fun extractAllUrls(
        html: String,
        hrefRegex: Regex,
        dataRegex: Regex
    ): List<String> {
        val found = LinkedHashSet<String>()
        for (m in hrefRegex.findAll(html)) {
            val v = m.groupValues[1].trim()
            if (!isIgnoredHost(v)) found.add(v)
        }
        for (m in dataRegex.findAll(html)) {
            val v = m.groupValues[1].trim()
            if (!isIgnoredHost(v)) found.add(v)
        }
        for (v in extractUrlsFromText(html)) {
            found.add(v)
        }
        return found.toList()
    }

    private fun extractSkipLink(body: String): Extracted {
        var url: String? = null
        var urls: List<String> = emptyList()
        var message: String? = null
        var serverOk: Boolean? = null

        val json: JSONObject? = try {
            JSONObject(body.trim())
        } catch (e: Exception) {
            null
        }

        val hrefRegex = Regex("href=[\"'](https?://[^\"']+)[\"']", RegexOption.IGNORE_CASE)
        val dataRegex = Regex(
            "data-(?:url|link|href|target)=[\"'](https?://[^\"']+)[\"']",
            RegexOption.IGNORE_CASE
        )
        val httpRegex = Regex("^https?://", RegexOption.IGNORE_CASE)

        if (json != null) {
            (json.opt("ok") as? Boolean)?.let { serverOk = it }
            (json.opt("message") as? String)?.let { message = it.trim() }

            val directKeys = listOf("skip_link", "skiplink", "url", "target", "destination", "link", "result")
            for (key in directKeys) {
                val v = json.opt(key) as? String ?: continue
                if (httpRegex.containsMatchIn(v) && !v.contains("sfl.gl")) {
                    url = v.trim()
                    break
                }
            }

            val html = json.opt("html") as? String
            if (!html.isNullOrEmpty()) {
                val allFromHtml = extractAllUrls(html, hrefRegex, dataRegex)
                if (url == null) {
                    val dataUrl = dataRegex.find(html)?.groupValues?.get(1)
                    val hrefUrl = hrefRegex.find(html)?.groupValues?.get(1)
                    url = when {
                        dataUrl != null && !dataUrl.contains("sfl.gl") -> dataUrl.trim()
                        hrefUrl != null && !isIgnoredHost(hrefUrl) -> hrefUrl.trim()
                        allFromHtml.isNotEmpty() -> allFromHtml[0]
                        else -> null
                    }
                }
                urls = allFromHtml
                if (message.isNullOrEmpty()) {
                    val plain = stripTags(html)
                    if (plain.isNotEmpty()) message = plain
                }
            }

            if (url == null) {
                // org.json meng-escape "/" menjadi "\/" saat toString, kembalikan dulu
                val jsonText = json.toString().replace("\\/", "/")
                val found = extractUrlsFromText(jsonText)
                if (found.isNotEmpty()) {
                    url = found[0]
                    if (urls.isEmpty()) urls = found
                }
            }
        } else {
            val allFromBody = extractAllUrls(body, hrefRegex, dataRegex)
            val hrefUrl = hrefRegex.find(body)?.groupValues?.get(1)
            url = when {
                hrefUrl != null && !isIgnoredHost(hrefUrl) -> hrefUrl.trim()
                allFromBody.isNotEmpty() -> allFromBody[0]
                else -> null
            }
            urls = allFromBody
            val plain = stripTags(body)
            if (plain.isNotEmpty()) message = plain
        }

        return Extracted(url, urls, if (message.isNullOrEmpty()) null else message, serverOk)
    }
}
