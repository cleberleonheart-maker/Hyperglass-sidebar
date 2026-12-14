package com.hyperglass.sidebar

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import java.util.Locale

class ClipboardActivity : AppCompatActivity() {

    private val favorites = mutableListOf<String>()
    private val history = mutableListOf<String>()
    private lateinit var favoritesHolder: LinearLayout
    private lateinit var historyHolder: LinearLayout
    private lateinit var searchInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadData()
        setContentView(buildUi())
        render()
    }

    override fun onResume() {
        super.onResume()
        GlassUi.applySystemBars(this)
    }

    private fun loadData() {
        favorites.clear()
        history.clear()
        loadArray(Prefs.CLIPBOARD_FAVORITES, favorites)
        loadArray(Prefs.CLIPBOARD, history)
    }

    private fun loadArray(key: String, target: MutableList<String>) {
        runCatching {
            val array = JSONArray(Prefs.getString(this, key, "[]"))
            for (index in 0 until array.length()) {
                val item = array.getString(index)
                if (item.isNotBlank() && item !in target) target.add(item)
            }
        }
    }

    private fun buildUi(): View {
        val root = ScrollView(this).apply {
            setBackgroundColor(if (GlassUi.dark(this@ClipboardActivity)) Color.parseColor("#0A101D") else Color.parseColor("#EEF3FA"))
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
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14) }
        }
        val back = GlassUi.text(this, "←", 22f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            setPadding(dp(8), dp(8), dp(16), dp(8))
            contentDescription = getString(R.string.sidebar_back)
            setOnClickListener { finish() }
        }
        header.addView(back)
        header.addView(GlassUi.text(this, getString(R.string.clipboard_manager_title), 21f, GlassUi.text(this), true))
        content.addView(header)

        searchInput = EditText(this).apply {
            hint = getString(R.string.clipboard_search)
            setTextColor(GlassUi.text(this@ClipboardActivity))
            setHintTextColor(GlassUi.muted(this@ClipboardActivity))
            background = tileBackground()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) }
        }
        content.addView(searchInput)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = render()
            override fun afterTextChanged(s: Editable?) = Unit
        })

        val favoritesHeader = sectionHeader(
            getString(R.string.sidebar_clipboard_favorites),
            getString(R.string.clipboard_drag_hint)
        )
        content.addView(favoritesHeader)
        favoritesHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }
        content.addView(favoritesHolder)

        val historyHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) }
        }
        historyHeader.addView(GlassUi.text(this, getString(R.string.sidebar_clipboard_history), 11f, GlassUi.withAlpha(GlassUi.accent(this), 220), true).apply {
            letterSpacing = 0.08f
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        })
        historyHeader.addView(compactButton(
            getString(R.string.clipboard_clear_history),
            GlassUi.danger()
        ) {
            clearHistory()
        })
        content.addView(historyHeader)
        historyHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }
        content.addView(historyHolder)
        return root
    }

    private fun sectionHeader(title: String, hint: String): View {
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        }
        holder.addView(GlassUi.text(this, title, 11f, GlassUi.withAlpha(GlassUi.accent(this), 220), true).apply {
            letterSpacing = 0.08f
        })
        holder.addView(GlassUi.text(this, hint, 10.5f, GlassUi.muted(this)).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(3) }
        })
        return holder
    }

    private fun render() {
        val query = searchQuery()
        val visibleFavorites = favorites.filter { it.contains(query, ignoreCase = true) }
        val visibleHistory = history.filter { it !in favorites && it.contains(query, ignoreCase = true) }
        favoritesHolder.removeAllViews()
        historyHolder.removeAllViews()
        if (visibleFavorites.isEmpty()) {
            favoritesHolder.addView(emptyText(getString(R.string.clipboard_empty)))
        } else {
            visibleFavorites.forEachIndexed { index, item ->
                favoritesHolder.addView(favoriteRow(item, index + 1))
            }
        }
        if (visibleHistory.isEmpty()) {
            historyHolder.addView(emptyText(getString(R.string.clipboard_no_results)))
        } else {
            visibleHistory.forEachIndexed { index, item ->
                historyHolder.addView(historyRow(item, index + 1))
            }
        }
    }

    private fun searchQuery(): String =
        searchInput.text?.toString().orEmpty()

    private fun emptyText(message: String): View =
        GlassUi.text(this, message, 12f, GlassUi.muted(this), false, Gravity.CENTER).apply {
            background = tileBackground()
            setPadding(dp(12), dp(18), dp(12), dp(18))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) }
        }

    private fun favoriteRow(item: String, position: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.rippleDrawable(
                this@ClipboardActivity,
                15f,
                GlassUi.withAlpha(GlassUi.accent(this@ClipboardActivity), 24),
                65
            )
            setPadding(dp(11), dp(10), dp(11), dp(9))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) }
            isLongClickable = true
            contentDescription = getString(R.string.clipboard_drag_description, item)
            setOnLongClickListener { view ->
                startDrag(view, item)
            }
        }
        row.addView(GlassUi.text(this, item, 12.5f, GlassUi.text(this)).apply {
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
        })
        val actions = actionRow()
        actions.addView(GlassUi.text(this, "#$position", 9f, GlassUi.muted(this), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        })
        actions.addView(compactButton("≡", GlassUi.accent(this)) {
            startDrag(findDragHandle(row), item)
        }.apply {
            contentDescription = getString(R.string.clipboard_drag_description, item)
        })
        actions.addView(compactButton("★", GlassUi.warning()) {
            toggleFavorite(item)
        }.apply {
            contentDescription = getString(R.string.sidebar_clipboard_unfavorite)
        })
        actions.addView(compactButton(getString(R.string.sidebar_clipboard_copy), GlassUi.accent(this)) {
            copyItem(item)
        })
        actions.addView(compactButton(getString(R.string.clipboard_share), GlassUi.accent(this)) {
            shareItem(item)
        })
        row.addView(actions)
        row.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is String
                DragEvent.ACTION_DROP -> {
                    val source = event.localState as? String ?: return@setOnDragListener false
                    moveFavorite(source, item)
                    true
                }
                else -> true
            }
        }
        return row
    }

    private fun historyRow(item: String, position: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.rippleDrawable(this@ClipboardActivity, 15f)
            setPadding(dp(11), dp(10), dp(11), dp(9))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) }
        }
        row.addView(GlassUi.text(this, item, 12.5f, GlassUi.text(this)).apply {
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
        })
        val actions = actionRow()
        actions.addView(GlassUi.text(this, "#$position", 9f, GlassUi.muted(this), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        })
        actions.addView(compactButton("☆", GlassUi.accent(this)) {
            toggleFavorite(item)
        }.apply {
            contentDescription = getString(R.string.sidebar_clipboard_favorite)
        })
        actions.addView(compactButton(getString(R.string.sidebar_clipboard_copy), GlassUi.accent(this)) {
            copyItem(item)
        })
        actions.addView(compactButton(getString(R.string.clipboard_share), GlassUi.accent(this)) {
            shareItem(item)
        })
        actions.addView(compactButton(getString(R.string.sidebar_clipboard_remove), GlassUi.danger()) {
            removeHistory(item)
        })
        row.addView(actions)
        return row
    }

    private fun actionRow(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
        }

    private fun compactButton(label: String, color: Int, click: () -> Unit): TextView =
        GlassUi.text(this, label, 9.5f, color, true, Gravity.CENTER).apply {
            background = GlassUi.rippleDrawable(this@ClipboardActivity, 11f)
            setPadding(dp(9), dp(6), dp(9), dp(6))
            layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(5) }
            setOnClickListener { click() }
        }

    private fun startDrag(view: View, item: String): Boolean {
        val clip = ClipData.newPlainText(DRAG_LABEL, item)
        return view.startDragAndDrop(clip, View.DragShadowBuilder(view), item, 0)
    }

    private fun findDragHandle(row: View): View {
        val group = row as? ViewGroup ?: return row
        val actions = group.getChildAt(1) as? LinearLayout ?: return row
        return actions.getChildAt(1) ?: row
    }

    private fun moveFavorite(sourceItem: String, targetItem: String) {
        val sourceIndex = favorites.indexOf(sourceItem)
        val targetIndex = favorites.indexOf(targetItem)
        if (sourceIndex < 0 || targetIndex < 0 || sourceIndex == targetIndex) return
        val reordered = favorites.toMutableList()
        val moved = reordered.removeAt(sourceIndex)
        reordered.add(targetIndex, moved)
        favorites.clear()
        favorites.addAll(reordered)
        saveFavorites()
        render()
    }

    private fun toggleFavorite(item: String) {
        if (favorites.remove(item)) {
            saveFavorites()
            render()
        } else {
            favorites.add(0, item)
            saveFavorites()
            render()
        }
    }

    private fun removeHistory(item: String) {
        history.remove(item)
        saveHistory()
        render()
    }

    private fun clearHistory() {
        history.clear()
        saveHistory()
        render()
        Toast.makeText(this, getString(R.string.sidebar_clipboard_cleared), Toast.LENGTH_SHORT).show()
    }

    private fun copyItem(item: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("HyperGlass", item))
        Toast.makeText(this, getString(R.string.sidebar_clipboard_copied), Toast.LENGTH_SHORT).show()
    }

    private fun shareItem(item: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.clipboard_manager_title))
            putExtra(Intent.EXTRA_TEXT, item)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.clipboard_share)))
    }

    private fun saveFavorites() {
        Prefs.putString(this, Prefs.CLIPBOARD_FAVORITES, toJson(favorites))
        notifyService()
    }

    private fun saveHistory() {
        Prefs.putString(this, Prefs.CLIPBOARD, toJson(history))
        notifyService()
    }

    private fun toJson(items: List<String>): String {
        val array = JSONArray()
        items.forEach { array.put(it) }
        return array.toString()
    }

    private fun notifyService() {
        sendBroadcast(Intent(SidebarService.ACTION_REFRESH).setPackage(packageName))
    }

    private fun tileBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(GlassUi.tile(this), GlassUi.tile(this))).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), GlassUi.withAlpha(GlassUi.accent(this@ClipboardActivity), 40))
        }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val DRAG_LABEL = "com.hyperglass.sidebar.CLIPBOARD_FAVORITE_ORDER"
    }
}
