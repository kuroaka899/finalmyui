package com.jelan.gaspass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.util.concurrent.Executors

/** Frame animasi maskot (dari video loading), di-cache sekali untuk seluruh aplikasi. */
object MascotFrames {
    @Volatile
    var frames: List<Bitmap>? = null
    private var loading = false
    private val pending = ArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun preload(context: Context, onReady: (() -> Unit)? = null) {
        if (frames != null) { onReady?.invoke(); return }
        synchronized(pending) {
            onReady?.let { pending.add(it) }
            if (loading) return
            loading = true
        }
        val app = context.applicationContext
        Executors.newSingleThreadExecutor().execute {
            val list = ArrayList<Bitmap>()
            try {
                val names = (app.assets.list("loading") ?: emptyArray()).sorted()
                for (n in names) {
                    app.assets.open("loading/$n").use { BitmapFactory.decodeStream(it)?.let(list::add) }
                }
            } catch (e: Exception) {
                // tanpa maskot pun loading tetap jalan
            }
            frames = list
            main.post {
                val cbs = synchronized(pending) { val c = ArrayList(pending); pending.clear(); c }
                cbs.forEach { it() }
            }
        }
    }
}

/** ImageView yang memutar frame maskot berulang selama dia tampil. */
class MascotView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : ImageView(context, attrs) {
    private val handler = Handler(Looper.getMainLooper())
    private var index = 0
    private var running = false
    private val tick = object : Runnable {
        override fun run() {
            val f = MascotFrames.frames
            if (!running) return
            if (!f.isNullOrEmpty()) {
                // Maju lalu mundur (ping-pong) supaya loop tidak "loncat" di ujung video
                val n = f.size
                val cycle = if (n > 1) 2 * n - 2 else 1
                var i = index % cycle
                if (i >= n) i = cycle - i
                setImageBitmap(f[i])
                index++
            }
            handler.postDelayed(this, 83L) // 12 fps
        }
    }

    init { scaleType = ScaleType.FIT_CENTER }

    fun start() {
        if (running) return
        running = true
        MascotFrames.preload(context) { if (running) { handler.removeCallbacks(tick); handler.post(tick) } }
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
    }
}

/**
 * Kartu loading seragam: maskot bergerak + judul bertitik animasi + subjudul + progress.
 * Tampil selama proses berjalan, hilang saat proses selesai.
 */
class LoadingCard @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    private val mascot = MascotView(context)
    private val title = TextView(context)
    private val sub = TextView(context)
    private val barIndeterminate = LinearProgressIndicator(context)
    private val barDeterminate = LinearProgressIndicator(context)
    private val handler = Handler(Looper.getMainLooper())
    private var baseTitle = ""
    private var dots = 0
    private val dotTick = object : Runnable {
        override fun run() {
            dots = (dots + 1) % 4
            title.text = baseTitle + ".".repeat(dots)
            handler.postDelayed(this, 420L)
        }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun styleBar(b: LinearProgressIndicator) {
        b.setIndicatorColor(ContextCompat.getColor(context, R.color.accent))
        b.trackColor = ContextCompat.getColor(context, R.color.stroke)
        b.trackCornerRadius = dp(6)
        b.trackThickness = dp(6)
        b.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(14) }
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setBackgroundResource(R.drawable.bg_card)
        setPadding(dp(16), dp(14), dp(16), dp(18))

        addView(mascot, LayoutParams(dp(150), dp(150)))

        title.apply {
            setTextColor(ContextCompat.getColor(context, R.color.accent))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        addView(title, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(6) })

        sub.apply {
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
        }
        addView(sub, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(2) })

        styleBar(barIndeterminate)
        barIndeterminate.isIndeterminate = true
        addView(barIndeterminate)

        styleBar(barDeterminate)
        barDeterminate.isIndeterminate = false
        barDeterminate.max = 100
        barDeterminate.visibility = View.GONE
        addView(barDeterminate)
    }

    /** Ganti kata-kata. Judul tanpa titik, titiknya dianimasikan otomatis. */
    fun setMessage(titleText: String, subText: String) {
        baseTitle = titleText.trimEnd('.', '…', ' ')
        title.text = baseTitle
        sub.text = subText
        showIndeterminate()
    }

    fun setSub(text: String) { sub.text = text }

    fun showIndeterminate() {
        barDeterminate.visibility = View.GONE
        barIndeterminate.visibility = View.VISIBLE
    }

    /** Progress 0..100 untuk proses yang durasinya diketahui (mis. unduhan). */
    fun setProgress(percent: Int) {
        barIndeterminate.visibility = View.GONE
        barDeterminate.visibility = View.VISIBLE
        barDeterminate.setProgressCompat(percent.coerceIn(0, 100), true)
    }

    private fun begin() {
        mascot.start()
        handler.removeCallbacks(dotTick)
        handler.post(dotTick)
    }

    private fun end() {
        mascot.stop()
        handler.removeCallbacks(dotTick)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == View.VISIBLE && isAttachedToWindow) begin() else end()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == View.VISIBLE && windowVisibility == View.VISIBLE) begin()
    }

    override fun onDetachedFromWindow() {
        end()
        super.onDetachedFromWindow()
    }
}
