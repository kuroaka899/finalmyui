package com.jelan.gaspass

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.progressindicator.LinearProgressIndicator

class SplashActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private val messages = listOf("Memuat", "Menyiapkan layanan", "Hampir siap")
    private var tick = 0
    private var finished = false
    private var paused = false
    private lateinit var tvLoading: TextView
    private lateinit var video: SquareVideoView
    private lateinit var progress: LinearProgressIndicator

    private val dotsRunnable = object : Runnable {
        override fun run() {
            val msgIndex = ((tick / 4) % messages.size).coerceAtMost(messages.size - 1)
            tvLoading.text = messages[msgIndex] + ".".repeat(tick % 4)
            tick++
            handler.postDelayed(this, 280)
        }
    }

    // Progress bar mengikuti posisi video opening
    private val progressRunnable = object : Runnable {
        override fun run() {
            if (finished) return
            val d = video.duration
            if (d > 0) {
                progress.setProgressCompat((video.currentPosition * 100L / d).toInt().coerceIn(0, 100), false)
            }
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_Muui)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        // Kalau dibuka lewat menu Bagikan, langsung teruskan ke layar utama
        if (intent?.action == Intent.ACTION_SEND) {
            goMain()
            return
        }

        video = findViewById(R.id.splashVideo)
        progress = findViewById(R.id.splashProgress)
        tvLoading = findViewById(R.id.tvSplashLoading)
        val tvTitle = findViewById<TextView>(R.id.tvSplashTitle)
        val cover = findViewById<View>(R.id.videoCover)
        val btnSkip = findViewById<TextView>(R.id.btnSkip)

        tvTitle.text = Branding.title(this)
        tvTitle.alpha = 0f
        tvTitle.animate().alpha(1f).setDuration(600).start()

        btnSkip.setOnClickListener { goMain() }
        btnSkip.animate().alpha(1f).setStartDelay(1500).setDuration(400).start()

        video.setOnPreparedListener { mp ->
            mp.isLooping = false
            mp.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    cover.animate().alpha(0f).setDuration(350).withEndAction { cover.visibility = View.GONE }.start()
                    true
                } else {
                    false
                }
            }
        }
        video.setOnCompletionListener { goMain() }
        video.setOnErrorListener { _, _, _ ->
            goMain()
            true
        }
        video.setVideoURI(Uri.parse("android.resource://$packageName/${R.raw.opening}"))
        video.start()

        handler.post(dotsRunnable)
        handler.post(progressRunnable)
        // Pengaman: kalau video macet, tetap lanjut ke layar utama
        handler.postDelayed({ goMain() }, 13000)
    }

    override fun onPause() {
        super.onPause()
        if (::video.isInitialized && !finished && video.isPlaying) {
            video.pause()
            paused = true
        }
    }

    override fun onResume() {
        super.onResume()
        if (::video.isInitialized && !finished && paused) {
            video.start()
            paused = false
        }
    }

    private fun goMain() {
        if (finished) return
        finished = true
        val next = Intent(this, MainActivity::class.java)
        intent?.let {
            next.action = it.action
            next.type = it.type
            it.getStringExtra(Intent.EXTRA_TEXT)?.let { t -> next.putExtra(Intent.EXTRA_TEXT, t) }
        }
        startActivity(next)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        if (::video.isInitialized) video.stopPlayback()
    }
}

object Branding {
    /** "Muui" pink muda + "Shortlinks" pink neon, sesuai logo. */
    fun title(context: android.content.Context): CharSequence {
        val s = SpannableString("MuuiShortlinks")
        s.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(context, R.color.muui_baby_pink)),
            0, 4, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        s.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(context, R.color.accent)),
            4, s.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return s
    }
}
