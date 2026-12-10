package com.jelan.gaspass

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicInteger

/**
 * Notifikasi MuuiShortlinks. Channel hasil sengaja tanpa suara bawaan karena suara
 * "bypass berhasil" diputar langsung lewat [BypassSound] supaya pasti terdengar.
 */
object BypassNotifier {
    private const val CH_PROGRESS = "bypass_progress"
    private const val CH_DONE = "bypass_done"
    const val ID_PROGRESS = 1001
    private val nextId = AtomicInteger(2000)

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val progress = NotificationChannel(
            CH_PROGRESS,
            context.getString(R.string.ch_progress_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.ch_progress_desc)
            setShowBadge(false)
        }
        val done = NotificationChannel(
            CH_DONE,
            context.getString(R.string.ch_done_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.ch_done_desc)
            setSound(null, null)
            enableVibration(true)
        }
        nm.createNotificationChannels(listOf(progress, done))
    }

    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** Notifikasi permanen selama bypass berjalan (wajib untuk foreground service). */
    fun progress(context: Context): Notification =
        NotificationCompat.Builder(context, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_bolt)
            .setContentTitle(context.getString(R.string.notif_progress_title))
            .setContentText(context.getString(R.string.notif_progress_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp(context))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    @SuppressLint("MissingPermission")
    fun success(context: Context, result: BypassResult) {
        if (!canNotify(context)) return
        val id = nextId.getAndIncrement()
        val title = context.resources.getStringArray(R.array.notif_success_titles).random()
        val body = context.resources.getStringArray(R.array.notif_success_bodies).random()

        val copy = Intent(context, CopyReceiver::class.java).putExtra(CopyReceiver.EXTRA_URL, result.url)
        val copyPi = PendingIntent.getBroadcast(
            context, id * 3 + 1, copy, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(result.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val viewPi = PendingIntent.getActivity(
            context, id * 3 + 2, view, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val n = NotificationCompat.Builder(context, CH_DONE)
            .setSmallIcon(R.drawable.ic_bolt)
            .setLargeIcon(avatar(context))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body + "\n" + result.url))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .addAction(0, context.getString(R.string.notif_action_copy), copyPi)
            .addAction(0, context.getString(R.string.notif_action_open), viewPi)
            .build()
        NotificationManagerCompat.from(context).notify(id, n)
    }

    @SuppressLint("MissingPermission")
    fun failure(context: Context, message: String) {
        if (!canNotify(context)) return
        val n = NotificationCompat.Builder(context, CH_DONE)
            .setSmallIcon(R.drawable.ic_bolt)
            .setLargeIcon(avatar(context))
            .setContentTitle(context.getString(R.string.notif_fail_title))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        NotificationManagerCompat.from(context).notify(nextId.getAndIncrement(), n)
    }

    private fun openApp(context: Context): PendingIntent {
        val i = Intent(context, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        return PendingIntent.getActivity(
            context, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun avatar(context: Context): Bitmap? = try {
        val src = BitmapFactory.decodeResource(context.resources, R.drawable.toast_avatar)
        if (src == null) null else Bitmap.createScaledBitmap(src, 128, 128, true)
    } catch (_: Exception) {
        null
    }
}
