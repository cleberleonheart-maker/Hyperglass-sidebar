package com.hyperglass.sidebar

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject

class NotesActivity : AppCompatActivity() {

    private var notes = JSONArray()
    private var editingIndex = -1
    private var titleEdit: EditText? = null
    private var bodyEdit: EditText? = null
    private var editorOpen = false
    private var originalTitle = ""
    private var originalBody = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadNotes()
        if (savedInstanceState?.getBoolean(KEY_EDITOR) == true) {
            editingIndex = savedInstanceState.getInt(KEY_EDITING, -1)
            originalTitle = savedInstanceState.getString(KEY_ORIGINAL_TITLE, "").orEmpty()
            originalBody = savedInstanceState.getString(KEY_ORIGINAL_BODY, "").orEmpty()
            showEditor(
                savedInstanceState.getString(KEY_TITLE, "").orEmpty(),
                savedInstanceState.getString(KEY_BODY, "").orEmpty()
            )
        } else {
            val requestedIndex = intent.getIntExtra(EXTRA_NOTE_INDEX, -1)
            val requestedNote = notes.optJSONObject(requestedIndex)
            if (requestedIndex in 0 until notes.length() && requestedNote != null) {
                editingIndex = requestedIndex
                showEditor(requestedNote.optString("title"), requestedNote.optString("body"))
            } else {
                showList()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        GlassUi.applySystemBars(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_EDITOR, editorOpen)
        outState.putInt(KEY_EDITING, editingIndex)
        outState.putString(KEY_TITLE, titleEdit?.text?.toString().orEmpty())
        outState.putString(KEY_BODY, bodyEdit?.text?.toString().orEmpty())
        outState.putString(KEY_ORIGINAL_TITLE, originalTitle)
        outState.putString(KEY_ORIGINAL_BODY, originalBody)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (editorOpen) confirmDiscard() else super.onBackPressed()
    }

    private fun loadNotes() {
        val raw = Prefs.getString(this, Prefs.NOTES, "[]")
        runCatching {
            val parsed = JSONArray(raw)
            val clean = JSONArray()
            for (index in 0 until parsed.length()) {
                parsed.optJSONObject(index)?.let { clean.put(it) }
            }
            notes = clean
        }.onFailure {
            Prefs.putString(this, Prefs.NOTES_BACKUP, raw)
            notes = JSONArray()
            Toast.makeText(this, getString(R.string.notes_load_error), Toast.LENGTH_LONG).show()
        }
    }

    private fun saveNotes() {
        Prefs.putString(this, Prefs.NOTES, notes.toString())
    }

    private fun showList() {
        editorOpen = false
        titleEdit = null
        bodyEdit = null
        val root = scrollRoot()
        val content = verticalContent(root)
        content.addView(header(getString(R.string.notes_title)))

        val add = GlassUi.text(this, "+  " + getString(R.string.notes_new), 14f, Color.WHITE, true, Gravity.CENTER).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(GlassUi.accent(this@NotesActivity), GlassUi.withAlpha(GlassUi.accent(this@NotesActivity), 150))).apply {
                cornerRadius = dp(16).toFloat()
            }
            setPadding(dp(12), dp(14), dp(12), dp(14))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14) }
            setOnClickListener {
                editingIndex = -1
                showEditor("", "")
            }
        }
        content.addView(add)

        if (notes.length() == 0) {
            content.addView(GlassUi.text(this, getString(R.string.notes_empty), 13f, GlassUi.muted(this), false, Gravity.CENTER).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(40) }
            })
        } else {
            for (index in 0 until notes.length()) {
                val note = notes.optJSONObject(index) ?: continue
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = tileBackground(18f)
                    setPadding(dp(14), dp(13), dp(14), dp(13))
                    layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) }
                    setOnClickListener {
                        editingIndex = index
                        showEditor(note.optString("title"), note.optString("body"))
                    }
                }
                val title = note.optString("title").ifEmpty { getString(R.string.notes_new) }
                card.addView(GlassUi.text(this, title, 14f, GlassUi.text(this), true))
                val body = note.optString("body")
                if (body.isNotEmpty()) {
                    card.addView(GlassUi.text(this, body.take(120), 12f, GlassUi.muted(this)).apply {
                        maxLines = 3
                        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) }
                    })
                }
                content.addView(card)
            }
        }
        setContentView(root)
    }

    private fun showEditor(title: String, body: String) {
        editorOpen = true
        originalTitle = title
        originalBody = body
        val root = scrollRoot()
        val content = verticalContent(root)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14) }
        }
        val back = GlassUi.text(this, "←", 22f, GlassUi.accent(this), true, Gravity.CENTER)
        back.setPadding(dp(8), dp(8), dp(16), dp(8))
        back.setOnClickListener { confirmDiscard() }
        bar.addView(back)
        bar.addView(GlassUi.text(this, getString(R.string.notes_title), 21f, GlassUi.text(this), true))
        content.addView(bar)

        val titleField = editText(getString(R.string.notes_title_label), title, 16f, true)
        val bodyField = editText(getString(R.string.notes_hint), body, 14f, false)
        titleEdit = titleField
        bodyEdit = bodyField
        bodyField.minLines = 8
        bodyField.gravity = Gravity.TOP
        content.addView(titleField)
        content.addView(bodyField.apply { layoutParams = LinearLayout.LayoutParams(MATCH, dp(220)).apply { topMargin = dp(10) } })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        }
        val save = GlassUi.text(this, getString(R.string.notes_save), 13f, Color.WHITE, true, Gravity.CENTER).apply {
            background = accentBackground()
            setPadding(dp(10), dp(13), dp(10), dp(13))
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(5) }
            setOnClickListener {
                val note = JSONObject().apply {
                    put("title", titleField.text.toString().trim())
                    put("body", bodyField.text.toString().trim())
                }
                if (editingIndex in 0 until notes.length()) notes.put(editingIndex, note) else notes.put(note)
                saveNotes()
                showList()
            }
        }
        actions.addView(save)
        if (editingIndex in 0 until notes.length()) {
            val delete = GlassUi.text(this, getString(R.string.notes_delete), 13f, GlassUi.accent(this), true, Gravity.CENTER).apply {
                background = tileBackground()
                setPadding(dp(10), dp(13), dp(10), dp(13))
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(5) }
                setOnClickListener {
                    notes.remove(editingIndex)
                    saveNotes()
                    showList()
                }
            }
            actions.addView(delete)
        }
        content.addView(actions)
        setContentView(root)
    }

    private fun confirmDiscard() {
        val changed = titleEdit?.text?.toString().orEmpty() != originalTitle ||
            bodyEdit?.text?.toString().orEmpty() != originalBody
        if (!changed) {
            showList()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.notes_title))
            .setMessage(getString(R.string.notes_discard_confirm))
            .setPositiveButton(R.string.notes_discard) { _, _ -> showList() }
            .setNegativeButton(R.string.notes_cancel, null)
            .show()
    }

    private fun scrollRoot(): ScrollView = ScrollView(this).apply {
        setBackgroundColor(if (GlassUi.dark(this@NotesActivity)) Color.parseColor("#0A101D") else Color.parseColor("#EEF3FA"))
    }

    private fun verticalContent(root: ScrollView): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(24), dp(18), dp(30))
    }.also { root.addView(it) }

    private fun header(label: String): TextView =
        GlassUi.text(this, label, 22f, GlassUi.text(this), true).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(16) }
        }

    private fun editText(hint: String, value: String, size: Float, singleLine: Boolean): EditText =
        EditText(this).apply {
            this.hint = hint
            setText(value)
            setTextColor(GlassUi.text(this@NotesActivity))
            setHintTextColor(GlassUi.muted(this@NotesActivity))
            textSize = size
            background = tileBackground()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isSingleLine = singleLine
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }

    private fun tileBackground(radius: Float = 14f): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(GlassUi.tile(this), GlassUi.tile(this))).apply {
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), GlassUi.withAlpha(GlassUi.accent(this@NotesActivity), 40))
        }

    private fun accentBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(GlassUi.accent(this@NotesActivity), GlassUi.withAlpha(GlassUi.accent(this@NotesActivity), 150))).apply {
            cornerRadius = dp(14).toFloat()
        }

    companion object {
        const val EXTRA_NOTE_INDEX = "com.hyperglass.sidebar.extra.NOTE_INDEX"
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val KEY_EDITOR = "editor"
        const val KEY_EDITING = "editing"
        const val KEY_TITLE = "title"
        const val KEY_BODY = "body"
        const val KEY_ORIGINAL_TITLE = "original_title"
        const val KEY_ORIGINAL_BODY = "original_body"
    }
}
