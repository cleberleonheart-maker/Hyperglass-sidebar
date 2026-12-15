package com.hyperglass.sidebar

import android.Manifest
import android.app.ActivityManager
import android.app.Dialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private val statusUpdaters = mutableListOf<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var updateProgressMessage: TextView? = null
    private var updateProgressBar: ProgressBar? = null
    private var updateDownloadCancelled = false
    private var dialogRef: Dialog? = null
    private lateinit var statusChip: TextView
    private lateinit var actionButton: TextView
    private val pendingRefresh = Runnable {         refresh()
        checkForUpdates(false)
    }
    private var updateCheckRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        resetUpdateCheckIfVersionChanged()
        setContentView(buildUi())
    }

    private fun resetUpdateCheckIfVersionChanged() {
        val stored = Prefs.getInt(this, Prefs.CHECKED_VERSION_CODE, 0)
        if (stored == BuildConfig.VERSION_CODE) return
        Prefs.putInt(this, Prefs.CHECKED_VERSION_CODE, BuildConfig.VERSION_CODE)
        Prefs.putLong(this, Prefs.LAST_UPDATE_CHECK, 0L)
        Prefs.putString(this, Prefs.SKIPPED_UPDATE_VERSION, "")
    }

    override fun onResume() {
        super.onResume()
        GlassUi.applySystemBars(this)
        if (Prefs.getBoolean(this, Prefs.UI_DIRTY, false)) {
            Prefs.putBoolean(this, Prefs.UI_DIRTY, false)
            recreate()
            return
        }
        refresh()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    override fun onDestroy() {
        actionButton.removeCallbacks(pendingRefresh)
        super.onDestroy()
    }

    private fun buildUi(): View {
        val text = GlassUi.text(this)
        val root = ScrollView(this).apply {
            setBackgroundColor(if (GlassUi.dark(this@MainActivity)) Color.parseColor("#0A101D") else Color.parseColor("#EEF3FA"))
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(32))
        }
        root.addView(content)

        val hero = GlassUi.card(this).apply {
            setPadding(dp(20), dp(22), dp(20), dp(20))
        }
        hero.addView(GlassUi.text(this, getString(R.string.hero_kicker), 10f, GlassUi.accent(this), true).apply {
            letterSpacing = 0.12f
        })
        hero.addView(GlassUi.text(this, getString(R.string.hero_title), 27f, text, true).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
        })
        hero.addView(GlassUi.text(this, getString(R.string.hero_subtitle), 13f, GlassUi.muted(this)).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) }
        })

        statusChip = GlassUi.text(this, "", 11f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            background = pillBackground(GlassUi.withAlpha(GlassUi.accent(this@MainActivity), 35))
            setPadding(dp(14), dp(7), dp(14), dp(7))
            layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(16) }
        }
        hero.addView(statusChip)

        actionButton = GlassUi.text(this, getString(R.string.activate), 15f, Color.WHITE, true, Gravity.CENTER).apply {
            background = buttonBackground()
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) }
            setOnClickListener { toggleService() }
        }
        hero.addView(actionButton)
        content.addView(hero)

        val howCard = GlassUi.card(this).apply { setPadding(dp(18), dp(14), dp(18), dp(10)) }
        howCard.addView(GlassUi.section(this, getString(R.string.section_how)))
        howCard.addView(stepRow("1", getString(R.string.how_step_1)))
        howCard.addView(stepRow("2", getString(R.string.how_step_2)))
        howCard.addView(stepRow("3", getString(R.string.how_step_3)))
        content.addView(howCard)

        val permissionCard = GlassUi.card(this).apply { setPadding(dp(18), dp(16), dp(18), dp(12)) }
        permissionCard.addView(GlassUi.section(this, getString(R.string.section_permissions)))
        permissionCard.addView(permissionRow("◈", getString(R.string.perm_overlay_fix),
            { Settings.canDrawOverlays(this) }) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        permissionCard.addView(permissionRow("♬", getString(R.string.perm_notifications),
            { Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || NotificationManagerCompat.from(this).areNotificationsEnabled() }) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            } else {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:$packageName")))
            }
        })
        permissionCard.addView(permissionRow("✦", getString(R.string.perm_camera),
            { ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED }) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 12)
        })
        permissionCard.addView(permissionRow("ᛒ", getString(R.string.perm_bluetooth),
            { Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED }) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 13)
            }
        })
        permissionCard.addView(permissionRow("◑", getString(R.string.perm_sound),
            { getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        })
        permissionCard.addView(permissionRow("☀", getString(R.string.perm_write_settings),
            { Settings.System.canWrite(this) }) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        })
        content.addView(permissionCard)

        val customCard = GlassUi.card(this).apply { setPadding(dp(18), dp(14), dp(18), dp(6)) }
        customCard.addView(GlassUi.section(this, getString(R.string.section_customize)))
        customCard.addView(navigationRow("◐", getString(R.string.row_appearance), getString(R.string.row_appearance_desc)) {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        customCard.addView(navigationRow("▦", getString(R.string.row_apps), getString(R.string.row_apps_desc)) {
            startActivity(Intent(this, AppPickerActivity::class.java))
        })
        customCard.addView(navigationRow("✎", getString(R.string.row_notes), getString(R.string.row_notes_desc)) {
            startActivity(Intent(this, NotesActivity::class.java))
        })
        customCard.addView(navigationRow("↻", getString(R.string.update_check_title), getString(R.string.update_check_desc)) {
            checkForUpdates(true)
        })
        content.addView(customCard)

        val featureCard = GlassUi.card(this).apply { setPadding(dp(18), dp(14), dp(18), dp(16)) }
        featureCard.addView(GlassUi.section(this, getString(R.string.section_features)))
        featureCard.addView(GlassUi.text(this, getString(R.string.feature_hint), 11f, GlassUi.muted(this)).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) }
        })
        val features = arrayOf(
            "▦" to R.string.feature_apps,
            "⌁" to R.string.feature_controls,
            "☀" to R.string.feature_brightness,
            "♪" to R.string.feature_volume_streams,
            "⧉" to R.string.feature_clipboard,
            "◫" to R.string.feature_qr,
            "●" to R.string.feature_record,
            "↻" to R.string.feature_update,
            "◐" to R.string.feature_theme
        )
        val grid = GridLayout(this).apply {
            columnCount = 2
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }
        features.forEachIndexed { index, (icon, label) ->
            val item = featureTile(icon, getString(label)) { onFeatureClick(label) }
            item.layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = WRAP
                columnSpec = GridLayout.spec(index % 2, 1f)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            grid.addView(item)
        }
        featureCard.addView(grid)
        content.addView(featureCard)

        content.addView(GlassUi.text(this, "v${BuildConfig.VERSION_NAME}", 11f, GlassUi.muted(this), false, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) }
        })

        return root
    }

    private fun stepRow(number: String, text: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) }
        }
        row.addView(GlassUi.text(this, number, 11f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            background = pillBackground(GlassUi.withAlpha(GlassUi.accent(this@MainActivity), 35))
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(dp(26), WRAP)
        })
        row.addView(GlassUi.text(this, text, 12f, GlassUi.text(this)).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(10) }
        })
        return row
    }

    private fun permissionRow(icon: String, label: String, check: () -> Boolean, click: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = tileBackground()
            setPadding(dp(11), dp(10), dp(11), dp(10))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) }
            setOnClickListener { click() }
        }
        row.addView(GlassUi.text(this, icon, 17f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), WRAP)
        })
        row.addView(GlassUi.text(this, label, 13f, GlassUi.text(this)).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        })
        val badge = GlassUi.text(this, "", 11f, GlassUi.accent(this), true, Gravity.CENTER)
        badge.setPadding(dp(8), dp(4), dp(8), dp(4))
        badge.background = pillBackground(GlassUi.withAlpha(GlassUi.accent(this), 30))
        statusUpdaters.add {
            val granted = check()
            badge.text = getString(if (granted) R.string.perm_granted else R.string.perm_missing)
            badge.setTextColor(if (granted)
                GlassUi.accent(this) else GlassUi.withAlpha(GlassUi.text(this), 170))
        }
        row.addView(badge)
        return row
    }

    private fun navigationRow(icon: String, label: String, description: String, click: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = tileBackground()
            setPadding(dp(11), dp(11), dp(11), dp(11))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) }
            setOnClickListener { click() }
        }
        row.addView(GlassUi.text(this, icon, 18f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(dp(32), WRAP)
        })
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        holder.addView(GlassUi.text(this, label, 13f, GlassUi.text(this), true))
        holder.addView(GlassUi.text(this, description, 11f, GlassUi.muted(this)).apply {
            layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) }
        })
        row.addView(holder)
        row.addView(GlassUi.text(this, "›", 20f, GlassUi.muted(this), true, Gravity.CENTER))
        return row
    }

    private fun tileBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(GlassUi.tile(this), GlassUi.tile(this))).apply {
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), GlassUi.withAlpha(GlassUi.accent(this@MainActivity), 40))
        }

    private fun pillBackground(color: Int): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(color)
            setStroke(dp(1), GlassUi.withAlpha(GlassUi.accent(this@MainActivity), 100))
        }

    private fun buttonBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(GlassUi.accent(this@MainActivity), GlassUi.withAlpha(GlassUi.accent(this@MainActivity), 150))).apply {
            cornerRadius = dp(16).toFloat()
        }

    private fun featureTile(icon: String, label: String, click: () -> Unit): View {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = tileBackground()
            setPadding(dp(10), dp(11), dp(10), dp(11))
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }
        item.addView(GlassUi.text(this, icon, 17f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), WRAP)
        })
        item.addView(GlassUi.text(this, label, 11f, GlassUi.text(this)).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(6) }
            maxLines = 2
        })
        item.addView(GlassUi.text(this, "›", 16f, GlassUi.muted(this), true, Gravity.CENTER))
        return item
    }

    private fun onFeatureClick(feature: Int) {
        when (feature) {
            R.string.feature_apps -> startActivity(Intent(this, AppPickerActivity::class.java))
            R.string.feature_controls -> openSidebarPanel("main")
            R.string.feature_brightness -> openSidebarPanel("main")
            R.string.feature_volume_streams -> openSidebarPanel("main")
            R.string.feature_clipboard -> startActivity(Intent(this, ClipboardActivity::class.java))
            R.string.feature_qr -> startActivity(Intent(this, WifiQrActivity::class.java))
            R.string.feature_record -> startActivity(Intent(this, ScreenRecordActivity::class.java))
            R.string.feature_update -> checkForUpdates(true)
            R.string.feature_theme -> startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    private fun openSidebarPanel(page: String) {
        if (!Settings.canDrawOverlays(this)) {
            toast(getString(R.string.perm_overlay_fix))
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val intent = Intent(this, SidebarService::class.java)
            .setAction(SidebarService.ACTION_OPEN_PANEL)
            .putExtra(SidebarService.EXTRA_PANEL_PAGE, page)
        runCatching { ContextCompat.startForegroundService(this, intent) }
            .onFailure { toast(getString(R.string.sidebar_panel_error)) }
    }

    private fun refresh() {
        statusUpdaters.forEach { it() }
        val active = isServiceRunning()
        Prefs.putBoolean(this, Prefs.ENABLED, active)
        statusChip.text = getString(if (active) R.string.status_active else R.string.status_inactive)
        statusChip.setTextColor(if (active) GlassUi.accent(this) else GlassUi.muted(this))
        actionButton.text = getString(if (active) R.string.deactivate else R.string.activate)
    }

    private fun toggleService() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, getString(R.string.perm_overlay_fix), Toast.LENGTH_SHORT).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (isServiceRunning()) {
            stopService(Intent(this, SidebarService::class.java))
            Prefs.putBoolean(this, Prefs.ENABLED, false)
        } else {
            ContextCompat.startForegroundService(this, Intent(this, SidebarService::class.java).setAction(SidebarService.ACTION_START))
        }
        actionButton.removeCallbacks(pendingRefresh)
        actionButton.postDelayed(pendingRefresh, 350)
    }

    private fun checkForUpdates(force: Boolean) {
        if (updateCheckRunning) return
        val now = System.currentTimeMillis()
        val lastCheck = Prefs.getLong(this, Prefs.LAST_UPDATE_CHECK, 0L)
        if (!force && now - lastCheck < UPDATE_CHECK_INTERVAL_MS) return
        updateCheckRunning = true
        Prefs.putLong(this, Prefs.LAST_UPDATE_CHECK, now)
        UpdateChecker.check { release ->
            updateCheckRunning = false
            if (isFinishing || isDestroyed) return@check
            if (release == null) {
                if (force) {
                    showInfoDialog(
                        getString(R.string.update_failed_title),
                        getString(R.string.update_check_failed),
                        getString(R.string.update_retry)
                    ) { checkForUpdates(true) }
                }
                return@check
            }
            if (!UpdateChecker.isNewer(release.version, BuildConfig.VERSION_NAME)) {
                if (force) {
                    showInfoDialog(
                        getString(R.string.update_current_title),
                        getString(R.string.update_current),
                        getString(R.string.update_ok)
                    ) {}
                }
                return@check
            }
            if (!force && Prefs.getString(this, Prefs.SKIPPED_UPDATE_VERSION) == release.version) return@check
            showUpdateDialog(release)
        }
    }

    private fun showUpdateDialog(release: AppRelease) {
        val notes = release.notes.take(MAX_RELEASE_NOTES_LENGTH)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.glassDrawable(this@MainActivity, 26f)
            setPadding(dp(22), dp(20), dp(22), dp(18))
        }
        body.addView(updateDialogHeader(
            getString(R.string.update_available_title),
            getString(R.string.update_available_version, BuildConfig.VERSION_NAME, release.version)
        ))

        if (notes.isNotBlank()) {
            body.addView(ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
                addView(GlassUi.text(this@MainActivity, notes, 12f, GlassUi.text(this@MainActivity)).apply {
                    layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
                })
            })
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) }
        }
        actions.addView(updateDialogButton(getString(R.string.update_later), false) {
            Prefs.putString(this, Prefs.SKIPPED_UPDATE_VERSION, release.version)
            dialogRef?.dismiss()
        })
        actions.addView(updateDialogButton(getString(R.string.update_install), true) {
            dialogRef?.dismiss()
            downloadUpdate(release)
        })
        body.addView(actions)
        showGlassDialog(body, 0.88f)
    }

    private fun showInfoDialog(title: String, message: String, confirmLabel: String, onConfirm: () -> Unit) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.glassDrawable(this@MainActivity, 26f)
            setPadding(dp(22), dp(20), dp(22), dp(18))
        }
        body.addView(updateDialogHeader(title, null))
        body.addView(GlassUi.text(this, message, 12f, GlassUi.muted(this)).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
        })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) }
        }
        actions.addView(updateDialogButton(confirmLabel, true) {
            dialogRef?.dismiss()
            onConfirm()
        })
        body.addView(actions)
        showGlassDialog(body, 0.88f)
    }

    private fun updateDialogHeader(title: String, subtitle: String?): View {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(GlassUi.text(this, "HG", 13f, Color.WHITE, true, Gravity.CENTER).apply {
            background = GlassUi.circleDrawable(this@MainActivity, GlassUi.accent(this@MainActivity))
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(10) }
        })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(GlassUi.text(this, title, 17f, GlassUi.text(this), true))
        if (!subtitle.isNullOrBlank()) {
            titles.addView(GlassUi.text(this, subtitle, 11f, GlassUi.muted(this)).apply {
                layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(3) }
            })
        }
        header.addView(titles)
        return header
    }

    private fun showGlassDialog(body: View, widthRatio: Float): Dialog {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(body)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * widthRatio).toInt(), WRAP)
        dialog.window?.setDimAmount(0.55f)
        dialogRef = dialog
        return dialog
    }

    private fun updateDialogButton(label: String, primary: Boolean, click: () -> Unit): TextView =
        GlassUi.text(
            this,
            label,
            13f,
            if (primary) Color.WHITE else GlassUi.muted(this),
            true,
            Gravity.CENTER
        ).apply {
            background = if (primary) GlassUi.pillDrawable(this@MainActivity)
            else GlassUi.rippleDrawable(this@MainActivity, 999f)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                leftMargin = dp(4)
                rightMargin = dp(4)
            }
            setOnClickListener { click() }
        }

    private fun downloadUpdate(release: AppRelease) {
        val downloadUrl = release.downloadUrl
        if (downloadUrl.isNullOrBlank()) {
            openExternalUrl(release.releaseUrl)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            showInfoDialog(
                getString(R.string.update_permission_title),
                getString(R.string.update_install_permission_needed),
                getString(R.string.update_open_settings)
            ) {
                runCatching {
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                }
            }
            return
        }
        val directory = getExternalFilesDir("Download") ?: File(filesDir, "updates")
        val target = File(directory, "update-${release.version}.apk")
        updateDownloadCancelled = false
        val progress = showUpdateProgress()
        Thread {
            val downloaded = downloadApk(downloadUrl, target) { percent ->
                mainHandler.post {
                    if (!progress.isShowing) return@post
                    updateProgressMessage?.text = getString(R.string.update_downloading, percent)
                    updateProgressBar?.progress = percent
                }
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (progress.isShowing) progress.dismiss()
                if (updateDownloadCancelled) return@post
                if (!downloaded) {
                    toast(getString(R.string.update_check_failed))
                    return@post
                }
                installApk(target)
            }
        }.start()
    }

    private fun showUpdateProgress(): Dialog {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.glassDrawable(this@MainActivity, 26f)
            setPadding(dp(22), dp(20), dp(22), dp(18))
        }
        val message = GlassUi.text(this, getString(R.string.update_downloading, 0), 13f, GlassUi.text(this))
        updateProgressMessage = message
        body.addView(message)
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
        }
        updateProgressBar = progressBar
        body.addView(progressBar)
        body.addView(updateDialogButton(getString(R.string.update_cancel), false) {
            updateDownloadCancelled = true
            dialogRef?.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        })
        return showGlassDialog(body, 0.82f)
    }

    private fun downloadApk(url: String, target: File, onProgress: (Int) -> Unit): Boolean {
        var currentUrl = url
        repeat(5) {
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 20000
                setRequestProperty("User-Agent", "HyperGlassSidebar-Android")
            }
            try {
                connection.connect()
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                    if (location.isNullOrBlank()) return false
                    currentUrl = URL(URL(currentUrl), location).toString()
                    return@repeat
                }
                if (code !in 200..299) return false
                val total = connection.contentLength
                target.parentFile?.mkdirs()
                connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloadedBytes = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            if (total > 0) {
                                val percent = ((downloadedBytes * 100) / total).toInt().coerceIn(0, 100)
                                onProgress(percent)
                            }
                        }
                    }
                }
                return target.length() > 0
            } catch (error: Exception) {
                return false
            } finally {
                connection.disconnect()
            }
        }
        return false
    }

    private fun installApk(file: File) {
        val uri = runCatching {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            toast(getString(R.string.update_install_failed))
            return
        }
        val viewIntent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(viewIntent) }.onFailure {
            val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { startActivity(installIntent) }
                .onFailure { toast(getString(R.string.update_install_failed)) }
        }
    }

    private fun openExternalUrl(url: String) {
        if (url.isBlank()) {
            toast(getString(R.string.update_check_failed))
            return
        }
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            toast(getString(R.string.update_check_failed))
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    private fun isServiceRunning(): Boolean {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return manager.getRunningServices(Int.MAX_VALUE).any { it.service.className == SidebarService::class.java.name }
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val UPDATE_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1_000L
        const val MAX_RELEASE_NOTES_LENGTH = 800
    }
}
