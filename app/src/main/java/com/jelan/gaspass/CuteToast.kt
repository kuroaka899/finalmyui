package com.jelan.gaspass

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Toast imut dengan avatar sendiri (bukan ikon Android bawaan sistem). */
object CuteToast {
    private val handler = Handler(Looper.getMainLooper())
    private const val TAG = "cute_toast"

    fun show(activity: Activity, message: CharSequence, long: Boolean = false) {
        activity.runOnUiThread {
            if (activity.isFinishing) return@runOnUiThread
            val root = activity.findViewById<ViewGroup>(android.R.id.content)
            root.findViewWithTag<View>(TAG)?.let { root.removeView(it) }
            handler.removeCallbacksAndMessages(null)

            fun dp(v: Int) = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics
            ).toInt()

            val box = LinearLayout(activity).apply {
                tag = TAG
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_toast)
                setPadding(dp(8), dp(8), dp(18), dp(8))
                elevation = dp(8).toFloat()
                isClickable = false
                addView(ImageView(activity).apply {
                    setImageResource(R.drawable.toast_avatar)
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                })
                addView(TextView(activity).apply {
                    text = message
                    setTextColor(0xFFFFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    maxLines = 3
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(10) }
                })
                alpha = 0f
                translationY = dp(24).toFloat()
            }
            root.addView(
                box,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                ).apply {
                    bottomMargin = dp(56)
                    marginStart = dp(24)
                    marginEnd = dp(24)
                }
            )
            box.animate().alpha(1f).translationY(0f).setDuration(220).start()
            handler.postDelayed({
                box.animate().alpha(0f).translationY(dp(24).toFloat()).setDuration(220)
                    .withEndAction { root.removeView(box) }.start()
            }, if (long) 4000L else 2400L)
        }
    }
}
