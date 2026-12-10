package com.jelan.gaspass

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.VideoView

/** VideoView persegi: tingginya selalu sama dengan lebarnya (video opening berukuran 1:1). */
class SquareVideoView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    VideoView(context, attrs) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = View.MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(size, size)
    }
}
