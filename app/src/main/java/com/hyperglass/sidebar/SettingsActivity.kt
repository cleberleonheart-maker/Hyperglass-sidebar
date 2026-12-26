package com.hyperglass.sidebar

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        GlassUi.applySystemBars(this)
    }

    private fun buildUi(): View {
        val root = ScrollView(this).apply {
            setBackgroundColor(GlassUi.pageBackground(this@SettingsActivity))
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(30))
        }
        root.addView(content)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(16) }
        }
        val back = GlassUi.text(this, "←", 22f, GlassUi.accent(this), true, Gravity.CENTER)
        back.setPadding(dp(8), dp(8), dp(16), dp(8))
        back.setOnClickListener { finish() }
        header.addView(back)
        header.addView(GlassUi.text(this, getString(R.string.settings_title), 22f, GlassUi.text(this), true))
        content.addView(header)

        val appearance = GlassUi.card(this).apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
        appearance.addView(GlassUi.section(this, getString(R.string.section_appearance)))
        appearance.addView(labeledOptions(getString(R.string.pref_theme), arrayOf(
            getString(R.string.theme_system) to 0,
            getString(R.string.theme_light) to 1,
            getString(R.string.theme_dark) to 2,
            getString(R.string.theme_black) to 3
        ), Prefs.getInt(this, Prefs.THEME, 0)) { value ->
            Prefs.putInt(this, Prefs.THEME, value)
            notifyService()
            markDirty()
        })

        appearance.addView(labeledOptions(getString(R.string.pref_glass_effect), arrayOf(
            getString(R.string.glass_classic) to GlassUi.EFFECT_CLASSIC,
            getString(R.string.glass_crystal) to GlassUi.EFFECT_CRYSTAL,
            getString(R.string.glass_aurora) to GlassUi.EFFECT_AURORA,
            getString(R.string.glass_frost) to GlassUi.EFFECT_FROST,
            getString(R.string.glass_prism) to GlassUi.EFFECT_PRISM
        ), GlassUi.effect(this)) { value ->
            Prefs.putInt(this, Prefs.GLASS_EFFECT, value)
            notifyService()
            markDirty()
        })

        appearance.addView(subLabel(getString(R.string.pref_accent)))
        val swatches = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
        }
        val selectedAccent = Prefs.getInt(this, Prefs.ACCENT, 0)
        GlassUi.ACCENTS.forEachIndexed { index, color ->
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(color))
                    setStroke(dp(if (index == selectedAccent) 3 else 1),
                        if (index == selectedAccent) GlassUi.text(this@SettingsActivity) else Color.TRANSPARENT)
                }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    if (index > 0) leftMargin = dp(10)
                }
                setOnClickListener {
                    Prefs.putInt(this@SettingsActivity, Prefs.ACCENT, index)
                    notifyService()
                    markDirty()
                    recreate()
                }
            }
            swatches.addView(dot)
        }
        appearance.addView(swatches)

        appearance.addView(seekRow(getString(R.string.pref_opacity), 45, 100,
            Prefs.getInt(this, Prefs.OPACITY, 88)) { value ->
            Prefs.putInt(this, Prefs.OPACITY, value)
            notifyService()
            markDirty()
        })
        appearance.addView(switchRow(getString(R.string.pref_haptics), "",
            Prefs.getBoolean(this, Prefs.HAPTICS, true)) { enabled ->
            Prefs.putBoolean(this, Prefs.HAPTICS, enabled)
        })
        content.addView(appearance)

        val behavior = GlassUi.card(this).apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
        behavior.addView(GlassUi.section(this, getString(R.string.section_behavior)))
        behavior.addView(labeledOptions(getString(R.string.pref_side), arrayOf(
            getString(R.string.side_left) to 0,
            getString(R.string.side_right) to 1
        ), Prefs.getInt(this, Prefs.SIDE, 1)) { value ->
            Prefs.putInt(this, Prefs.SIDE, value)
            notifyService()
        })
        behavior.addView(switchRow(getString(R.string.pref_autostart), "",
            Prefs.getBoolean(this, Prefs.AUTOSTART, false)) { enabled ->
            Prefs.putBoolean(this, Prefs.AUTOSTART, enabled)
        })
        behavior.addView(seekRow(getString(R.string.pref_handle_size), 48, 110,
            Prefs.getInt(this, Prefs.HANDLE_SIZE, 72)) { value ->
            Prefs.putInt(this, Prefs.HANDLE_SIZE, value)
            notifyService()
        })

        val appsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = tileBackground()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) }
            setOnClickListener { startActivity(Intent(this@SettingsActivity, AppPickerActivity::class.java)) }
        }
        appsRow.addView(GlassUi.text(this, "▦", 18f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), WRAP)
        })
        appsRow.addView(GlassUi.text(this, getString(R.string.row_apps), 13f, GlassUi.text(this), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        })
        appsRow.addView(GlassUi.text(this, "›", 20f, GlassUi.muted(this), true))
        behavior.addView(appsRow)

        val reset = GlassUi.text(this, getString(R.string.pref_reset), 13f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            background = tileBackground()
            setPadding(dp(10), dp(13), dp(10), dp(13))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
            setOnClickListener {
                Prefs.resetAppearance(this@SettingsActivity)
                markDirty()
                notifyService()
                Toast.makeText(this@SettingsActivity, getString(R.string.pref_reset_done), Toast.LENGTH_SHORT).show()
                recreate()
            }
        }
        behavior.addView(reset)
        content.addView(behavior)

        return root
    }

    private fun subLabel(text: String): TextView =
        GlassUi.text(this, text, 12f, GlassUi.muted(this)).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        }

    private fun labeledOptions(label: String, options: Array<Pair<String, Int>>, selected: Int, onSelect: (Int) -> Unit): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) }
        }
        wrap.addView(subLabel(label).apply { layoutParams = LinearLayout.LayoutParams(MATCH, WRAP) })
        val grid = GridLayout(this).apply {
            columnCount = 2
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
        }
        options.forEachIndexed { index, (title, value) ->
            val active = value == selected
            val button = GlassUi.text(this, title, 11f,
                if (active) GlassUi.accent(this) else GlassUi.muted(this), true, Gravity.CENTER).apply {
                background = optionBackground(active)
                setPadding(dp(6), dp(10), dp(6), dp(10))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = WRAP
                    columnSpec = GridLayout.spec(index % 2, 1f)
                    rowSpec = GridLayout.spec(index / 2)
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                }
                setOnClickListener {
                    onSelect(value)
                    (0 until grid.childCount).forEach { childIndex ->
                        val view = grid.getChildAt(childIndex) as TextView
                        val isActive = options[childIndex].second == value
                        view.background = optionBackground(isActive)
                        view.setTextColor(if (isActive) GlassUi.accent(this@SettingsActivity) else GlassUi.muted(this@SettingsActivity))
                    }
                    markDirty()
                    recreate()
                }
            }
            grid.addView(button)
        }
        wrap.addView(grid)
        return wrap
    }

    private fun optionBackground(active: Boolean): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (active) GlassUi.withAlpha(GlassUi.accent(this@SettingsActivity), 45) else GlassUi.tile(this@SettingsActivity))
            setStroke(dp(1), GlassUi.withAlpha(GlassUi.accent(this@SettingsActivity), if (active) 200 else 40))
        }

    private fun switchRow(label: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = tileBackground()
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
        }
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        holder.addView(GlassUi.text(this, label, 13f, GlassUi.text(this), true))
        if (description.isNotEmpty()) {
            holder.addView(GlassUi.text(this, description, 11f, GlassUi.muted(this)).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(2) }
            })
        }
        row.addView(holder)
        row.addView(SwitchCompat(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        })
        return row
    }

    private fun seekRow(label: String, min: Int, max: Int, initial: Int, onValue: (Int) -> Unit): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = tileBackground()
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
        }
        val valueLabel = GlassUi.text(this, getString(R.string.sidebar_percent, initial), 11f, GlassUi.accent(this), true)
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }
        titleRow.addView(GlassUi.text(this, label, 13f, GlassUi.text(this), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        })
        titleRow.addView(valueLabel)
        wrap.addView(titleRow)
        val range = max - min
        wrap.addView(SeekBar(this).apply {
            this.max = range
            progress = (initial - min).coerceIn(0, range)
            progressTintList = android.content.res.ColorStateList.valueOf(GlassUi.accent(this@SettingsActivity))
            thumbTintList = android.content.res.ColorStateList.valueOf(GlassUi.accent(this@SettingsActivity))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) valueLabel.text = getString(R.string.sidebar_percent, progress + min)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    onValue(progress + min)
                }
            })
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) }
        })
        return wrap
    }

    private fun tileBackground(): GradientDrawable =
        GlassUi.tileBackground(this, 16f, 40)

    private fun markDirty() {
        Prefs.putBoolean(this, Prefs.UI_DIRTY, true)
    }

    private fun notifyService() {
        sendBroadcast(Intent(SidebarService.ACTION_REFRESH).setPackage(packageName))
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
