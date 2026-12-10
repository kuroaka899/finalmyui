package com.jelan.gaspass

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout

/** Tiga tema aplikasi yang tersimpan secara lokal di perangkat. */
object ThemeManager {
    data class Palette(
        val bg: Int,
        val bgTop: Int,
        val surface: Int,
        val surface2: Int,
        val stroke: Int,
        val accent: Int,
        val accentDark: Int,
        val onAccent: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val errorBg: Int
    )

    private val palettes = listOf(
        Palette(Color.rgb(33, 4, 11), Color.rgb(90, 8, 25), Color.rgb(51, 7, 18),
            Color.rgb(67, 9, 26), Color.rgb(122, 18, 54), Color.rgb(234, 33, 88),
            Color.rgb(219, 6, 46), Color.rgb(255, 245, 248), Color.rgb(255, 245, 248),
            Color.rgb(216, 162, 181), Color.rgb(61, 7, 20)),
        Palette(Color.rgb(7, 14, 35), Color.rgb(15, 38, 82), Color.rgb(14, 27, 57),
            Color.rgb(21, 40, 78), Color.rgb(42, 77, 133), Color.rgb(67, 143, 255),
            Color.rgb(35, 105, 220), Color.rgb(245, 249, 255), Color.rgb(239, 245, 255),
            Color.rgb(160, 185, 222), Color.rgb(54, 19, 35)),
        Palette(Color.rgb(5, 25, 20), Color.rgb(10, 65, 48), Color.rgb(10, 42, 33),
            Color.rgb(15, 58, 43), Color.rgb(35, 105, 76), Color.rgb(40, 190, 125),
            Color.rgb(20, 150, 94), Color.rgb(241, 255, 248), Color.rgb(238, 255, 246),
            Color.rgb(155, 207, 180), Color.rgb(57, 25, 29))
    )

    fun selected(context: Context): Int = context.getSharedPreferences("muui_theme", Context.MODE_PRIVATE)
        .getInt("selected", 0).coerceIn(palettes.indices)

    fun palette(context: Context): Palette = palettes[selected(context)]

    fun save(context: Context, index: Int) {
        context.getSharedPreferences("muui_theme", Context.MODE_PRIVATE).edit()
            .putInt("selected", index.coerceIn(palettes.indices)).apply()
    }

    fun apply(context: Context, root: View) {
        val p = palette(context)
        applyTree(root, p)
    }

    private fun applyTree(view: View, p: Palette) {
        when (view) {
            is ScrollView -> {
                view.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(p.bgTop, p.bg)).apply { cornerRadius = 0f }
            }
            is TextInputLayout -> {
                view.boxStrokeColor = p.accent
                view.setDefaultHintTextColor(ColorStateList.valueOf(p.textSecondary))
            }
            is MaterialButton -> {
                if (view.strokeWidth > 0) {
                    view.strokeColor = ColorStateList.valueOf(p.accent)
                    view.setTextColor(p.accent)
                    view.backgroundTintList = ColorStateList.valueOf(p.surface)
                } else {
                    view.backgroundTintList = ColorStateList.valueOf(p.accent)
                    view.setTextColor(p.onAccent)
                }
                view.setIconTint(ColorStateList.valueOf(if (view.strokeWidth > 0) p.accent else p.onAccent))
            }
            is TextView -> {
                val old = view.currentTextColor
                val mapped = when (old) {
                    Color.rgb(234, 33, 88) -> p.accent
                    Color.rgb(255, 245, 248) -> p.textPrimary
                    Color.rgb(216, 162, 181) -> p.textSecondary
                    Color.rgb(255, 255, 255) -> p.textPrimary
                    else -> null
                }
                if (mapped != null) view.setTextColor(mapped)
                when (view.id) {
                    R.id.tabSkip -> {
                        view.backgroundTintList = if (view.background != null) ColorStateList.valueOf(p.accent) else null
                        view.compoundDrawableTintList = ColorStateList.valueOf(if (view.background != null) p.onAccent else p.textSecondary)
                    }
                    R.id.tabDl -> view.compoundDrawableTintList = ColorStateList.valueOf(p.textSecondary)
                    R.id.btnTheme -> {
                        view.setTextColor(p.accent)
                        view.backgroundTintList = ColorStateList.valueOf(p.surface2)
                        view.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 14f
                            setColor(p.surface2)
                            setStroke(1, p.stroke)
                        }
                    }
                    R.id.tvError -> {
                        view.setTextColor(p.textSecondary)
                        view.backgroundTintList = ColorStateList.valueOf(p.errorBg)
                    }
                    R.id.tvProvider -> {
                        view.setTextColor(p.accent)
                        view.backgroundTintList = ColorStateList.valueOf(p.surface2)
                    }
                }
                if (view.background != null && view.id != R.id.btnTheme) {
                    when (view.id) {
                        R.id.tabSkip -> view.backgroundTintList = ColorStateList.valueOf(p.accent)
                        R.id.tvError -> view.backgroundTintList = ColorStateList.valueOf(p.errorBg)
                        else -> view.backgroundTintList = ColorStateList.valueOf(p.surface2)
                    }
                }
            }
            is LinearLayout -> {
                if (view.background != null) {
                    val color = when (view.id) {
                        R.id.themeTabBar -> p.surface2
                        R.id.themeHero -> p.surface2
                        R.id.cardResult -> p.surface2
                        else -> p.surface
                    }
                    view.backgroundTintList = ColorStateList.valueOf(color)
                }
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) applyTree(view.getChildAt(i), p)
        }
    }
}
