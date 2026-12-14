package com.hyperglass.sidebar

import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.Editable
import android.text.TextWatcher
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

class AppPickerActivity : AppCompatActivity() {

    private data class AppInfo(val label: String, val packageName: String)

    private val selected = LinkedHashSet<String>()
    private val apps = mutableListOf<AppInfo>()
    private lateinit var orderHolder: LinearLayout
    private lateinit var listHolder: LinearLayout
    private var currentFilter = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.getString(this, Prefs.APPS).split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(8)
            .forEach { selected.add(it) }
        loadApps()
        setContentView(buildUi())
        render("")
    }

    override fun onResume() {
        super.onResume()
        GlassUi.applySystemBars(this)
    }

    private fun loadApps() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = packageManager.queryIntentActivities(intent, 0)
        apps.clear()
        resolved.forEach { info ->
            val label = runCatching { info.loadLabel(packageManager).toString() }
                .getOrDefault(info.activityInfo.packageName.substringAfterLast('.'))
            val packageName = info.activityInfo.packageName
            if (apps.none { it.packageName == packageName }) apps.add(AppInfo(label, packageName))
        }
        apps.sortBy { it.label.lowercase(Locale.getDefault()) }
    }

    private fun buildUi(): View {
        val root = ScrollView(this).apply {
            setBackgroundColor(if (GlassUi.dark(this@AppPickerActivity)) Color.parseColor("#0A101D") else Color.parseColor("#EEF3FA"))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(30))
        }
        root.addView(content)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) }
        }
        val back = GlassUi.text(this, "←", 22f, GlassUi.accent(this), true, Gravity.CENTER)
        back.setPadding(dp(8), dp(8), dp(16), dp(8))
        back.setOnClickListener { finish() }
        header.addView(back)
        header.addView(GlassUi.text(this, getString(R.string.app_picker_title), 21f, GlassUi.text(this), true))
        content.addView(header)
        content.addView(GlassUi.text(this, getString(R.string.app_picker_hint), 12f, GlassUi.muted(this)).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
        })

        val search = EditText(this).apply {
            hint = getString(R.string.app_picker_search)
            setTextColor(GlassUi.text(this@AppPickerActivity))
            setHintTextColor(GlassUi.muted(this@AppPickerActivity))
            background = tileBackground()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
        }
        content.addView(search)

        content.addView(GlassUi.section(this, getString(R.string.app_picker_order_title)))
        content.addView(GlassUi.text(this, getString(R.string.app_picker_order_hint), 11f, GlassUi.muted(this)).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) }
        })
        orderHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }
        content.addView(orderHolder)

        content.addView(GlassUi.section(this, getString(R.string.app_picker_all_apps)))
        listHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }
        content.addView(listHolder)

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                render(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        return root
    }

    private fun render(filter: String) {
        currentFilter = filter
        renderOrder()
        renderApps(filter)
    }

    private fun renderApps(filter: String) {
        listHolder.removeAllViews()
        val query = filter.trim().lowercase(Locale.getDefault())
        apps.filter { it.label.lowercase(Locale.getDefault()).contains(query) }.forEach { app ->
            val row = CheckBox(this).apply {
                text = app.label
                isChecked = app.packageName in selected
                setTextColor(GlassUi.text(this@AppPickerActivity))
                buttonTintList = android.content.res.ColorStateList.valueOf(GlassUi.accent(this@AppPickerActivity))
                background = tileBackground()
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(5) }
                var suppressChange = false
                setOnCheckedChangeListener { _, isChecked ->
                    if (suppressChange) return@setOnCheckedChangeListener
                    if (isChecked) {
                        if (selected.size >= 8 && app.packageName !in selected) {
                            suppressChange = true
                            this@apply.isChecked = false
                            suppressChange = false
                            Toast.makeText(this@AppPickerActivity, getString(R.string.app_picker_limit), Toast.LENGTH_SHORT).show()
                            return@setOnCheckedChangeListener
                        }
                        selected.add(app.packageName)
                    } else {
                        selected.remove(app.packageName)
                    }
                    save()
                    renderOrder()
                }
            }
            listHolder.addView(row)
        }
    }

    private fun renderOrder() {
        orderHolder.removeAllViews()
        if (selected.isEmpty()) {
            orderHolder.addView(GlassUi.text(this, getString(R.string.app_picker_order_empty), 12f, GlassUi.muted(this), false, Gravity.CENTER).apply {
                background = tileBackground()
                setPadding(dp(12), dp(18), dp(12), dp(18))
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
            })
            return
        }
        selected.forEachIndexed { index, packageName ->
            orderHolder.addView(orderRow(packageName, index + 1))
        }
    }

    private fun orderRow(packageName: String, position: Int): View {
        val info = apps.firstOrNull { it.packageName == packageName }
        val label = info?.label ?: packageName.substringAfterLast('.')
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassUi.rippleDrawable(
                this@AppPickerActivity,
                14f,
                GlassUi.withAlpha(GlassUi.accent(this@AppPickerActivity), 24),
                65
            )
            setPadding(dp(8), dp(7), dp(7), dp(7))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) }
            isLongClickable = true
            contentDescription = getString(R.string.app_picker_drag_description, label)
            setOnLongClickListener { view ->
                haptic()
                val clip = ClipData.newPlainText(DRAG_LABEL, packageName)
                view.startDragAndDrop(clip, View.DragShadowBuilder(view), packageName, 0)
            }
        }

        val iconHolder = FrameLayout(this).apply {
            background = GlassUi.circleDrawable(
                this@AppPickerActivity,
                GlassUi.withAlpha(GlassUi.accent(this@AppPickerActivity), 22)
            )
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(10) }
        }
        val icon = runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
        if (icon != null) {
            iconHolder.addView(ImageView(this).apply {
                setImageDrawable(icon)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(6), dp(6), dp(6), dp(6))
                contentDescription = label
                layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
            })
        } else {
            iconHolder.addView(GlassUi.text(this@AppPickerActivity, label.take(1).uppercase(Locale.getDefault()), 16f, GlassUi.accent(this@AppPickerActivity), true, Gravity.CENTER).apply {
                layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
            })
        }
        row.addView(iconHolder)

        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        titles.addView(GlassUi.text(this@AppPickerActivity, label, 13f, GlassUi.text(this@AppPickerActivity), true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        titles.addView(GlassUi.text(this@AppPickerActivity, getString(R.string.app_picker_position, position), 9.5f, GlassUi.muted(this@AppPickerActivity)).apply {
            layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) }
        })
        row.addView(titles)

        val handle = GlassUi.text(this, "≡", 21f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            contentDescription = getString(R.string.app_picker_drag_description, label)
            setOnLongClickListener { view ->
                haptic()
                val clip = ClipData.newPlainText(DRAG_LABEL, packageName)
                view.startDragAndDrop(clip, View.DragShadowBuilder(view), packageName, 0)
            }
        }
        handle.layoutParams = LinearLayout.LayoutParams(dp(36), dp(40)).apply { rightMargin = dp(3) }
        row.addView(handle)

        val remove = GlassUi.text(this, "×", 17f, GlassUi.danger(), true, Gravity.CENTER).apply {
            background = GlassUi.rippleDrawable(this@AppPickerActivity, 12f)
            contentDescription = getString(R.string.app_picker_remove)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener {
                haptic()
                selected.remove(packageName)
                save()
                renderOrder()
                renderApps(currentFilter)
            }
        }
        row.addView(remove)

        row.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is String
                DragEvent.ACTION_DRAG_LOCATION -> true
                DragEvent.ACTION_DROP -> {
                    val draggedPackage = event.localState as? String ?: return@setOnDragListener false
                    moveSelected(draggedPackage, packageName)
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    save()
                    true
                }
                else -> true
            }
        }
        return row
    }

    private fun moveSelected(sourcePackage: String, targetPackage: String) {
        val sourceIndex = selected.indexOf(sourcePackage)
        val targetIndex = selected.indexOf(targetPackage)
        if (sourceIndex < 0 || targetIndex < 0 || sourceIndex == targetIndex) return
        val reordered = selected.toMutableList()
        val moved = reordered.removeAt(sourceIndex)
        reordered.add(targetIndex, moved)
        selected.clear()
        selected.addAll(reordered)
        save()
        renderOrder()
    }

    private fun save() {
        Prefs.putString(this, Prefs.APPS, selected.take(8).joinToString(","))
        sendBroadcast(Intent(SidebarService.ACTION_REFRESH).setPackage(packageName))
    }

    private fun tileBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(GlassUi.tile(this), GlassUi.tile(this))).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), GlassUi.withAlpha(GlassUi.accent(this@AppPickerActivity), 35))
        }

    private fun haptic() {
        if (!Prefs.getBoolean(this, Prefs.HAPTICS, true)) return
        val vibrator = getSystemService(VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(18, 90))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(18)
        }
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val DRAG_LABEL = "com.hyperglass.sidebar.APP_ORDER"
    }
}
