package com.jelan.gaspass

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class UpdateException(message: String) : Exception(message)

data class UpdateInfo(
    val tag: String,
    val versionName: String,
    val changelog: String,
    val apkUrl: String,
    val apkSize: Long
)

/**
 * Auto Update lewat GitHub Releases.
 *
 * - Cek: GET /repos/{owner}/{repo}/releases/latest (repo dari BuildConfig.GITHUB_REPO).
 * - APK yang dipilih HANYA yang berakhiran "-release.apk" (hasil tanda tangan keystore rilis).
 *   APK debug di release yang sama sengaja diabaikan karena beda tanda tangan.
 * - Sebelum installer dibuka, APK diverifikasi: package name, versionCode, dan sertifikat
 *   penanda tangan harus cocok dengan aplikasi yang sedang terpasang.
 */
object UpdateManager {

    private const val TIMEOUT_MS = 20000
    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val RELEASE_APK_SUFFIX = "-release.apk"

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    // ------------------------------------------------------------------ cek versi

    /** Return info update jika ada versi lebih baru, null jika sudah terbaru. Melempar exception jika gagal cek. */
    fun fetchLatest(): UpdateInfo? {
        val conn = URL("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest")
            .openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            conn.setRequestProperty("User-Agent", "MuuiShortlinks/${BuildConfig.VERSION_NAME}")
            val code = conn.responseCode
            if (code == 404) return null // belum ada release
            if (code !in 200..299) throw UpdateException("GitHub HTTP $code")

            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name")
            if (tag.isBlank() || !isNewer(tag, currentVersion)) return null

            val assets = json.optJSONArray("assets") ?: return null
            var best: JSONObject? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (name.endsWith(RELEASE_APK_SUFFIX, ignoreCase = true)) {
                    best = a
                    break
                }
            }
            val asset = best ?: return null
            val url = asset.optString("browser_download_url")
            if (url.isBlank()) return null

            return UpdateInfo(
                tag = tag,
                versionName = tag.removePrefix("v"),
                changelog = formatChangelog(json.optString("body")),
                apkUrl = url,
                apkSize = asset.optLong("size", 0L)
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun parseVersion(v: String): List<Int> =
        Regex("\\d+").findAll(v.removePrefix("v").substringBefore('-'))
            .map { it.value.toIntOrNull() ?: 0 }.toList()

    fun isNewer(remote: String, local: String): Boolean {
        val r = parseVersion(remote)
        val l = parseVersion(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** Ubah markdown release notes GitHub menjadi teks polos yang rapi untuk popup. */
    fun formatChangelog(body: String): String {
        val lines = body.replace("\r", "").lines()
            .map { line ->
                var t = line.trim()
                t = t.replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
                t = t.replace(Regex("\\s+by @\\S+ in https?://\\S+"), "")
                t = t.replace(Regex("https?://\\S+"), "").trim()
                t = t.replace("**", "").replace("__", "").replace("`", "")
                t = t.trimStart('#').trim()
                if (t.startsWith("- ") || t.startsWith("* ")) t = "•  " + t.substring(2).trim()
                t
            }
            .filter { it.isNotBlank() }
            .filterNot { it.startsWith("Full Changelog", true) || it.startsWith("What's Changed", true) }
        val text = lines.joinToString("\n")
        if (text.isBlank()) return "Perbaikan bug dan peningkatan performa."
        return if (text.length > 1200) text.take(1200).trimEnd() + "…" else text
    }

    // ------------------------------------------------------------------ download

    private fun updateDir(context: Context) = File(context.cacheDir, "updates")

    private fun targetFile(context: Context, info: UpdateInfo) =
        File(updateDir(context), "MuuiShortlinks-${info.versionName}.apk")

    /** APK hasil unduhan sebelumnya yang masih utuh dan lolos verifikasi, atau null. */
    fun cachedApk(context: Context, info: UpdateInfo): File? {
        val f = targetFile(context, info)
        if (!f.isFile) return null
        if (info.apkSize > 0 && f.length() != info.apkSize) return null
        return try {
            verify(context, f)
            f
        } catch (_: Exception) {
            f.delete()
            null
        }
    }

    fun download(context: Context, info: UpdateInfo, onProgress: (Int) -> Unit): File {
        val dir = updateDir(context)
        dir.mkdirs()
        val target = targetFile(context, info)
        dir.listFiles()?.forEach { if (it.name != target.name) it.delete() }
        val part = File(dir, target.name + ".part")
        part.delete()

        val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "MuuiShortlinks/${BuildConfig.VERSION_NAME}")
            conn.setRequestProperty("Accept", "application/octet-stream")
            val code = conn.responseCode
            if (code !in 200..299) throw UpdateException("Server mengembalikan HTTP $code")

            val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.apkSize
            var written = 0L
            var lastPct = -1
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        if (total > 0) {
                            val pct = (written * 100 / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            if (written == 0L || (total > 0 && written != total)) {
                throw UpdateException("Unduhan tidak lengkap, coba lagi.")
            }
            target.delete()
            if (!part.renameTo(target)) throw UpdateException("Gagal menyimpan file update.")
            onProgress(100)
            return target
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    // ------------------------------------------------------------------ verifikasi

    @Suppress("DEPRECATION")
    private fun versionCodeOf(p: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Suppress("DEPRECATION")
    private fun signerHashes(info: PackageInfo, includeHistory: Boolean): Set<String> {
        if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo ?: return emptySet()
            val sigs = if (includeHistory) {
                (si.apkContentsSigners.toList() + (si.signingCertificateHistory?.toList() ?: emptyList()))
            } else {
                si.apkContentsSigners.toList()
            }
            return sigs.map { sha256(it.toByteArray()) }.toSet()
        }
        return (info.signatures ?: emptyArray()).map { sha256(it.toByteArray()) }.toSet()
    }

    /**
     * Pastikan APK hasil unduhan benar-benar update untuk aplikasi ini:
     * applicationId sama, versionCode lebih tinggi, dan ditandatangani keystore yang sama.
     */
    @Suppress("DEPRECATION")
    fun verify(context: Context, file: File) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES

        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw UpdateException("File update rusak atau bukan APK yang valid.")
        if (archive.packageName != context.packageName) {
            throw UpdateException("APK update bukan untuk aplikasi ini.")
        }
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (versionCodeOf(archive) <= versionCodeOf(installed)) {
            throw UpdateException("APK update tidak lebih baru dari versi terpasang.")
        }
        val installedSigners = signerHashes(installed, includeHistory = false)
        val archiveSigners = signerHashes(archive, includeHistory = true)
        if (installedSigners.isEmpty() || archiveSigners.isEmpty() || !archiveSigners.containsAll(installedSigners)) {
            throw UpdateException(
                "Tanda tangan APK update berbeda dengan aplikasi yang terpasang, " +
                    "jadi tidak bisa dipasang sebagai pembaruan."
            )
        }
    }

    // ------------------------------------------------------------------ install

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    /** Buka layar izin "Pasang aplikasi tidak dikenal" untuk MuuiShortlinks. */
    fun openInstallPermissionSettings(context: Context) {
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
    }

    /** Buka installer Android untuk APK yang sudah diverifikasi. */
    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updatefiles", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
