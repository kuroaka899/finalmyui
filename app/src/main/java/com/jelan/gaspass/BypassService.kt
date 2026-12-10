package com.jelan.gaspass

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Menjalankan bypass sebagai foreground service supaya tetap jalan saat aplikasi
 * dibuka-tutup / diminimalkan. Setelah selesai: notifikasi + suara "berhasil".
 */
class BypassService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var worker: ExecutorService? = null
    private val active = AtomicInteger(0)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        BypassNotifier.ensureChannels(this)
        worker = Executors.newSingleThreadExecutor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() mewajibkan startForeground() segera dipanggil.
        try {
            ServiceCompat.startForeground(
                this,
                BypassNotifier.ID_PROGRESS,
                BypassNotifier.progress(this),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } catch (e: Exception) {
            BypassState.fail("Android menolak menjalankan layanan latar belakang: ${e.message ?: e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }

        val url = intent?.getStringExtra(EXTRA_URL)
        if (active.get() > 0) return START_NOT_STICKY // satu bypass pada satu waktu
        if (url.isNullOrBlank() || AccessWindow.currentState() != AccessWindow.State.ACTIVE) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        BypassState.begin()
        acquireWakeLock()
        active.incrementAndGet()
        worker?.execute { runBypass(url) }
        return START_NOT_STICKY
    }

    private fun runBypass(url: String) {
        var result: BypassResult? = null
        var error: String? = null
        try {
            result = Bypasser.bypass(url)
        } catch (e: BypassException) {
            error = e.message ?: "Terjadi kesalahan"
        } catch (e: Exception) {
            error = "Terjadi kesalahan: ${e.message ?: e.javaClass.simpleName}"
        }
        main.post { finishJob(result, error) }
    }

    private fun finishJob(result: BypassResult?, error: String?) {
        if (result != null) {
            BypassState.succeed(result)
            BypassNotifier.success(this, result)
            BypassSound.play(this) { jobDone() }
        } else {
            val msg = error ?: "Terjadi kesalahan"
            BypassState.fail(msg)
            BypassNotifier.failure(this, msg)
            jobDone()
        }
    }

    private fun jobDone() {
        if (active.decrementAndGet() <= 0) {
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MuuiShortlinks:bypass")
            wl.setReferenceCounted(false)
            wl.acquire(3 * 60 * 1000L)
            wakeLock = wl
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    override fun onDestroy() {
        releaseWakeLock()
        BypassSound.stop()
        worker?.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URL = "extra_url"

        fun intent(context: Context, url: String): Intent =
            Intent(context, BypassService::class.java).putExtra(EXTRA_URL, url)
    }
}
