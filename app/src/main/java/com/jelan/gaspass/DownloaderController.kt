package com.jelan.gaspass

import android.app.DownloadManager
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.VideoView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputEditText
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService

/** Platform yang ditampilkan + domain untuk auto-deteksi link yang di-share. */
data class DlPlatform(val name: String, val color: Int, val domains: List<String>)

object DownloadPlatforms {
    val all: List<DlPlatform> = listOf(
        DlPlatform("TikTok", 0xFF25F4EE.toInt(), listOf("tiktok.com")),
        DlPlatform("Instagram", 0xFFE1306C.toInt(), listOf("instagram.com", "instagr.am")),
        DlPlatform("YouTube", 0xFFFF0033.toInt(), listOf("youtube.com", "youtu.be")),
        DlPlatform("Spotify", 0xFF1DB954.toInt(), listOf("spotify.com", "spotify.link")),
        DlPlatform("Pinterest", 0xFFE60023.toInt(), listOf("pinterest.com", "pin.it")),
        DlPlatform("Facebook", 0xFF1877F2.toInt(), listOf("facebook.com", "fb.watch", "fb.com")),
        DlPlatform("X (Twitter)", 0xFFFFFFFF.toInt(), listOf("x.com", "twitter.com")),
        DlPlatform("Twitch", 0xFF9146FF.toInt(), listOf("twitch.tv")),
        DlPlatform("Threads", 0xFFFFFFFF.toInt(), listOf("threads.net", "threads.com")),
        DlPlatform("CapCut", 0xFF00E5FF.toInt(), listOf("capcut.com")),
        DlPlatform("MangaDex", 0xFFFF6740.toInt(), listOf("mangadex.org")),
        DlPlatform("Reddit", 0xFFFF4500.toInt(), listOf("reddit.com", "redd.it")),
        DlPlatform("Douyin", 0xFFFE2C55.toInt(), listOf("douyin.com")),
        DlPlatform("RedNote", 0xFFFF2442.toInt(), listOf("xiaohongshu.com", "xhslink.com")),
        DlPlatform("SnackVideo", 0xFFFFC107.toInt(), listOf("snackvideo.com")),
        DlPlatform("PineDrama", 0xFF4CAF50.toInt(), listOf("pinedrama.com"))
    )

    fun matches(url: String): Boolean {
        val host = try { URL(url).host.lowercase() } catch (e: Exception) { return false }
        return all.any { p -> p.domains.any { host == it || host.endsWith(".$it") } }
    }
}

/** Mengurus seluruh panel "Download All-in-one". */
class DownloaderController(
    private val activity: AppCompatActivity,
    private val executor: ExecutorService
) {
    private val etUrl: TextInputEditText = activity.findViewById(R.id.dlUrl)
    private val btnPaste: MaterialButton = activity.findViewById(R.id.dlPaste)
    private val btnFetch: MaterialButton = activity.findViewById(R.id.dlFetch)
    private val btnDownload: MaterialButton = activity.findViewById(R.id.dlDownload)
    private val loading: LoadingCard = activity.findViewById(R.id.dlLoading)
    private val progressCard: LoadingCard = activity.findViewById(R.id.dlProgress)
    private val handler = Handler(Looper.getMainLooper())
    private var polling = false
    private val tvError: TextView = activity.findViewById(R.id.dlError)
    private val card: View = activity.findViewById(R.id.dlResult)
    private val thumb: ImageView = activity.findViewById(R.id.dlThumb)
    private val play: View = activity.findViewById(R.id.dlPlay)
    private val video: VideoView = activity.findViewById(R.id.dlVideo)
    private val tvPlatform: TextView = activity.findViewById(R.id.dlPlatform)
    private val tvDuration: TextView = activity.findViewById(R.id.dlDuration)
    private val tvAuthor: TextView = activity.findViewById(R.id.dlAuthor)
    private val tvMusic: TextView = activity.findViewById(R.id.dlMusic)
    private val tvTitle: TextView = activity.findViewById(R.id.dlTitle)
    private val stats: View = activity.findViewById(R.id.dlStats)
    private val tvViews: TextView = activity.findViewById(R.id.dlViews)
    private val tvLikes: TextView = activity.findViewById(R.id.dlLikes)
    private val tvComments: TextView = activity.findViewById(R.id.dlComments)
    private val tvShares: TextView = activity.findViewById(R.id.dlShares)
    private val formatList: LinearLayout = activity.findViewById(R.id.dlFormats)
    private val platformGroup: ChipGroup = activity.findViewById(R.id.dlPlatforms)

    private var media: MediaInfo? = null
    private var selected = 0
    private val cards = ArrayList<Triple<View, ImageView, MediaFormat>>()

    init {
        thumb.outlineProvider = ViewOutlineProvider.BACKGROUND
        (thumb.parent as View).apply {
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        buildPlatforms()
        btnPaste.setOnClickListener { paste() }
        btnFetch.setOnClickListener { fetch() }
        btnDownload.setOnClickListener { download() }
        play.setOnClickListener { startPlayback() }
        thumb.setOnClickListener { if (play.visibility == View.VISIBLE) startPlayback() }
        etUrl.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO) { fetch(); true } else false
        }
    }

    fun fetchUrl(url: String) {
        etUrl.setText(url)
        fetch()
    }

    // ------------------------------------------------------------ helpers

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics
    ).toInt()

    private fun color(id: Int) = ContextCompat.getColor(activity, id)

    private fun paste() {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(activity)?.toString()?.trim() else null
        if (text.isNullOrEmpty()) {
            CuteToast.show(activity, activity.getString(R.string.clipboard_empty))
        } else {
            etUrl.setText(text)
            etUrl.setSelection(etUrl.text?.length ?: 0)
        }
    }

    private fun buildPlatforms() {
        DownloadPlatforms.all.forEach { p ->
            val label = "●  ${p.name}"
            val sp = SpannableString(label)
            sp.setSpan(ForegroundColorSpan(p.color), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            platformGroup.addView(TextView(activity).apply {
                text = sp
                setTextColor(color(R.color.text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setBackgroundResource(R.drawable.bg_domain)
                setPadding(dp(12), dp(7), dp(12), dp(7))
            })
        }
        platformGroup.addView(TextView(activity).apply {
            text = "+ dan lainnya"
            setTextColor(color(R.color.accent))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_chip_gold)
            setPadding(dp(12), dp(7), dp(12), dp(7))
        })
    }

    // ------------------------------------------------------------ fetch

    private fun fetch() {
        val input = etUrl.text?.toString()?.trim().orEmpty()
        if (input.isEmpty()) {
            showError(activity.getString(R.string.err_empty))
            return
        }
        activity.hideKeyboard(etUrl)
        loading.setMessage(activity.getString(R.string.dl_fetch_title), activity.getString(R.string.dl_fetch_sub))
        setLoading(true)
        executor.execute {
            try {
                val info = OmdownClient.resolveMedia(input)
                activity.runOnUiThread { if (!activity.isFinishing) showResult(info) }
            } catch (e: OmdownException) {
                activity.runOnUiThread { if (!activity.isFinishing) showError(e.message ?: "Terjadi kesalahan") }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (!activity.isFinishing) showError("Terjadi kesalahan: ${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    private fun setLoading(on: Boolean) {
        loading.visibility = if (on) View.VISIBLE else View.GONE
        btnFetch.isEnabled = !on
        if (on) {
            tvError.visibility = View.GONE
            card.visibility = View.GONE
        }
    }

    private fun showError(msg: String) {
        setLoading(false)
        card.visibility = View.GONE
        tvError.text = msg
        tvError.visibility = View.VISIBLE
    }

    private fun setOrHide(tv: TextView, text: String?) {
        if (text.isNullOrBlank()) tv.visibility = View.GONE else { tv.text = text; tv.visibility = View.VISIBLE }
    }

    private fun stat(tv: TextView, value: String?, label: Int) {
        if (value == null) { tv.visibility = View.INVISIBLE; return }
        val full = "$value  ${activity.getString(label)}"
        val sp = SpannableString(full)
        sp.setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, value.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        sp.setSpan(ForegroundColorSpan(color(R.color.text_primary)), 0, value.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        sp.setSpan(android.text.style.RelativeSizeSpan(1.15f), 0, value.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        tv.text = sp
        tv.visibility = View.VISIBLE
    }

    private fun showResult(m: MediaInfo) {
        setLoading(false)
        media = m
        stopPlayback()
        tvError.visibility = View.GONE

        tvPlatform.text = m.platform.replaceFirstChar { it.uppercase() }
        setOrHide(tvDuration, m.duration)
        setOrHide(tvAuthor, m.author)
        setOrHide(tvMusic, m.music?.let { "♫  $it" })
        tvTitle.text = m.title
        play.visibility = if (m.formats.any { (it.kind == "video" || it.kind == "audio") && it.direct }) View.VISIBLE else View.GONE

        val hasStats = listOf(m.views, m.likes, m.comments, m.shares).any { it != null }
        stats.visibility = if (hasStats) View.VISIBLE else View.GONE
        stat(tvViews, m.views, R.string.dl_stat_views)
        stat(tvLikes, m.likes, R.string.dl_stat_likes)
        stat(tvComments, m.comments, R.string.dl_stat_comments)
        stat(tvShares, m.shares, R.string.dl_stat_shares)

        thumb.setImageDrawable(null)
        m.thumbnail?.let { loadThumb(it) }

        buildFormats(m)
        card.visibility = View.VISIBLE
    }

    private fun loadThumb(url: String) {
        executor.execute {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", OmdownClient.USER_AGENT)
                val bytes = conn.inputStream.use { it.readBytes() }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 1400) sample *= 2
                val bmp: Bitmap? = BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
                )
                if (bmp != null) activity.runOnUiThread { if (!activity.isFinishing && media?.thumbnail == url) thumb.setImageBitmap(bmp) }
            } catch (e: Exception) {
                // thumbnail opsional, abaikan
            }
        }
    }

    // ------------------------------------------------------------ format list

    private fun subtitleOf(f: MediaFormat): String {
        if (f.subtitle.isNotBlank()) return f.subtitle
        return when (f.kind) {
            "audio" -> "Audio ${f.ext.uppercase()} · Kualitas Asli"
            "image" -> "Foto · Kualitas Asli"
            else -> "Kualitas Asli"
        }
    }

    private fun buildFormats(m: MediaInfo) {
        formatList.removeAllViews()
        cards.clear()
        selected = m.formats.indexOfFirst { it.kind == "video" && it.direct }.takeIf { it >= 0 }
            ?: m.formats.indexOfFirst { it.direct || it.archive != null }.takeIf { it >= 0 } ?: 0

        m.formats.forEachIndexed { index, f ->
            val radio = ImageView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            }
            val texts = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12); marginEnd = dp(8)
                }
                addView(TextView(activity).apply {
                    text = f.label
                    setTextColor(color(R.color.text_primary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(TextView(activity).apply {
                    text = subtitleOf(f)
                    setTextColor(color(R.color.text_secondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                })
            }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(13), dp(14), dp(13))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                addView(radio)
                addView(texts)
                if (f.sizeText != null) addView(TextView(activity).apply {
                    text = f.sizeText
                    setTextColor(color(R.color.accent))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    setBackgroundResource(R.drawable.bg_chip_gold)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                })
                setOnClickListener { selected = index; refreshSelection() }
            }
            cards.add(Triple(row, radio, f))
            formatList.addView(row)
        }
        refreshSelection()
    }

    private fun refreshSelection() {
        cards.forEachIndexed { i, (row, radio, _) ->
            val on = i == selected
            row.setBackgroundResource(if (on) R.drawable.bg_format_selected else R.drawable.bg_format)
            radio.setImageResource(if (on) R.drawable.radio_on else R.drawable.radio_off)
        }
    }

    // ------------------------------------------------------------ playback

    private fun streamHeaders(url: String, cookie: String): Map<String, String> {
        val h = HashMap<String, String>()
        h["User-Agent"] = OmdownClient.USER_AGENT
        if (Uri.parse(url).host.orEmpty().endsWith("omdown.site")) {
            h["Origin"] = OmdownClient.ORIGIN
            h["Referer"] = OmdownClient.REFERER
            if (cookie.isNotEmpty()) h["Cookie"] = cookie
        }
        return h
    }

    private fun startPlayback() {
        val m = media ?: return
        val f = m.formats.getOrNull(selected)?.takeIf { it.direct && (it.kind == "video" || it.kind == "audio") }
            ?: m.formats.firstOrNull { it.direct && it.kind == "video" }
            ?: m.formats.firstOrNull { it.direct && it.kind == "audio" }
        val url = f?.downloadUrl
        if (url == null) {
            CuteToast.show(activity, "Yah, nggak ada video yang bisa diputar nih bub 🥺")
            return
        }
        CuteToast.show(activity, "Bentar ya bub, videonya lagi disiapin… 🎬")
        play.visibility = View.GONE
        video.visibility = View.VISIBLE
        video.setMediaController(MediaController(activity).also { it.setAnchorView(video) })
        video.setOnPreparedListener { mp ->
            mp.isLooping = false
            thumb.visibility = View.INVISIBLE
            video.start()
        }
        video.setOnCompletionListener { play.visibility = View.VISIBLE }
        video.setOnErrorListener { _, _, _ ->
            stopPlayback()
            CuteToast.show(activity, "Huhu videonya nggak mau main di sini, unduh aja yuk bub 🥹", long = true)
            true
        }
        video.setVideoURI(Uri.parse(url), streamHeaders(url, m.cookie))
    }

    private fun stopPlayback() {
        try { video.stopPlayback() } catch (e: Exception) { }
        video.visibility = View.GONE
        thumb.visibility = View.VISIBLE
    }

    /** Dipanggil saat user pindah tab supaya video berhenti. */
    fun pause() {
        if (video.isPlaying) video.pause()
    }

    // ------------------------------------------------------------ download

    private fun safe(s: String) =
        s.replace(Regex("[\\\\/:*?\"<>|]+"), "_").replace(Regex("\\s+"), " ").trim().take(80).ifEmpty { "muui" }

    private fun enqueue(dm: DownloadManager, url: String, fileName: String, title: String, cookie: String): Long {
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle(title)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "MuuiShortlinks/$fileName")
            .addRequestHeader("User-Agent", OmdownClient.USER_AGENT)
            .addRequestHeader("Accept", "*/*")
        // Cookie sesi hanya dikirim ke omdown, jangan bocor ke CDN pihak lain.
        val host = Uri.parse(url).host.orEmpty()
        if (host.endsWith("omdown.site")) {
            req.addRequestHeader("Origin", OmdownClient.ORIGIN)
            req.addRequestHeader("Referer", OmdownClient.REFERER)
            if (cookie.isNotEmpty()) req.addRequestHeader("Cookie", cookie)
        }
        return dm.enqueue(req)
    }

    private fun download() {
        val m = media ?: return
        val f = m.formats.getOrNull(selected) ?: return
        val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val base = safe(m.title)
        try {
            val ids = ArrayList<Long>()
            when {
                f.direct -> {
                    ids.add(enqueue(dm, f.downloadUrl!!, "$base-${safe(f.id)}.${f.ext}", m.title, m.cookie))
                    CuteToast.show(activity, activity.getString(R.string.dl_started))
                }
                f.files.isNotEmpty() -> {
                    f.files.forEach { ids.add(enqueue(dm, it.url, it.name, m.title, m.cookie)) }
                    CuteToast.show(activity, activity.getString(R.string.dl_started_many, f.files.size))
                }
                else -> CuteToast.show(activity, activity.getString(R.string.dl_no_format))
            }
            if (ids.isNotEmpty()) trackDownloads(dm, ids)
        } catch (e: Exception) {
            CuteToast.show(activity, "Aduh unduhannya gagal mulai bub 😭 (${e.message})")
        }
    }

    // ------------------------------------------------------------ progress unduhan

    private fun trackDownloads(dm: DownloadManager, ids: List<Long>) {
        progressCard.setMessage(activity.getString(R.string.dl_prog_title), activity.getString(R.string.dl_prog_sub))
        progressCard.visibility = View.VISIBLE
        btnDownload.isEnabled = false
        polling = true
        val tick = object : Runnable {
            override fun run() {
                if (!polling) return
                var done = 0
                var failed = false
                var so = 0L
                var total = 0L
                var totalKnown = true
                val q = DownloadManager.Query().setFilterById(*ids.toLongArray())
                dm.query(q)?.use { c ->
                    val iStatus = c.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    val iSo = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                    val iTotal = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    while (c.moveToNext()) {
                        when (c.getInt(iStatus)) {
                            DownloadManager.STATUS_SUCCESSFUL -> { done++; so += c.getLong(iSo); total += c.getLong(iSo) }
                            DownloadManager.STATUS_FAILED -> failed = true
                            else -> {
                                so += c.getLong(iSo)
                                val t = c.getLong(iTotal)
                                if (t > 0) total += t else totalKnown = false
                            }
                        }
                    }
                }
                when {
                    failed -> { finishTracking(); CuteToast.show(activity, activity.getString(R.string.dl_failed), long = true) }
                    done >= ids.size -> { finishTracking(); CuteToast.show(activity, activity.getString(R.string.dl_done), long = true) }
                    else -> {
                        if (totalKnown && total > 0) {
                            val pct = ((so * 100) / total).toInt()
                            progressCard.setProgress(pct)
                            progressCard.setSub(activity.getString(R.string.dl_prog_pct, pct))
                        } else {
                            progressCard.showIndeterminate()
                        }
                        handler.postDelayed(this, 400L)
                    }
                }
            }
        }
        handler.post(tick)
    }

    private fun finishTracking() {
        polling = false
        progressCard.visibility = View.GONE
        btnDownload.isEnabled = true
    }

    fun destroy() {
        polling = false
        handler.removeCallbacksAndMessages(null)
    }
}
