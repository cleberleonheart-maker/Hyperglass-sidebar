package com.hyperglass.sidebar

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
        val alpha = Prefs.getInt(context, Prefs.OPACITY, 88).coerceIn(45, 100) * 255 / 100
        return if (dark(context)) {
            withAlpha(Color.parseColor(if (pureBlack(context)) "#05070C" else "#111A2A"), alpha)
        } else {
            withAlpha(Color.parseColor("#F7FBFF"), alpha)
        }
    }

    fun text(context: Context): Int =
        if (dark(context)) Color.parseColor("#F2F7FF") else Color.parseColor("#14233B")

    fun muted(context: Context): Int = withAlpha(text(context), 150)

    fun success(): Int = Color.parseColor("#34D399")

    fun warning(): Int = Color.parseColor("#FBBF24")

    fun danger(): Int = Color.parseColor("#FB7185")

    fun status(context: Context, active: Boolean): Int =
        if (active) success() else muted(context)

    fun tile(context: Context): Int =
        withAlpha(if (dark(context)) Color.WHITE else Color.parseColor("#223A5E"), if (dark(context)) 24 else 16)

    fun glassDrawable(context: Context, radiusDp: Float = 22f): GradientDrawable {
        val base = panelColor(context)
        val top = withAlpha(Color.WHITE, if (dark(context)) 34 else 210)
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, base)).apply {
            cornerRadius = context.dp(radiusDp).toFloat()
            setStroke(context.dp(1), withAlpha(accent(context), 110))
        }
    }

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
}
