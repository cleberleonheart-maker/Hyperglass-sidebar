package com.hyperglass.sidebar

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val NAME = "hyperglass_sidebar_prefs"

    const val ENABLED = "enabled"
    const val THEME = "theme"
    const val ACCENT = "accent"
    const val OPACITY = "opacity"
    const val SIDE = "side"
    const val HAPTICS = "haptics"
    const val AUTOSTART = "autostart"
    const val HANDLE_SIZE = "handle_size"
    const val HANDLE_Y = "handle_y"
    const val HANDLE_Y_RATIO = "handle_y_ratio"
    const val APPS = "apps"
    const val NOTES = "notes"
    const val NOTES_BACKUP = "notes_backup"
    const val CLIPBOARD = "clipboard"
    const val CLIPBOARD_FAVORITES = "clipboard_favorites"
    const val RECORDING_ACTIVE = "recording_active"
    const val RECORDING_STARTED_AT = "recording_started_at"
    const val RECORDING_LAST_URI = "recording_last_uri"
    const val RECORDING_LAST_PATH = "recording_last_path"
    const val LAST_UPDATE_CHECK = "last_update_check"
    const val SKIPPED_UPDATE_VERSION = "skipped_update_version"
    const val CHECKED_VERSION_CODE = "checked_version_code"
    const val UI_DIRTY = "ui_dirty"

    fun store(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun getBoolean(context: Context, key: String, default: Boolean = false): Boolean =
        store(context).getBoolean(key, default)

    fun putBoolean(context: Context, key: String, value: Boolean) {
        store(context).edit().putBoolean(key, value).apply()
    }

    fun getInt(context: Context, key: String, default: Int = 0): Int =
        store(context).getInt(key, default)

    fun putInt(context: Context, key: String, value: Int) {
        store(context).edit().putInt(key, value).apply()
    }

    fun getLong(context: Context, key: String, default: Long = 0L): Long =
        store(context).getLong(key, default)

    fun putLong(context: Context, key: String, value: Long) {
        store(context).edit().putLong(key, value).apply()
    }

    fun getString(context: Context, key: String, default: String = ""): String =
        store(context).getString(key, default) ?: default

    fun putString(context: Context, key: String, value: String) {
        store(context).edit().putString(key, value).apply()
    }

    fun reset(context: Context) {
        store(context).edit()
            .putInt(THEME, 0)
            .putInt(ACCENT, 0)
            .putInt(OPACITY, 88)
            .putInt(SIDE, 1)
            .putBoolean(HAPTICS, true)
            .putBoolean(AUTOSTART, false)
            .putInt(HANDLE_SIZE, 72)
            .putInt(HANDLE_Y_RATIO, 333)
            .remove(HANDLE_Y)
            .putString(APPS, "")
            .apply()
    }
}
