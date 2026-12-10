package com.jelan.gaspass

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import androidx.core.content.ContextCompat
import android.graphics.Typeface
import android.util.TypedValue
import com.google.android.material.textfield.TextInputEditText
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var resultUrl: String? = null
    private var accessDialog: AlertDialog? = null
    private lateinit var updateFlow: UpdateFlow

    // Izin notifikasi (Android 13+), diminta saat pertama masuk.
    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        CuteToast.show(
            this,
            getString(if (granted) R.string.notif_granted else R.string.notif_denied),
            !granted
        )
    }

    private lateinit var etUrl: TextInputEditText
    private lateinit var btnPaste: MaterialButton
    private lateinit var btnBypass: MaterialButton
    private lateinit var btnCopy: MaterialButton
    private lateinit var btnOpen: MaterialButton
    private lateinit var btnShare: MaterialButton
    private lateinit var loadingBox: View
    private lateinit var tvError: TextView
    private lateinit var tvProvider: TextView
    private lateinit var tvResult: TextView
    private lateinit var cardResult: View
    private lateinit var cardMultiLinks: View
    private lateinit var multiLinksList: LinearLayout
    private lateinit var providerList: LinearLayout
    private lateinit var downloader: DownloaderController
    private lateinit var tabSkip: TextView
    private lateinit var tabDl: TextView
    private lateinit var paneSkip: View
    private lateinit var paneDl: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etUrl = findViewById(R.id.etUrl)
        btnPaste = findViewById(R.id.btnPaste)
        btnBypass = findViewById(R.id.btnBypass)
        btnCopy = findViewById(R.id.btnCopy)
        btnOpen = findViewById(R.id.btnOpen)
        btnShare = findViewById(R.id.btnShare)
        loadingBox = findViewById(R.id.loadingBox)
        (loadingBox as LoadingCard).setMessage(getString(R.string.bp_loading_title), getString(R.string.bp_loading_sub))
        MascotFrames.preload(this)
        providerList = findViewById(R.id.providerList)
        findViewById<TextView>(R.id.tvTitle).text = Branding.title(this)
        buildProviderList()
        tvError = findViewById(R.id.tvError)
        tvProvider = findViewById(R.id.tvProvider)
        tvResult = findViewById(R.id.tvResult)
        cardResult = findViewById(R.id.cardResult)
        cardMultiLinks = findViewById(R.id.cardMultiLinks)
        multiLinksList = findViewById(R.id.multiLinksList)

        // Siapkan sesi sannxyz lebih awal (lihat komentar di Bypasser.warmUp) supaya
        // percobaan bypass pertama kali (termasuk tepat setelah install) tidak kena
        // tolak server karena sesi dianggap "baru lahir".
        executor.execute { Bypasser.warmUp() }

        downloader = DownloaderController(this, executor)
        updateFlow = UpdateFlow(this)
        tabSkip = findViewById(R.id.tabSkip)
        tabDl = findViewById(R.id.tabDl)
        paneSkip = findViewById(R.id.paneSkip)
        paneDl = findViewById(R.id.paneDl)
        tabSkip.setOnClickListener { selectTab(false) }
        tabDl.setOnClickListener { selectTab(true) }

        btnPaste.setOnClickListener { pasteFromClipboard() }
        btnBypass.setOnClickListener { startBypass() }
        btnCopy.setOnClickListener { copyResult() }
        btnOpen.setOnClickListener { openResult() }
        btnShare.setOnClickListener { shareResult() }
        findViewById<TextView>(R.id.btnTheme).setOnClickListener { showThemePicker() }

        etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                startBypass()
                true
            } else {
                false
            }
        }

        // Kunci akses diperiksa sebelum intent berbagi diproses agar bypass/download
        // otomatis juga tidak bisa berjalan setelah masa berlaku berakhir.
        applySavedTheme()
        if (enforceAccessWindow()) {
            handleSharedIntent(intent)
            if (savedInstanceState == null) DevPopup.show(this) { requestNotificationPermission() }
        }
    }

    override fun onStart() {
        super.onStart()
        BypassState.listener = { syncBypassState() }
        syncBypassState()
    }

    override fun onStop() {
        BypassState.listener = null
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        enforceAccessWindow()
        updateFlow.onResume() // cek GitHub Releases + lanjutkan alur update
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED
        ) return
        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Samakan tampilan dengan status bypass dari BypassService (juga setelah balik dari notifikasi). */
    private fun syncBypassState() {
        when (BypassState.phase) {
            BypassState.Phase.RUNNING -> setLoading(true)
            BypassState.Phase.DONE -> if (BypassState.unseen) {
                BypassState.markSeen()
                BypassState.result?.let { showResult(it) }
            }
            BypassState.Phase.ERROR -> if (BypassState.unseen) {
                BypassState.markSeen()
                showError(BypassState.error ?: "Terjadi kesalahan")
            }
            BypassState.Phase.IDLE -> Unit
        }
    }

    /**
     * Mengunci seluruh layar dengan dialog non-cancelable di luar jendela akses.
     * Return true hanya ketika aplikasi sedang berada dalam masa berlaku.
     */
    private fun enforceAccessWindow(): Boolean {
        val state = AccessWindow.currentState()
        if (state == AccessWindow.State.ACTIVE) return true
        if (accessDialog?.isShowing == true) return false

        val isExpired = state == AccessWindow.State.EXPIRED
        val dialogView = layoutInflater.inflate(R.layout.dialog_expired, null)
        dialogView.findViewById<TextView>(R.id.expiredTitle).text =
            if (isExpired) "Yahh, masa aktifnya habis!" else "Tunggu bentar yaa!"
        dialogView.findViewById<TextView>(R.id.expiredMessage).text =
            if (isExpired) {
                "Masa pakai MuuiShortlinks untuk versi ini berakhir pada 24 Desember 2026 pukul 23.59.\n\n" +
                    "Mau lanjut seru-seruan? Cek saluran update buat info versi terbaru, yaa. Jangan sampai ketinggalan~"
            } else {
                "MuuiShortlinks versi ini baru bisa dipakai mulai 11 Desember 2026.\n\n" +
                    "Sabar sebentar yaa, nanti balik lagi dan langsung gas!"
            }

        val dialog = AlertDialog.Builder(this).setView(dialogView).setCancelable(false).create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialogView.findViewById<MaterialButton>(R.id.btnJoinUpdate).setOnClickListener {
            if (isExpired) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AccessWindow.UPDATE_CHANNEL)))
                } catch (_: Exception) {
                    // Dialog tetap terkunci jika tautan tidak dapat dibuka.
                }
            }
        }
        accessDialog = dialog
        dialog.setOnDismissListener { accessDialog = null }
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT)
        return false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
        downloader.destroy()
        updateFlow.destroy()
    }

    // ------------------------------------------------------------ input

    private fun handleSharedIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val found = Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(text)?.value ?: text.trim()
        if (DownloadPlatforms.matches(found)) {
            selectTab(true)
            downloader.fetchUrl(found)
            return
        }
        selectTab(false)
        etUrl.setText(found)
        startBypass()
    }

    // ------------------------------------------------------------ tabs

    private fun selectTab(download: Boolean) {
        if (!download) downloader.pause()
        paneSkip.visibility = if (download) View.GONE else View.VISIBLE
        paneDl.visibility = if (download) View.VISIBLE else View.GONE
        styleTab(tabSkip, !download)
        styleTab(tabDl, download)
    }

    private fun styleTab(tab: TextView, active: Boolean) {
        val palette = ThemeManager.palette(this)
        val c = if (active) palette.onAccent else palette.textSecondary
        tab.setBackgroundResource(if (active) R.drawable.bg_tab_selected else 0)
        tab.backgroundTintList = if (active) android.content.res.ColorStateList.valueOf(palette.accent) else null
        tab.setTextColor(c)
        tab.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(c)
    }

    private fun showThemePicker() {
        val names = arrayOf("Cherry Pink", "Midnight Blue", "Emerald Green")
        val selected = ThemeManager.selected(this)
        AlertDialog.Builder(this)
            .setTitle("Pilih tema Muui")
            .setSingleChoiceItems(names, selected) { dialog, which ->
                ThemeManager.save(this, which)
                applySavedTheme()
                dialog.dismiss()
                CuteToast.show(this, "Tema ${names[which]} diterapkan ✨")
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun applySavedTheme() {
        ThemeManager.apply(this, findViewById(android.R.id.content))
        // Jaga tab yang sedang aktif tetap memakai warna tema terpilih.
        val downloadActive = paneDl.visibility == View.VISIBLE
        styleTab(tabSkip, !downloadActive)
        styleTab(tabDl, downloadActive)
    }

    private fun pasteFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(this)?.toString()?.trim()
        } else {
            null
        }
        if (text.isNullOrEmpty()) {
            CuteToast.show(this, this.getString(R.string.clipboard_empty))
        } else {
            etUrl.setText(text)
            etUrl.setSelection(etUrl.text?.length ?: 0)
        }
    }

    // ------------------------------------------------------------ bypass

    private fun startBypass() {
        val input = etUrl.text?.toString()?.trim().orEmpty()
        if (input.isEmpty()) {
            showError(getString(R.string.err_empty))
            return
        }

        hideKeyboard(etUrl)
        setLoading(true)
        // Bypass jalan di foreground service, jadi tetap lanjut walau aplikasi diminimalkan.
        try {
            ContextCompat.startForegroundService(this, BypassService.intent(this, input))
        } catch (e: Exception) {
            showError("Gagal menjalankan bypass: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun setLoading(loading: Boolean) {
        loadingBox.visibility = if (loading) View.VISIBLE else View.GONE
        btnBypass.isEnabled = !loading
        if (loading) {
            tvError.visibility = View.GONE
            cardResult.visibility = View.GONE
            cardMultiLinks.visibility = View.GONE
        }
    }

    private fun showResult(r: BypassResult) {
        setLoading(false)
        resultUrl = r.url
        tvProvider.text = "${r.provider.provider} • ${r.provider.hostname}"
        tvResult.text = r.url
        tvError.visibility = View.GONE
        cardResult.visibility = View.VISIBLE
        renderMultiLinks(r.urls)
    }

    /**
     * Kalau hasil bypass berisi lebih dari 1 link tujuan (mis. link2unlock/sub2unlock yang
     * sekaligus membalas link YouTube, Instagram, dst), tampilkan semuanya di kartu
     * "Tautan pada hasil" dengan tombol Salin masing-masing — bukan cuma link pertama.
     */
    private fun renderMultiLinks(urls: List<String>) {
        multiLinksList.removeAllViews()
        if (urls.size <= 1) {
            cardMultiLinks.visibility = View.GONE
            return
        }
        val accent = ThemeManager.palette(this).accent
        urls.forEachIndexed { index, link ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (index > 0) topMargin = dp(14) }
            }
            row.addView(TextView(this).apply {
                text = link
                setTextColor(accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextIsSelectable(true)
                paint.isUnderlineText = true
                setOnClickListener {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
                    } catch (e: ActivityNotFoundException) {
                        CuteToast.show(this@MainActivity, getString(R.string.err_no_browser))
                    }
                }
            })
            row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.btn_copy)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                setOnClickListener {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("MuuiShortlinks", link))
                    CuteToast.show(this@MainActivity, getString(R.string.copied))
                }
            })
            multiLinksList.addView(row)
        }
        cardMultiLinks.visibility = View.VISIBLE
    }

    private fun showError(msg: String) {
        setLoading(false)
        cardResult.visibility = View.GONE
        cardMultiLinks.visibility = View.GONE
        tvError.text = msg
        tvError.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------ provider list

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun buildProviderList() {
        val palette = ThemeManager.palette(this)
        val accent = palette.accent
        val white = palette.textPrimary
        Providers.all.forEach { p ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            card.addView(TextView(this).apply {
                text = p.name
                setTextColor(white)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, Typeface.BOLD)
            })
            val group = ChipGroup(this).apply {
                chipSpacingHorizontal = dp(6)
                chipSpacingVertical = dp(6)
                setPadding(0, dp(8), 0, 0)
            }
            p.domains.forEach { d ->
                group.addView(TextView(this).apply {
                    text = d
                    setTextColor(accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setBackgroundResource(R.drawable.bg_domain)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                })
            }
            card.addView(group)
            providerList.addView(card)
        }
    }

    // ------------------------------------------------------------ result actions

    private fun copyResult() {
        val url = resultUrl ?: return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("MuuiShortlinks", url))
        CuteToast.show(this, this.getString(R.string.copied))
    }

    private fun openResult() {
        val url = resultUrl ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            CuteToast.show(this, this.getString(R.string.err_no_browser))
        }
    }

    private fun shareResult() {
        val url = resultUrl ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        startActivity(Intent.createChooser(send, getString(R.string.btn_share)))
    }
}
