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

    // Batas waktu total tahap sannxyz supaya layanan cadangan (RIP) masih sempat dicoba
    // sebelum wake lock foreground service (3 menit) habis.
    private const val SANNXYZ_BUDGET_MS = 70_000L
    private const val SANNXYZ_MAX_ATTEMPTS = 4

    fun bypass(rawInput: String): BypassResult {
        val (href, info) = inspectUrl(rawInput)

        // Urutan layanan: provider Loot/Work.ink/Lockr/AdMaven lewat RIP resolver dulu,
        // provider lain (termasuk SFL dan Linkvertise) lewat sannxyz dulu. Kalau layanan utama
        // gagal, otomatis dicoba layanan cadangan supaya tidak berhenti di satu server saja.
        val ripFirst = isRipProvider(info.provider)
        val order = if (ripFirst) listOf(true, false) else listOf(false, true)

        // Simpan SEMUA error (bukan cuma yang pertama) supaya alasan gagal dari kedua layanan
        // kelihatan di layar dan tidak ada yang tertimbun.
        val errors = ArrayList<Pair<String, BypassException>>()
        for ((index, useRip) in order.withIndex()) {
            try {
                return if (useRip) bypassViaRip(href, info) else bypassViaSannxyzRetry(href, info)
            } catch (e: BypassException) {
                errors.add((if (index == 0) "Server utama" else "Server cadangan") to e)
                // Tidak ada internet -> layanan cadangan pasti ikut gagal, jangan buang waktu.
                if (isOfflineError(e)) break
            }
        }
        throw mergeErrors(errors)
    }

    private fun isOfflineError(e: BypassException): Boolean =
        e.statusCode == 503 && (e.message ?: "").startsWith("Tidak ada koneksi")

    private fun mergeErrors(errors: List<Pair<String, BypassException>>): BypassException {
        if (errors.isEmpty()) return BypassException("Gagal memproses bypass link", 500)
        val first = errors[0].second
        if (errors.size == 1 || isOfflineError(first)) return first
        val parts = errors.map { (label, e) -> "$label: ${e.message ?: "gagal"}" }
        return BypassException(parts.joinToString("\n"), first.statusCode)
    }

    /**
     * sannxyz memakai CSRF (CodeIgniter) yang token-nya berputar tiap permintaan POST, dan
     * kadang membalas "Tautan tidak dapat diproses saat ini" (ok=false) kalau sesi sudah
     * terpakai / basi. Karena itu sesi dibuat SEKALI PAKAI: tiap percobaan memakai sesi yang
     * belum pernah dipakai (yang sudah dipanaskan lebih dulu kalau ada, atau yang baru diambil),
     * dan setiap kegagalan otomatis ganti ke sesi baru. Setelah selesai, sesi untuk permintaan
     * berikutnya disiapkan di latar belakang.
     */
    private fun bypassViaSannxyzRetry(href: String, info: ProviderInfo): BypassResult {
        val deadline = System.currentTimeMillis() + SANNXYZ_BUDGET_MS
        var lastError: BypassException? = null
        try {
            for (attempt in 1..SANNXYZ_MAX_ATTEMPTS) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining < 5_000L) break
                try {
                    val session = SannxyzSession.take(forceFresh = attempt > 1)
                    SannxyzSession.waitUntilSettled(session)
                    return bypassViaSannxyz(href, info, session, minOf(40_000L, remaining).toInt())
                } catch (e: BypassException) {
                    lastError = e
                    if (isOfflineError(e) || e.statusCode == 400 && (e.message ?: "").contains("tidak valid")) break
                    if (attempt == SANNXYZ_MAX_ATTEMPTS) break
                    try {
                        Thread.sleep(1200L * attempt)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        } finally {
            // Sesi yang tadi dipakai sudah hangus; siapkan yang baru untuk bypass berikutnya.
            SannxyzSession.prefetchAsync()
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
            SannxyzSession.prefetch()
        } catch (_: Exception) {
            // Diamkan; bypass asli nanti yang akan coba ambil sesi lagi kalau perlu.
        }
    }

    /** Sesi (cookie + token csrf) sannxyz. SEKALI PAKAI: begitu diambil, langsung dibuang dari cache. */
    private object SannxyzSession {
        private const val TTL_MS = 5 * 60 * 1000L
        private const val MIN_AGE_MS = 1500L

        class Data(
            val cookies: Map<String, String>,
            val csrfName: String,
            val csrfHash: String,
            val fetchedAt: Long
        )

        @Volatile private var cached: Data? = null
        @Volatile private var prefetching = false

        @Synchronized
        fun take(forceFresh: Boolean): Data {
            val now = System.currentTimeMillis()
            val current = cached
            cached = null // sekali pakai
            return if (!forceFresh && current != null && now - current.fetchedAt < TTL_MS) current else fetch()
        }

        /** Beri jeda kecil supaya sesi yang baru lahir tidak langsung dipakai milidetik kemudian. */
        fun waitUntilSettled(data: Data) {
            val age = System.currentTimeMillis() - data.fetchedAt
            if (age in 0 until MIN_AGE_MS) {
                try {
                    Thread.sleep(MIN_AGE_MS - age)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }

        @Synchronized
        fun prefetch() {
            val now = System.currentTimeMillis()
            val current = cached
            if (current != null && now - current.fetchedAt < TTL_MS) return
            cached = fetch()
        }

        fun prefetchAsync() {
            if (prefetching) return
            prefetching = true
            Thread {
                try {
                    Thread.sleep(800)
                    prefetch()
                } catch (_: Exception) {
                } finally {
                    prefetching = false
                }
            }.start()
        }

        private fun fetch(): Data {
            val jar = LinkedHashMap<String, String>()
            val page = request(
                BASE_URL, "GET",
                mapOf(
                    "User-Agent" to UA,
                    "Accept-Language" to "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7",
                    "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                ),
                null, 20000, jar
            )
            if (looksBlocked(page)) {
                throw BypassException("Server bypass sedang memblokir permintaan (HTTP ${page.status}), coba lagi nanti", 503)
            }
            if (page.status < 200 || page.status >= 400) {
                throw BypassException("Gagal memuat halaman awal (HTTP ${page.status})", page.status)
            }
            val (csrfName, csrfHash) = extractCsrf(page.body)
            if (csrfHash.isEmpty()) {
                throw BypassException("Token CSRF tidak ditemukan pada halaman", 502)
            }
            return Data(LinkedHashMap(jar), csrfName, csrfHash, System.currentTimeMillis())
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

    private fun bypassViaSannxyz(
        href: String,
        info: ProviderInfo,
        session: SannxyzSession.Data,
        timeoutMs: Int
    ): BypassResult {
        val commonHeaders = mapOf(
            "User-Agent" to UA,
            "Accept-Language" to "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7"
        )

        val jar = LinkedHashMap(session.cookies)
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

        val res = request(PROCESS_URL, "POST", postHeaders, form, timeoutMs.coerceIn(5_000, 40_000), jar)

        if (looksBlocked(res)) {
            throw BypassException("Server bypass sedang memblokir permintaan (HTTP ${res.status}), coba lagi nanti", 503)
        }

        val extracted = extractSkipLink(res.body, href)

        if (res.status >= 400 || extracted.serverOk == false) {
            val code = if (res.status >= 400) res.status else 422
            val msg = extracted.message
                ?: when (res.status) {
                    403 -> "Sesi ditolak server (token CSRF tidak valid)"
                    429 -> "Server bypass sedang sibuk, coba lagi sebentar lagi"
                    in 500..599 -> "Server bypass sedang bermasalah (HTTP ${res.status})"
                    else -> "Permintaan gagal (HTTP ${res.status})"
                }
            throw BypassException(msg, code)
        }

        val target = extracted.url
            ?: throw BypassException(
                extracted.message?.takeIf { it.isNotBlank() } ?: "Link tujuan tidak ditemukan pada respons",
                404
            )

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

    private const val MAX_REDIRECTS = 6

    /**
     * HTTP sederhana dengan redirect DITANGANI MANUAL. HttpURLConnection yang mengikuti redirect
     * sendiri membuang cookie dari respons perantara (mis. 302 yang memasang cookie sesi/csrf)
     * dan mengubah POST menjadi GET tanpa body; di sini cookie tiap hop dikumpulkan ke [jar]
     * dan method/body dipertahankan sesuai aturan 301/302/303 vs 307/308.
     */
    private fun request(
        urlStr: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
        timeoutMs: Int,
        jar: MutableMap<String, String>? = null
    ): HttpResult {
        var currentUrl = urlStr
        var currentMethod = method
        var currentBody = body
        val allCookies = ArrayList<String>()

        for (hop in 0..MAX_REDIRECTS) {
            val conn = URL(currentUrl).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = currentMethod
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = false
                for ((k, v) in headers) {
                    if (currentBody == null && k.equals("Content-Type", ignoreCase = true)) continue
                    conn.setRequestProperty(k, v)
                }
                if (jar != null && jar.isNotEmpty()) {
                    conn.setRequestProperty("Cookie", jar.entries.joinToString("; ") { "${it.key}=${it.value}" })
                }

                if (currentBody != null) {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(currentBody!!.toByteArray(Charsets.UTF_8)) }
                }

                val status = conn.responseCode

                val hopCookies = ArrayList<String>()
                conn.headerFields?.forEach { (key, values) ->
                    if (key != null && key.equals("Set-Cookie", ignoreCase = true) && values != null) {
                        hopCookies.addAll(values)
                    }
                }
                allCookies.addAll(hopCookies)
                if (jar != null) absorbCookies(hopCookies, jar)

                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    val location = conn.getHeaderField("Location")
                    if (!location.isNullOrBlank()) {
                        val next = try {
                            java.net.URI(currentUrl).resolve(location.trim()).toString()
                        } catch (_: Exception) {
                            null
                        }
                        if (next != null && HTTP_REGEX.containsMatchIn(next)) {
                            currentUrl = next
                            if (status != 307 && status != 308) {
                                currentMethod = "GET"
                                currentBody = null
                            }
                            continue
                        }
                    }
                }

                val stream = if (status >= 400) conn.errorStream else conn.inputStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                return HttpResult(status, text, allCookies)
            } catch (e: java.net.UnknownHostException) {
                throw BypassException("Tidak ada koneksi internet", 503)
            } catch (e: java.net.SocketTimeoutException) {
                throw BypassException("Koneksi timeout, coba lagi", 504)
            } catch (e: javax.net.ssl.SSLException) {
                throw BypassException("Koneksi aman (SSL) gagal, cek jam/tanggal perangkat atau jaringan: ${e.message ?: "SSL"}", 503)
            } catch (e: java.io.IOException) {
                throw BypassException("Gagal terhubung: ${e.message ?: "kesalahan jaringan"}", 503)
            } finally {
                conn.disconnect()
            }
        }
        throw BypassException("Terlalu banyak redirect dari server bypass", 508)
    }

    private val BLOCK_REGEX = Regex("cloudflare|just a moment|attention required|captcha|cf-chl", RegexOption.IGNORE_CASE)

    /** Respons dari tembok anti-bot (Cloudflare dsb.), bukan jawaban dari layanan bypass-nya. */
    private fun looksBlocked(res: HttpResult): Boolean =
        (res.status == 403 || res.status == 429 || res.status == 503) &&
            BLOCK_REGEX.containsMatchIn(res.body.take(6000))

    private fun absorbCookies(setCookies: List<String>, jar: MutableMap<String, String>) {
        for (entry in setCookies) {
            val pair = entry.split(';')[0].trim()
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val name = pair.substring(0, idx).trim()
            val value = pair.substring(idx + 1).trim()
            if (name.isEmpty()) continue
            if (value.isEmpty() || value.equals("deleted", ignoreCase = true)) jar.remove(name) else jar[name] = value
        }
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

    // Host yang pasti BUKAN link tujuan: situs sannxyz sendiri, SFL, serta CDN/aset statis
    // yang ikut muncul di HTML respons (font, script, skema XML, dsb.).
    private val IGNORED_HOST_PARTS = listOf(
        "sannxyz.my.id", "sfl.gl",
        "googleapis.com", "gstatic.com", "cloudflare.com", "cdnjs.", "jsdelivr.net",
        "bootstrapcdn.com", "fontawesome.com", "w3.org", "schema.org", "unpkg.com"
    )

    private fun normForCompare(u: String): String =
        u.trim().lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

    /** true kalau [u] bukan link tujuan yang valid (aset situs, atau link input itu sendiri). */
    private fun isIgnored(u: String, input: String): Boolean {
        val lower = u.lowercase()
        if (IGNORED_HOST_PARTS.any { lower.contains(it) }) return true
        // Respons kadang menggema link asal; itu bukan hasil bypass.
        val a = normForCompare(u)
        val b = normForCompare(input)
        return a == b || a.substringBefore('?') == b.substringBefore('?')
    }

    private fun extractUrlsFromText(text: String, input: String): List<String> {
        val seen = LinkedHashSet<String>()
        val regex = Regex("https?://[^\\s\"'<>\\\\)]+", RegexOption.IGNORE_CASE)
        for (m in regex.findAll(text)) {
            val cleaned = m.value.trimEnd('.', ',', ';')
            if (!isIgnored(cleaned, input)) seen.add(cleaned)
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
        dataRegex: Regex,
        input: String
    ): List<String> {
        val found = LinkedHashSet<String>()
        for (m in hrefRegex.findAll(html)) {
            val v = m.groupValues[1].trim()
            if (!isIgnored(v, input)) found.add(v)
        }
        for (m in dataRegex.findAll(html)) {
            val v = m.groupValues[1].trim()
            if (!isIgnored(v, input)) found.add(v)
        }
        for (v in extractUrlsFromText(html, input)) {
            found.add(v)
        }
        return found.toList()
    }

    private fun extractSkipLink(body: String, input: String): Extracted {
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
            if (serverOk == null) (json.opt("success") as? Boolean)?.let { serverOk = it }
            if (serverOk == null && (json.opt("status") as? String)?.equals("error", ignoreCase = true) == true) {
                serverOk = false
            }
            (json.opt("message") as? String)?.let { message = it.trim() }

            // Server menolak: jangan memungut link apa pun dari respons error (bisa saja itu
            // link menu/aset, bukan tujuan) -> langsung laporkan sebagai gagal.
            if (serverOk == false) {
                return Extracted(null, emptyList(), if (message.isNullOrEmpty()) null else message, false)
            }

            val directKeys = listOf("skip_link", "skiplink", "url", "target", "destination", "link", "result")
            for (key in directKeys) {
                val v = json.opt(key) as? String ?: continue
                if (httpRegex.containsMatchIn(v) && !isIgnored(v, input)) {
                    url = v.trim()
                    break
                }
            }

            val html = json.opt("html") as? String
            if (!html.isNullOrEmpty()) {
                val allFromHtml = extractAllUrls(html, hrefRegex, dataRegex, input)
                if (url == null) {
                    val dataUrl = dataRegex.find(html)?.groupValues?.get(1)
                    val hrefUrl = hrefRegex.find(html)?.groupValues?.get(1)
                    url = when {
                        dataUrl != null && !isIgnored(dataUrl, input) -> dataUrl.trim()
                        hrefUrl != null && !isIgnored(hrefUrl, input) -> hrefUrl.trim()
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
                val found = extractUrlsFromText(jsonText, input)
                if (found.isNotEmpty()) {
                    url = found[0]
                    if (urls.isEmpty()) urls = found
                }
            }
        } else {
            val allFromBody = extractAllUrls(body, hrefRegex, dataRegex, input)
            val hrefUrl = hrefRegex.find(body)?.groupValues?.get(1)
            url = when {
                hrefUrl != null && !isIgnored(hrefUrl, input) -> hrefUrl.trim()
                allFromBody.isNotEmpty() -> allFromBody[0]
                else -> null
            }
            urls = allFromBody
            val plain = stripTags(body)
            if (plain.isNotEmpty()) message = plain.take(300)
        }

        return Extracted(url, urls, if (message.isNullOrEmpty()) null else message, serverOk)
    }
}
