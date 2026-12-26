package com.hyperglass.sidebar

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowInsetsControllerCompat

fun Context.dp(value: Float): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()

fun Context.dp(value: Int): Int = dp(value.toFloat())

object GlassUi {
    val ACCENTS = listOf("#5BE7FF", "#A78BFA", "#60A5FA", "#F472B6", "#FBBF24", "#34D399")

    const val EFFECT_CLASSIC = 0
    const val EFFECT_CRYSTAL = 1
    const val EFFECT_AURORA = 2
    const val EFFECT_FROST = 3
    const val EFFECT_PRISM = 4

    fun applySystemBars(activity: Activity) {
        WindowInsetsControllerCompat(activity.window, activity.window.decorView)
            .isAppearanceLightStatusBars = !dark(activity)
    }

    fun accent(context: Context): Int {
        val index = Prefs.getInt(context, Prefs.ACCENT, 0).coerceIn(0, ACCENTS.lastIndex)
        return Color.parseColor(ACCENTS[index])
    }

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    fun dark(context: Context): Boolean = when (Prefs.getInt(context, Prefs.THEME, 0)) {
        1 -> false
        2, 3 -> true
        else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }

    fun pureBlack(context: Context): Boolean = Prefs.getInt(context, Prefs.THEME, 0) == 3

    fun panelColor(context: Context): Int {
        val alpha = opacityPercent(context) * 255 / 100
        return if (dark(context)) {
            withAlpha(Color.parseColor(if (pureBlack(context)) "#05070C" else "#111A2A"), alpha)
        } else {
            withAlpha(Color.parseColor("#F7FBFF"), alpha)
        }
    }

    fun text(context: Context): Int =
        if (dark(context)) Color.parseColor("#F2F7FF") else Color.parseColor("#14233B")

    fun muted(context: Context): Int = withAlpha(text(context), 150)

    fun pageBackground(context: Context): Int =
        if (dark(context)) Color.parseColor("#0A101D") else Color.parseColor("#EEF3FA")

    fun success(): Int = Color.parseColor("#34D399")

    fun warning(): Int = Color.parseColor("#FBBF24")

    fun danger(): Int = Color.parseColor("#FB7185")

    fun status(context: Context, active: Boolean): Int =
        if (active) success() else muted(context)

    fun effect(context: Context): Int =
        Prefs.getInt(context, Prefs.GLASS_EFFECT, EFFECT_CLASSIC).coerceIn(
            EFFECT_CLASSIC,
            EFFECT_PRISM
        )

    fun tile(context: Context): Int {
        val accent = accent(context)
        return when (effect(context)) {
            EFFECT_CRYSTAL -> withAlpha(if (dark(context)) Color.WHITE else Color.parseColor("#223A5E"), if (dark(context)) 26 else 16)
            EFFECT_AURORA -> withAlpha(accent, if (dark(context)) 24 else 16)
            EFFECT_FROST -> withAlpha(if (dark(context)) Color.WHITE else Color.parseColor("#DCEBFF"), if (dark(context)) 32 else 22)
            EFFECT_PRISM -> withAlpha(shiftColor(accent, 35f), if (dark(context)) 22 else 15)
            else -> withAlpha(if (dark(context)) Color.WHITE else Color.parseColor("#223A5E"), if (dark(context)) 24 else 16)
        }
    }

    fun tileBackground(context: Context, radiusDp: Float = 14f, strokeAlpha: Int = 40): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(tile(context), tile(context))).apply {
            cornerRadius = context.dp(radiusDp).toFloat()
            setStroke(context.dp(1), withAlpha(accent(context), strokeAlpha))
        }

    fun glassDrawable(context: Context, radiusDp: Float = 22f): Drawable {
        val accent = accent(context)
        val base = panelColor(context)
        val opacity = opacityPercent(context)
        val layers = when (effect(context)) {
            EFFECT_CRYSTAL -> GlassLayers(
                base = gradientLayer(context, radiusDp, GradientDrawable.Orientation.TL_BR, intArrayOf(
                    withAlpha(Color.WHITE, scaledAlpha(58, opacity)),
                    withAlpha(accent, scaledAlpha(30, opacity)),
                    base,
                    withAlpha(Color.WHITE, scaledAlpha(24, opacity))
                )),
                sheen = gradientLayer(context, radiusDp, GradientDrawable.Orientation.TL_BR, intArrayOf(
                    withAlpha(Color.WHITE, scaledAlpha(72, opacity)),
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    withAlpha(accent, scaledAlpha(36, opacity))
                )),
                rim = rimLayer(context, radiusDp, withAlpha(Color.WHITE, 150))
            )
            EFFECT_AURORA -> GlassLayers(
                base = gradientLayer(context, radiusDp, GradientDrawable.Orientation.TL_BR, intArrayOf(
                    withAlpha(accent, scaledAlpha(42, opacity)),
                    withAlpha(shiftColor(accent, 55f), scaledAlpha(34, opacity)),
                    base,
                    withAlpha(Color.WHITE, scaledAlpha(22, opacity))
                )),
                sheen = gradientLayer(context, radiusDp, GradientDrawable.Orientation.TL_BR, intArrayOf(
                    withAlpha(Color.WHITE, scaledAlpha(36, opacity)),
                    Color.TRANSPARENT,
                    withAlpha(shiftColor(accent, -55f), scaledAlpha(46, opacity)),
                    Color.TRANSPARENT
                )),
                rim = rimLayer(context, radiusDp, withAlpha(accent, 135))
            )
            EFFECT_FROST -> GlassLayers(
                base = gradientLayer(context, radiusDp, GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(
                    withAlpha(Color.WHITE, scaledAlpha(if (dark(context)) 54 else 205, opacity)),
                    withAlpha(Color.parseColor("#DDEBFF"), scaledAlpha(if (dark(context)) 24 else 145, opacity)),
                    base
                )),
                sheen = gradientLayer(context, radiusDp, GradientDrawable.Orientation.TL_BR, intArrayOf(
                    withAlpha(Color.WHITE, scaledAlpha(if (dark(context)) 30 else 70, opacity)),
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    withAlpha(Color.WHITE, scaledAlpha(if (dark(context)) 12 else 48, opacity))
                )),
                rim = rimLayer(context, radiusDp, withAlpha(Color.WHITE, if (dark(context)) 100 else 170))
            )
            EFFECT_PRISM -> GlassLayers(
                base = gradientLayer(context, radiusDp, GradientDrawable.Orientation.TL_BR, intArrayOf(
                    withAlpha(shiftColor(accent, -55f), scaledAlpha(48, opacity)),
                    withAlpha(Color.WHITE, scaledAlpha(26, opacity)),
                    withAlpha(shiftColor(accent, 55f), scaledAlpha(44, opacity)),
                    base
                )),
                sheen = gradientLayer(context, radiusDp, GradientDrawable.Orientation.TL_BR, intArrayOf(
                    withAlpha(Color.WHITE, scaledAlpha(62, opacity)),
                    Color.TRANSPARENT,
                    withAlpha(shiftColor(accent, 110f), scaledAlpha(30, opacity)),
                    Color.TRANSPARENT
                )),
                rim = rimLayer(context, radiusDp, withAlpha(shiftColor(accent, 30f), 160))
            )
            else -> {
                val top = withAlpha(Color.WHITE, if (dark(context)) 34 else 210)
                GlassLayers(
                    base = gradientLayer(context, radiusDp, GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, base)),
                    sheen = gradientLayer(context, radiusDp, GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT)),
                    rim = rimLayer(context, radiusDp, withAlpha(accent, 110))
                )
            }
        }
        return LayerDrawable(arrayOf<Drawable>(layers.base, layers.sheen, layers.rim))
    }

    private fun opacityPercent(context: Context): Int =
        Prefs.getInt(context, Prefs.OPACITY, 88).coerceIn(45, 100)

    private fun scaledAlpha(alpha: Int, opacityPercent: Int): Int =
        alpha * (60 + opacityPercent * 40 / 100) / 100

    private fun shiftColor(color: Int, degrees: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + degrees + 360f) % 360f
        return Color.HSVToColor(Color.alpha(color), hsv)
    }

    private fun gradientLayer(
        context: Context,
        radiusDp: Float,
        orientation: GradientDrawable.Orientation,
        colors: IntArray
    ): GradientDrawable = GradientDrawable(orientation, colors).apply {
        cornerRadius = context.dp(radiusDp).toFloat()
    }

    private fun rimLayer(context: Context, radiusDp: Float, color: Int): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = context.dp(radiusDp).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(context.dp(1), color)
        }

    private data class GlassLayers(
        val base: GradientDrawable,
        val sheen: GradientDrawable,
        val rim: GradientDrawable
    )

    fun rippleDrawable(
        context: Context,
        radiusDp: Float = 16f,
        fill: Int = tile(context),
        strokeAlpha: Int = 45
    ): RippleDrawable {
        val content = GradientDrawable().apply {
            cornerRadius = context.dp(radiusDp).toFloat()
            setColor(fill)
            setStroke(context.dp(1), withAlpha(accent(context), strokeAlpha))
        }
        return RippleDrawable(
            ColorStateList.valueOf(withAlpha(text(context), 32)),
            content,
            null
        )
    }

    fun circleDrawable(context: Context, color: Int, strokeAlpha: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            if (strokeAlpha > 0) setStroke(context.dp(1), withAlpha(accent(context), strokeAlpha))
        }

    fun pillDrawable(context: Context): GradientDrawable {
        val accent = accent(context)
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(withAlpha(accent, 235), withAlpha(accent, 150))
        ).apply {
            cornerRadius = context.dp(999f).toFloat()
            setStroke(context.dp(1), withAlpha(Color.WHITE, 120))
        }
    }

    fun text(
        context: Context,
        content: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        gravity: Int = Gravity.START
    ): TextView = TextView(context).apply {
        text = content
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        setGravity(gravity)
        if (bold) paint.isFakeBoldText = true
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    fun section(context: Context, content: String): TextView =
        text(context, content, 11f, withAlpha(accent(context), 220), true).apply {
            letterSpacing = 0.08f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = context.dp(14)
                bottomMargin = context.dp(6)
            }
        }

    fun card(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = glassDrawable(context)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = context.dp(14) }
    }

    fun haptic(context: Context) {
        if (!Prefs.getBoolean(context, Prefs.HAPTICS, true)) return
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(18, 90))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(18)
        }
    }
}
