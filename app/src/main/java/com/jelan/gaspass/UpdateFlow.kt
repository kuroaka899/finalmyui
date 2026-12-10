package com.jelan.gaspass

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.io.File

/**
 * Alur Auto Update di layar utama: cek GitHub Releases -> popup wajib update ->
 * unduh APK -> verifikasi -> buka installer Android.
 *
 * Popup sengaja tidak punya tombol tutup / "Nanti saja": tidak bisa di-cancel
 * lewat tombol back maupun sentuh di luar dialog.
 */
class UpdateFlow(private val activity: AppCompatActivity) {

    private val main = Handler(Looper.getMainLooper())

    private var dialog: AlertDialog? = null
    private var checking = false
    private var busy = false
    private var lastOkCheck = 0L

    private var info: UpdateInfo? = null
    private var pendingFile: File? = null
    private var awaitingPermission = false

    private var btn: MaterialButton? = null
    private var progress: LinearProgressIndicator? = null
    private var status: TextView? = null

    // Animasi yang berjalan terus (melayang, panah, denyut tombol) — dihentikan saat popup ditutup.
    private val loops = mutableListOf<Animator>()
    private var pulse: Animator? = null

    /** Dipanggil dari Activity.onResume. */
    fun onResume() {
        if (awaitingPermission && UpdateManager.canInstall(activity)) {
            awaitingPermission = false
            pendingFile?.let { launchInstaller(it) }
            return
        }
        check()
    }

    fun destroy() {
        stopAnimations()
        dialog?.dismiss()
        dialog = null
    }

    private fun alive() = !activity.isFinishing && !activity.isDestroyed

    private fun check() {
        if (checking || dialog?.isShowing == true) return
        val now = SystemClock.elapsedRealtime()
        if (lastOkCheck != 0L && now - lastOkCheck < MIN_INTERVAL_MS) return
        checking = true
        Thread {
            val result = runCatching { UpdateManager.fetchLatest() }
            main.post {
                checking = false
                if (!alive()) return@post
                if (result.isSuccess) {
                    lastOkCheck = SystemClock.elapsedRealtime()
                    result.getOrNull()?.let { show(it) }
                }
                // Gagal cek (offline dll.): diam saja, dicoba lagi saat aplikasi dibuka kembali.
            }
        }.start()
    }

    // ------------------------------------------------------------------ popup

    private fun show(update: UpdateInfo) {
        info = update
        val view = activity.layoutInflater.inflate(R.layout.dialog_update, null)
        view.findViewById<TextView>(R.id.tvCurrentVersion).text = "v" + UpdateManager.currentVersion
        view.findViewById<TextView>(R.id.tvLatestVersion).text = "v" + update.versionName
        view.findViewById<TextView>(R.id.tvChangelog).text = update.changelog
        btn = view.findViewById(R.id.btnUpdateNow)
        progress = view.findViewById(R.id.updateProgress)
        status = view.findViewById(R.id.tvUpdateStatus)
        btn?.setOnClickListener { onUpdateClicked() }

        prepareEntrance(view)

        val d = AlertDialog.Builder(activity).setView(view).setCancelable(false).create()
        d.setCanceledOnTouchOutside(false)
        d.window?.setBackgroundDrawableResource(android.R.color.transparent)
        d.window?.setDimAmount(0f)
        d.setOnDismissListener {
            stopAnimations()
            if (dialog === d) dialog = null
        }
        dialog = d
        d.show()
        playEntrance(d, view)
        d.window?.setBackgroundDrawableResource(android.R.color.transparent)
        d.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.90f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    // ------------------------------------------------------------------ aksi

    private fun onUpdateClicked() {
        val update = info ?: return
        if (busy) return
        bounceButton()

        UpdateManager.cachedApk(activity, update)?.let {
            launchInstaller(it)
            return
        }

        busy = true
        stopPulse()
        btn?.isEnabled = false
        btn?.text = activity.getString(R.string.update_btn_downloading, 0)
        progress?.apply {
            visibility = View.VISIBLE
            isIndeterminate = false
            setProgressCompat(0, false)
        }
        setStatus(activity.getString(R.string.update_status_downloading), error = false)

        Thread {
            try {
                val file = UpdateManager.download(activity, update) { pct ->
                    main.post {
                        if (!alive()) return@post
                        btn?.text = activity.getString(R.string.update_btn_downloading, pct)
                        progress?.setProgressCompat(pct, true)
                    }
                }
                UpdateManager.verify(activity, file)
                main.post {
                    busy = false
                    if (alive()) launchInstaller(file)
                }
            } catch (e: Exception) {
                File(activity.cacheDir, "updates").listFiles()?.forEach { if (it.name.endsWith(".part")) it.delete() }
                main.post {
                    busy = false
                    if (!alive()) return@post
                    val msg = (e as? UpdateException)?.message
                        ?: activity.getString(R.string.update_err_generic)
                    showFailure(msg)
                }
            }
        }.start()
    }

    private fun launchInstaller(file: File) {
        pendingFile = file
        progress?.visibility = View.GONE
        btn?.isEnabled = true
        btn?.text = activity.getString(R.string.update_btn)
        startPulse()

        if (!UpdateManager.canInstall(activity)) {
            awaitingPermission = true
            setStatus(activity.getString(R.string.update_status_permission), error = false)
            try {
                UpdateManager.openInstallPermissionSettings(activity)
            } catch (_: Exception) {
                awaitingPermission = false
                setStatus(activity.getString(R.string.update_err_permission), error = true)
            }
            return
        }
        try {
            UpdateManager.install(activity, file)
            setStatus(activity.getString(R.string.update_status_installer), error = false)
        } catch (_: Exception) {
            setStatus(activity.getString(R.string.update_err_installer), error = true)
        }
    }

    private fun showFailure(message: String) {
        progress?.visibility = View.GONE
        btn?.isEnabled = true
        btn?.text = activity.getString(R.string.update_btn_retry)
        setStatus(message, error = true)
        startPulse()
    }

    private fun setStatus(text: String, error: Boolean) {
        status?.apply {
            val wasHidden = visibility != View.VISIBLE
            visibility = View.VISIBLE
            this.text = text
            setTextColor(
                activity.getColor(if (error) R.color.error_text else R.color.text_secondary)
            )
            // Teks status muncul halus (fade + naik sedikit), error sedikit "bergetar".
            animate().cancel()
            alpha = 0f
            translationY = dp(6f)
            animate().alpha(1f).translationY(0f).setDuration(260)
                .setInterpolator(DecelerateInterpolator()).start()
            if (error && !wasHidden) {
                ObjectAnimator.ofFloat(this, View.TRANSLATION_X, 0f, -dp(6f), dp(6f), -dp(4f), dp(4f), 0f)
                    .setDuration(380).start()
            }
        }
    }

    // ------------------------------------------------------------------ animasi

    private fun dp(v: Float) = v * activity.resources.displayMetrics.density

    /** Keadaan awal sebelum popup tampil: kartu mengecil + transparan, isi tersembunyi. */
    private fun prepareEntrance(root: View) {
        root.alpha = 0f
        root.scaleX = 0.86f
        root.scaleY = 0.86f
        root.translationY = dp(36f)
        val content = root.findViewById<ViewGroup>(R.id.updateContent)
        for (i in 0 until content.childCount) {
            content.getChildAt(i).apply {
                alpha = 0f
                translationY = dp(22f)
            }
        }
    }

    private fun playEntrance(d: AlertDialog, root: View) {
        // 1) Latar menggelap perlahan
        ValueAnimator.ofFloat(0f, 0.72f).apply {
            duration = 380
            addUpdateListener { d.window?.setDimAmount(it.animatedValue as Float) }
            start()
        }

        // 2) Kartu naik + membesar dengan sedikit "memantul"
        root.post {
            root.pivotX = root.width / 2f
            root.pivotY = root.height / 2f
            root.animate()
                .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(460)
                .setInterpolator(OvershootInterpolator(0.85f))
                .start()
        }

        // 3) Isi muncul berurutan (stagger)
        val content = root.findViewById<ViewGroup>(R.id.updateContent)
        for (i in 0 until content.childCount) {
            content.getChildAt(i).animate()
                .alpha(1f).translationY(0f)
                .setStartDelay(140L + i * 65L)
                .setDuration(420)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }

        // 4) Animasi berulang yang halus
        val avatar = root.findViewById<View>(R.id.imgUpdateAvatar)
        loops += ObjectAnimator.ofPropertyValuesHolder(
            avatar,
            PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 0f, -dp(7f)),
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.04f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.04f)
        ).apply {
            duration = 1500
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            startDelay = 600
            start()
        }

        val arrow = root.findViewById<View>(R.id.tvUpdateArrow)
        loops += ObjectAnimator.ofFloat(arrow, View.TRANSLATION_X, 0f, dp(5f)).apply {
            duration = 650
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            startDelay = 700
            start()
        }

        startPulse()
    }

    /** Tombol berdenyut pelan supaya terasa "hidup" saat menunggu ditekan. */
    private fun startPulse() {
        val b = btn ?: return
        if (pulse != null) return
        pulse = ObjectAnimator.ofPropertyValuesHolder(
            b,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.025f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.025f)
        ).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            startDelay = 900
            start()
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        btn?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(160)?.start()
    }

    /** Efek tekan: tombol mengecil sebentar lalu memantul balik. */
    private fun bounceButton() {
        val b = btn ?: return
        stopPulse()
        b.animate().cancel()
        b.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).withEndAction {
            b.animate().scaleX(1f).scaleY(1f).setDuration(260)
                .setInterpolator(OvershootInterpolator(2.2f)).start()
        }.start()
    }

    private fun stopAnimations() {
        loops.forEach { it.cancel() }
        loops.clear()
        pulse?.cancel()
        pulse = null
    }

    companion object {
        private const val MIN_INTERVAL_MS = 15 * 60 * 1000L
    }
}
