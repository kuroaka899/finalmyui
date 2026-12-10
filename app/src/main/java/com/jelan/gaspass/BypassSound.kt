package com.jelan.gaspass

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer

/** Memutar suara "bypass berhasil" (res/raw/bypass_success.mp3) mengikuti volume notifikasi. */
object BypassSound {
    private var player: MediaPlayer? = null

    fun play(context: Context, onDone: () -> Unit) {
        stop()
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val mp = MediaPlayer.create(
                context.applicationContext,
                R.raw.bypass_success,
                attrs,
                AudioManager.AUDIO_SESSION_ID_GENERATE
            )
            if (mp == null) {
                onDone()
                return
            }
            player = mp
            mp.setOnCompletionListener {
                stop()
                onDone()
            }
            mp.setOnErrorListener { _, _, _ ->
                stop()
                onDone()
                true
            }
            mp.start()
        } catch (e: Exception) {
            stop()
            onDone()
        }
    }

    fun stop() {
        val p = player
        player = null
        if (p != null) {
            try {
                p.stop()
            } catch (_: Exception) {
            }
            try {
                p.release()
            } catch (_: Exception) {
            }
        }
    }
}
