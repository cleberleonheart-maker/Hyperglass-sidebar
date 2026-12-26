package com.hyperglass.sidebar

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.BatteryManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.AlarmClock
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SidebarService : Service() {

    private enum class PanelPage {
        HOME,
        APPS,
        SYSTEM,
        MEDIA,
        NOTES,
        CLIPBOARD
    }

    private inner class AccessibleTextView(context: Context) : AppCompatTextView(context) {
        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    companion object {
        const val ACTION_START = "com.hyperglass.sidebar.START"
        const val ACTION_STOP = "com.hyperglass.sidebar.STOP"
        const val ACTION_REFRESH = "com.hyperglass.sidebar.REFRESH"
        const val ACTION_OPEN_PANEL = "com.hyperglass.sidebar.OPEN_PANEL"
        const val EXTRA_PANEL_PAGE = "com.hyperglass.sidebar.extra.PANEL_PAGE"
        const val CHANNEL_ID = "hyperglass_sidebar"
        const val NOTIFICATION_ID = 2024
        private const val LONG_PRESS_DELAY_MS = 600L
        private const val FLING_MIN_DISTANCE = 48
        private const val FLING_MIN_VELOCITY = 800
    }

    private lateinit var windowManager: WindowManager
    private var handleView: View? = null
    private var panelView: View? = null
    private var handleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var contentHolder: FrameLayout? = null
    private val tabViews = mutableMapOf<PanelPage, TextView>()
    private var clipboardSearchInput: EditText? = null
    private var clipboardResultsHolder: LinearLayout? = null
    private var panelOpen = false
    private var panelPage = PanelPage.HOME
    private var panelAnimationToken = 0

    private var wifiStatus: TextView? = null
    private var bluetoothStatus: TextView? = null
    private var flashlightStatus: TextView? = null
    private var silentStatus: TextView? = null
    private var rotationStatus: TextView? = null
    private var airplaneStatus: TextView? = null
    private var batteryStatus: TextView? = null
    private var powerSaveStatus: TextView? = null
    private val statusTileViews = mutableMapOf<String, View>()

    private var recordingStatus: TextView? = null
    private var recordingTileView: View? = null
    private var recordingActive = false
    private var recordingStartedAt = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var settingsObserver: ContentObserver? = null

    private var selectedVolumeStream = AudioManager.STREAM_MUSIC
    private val volumeStreamButtons = mutableMapOf<Int, TextView>()
    private var volumeSeekBar: SeekBar? = null
    private var volumeTitleLabel: TextView? = null
    private var volumeValueLabel: TextView? = null

    private var clipboardManager: android.content.ClipboardManager? = null
    private val clipboardHistory = mutableListOf<String>()
    private val clipboardFavorites = mutableListOf<String>()
    private var torchCameraId: String? = null
    private var torchOn = false
    private var torchCallbackRegistered = false

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (torchCameraId == null && enabled) torchCameraId = cameraId
            if (torchCameraId == null || torchCameraId == cameraId) {
                torchOn = enabled
                flashlightStatus?.apply {
                    text = stateText(enabled)
                    setTextColor(GlassUi.status(this@SidebarService, enabled))
                }
            }
        }
    }

    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            rebuildOverlay()
        }
    }

    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handleView?.post {
                repositionOverlay()
                if (panelOpen) refreshContent()
            }
        }
    }

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateSystemStatus()
        }
    }

    private val recordingStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            recordingActive = intent.getBooleanExtra(ScreenRecordService.EXTRA_RECORDING_ACTIVE, false)
            recordingStartedAt = intent.getLongExtra(ScreenRecordService.EXTRA_RECORDING_STARTED_AT, 0L)
            if (recordingActive) scheduleRecordingTicker() else mainHandler.removeCallbacks(recordingTicker)
            updateRecordingStatus()
            if (panelOpen && panelPage == PanelPage.MEDIA) refreshContent()
        }
    }

    private val recordingTicker = object : Runnable {
        override fun run() {
            if (!recordingActive) return
            updateRecordingStatus()
            mainHandler.postDelayed(this, 1_000L)
        }
    }

    private val clipboardListener = android.content.ClipboardManager.OnPrimaryClipChangedListener {
        val item = runCatching {
            val clip = clipboardManager?.primaryClip
            if ((clip?.itemCount ?: 0) > 0) clip?.getItemAt(0)?.text?.toString()?.trim() else null
        }.getOrNull()
        if (!item.isNullOrEmpty() && item != clipboardHistory.firstOrNull()) {
            clipboardHistory.remove(item)
            clipboardHistory.add(0, item)
            while (clipboardHistory.size > 20) clipboardHistory.removeAt(clipboardHistory.lastIndex)
            saveClipboardHistory()
            if (panelPage == PanelPage.CLIPBOARD) renderClipboardResults()
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        clipboardManager = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboardManager?.addPrimaryClipChangedListener(clipboardListener)
        loadClipboardHistory()
        loadClipboardFavorites()
        createChannel()
        registerTorchCallback()
        registerSystemStateReceiver()
        registerNetworkCallback()
        registerSettingsObserver()
        loadRecordingState()
        if (recordingActive) scheduleRecordingTicker()
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            refreshReceiver,
            IntentFilter(ACTION_REFRESH),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            configReceiver,
            IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        var requestedPage: String? = null
        when (intent?.action) {
            ACTION_STOP -> {
                Prefs.putBoolean(this, Prefs.ENABLED, false)
                stopTorch()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH -> rebuildOverlay()
            ACTION_OPEN_PANEL -> requestedPage = intent.getStringExtra(EXTRA_PANEL_PAGE)
        }
        Prefs.putBoolean(this, Prefs.ENABLED, true)
        val foregroundServiceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        androidx.core.app.ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(), foregroundServiceType
        )
        ensureOverlay()
        if (requestedPage != null) openPanel(requestedPage)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching { clipboardManager?.removePrimaryClipChangedListener(clipboardListener) }
        runCatching { unregisterReceiver(refreshReceiver) }
        runCatching { unregisterReceiver(configReceiver) }
        runCatching { unregisterReceiver(systemStateReceiver) }
        runCatching { unregisterReceiver(recordingStateReceiver) }
        settingsObserver?.let { observer ->
            runCatching { contentResolver.unregisterContentObserver(observer) }
        }
        networkCallback?.let { callback ->
            runCatching {
                (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager)
                    .unregisterNetworkCallback(callback)
            }
        }
        mainHandler.removeCallbacks(recordingTicker)
        stopTorch()
        runCatching {
            if (torchCallbackRegistered) {
                (getSystemService(CAMERA_SERVICE) as CameraManager).unregisterTorchCallback(torchCallback)
                torchCallbackRegistered = false
            }
        }
        removeOverlay()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, "HyperGlass Sidebar", NotificationManager.IMPORTANCE_LOW)
        channel.description = getString(R.string.sidebar_notification_title)
        channel.setSound(null, null)
        manager.createNotificationChannel(channel)
    }

    private fun notification(): android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SidebarService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.sidebar_notification_title))
            .setContentText(getString(R.string.sidebar_notification_text))
            .setContentIntent(open)
            .addAction(0, getString(R.string.sidebar_notification_action), open)
            .addAction(0, getString(R.string.deactivate), stop)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun registerSystemStateReceiver() {
        val systemFilter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction("android.intent.action.AIRPLANE_MODE")
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            systemStateReceiver,
            systemFilter,
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED
        )
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            recordingStateReceiver,
            IntentFilter(ScreenRecordService.ACTION_STATE_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun registerNetworkCallback() {
        val manager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                mainHandler.post { updateSystemStatus() }
            }

            override fun onLost(network: android.net.Network) {
                mainHandler.post { updateSystemStatus() }
            }

            override fun onCapabilitiesChanged(
                network: android.net.Network,
                capabilities: NetworkCapabilities
            ) {
                mainHandler.post { updateSystemStatus() }
            }
        }
        runCatching { manager.registerDefaultNetworkCallback(callback) }
            .onSuccess { networkCallback = callback }
    }

    private fun registerSettingsObserver() {
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                updateSystemStatus()
            }
        }
        settingsObserver = observer
        runCatching {
            contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                true,
                observer
            )
        }
        runCatching {
            contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.AIRPLANE_MODE_ON),
                true,
                observer
            )
        }
    }

    private fun updateSystemStatus() {
        val wifiOn = wifiState()
        updateStatusTile(
            getString(R.string.sidebar_wifi),
            wifiStatus,
            stateText(wifiOn),
            GlassUi.status(this, wifiOn)
        )
        val bluetoothOn = bluetoothState()
        updateStatusTile(
            getString(R.string.sidebar_bluetooth),
            bluetoothStatus,
            stateText(bluetoothOn),
            GlassUi.status(this, bluetoothOn)
        )
        updateStatusTile(
            getString(R.string.sidebar_flashlight),
            flashlightStatus,
            stateText(torchOn),
            GlassUi.status(this, torchOn)
        )
        updateStatusTile(
            getString(R.string.sidebar_silent),
            silentStatus,
            ringerLabel(),
            ringerColor()
        )
        val rotationOn = rotationState()
        updateStatusTile(
            getString(R.string.sidebar_rotation),
            rotationStatus,
            stateText(rotationOn),
            GlassUi.status(this, rotationOn)
        )
        val airplaneOn = airplaneState()
        updateStatusTile(
            getString(R.string.sidebar_airplane),
            airplaneStatus,
            stateText(airplaneOn),
            GlassUi.status(this, airplaneOn)
        )
        val battery = batteryInfo()
        updateStatusTile(
            getString(R.string.sidebar_battery),
            batteryStatus,
            getString(R.string.sidebar_battery_percent, battery.first),
            batteryColor(battery.first, battery.second)
        )
        val powerSaveOn = powerSaveState()
        updateStatusTile(
            getString(R.string.sidebar_power_save),
            powerSaveStatus,
            stateText(powerSaveOn),
            GlassUi.status(this, powerSaveOn)
        )
    }

    private fun updateStatusTile(label: String, view: TextView?, text: String, color: Int) {
        view?.apply {
            this.text = text
            setTextColor(color)
        }
        statusTileViews[label]?.contentDescription = "$label: $text"
    }

    private fun screenSize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            return bounds.width() to bounds.height()
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getMetrics(metrics)
        return metrics.widthPixels to metrics.heightPixels
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    @Suppress("DEPRECATION")
    private fun layoutParams(
        width: Int,
        height: Int,
        x: Int,
        y: Int,
        outside: Boolean = false,
        focusable: Boolean = false
    ): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (outside) WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH else 0) or
            (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        return WindowManager.LayoutParams(width, height, overlayType(), flags, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
    }

    private fun ensureOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        if (handleView == null) {
            buildHandle()
            handleView?.let { windowManager.addView(it, handleParams) }
        }
        if (panelView == null) buildPanel()
    }

    private fun rebuildOverlay() {
        removeOverlay()
        ensureOverlay()
    }

    private fun removeOverlay() {
        panelAnimationToken++
        runCatching { panelView?.animate()?.cancel() }
        runCatching { handleView?.let { windowManager.removeViewImmediate(it) } }
        runCatching { panelView?.let { windowManager.removeViewImmediate(it) } }
        handleView = null
        panelView = null
        handleParams = null
        panelParams = null
        panelOpen = false
        panelPage = PanelPage.HOME
    }

    private fun buildHandle() {
        val (_, screenHeight) = screenSize()
        val size = Prefs.getInt(this, Prefs.HANDLE_SIZE, 72).coerceIn(48, 110)
        val width = dp(28)
        val height = dp(size)
        val x = handleX(width)
        val y = handleY(screenHeight, height)

        val view = AccessibleTextView(this).apply {
            text = "⋮"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 22f
            background = GlassUi.pillDrawable(this@SidebarService)
            elevation = dp(10).toFloat()
            contentDescription = getString(R.string.sidebar_handle_description) + ". " +
                getString(R.string.sidebar_handle_long_press_description)
            isClickable = true
            isFocusable = true
        }
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var longPressTriggered = false
        var flingPage: String? = null
        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                val origin = e1 ?: return false
                val deltaY = e2.rawY - origin.rawY
                if (kotlin.math.abs(deltaY) < dp(FLING_MIN_DISTANCE).toFloat()) return false
                if (kotlin.math.abs(velocityX) > kotlin.math.abs(velocityY)) return false
                if (kotlin.math.abs(velocityY) < dp(FLING_MIN_VELOCITY).toFloat()) return false
                flingPage = if (deltaY < 0) "home" else "system"
                return true
            }
        })
        val handler = Handler(Looper.getMainLooper())
        val longPressRunnable = Runnable {
            longPressTriggered = true
            haptic()
            startActivity(
                Intent(this@SidebarService, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        view.setOnClickListener {
            haptic()
            if (panelOpen) closePanel() else openPanel()
        }
        view.setOnTouchListener { _, event ->
            val params = handleParams ?: return@setOnTouchListener false
            gestureDetector.onTouchEvent(event)
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    longPressTriggered = false
                    flingPage = null
                    handler.postDelayed(longPressRunnable, LONG_PRESS_DELAY_MS)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (kotlin.math.abs(dx) > dp(6).toFloat() || kotlin.math.abs(dy) > dp(6).toFloat()) {
                        if (!moved) handler.removeCallbacks(longPressRunnable)
                        moved = true
                    }
                    if (moved) {
                        val (screenWidth, screenHeight) = screenSize()
                        if (kotlin.math.abs(dx) > dp(32).toFloat() && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                            val newSide = if (event.rawX > screenWidth / 2f) 1 else 0
                            if (newSide != Prefs.getInt(this@SidebarService, Prefs.SIDE, 1)) {
                                Prefs.putInt(this@SidebarService, Prefs.SIDE, newSide)
                                params.x = handleX(params.width)
                                haptic()
                            }
                        }
                        params.y = (startY + dy.toInt()).coerceIn(handleYBounds(screenHeight, height))
                        runCatching { windowManager.updateViewLayout(view, params) }
                        if (panelOpen) positionPanel(params.y)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPressRunnable)
                    val targetPage = flingPage
                    if (moved) {
                        val (_, screenHeight) = screenSize()
                        Prefs.putInt(this@SidebarService, Prefs.HANDLE_Y_RATIO,
                            (params.y * 1000 / screenHeight).coerceIn(0, 1000))
                    }
                    if (targetPage != null && !longPressTriggered) {
                        haptic()
                        openPanel(targetPage)
                    } else if (!moved && !longPressTriggered) {
                        view.performClick()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    moved = false
                    true
                }
                else -> false
            }
        }
        handleView = view
        handleParams = layoutParams(width, height, x, y)
    }

    private fun handleX(handleWidth: Int): Int {
        val (screenWidth, _) = screenSize()
        return if (Prefs.getInt(this, Prefs.SIDE, 1) == 1)
            screenWidth - handleWidth - dp(4)
        else dp(4)
    }

    private fun handleYBounds(screenHeight: Int, handleHeight: Int): IntRange {
        val top = dp(60)
        return top..maxOf(top, screenHeight - handleHeight - dp(60))
    }

    private fun handleY(screenHeight: Int, handleHeight: Int): Int {
        val bounds = handleYBounds(screenHeight, handleHeight)
        val ratio = Prefs.getInt(this, Prefs.HANDLE_Y_RATIO, -1)
        return if (ratio in 0..1000) {
            (screenHeight.toLong() * ratio / 1000).toInt().coerceIn(bounds)
        } else {
            Prefs.getInt(this, Prefs.HANDLE_Y, screenHeight / 3).coerceIn(bounds)
        }
    }

    private fun repositionOverlay() {
        val view = handleView ?: return
        val params = handleParams ?: return
        val (_, screenHeight) = screenSize()
        params.x = handleX(params.width)
        params.y = handleY(screenHeight, params.height)
        runCatching { windowManager.updateViewLayout(view, params) }
        if (panelOpen) positionPanel(params.y)
    }

    private fun panelWidth(): Int {
        val (screenWidth, _) = screenSize()
        val available = (screenWidth - dp(38)).coerceAtLeast(dp(200))
        return minOf(dp(330), available)
    }

    private fun panelHeight(): Int {
        val (_, screenHeight) = screenSize()
        return minOf(dp(620), (screenHeight - dp(72)).coerceAtLeast(dp(240)))
    }

    private fun positionPanel(handleTop: Int) {
        val params = panelParams ?: return
        val (screenWidth, screenHeight) = screenSize()
        val handleWidth = dp(28)
        val gap = dp(6)
        val width = panelWidth()
        val height = panelHeight()
        val handleX = handleX(handleWidth)
        params.width = width
        params.height = height
        val desiredX = if (Prefs.getInt(this, Prefs.SIDE, 1) == 1)
            handleX - gap - width
        else handleX + handleWidth + gap
        val minimumX = dp(2)
        val maximumX = screenWidth - width - dp(2)
        params.x = if (maximumX >= minimumX) desiredX.coerceIn(minimumX, maximumX) else minimumX
        val minimumY = dp(48)
        val maximumY = screenHeight - height - dp(24)
        params.y = (handleTop - height / 2).coerceIn(minimumY, maxOf(minimumY, maximumY))
        runCatching { windowManager.updateViewLayout(panelView, params) }
    }

    private fun openPanel(page: String? = null) {
        val view = panelView ?: return
        panelPage = when (page?.lowercase(Locale.getDefault())) {
            "apps" -> PanelPage.APPS
            "system", "sistema" -> PanelPage.SYSTEM
            "media", "midia" -> PanelPage.MEDIA
            "notes", "notas" -> PanelPage.NOTES
            "clipboard" -> PanelPage.CLIPBOARD
            else -> PanelPage.HOME
        }
        var attached = true
        if (view.parent == null) {
            panelParams = layoutParams(
                panelWidth(),
                panelHeight(),
                0,
                0,
                outside = true,
                focusable = true
            )
            attached = runCatching {
                windowManager.addView(view, panelParams)
                true
            }.getOrDefault(false)
        }
        if (!attached) {
            panelParams = null
            toast(getString(R.string.sidebar_panel_error))
            return
        }
        panelOpen = true
        positionPanel(handleParams?.y ?: 0)
        refreshContent()
        panelAnimationToken++
        view.animate().cancel()
        view.alpha = 0f
        view.translationX = if (Prefs.getInt(this, Prefs.SIDE, 1) == 1) dp(14).toFloat() else (-dp(14)).toFloat()
        view.scaleX = 0.98f
        view.scaleY = 0.98f
        view.animate()
            .alpha(1f)
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(170)
            .start()
    }

    private fun closePanel() {
        panelOpen = false
        panelPage = PanelPage.HOME
        val view = panelView ?: return
        val token = ++panelAnimationToken
        val offset = if (Prefs.getInt(this, Prefs.SIDE, 1) == 1) dp(12).toFloat() else (-dp(12)).toFloat()
        view.animate()
            .alpha(0f)
            .translationX(offset)
            .scaleX(0.98f)
            .scaleY(0.98f)
            .setDuration(120)
            .withEndAction {
                if (!panelOpen && token == panelAnimationToken) {
                    runCatching { windowManager.removeView(view) }
                }
            }
            .start()
    }

    private fun buildPanel() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.glassDrawable(this@SidebarService, 26f)
            elevation = dp(12).toFloat()
            clipToOutline = true
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            isFocusableInTouchMode = true
            setOnClickListener {}
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    closePanel()
                    true
                } else {
                    false
                }
            }
            setOnTouchListener { view, event ->
                when (event.action) {
                    MotionEvent.ACTION_OUTSIDE -> closePanel()
                    MotionEvent.ACTION_UP -> view.performClick()
                }
                false
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
        val brand = GlassUi.text(this, "HG", 13f, Color.WHITE, true, Gravity.CENTER).apply {
            background = GlassUi.circleDrawable(this@SidebarService, GlassUi.accent(this@SidebarService))
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(10) }
            contentDescription = getString(R.string.sidebar_title)
        }
        header.addView(brand)

        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(GlassUi.text(this, getString(R.string.sidebar_title), 18f, GlassUi.text(this), true))
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        titles.addView(GlassUi.text(this, getString(R.string.sidebar_subtitle, time), 10.5f, GlassUi.muted(this)))
        header.addView(titles.apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })

        val grip = AccessibleTextView(this).apply {
            text = "≡"
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(GlassUi.withAlpha(GlassUi.text(this@SidebarService), 170))
            paint.isFakeBoldText = true
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.sidebar_drag_description)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                haptic()
                val currentParams = panelParams ?: return@setOnClickListener
                val (_, screenHeight) = screenSize()
                val minimumY = dp(48)
                val maximumY = screenHeight - panelHeight() - dp(24)
                currentParams.y = (screenHeight - panelHeight()) / 2
                    .coerceIn(minimumY, maxOf(minimumY, maximumY))
                runCatching { windowManager.updateViewLayout(panelView, currentParams) }
            }
        }
        grip.layoutParams = LinearLayout.LayoutParams(dp(34), dp(38)).apply { rightMargin = dp(4) }
        var gripY = 0f
        var panelY = 0
        var gripMoved = false
        grip.setOnTouchListener { view, event ->
            val params = panelParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    gripY = event.rawY
                    panelY = params.y
                    gripMoved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta = event.rawY - gripY
                    if (kotlin.math.abs(delta) > dp(3).toFloat()) gripMoved = true
                    val (_, screenHeight) = screenSize()
                    val minimumY = dp(48)
                    val maximumY = screenHeight - panelHeight() - dp(24)
                    params.y = (panelY + delta.toInt())
                        .coerceIn(minimumY, maxOf(minimumY, maximumY))
                    runCatching { windowManager.updateViewLayout(panelView, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!gripMoved) view.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        header.addView(grip)

        val close = GlassUi.text(this, "✕", 15f, GlassUi.text(this), true, Gravity.CENTER).apply {
            background = tileDrawable(16f)
            contentDescription = getString(R.string.sidebar_close_description)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { haptic(); closePanel() }
        }
        header.addView(close)
        root.addView(header)

        val divider = View(this).apply {
            background = GlassUi.rippleDrawable(this@SidebarService, 1f, GlassUi.withAlpha(GlassUi.accent(this@SidebarService), 55), 0)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { topMargin = dp(9) }
        }
        root.addView(divider)

        root.addView(buildTabBar())

        contentHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        }
        root.addView(contentHolder)

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) }
        }
        footer.addView(footerButton(getString(R.string.sidebar_open_app)) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            closePanel()
        })
        footer.addView(footerButton(getString(R.string.sidebar_hide)) { closePanel() })
        root.addView(footer)

        panelView = root
    }

    private fun footerButton(label: String, click: () -> Unit): TextView =
        GlassUi.text(this, label, 12f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            background = tileDrawable(14f)
            setPadding(dp(8), dp(9), dp(8), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) }
            setOnClickListener { haptic(); click() }
        }

    private fun tileDrawable(radius: Float = 16f): Drawable =
        GlassUi.rippleDrawable(this, radius)

    private fun scrollContent(inner: LinearLayout): ScrollView =
        ScrollView(this).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            addView(inner)
            layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        }

    private fun buildHomeContent(): View {
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        inner.addView(GlassUi.section(this, getString(R.string.sidebar_tools)))
        val toolsGrid = grid(4)
        toolsGrid.addGridItem(tile("\u270E", getString(R.string.sidebar_notes)) {
            showNotes()
        })
        toolsGrid.addGridItem(tile("\u29C9", getString(R.string.sidebar_clipboard)) { showClipboard() })
        toolsGrid.addGridItem(tile("\u2211", getString(R.string.sidebar_calculator)) { openCalculator() })
        toolsGrid.addGridItem(tile("\u2699", getString(R.string.sidebar_configuration)) {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            closePanel()
        })
        toolsGrid.addGridItem(tile("\u2301", getString(R.string.sidebar_wifi_qr)) {
            startActivity(Intent(this, WifiQrActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            closePanel()
        })
        toolsGrid.addGridItem(tile("\u25F7", getString(R.string.sidebar_timer)) {
            openTimer()
        })
        toolsGrid.addGridItem(tile("\u25A3", getString(R.string.sidebar_battery_settings)) {
            openBatterySettings()
        })
        inner.addView(toolsGrid)
        return scrollContent(inner)
    }

    private fun buildAppsContent(): View {
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        inner.addView(GlassUi.section(this, getString(R.string.sidebar_apps)))
        val appsGrid = grid(4)
        val packages = configuredApps()
        if (packages.isEmpty()) {
            appsGrid.addGridItem(tile("\u2726", getString(R.string.sidebar_choose_apps)) {
                startActivity(Intent(this, AppPickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                closePanel()
            })
        } else {
            packages.forEach { packageName ->
                appsGrid.addGridItem(appTile(packageName, appLabel(packageName)) { launchApp(packageName) })
            }
        }
        inner.addView(appsGrid)
        inner.addView(compactButton(getString(R.string.sidebar_choose_apps), GlassUi.accent(this)) {
            startActivity(Intent(this, AppPickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            closePanel()
        })
        return scrollContent(inner)
    }

    private fun buildSystemContent(): View {
        statusTileViews.clear()
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        inner.addView(GlassUi.section(this, getString(R.string.sidebar_controls)))
        val controlsGrid = grid(4)
        val wifiOn = wifiState()
        val wifiTile = statusTile(
            "\u2301", getString(R.string.sidebar_wifi), stateText(wifiOn),
            GlassUi.status(this, wifiOn)
        ) { toggleWifi() }
        wifiStatus = wifiTile.second
        controlsGrid.addGridItem(wifiTile.first)
        val bluetoothOn = bluetoothState()
        val bluetoothTile = statusTile(
            "\u16D2", getString(R.string.sidebar_bluetooth), stateText(bluetoothOn),
            GlassUi.status(this, bluetoothOn)
        ) { toggleBluetooth() }
        bluetoothStatus = bluetoothTile.second
        controlsGrid.addGridItem(bluetoothTile.first)
        val flashTile = statusTile(
            "\u2726", getString(R.string.sidebar_flashlight), stateText(torchOn),
            GlassUi.status(this, torchOn)
        ) { toggleFlashlight() }
        flashlightStatus = flashTile.second
        controlsGrid.addGridItem(flashTile.first)
        val ringerColor = ringerColor()
        val silentTile = statusTile(
            "\u25D1", getString(R.string.sidebar_silent), ringerLabel(), ringerColor
        ) { toggleRinger() }
        silentStatus = silentTile.second
        controlsGrid.addGridItem(silentTile.first)
        val rotationOn = rotationState()
        val rotationTile = statusTile(
            "\u21BB", getString(R.string.sidebar_rotation), stateText(rotationOn),
            GlassUi.status(this, rotationOn)
        ) { toggleRotation() }
        rotationStatus = rotationTile.second
        controlsGrid.addGridItem(rotationTile.first)
        val airplaneOn = airplaneState()
        val airplaneTile = statusTile(
            "\u2708", getString(R.string.sidebar_airplane), stateText(airplaneOn),
            GlassUi.status(this, airplaneOn)
        ) { openAirplaneSettings() }
        airplaneStatus = airplaneTile.second
        controlsGrid.addGridItem(airplaneTile.first)
        val battery = batteryInfo()
        val batteryTile = statusTile(
            "\u25A3", getString(R.string.sidebar_battery), getString(R.string.sidebar_battery_percent, battery.first),
            batteryColor(battery.first, battery.second)
        ) { openBatterySettings() }
        batteryStatus = batteryTile.second
        controlsGrid.addGridItem(batteryTile.first)
        val powerSaveOn = powerSaveState()
        val powerSaveTile = statusTile(
            "\u26A1", getString(R.string.sidebar_power_save), stateText(powerSaveOn),
            GlassUi.status(this, powerSaveOn)
        ) { openBatterySettings() }
        powerSaveStatus = powerSaveTile.second
        controlsGrid.addGridItem(powerSaveTile.first)
        inner.addView(controlsGrid)

        inner.addView(sliderRow("\u2600", getString(R.string.sidebar_brightness),
            brightnessMax(), currentBrightness()) { value ->
            setBrightness(value)
        })
        inner.addView(volumeStreamRow())
        inner.addView(volumeSliderRow())
        return scrollContent(inner)
    }

    private fun buildMediaContent(): View {
        statusTileViews.clear()
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        inner.addView(GlassUi.section(this, getString(R.string.sidebar_media)))
        val mediaGrid = grid(3)
        mediaGrid.addGridItem(tile("\u23EE", getString(R.string.sidebar_media_previous)) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        })
        mediaGrid.addGridItem(tile("\u23EF", getString(R.string.sidebar_media_play_pause)) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        })
        mediaGrid.addGridItem(tile("\u23ED", getString(R.string.sidebar_media_next)) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
        })
        inner.addView(mediaGrid)

        inner.addView(GlassUi.section(this, getString(R.string.sidebar_screen_record)))
        val recordGrid = grid(4)
        val recordingTile = statusTile(
            "\u25CF",
            getString(R.string.sidebar_screen_record),
            recordingStatusText(),
            recordingStatusColor()
        ) { toggleRecording() }
        recordingStatus = recordingTile.second
        recordGrid.addGridItem(recordingTile.first)
        recordGrid.addGridItem(tile("\u2197", getString(R.string.sidebar_record_share)) {
            shareLastRecording()
        })
        inner.addView(recordGrid)
        return scrollContent(inner)
    }

    private fun grid(columns: Int): GridLayout = GridLayout(this).apply {
        columnCount = columns
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }

    private fun GridLayout.addGridItem(view: View) {
        val params = view.layoutParams as GridLayout.LayoutParams
        val index = childCount
        params.rowSpec = GridLayout.spec(index / columnCount, 1f)
        params.columnSpec = GridLayout.spec(index % columnCount, 1f)
        addView(view, params)
    }

    private fun tile(icon: String, label: String, click: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = tileDrawable()
            setPadding(dp(3), dp(8), dp(3), dp(8))
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = WRAP_CONTENT
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            isClickable = true
            isFocusable = true
            contentDescription = label
            addView(GlassUi.text(this@SidebarService, icon, 19f, GlassUi.accent(this@SidebarService), true, Gravity.CENTER).apply {
                background = GlassUi.circleDrawable(
                    this@SidebarService,
                    GlassUi.withAlpha(GlassUi.accent(this@SidebarService), 28)
                )
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            })
            addView(GlassUi.text(this@SidebarService, label, 9.5f, GlassUi.muted(this@SidebarService), false, Gravity.CENTER).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(5) }
            })
            setOnClickListener { haptic(); click() }
        }

    private fun appTile(packageName: String, label: String, click: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = tileDrawable()
            setPadding(dp(3), dp(8), dp(3), dp(8))
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = WRAP_CONTENT
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            isClickable = true
            isFocusable = true
            contentDescription = label

            val iconHolder = FrameLayout(this@SidebarService).apply {
                background = GlassUi.circleDrawable(
                    this@SidebarService,
                    GlassUi.withAlpha(GlassUi.accent(this@SidebarService), 18)
                )
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            }
            val icon = appIcon(packageName)
            if (icon != null) {
                iconHolder.addView(ImageView(this@SidebarService).apply {
                    setImageDrawable(icon)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(dp(7), dp(7), dp(7), dp(7))
                    contentDescription = label
                    layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
                })
            } else {
                iconHolder.addView(GlassUi.text(
                    this@SidebarService,
                    label.take(1).uppercase(Locale.getDefault()),
                    17f,
                    GlassUi.accent(this@SidebarService),
                    true,
                    Gravity.CENTER
                ).apply {
                    layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
                })
            }
            addView(iconHolder)
            addView(GlassUi.text(this@SidebarService, label, 9.5f, GlassUi.muted(this@SidebarService), false, Gravity.CENTER).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(5) }
            })
            setOnClickListener { haptic(); click() }
        }

    private fun statusTile(
        icon: String,
        label: String,
        status: String,
        statusColor: Int,
        click: () -> Unit
    ): Pair<View, TextView> {
        val text = GlassUi.text(this, status, 8.5f, statusColor, true, Gravity.CENTER).apply {
            maxLines = 1
        }
        text.layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(3) }
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = tileDrawable()
            setPadding(dp(3), dp(8), dp(3), dp(8))
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = WRAP_CONTENT
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            isClickable = true
            isFocusable = true
            contentDescription = "$label: $status"
            addView(GlassUi.text(this@SidebarService, icon, 18f, GlassUi.accent(this@SidebarService), true, Gravity.CENTER).apply {
                background = GlassUi.circleDrawable(
                    this@SidebarService,
                    GlassUi.withAlpha(GlassUi.accent(this@SidebarService), 28)
                )
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            })
            addView(GlassUi.text(this@SidebarService, label, 9.5f, GlassUi.muted(this@SidebarService), false, Gravity.CENTER).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) }
            })
            addView(text)
            setOnClickListener { haptic(); click() }
        }
        statusTileViews[label] = view
        return view to text
    }

    private fun sliderRow(icon: String, title: String, max: Int, progress: Int, onChange: (Int) -> Unit): View {
        val accent = GlassUi.accent(this)
        val safeMax = max.coerceAtLeast(1)
        val safeProgress = progress.coerceIn(0, safeMax)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = tileDrawable()
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(7) }
        }
        row.addView(GlassUi.text(this, icon, 17f, accent, true, Gravity.CENTER).apply {
            background = GlassUi.circleDrawable(this@SidebarService, GlassUi.withAlpha(accent, 28))
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(8) }
        })
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
        titleRow.addView(GlassUi.text(this, title, 10.5f, GlassUi.muted(this)).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        val valueLabel = GlassUi.text(this, percentage(safeProgress, safeMax), 9.5f, accent, true)
        titleRow.addView(valueLabel)
        holder.addView(titleRow)
        holder.addView(SeekBar(this).apply {
            this.max = safeMax
            this.progress = safeProgress
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
            contentDescription = title
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) {
                        valueLabel.text = percentage(value, safeMax)
                        onChange(value)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(1) }
        })
        row.addView(holder)
        return row
    }

    private fun volumeStreamRow(): View {
        volumeStreamButtons.clear()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = tileDrawable()
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(7) }
        }
        val streams = listOf(
            AudioManager.STREAM_MUSIC,
            AudioManager.STREAM_RING,
            AudioManager.STREAM_ALARM,
            AudioManager.STREAM_VOICE_CALL
        )
        streams.forEachIndexed { index, stream ->
            val active = selectedVolumeStream == stream
            val button = GlassUi.text(
                this,
                volumeStreamLabel(stream),
                9f,
                if (active) GlassUi.accent(this) else GlassUi.muted(this),
                true,
                Gravity.CENTER
            ).apply {
                background = volumeStreamBackground(active)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (index > 0) leftMargin = dp(4)
                }
                setOnClickListener {
                    haptic()
                    selectVolumeStream(stream)
                }
            }
            volumeStreamButtons[stream] = button
            row.addView(button)
        }
        return row
    }

    private fun volumeSliderRow(): View {
        val accent = GlassUi.accent(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = tileDrawable()
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(7) }
        }
        row.addView(GlassUi.text(this, "♪", 17f, accent, true, Gravity.CENTER).apply {
            background = GlassUi.circleDrawable(this@SidebarService, GlassUi.withAlpha(accent, 28))
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(8) }
        })
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
        volumeTitleLabel = GlassUi.text(
            this,
            getString(R.string.sidebar_volume_stream, volumeStreamLabel(selectedVolumeStream)),
            10.5f,
            GlassUi.muted(this)
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        titleRow.addView(volumeTitleLabel)
        volumeValueLabel = GlassUi.text(this, "", 9.5f, accent, true)
        titleRow.addView(volumeValueLabel)
        holder.addView(titleRow)
        volumeSeekBar = SeekBar(this).apply {
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
            contentDescription = getString(R.string.sidebar_volume)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) {
                        volumeValueLabel?.text = percentage(value, seekBar?.max ?: 1)
                        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                        audio.setStreamVolume(selectedVolumeStream, value, 0)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(1) }
        }
        holder.addView(volumeSeekBar)
        row.addView(holder)
        updateVolumeSlider()
        return row
    }

    private fun selectVolumeStream(stream: Int) {
        selectedVolumeStream = stream
        volumeStreamButtons.forEach { (buttonStream, button) ->
            val active = buttonStream == stream
            button.background = volumeStreamBackground(active)
            button.setTextColor(if (active) GlassUi.accent(this) else GlassUi.muted(this))
        }
        updateVolumeSlider()
    }

    private fun updateVolumeSlider() {
        val max = audioVolumeMax(selectedVolumeStream).coerceAtLeast(1)
        val progress = audioVolume(selectedVolumeStream).coerceIn(0, max)
        volumeSeekBar?.apply {
            this.max = max
            this.progress = progress
        }
        volumeTitleLabel?.text = getString(
            R.string.sidebar_volume_stream,
            volumeStreamLabel(selectedVolumeStream)
        )
        volumeValueLabel?.text = percentage(progress, max)
    }

    private fun volumeStreamBackground(active: Boolean): Drawable =
        GlassUi.rippleDrawable(
            this,
            11f,
            if (active) GlassUi.withAlpha(GlassUi.accent(this), 42) else GlassUi.tile(this),
            if (active) 170 else 40
        )

    private fun volumeStreamLabel(stream: Int): String = getString(
        when (stream) {
            AudioManager.STREAM_RING -> R.string.sidebar_volume_ring
            AudioManager.STREAM_ALARM -> R.string.sidebar_volume_alarm
            AudioManager.STREAM_VOICE_CALL -> R.string.sidebar_volume_call
            else -> R.string.sidebar_volume_media
        }
    )

    private fun buildClipboardContent(): View {
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        val favorites = clipboardFavorites.filter { it.isNotBlank() }
        val historyItems = clipboardHistory.filter { it.isNotBlank() && it !in favorites }.distinct()
        val totalItems = favorites.size + historyItems.size
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
        val back = GlassUi.text(this, "←", 19f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            background = tileDrawable(14f)
            contentDescription = getString(R.string.sidebar_back)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(9) }
            setOnClickListener { haptic(); showMain() }
        }
        topRow.addView(back)
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        titles.addView(GlassUi.text(this@SidebarService, getString(R.string.sidebar_clipboard_title), 14f, GlassUi.text(this@SidebarService), true))
        titles.addView(GlassUi.text(
            this,
            resources.getQuantityString(R.plurals.sidebar_clipboard_count, totalItems, totalItems),
            9.5f,
            GlassUi.muted(this)
        ))
        topRow.addView(titles)
        topRow.addView(compactButton(
            getString(R.string.clipboard_manage),
            GlassUi.accent(this@SidebarService)
        ) {
            haptic()
            openClipboardManager()
        })
        if (historyItems.isNotEmpty()) {
            topRow.addView(compactButton(
                getString(R.string.sidebar_clipboard_clear),
                GlassUi.danger()
            ) {
                haptic()
                clearClipboardHistory()
            })
        }
        inner.addView(topRow)

        clipboardSearchInput = EditText(this).apply {
            hint = getString(R.string.sidebar_clipboard_search)
            setTextColor(GlassUi.text(this@SidebarService))
            setHintTextColor(GlassUi.muted(this@SidebarService))
            textSize = 12f
            background = tileDrawable(14f)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    renderClipboardResults()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        inner.addView(clipboardSearchInput)
        clipboardResultsHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
        inner.addView(clipboardResultsHolder)
        renderClipboardResults()

        return scrollContent(inner)
    }

    private fun renderClipboardResults() {
        val holder = clipboardResultsHolder ?: return
        val query = clipboardSearchInput?.text?.toString().orEmpty().trim()
        val visibleFavorites = clipboardFavorites.filter {
            it.isNotBlank() && it.contains(query, ignoreCase = true)
        }
        val visibleHistory = clipboardHistory.filter {
            it.isNotBlank() && it !in clipboardFavorites && it.contains(query, ignoreCase = true)
        }.distinct()
        holder.removeAllViews()
        if (visibleFavorites.isEmpty() && visibleHistory.isEmpty()) {
            val hasItems = clipboardFavorites.any { it.isNotBlank() } || clipboardHistory.any { it.isNotBlank() }
            holder.addView(GlassUi.text(
                this,
                getString(if (hasItems) R.string.sidebar_clipboard_no_results else R.string.sidebar_clipboard_empty),
                12f,
                GlassUi.muted(this),
                false,
                Gravity.CENTER
            ).apply {
                background = tileDrawable(14f)
                setPadding(dp(12), dp(24), dp(12), dp(24))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) }
            })
            return
        }
        if (visibleFavorites.isNotEmpty()) {
            holder.addView(GlassUi.section(this, getString(R.string.sidebar_clipboard_favorites)))
            visibleFavorites.forEachIndexed { index, item ->
                holder.addView(clipboardEntry(item, index + 1, true))
            }
        }
        if (visibleHistory.isNotEmpty()) {
            holder.addView(GlassUi.section(this, getString(R.string.sidebar_clipboard_history)))
            visibleHistory.forEachIndexed { index, item ->
                holder.addView(clipboardEntry(item, index + 1, false))
            }
        }
    }

    private fun buildNotesContent(): View {
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        val storedNotes = loadStoredNotes()
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
        val back = GlassUi.text(this, "←", 19f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            background = tileDrawable(14f)
            contentDescription = getString(R.string.sidebar_back)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(9) }
            setOnClickListener { haptic(); showMain() }
        }
        topRow.addView(back)
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        titles.addView(GlassUi.text(this@SidebarService, getString(R.string.notes_title), 14f, GlassUi.text(this@SidebarService), true))
        titles.addView(GlassUi.text(this@SidebarService, getString(R.string.sidebar_notes_quick), 9.5f, GlassUi.muted(this@SidebarService)))
        topRow.addView(titles)
        topRow.addView(compactButton(
            getString(R.string.sidebar_notes_open_editor),
            GlassUi.accent(this@SidebarService)
        ) {
            haptic()
            openNotesEditor()
        })
        inner.addView(topRow)

        val createRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        createRow.addView(compactButton(
            getString(R.string.sidebar_notes_from_clipboard),
            GlassUi.accent(this@SidebarService)
        ) {
            haptic()
            createNoteFromClipboard()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        })
        inner.addView(createRow)

        if (storedNotes.length() == 0) {
            inner.addView(GlassUi.text(
                this,
                getString(R.string.notes_empty),
                12f,
                GlassUi.muted(this),
                false,
                Gravity.CENTER
            ).apply {
                background = tileDrawable(14f)
                setPadding(dp(12), dp(24), dp(12), dp(24))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) }
            })
        } else {
            inner.addView(GlassUi.section(this, getString(R.string.sidebar_notes_quick)))
            val recentNotes = (0 until storedNotes.length())
                .mapNotNull { index -> storedNotes.optJSONObject(index)?.let { index to it } }
                .reversed()
                .take(5)
            recentNotes.forEach { (index, note) ->
                inner.addView(quickNoteEntry(index, note))
            }
        }
        return scrollContent(inner)
    }

    private fun quickNoteEntry(index: Int, note: JSONObject): View {
        val title = note.optString("title").ifEmpty { getString(R.string.notes_new) }
        val body = note.optString("body")
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = tileDrawable(15f)
            setPadding(dp(11), dp(10), dp(11), dp(9))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) }
            isClickable = true
            isFocusable = true
            contentDescription = title
            setOnClickListener {
                haptic()
                openNotesEditor(index)
            }
        }
        card.addView(GlassUi.text(this@SidebarService, title, 12f, GlassUi.text(this@SidebarService), true))
        if (body.isNotEmpty()) {
            card.addView(GlassUi.text(this@SidebarService, body, 11.5f, GlassUi.muted(this@SidebarService)).apply {
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) }
            })
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) }
        }
        actions.addView(compactButton(
            getString(R.string.sidebar_notes_share),
            GlassUi.accent(this@SidebarService)
        ) {
            haptic()
            shareNote(title, body)
        })
        actions.addView(compactButton(
            getString(R.string.sidebar_notes_delete),
            GlassUi.danger()
        ) {
            haptic()
            deleteNote(index)
        })
        card.addView(actions)
        return card
    }

    private fun loadStoredNotes(): JSONArray = runCatching {
        JSONArray(Prefs.getString(this, Prefs.NOTES, "[]"))
    }.getOrDefault(JSONArray())

    private fun createNoteFromClipboard() {
        val content = runCatching {
            val clip = clipboardManager?.primaryClip
            if ((clip?.itemCount ?: 0) > 0) clip?.getItemAt(0)?.text?.toString()?.trim() else null
        }.getOrNull()
        if (content.isNullOrEmpty()) {
            toast(getString(R.string.sidebar_notes_clipboard_empty))
            return
        }
        val storedNotes = loadStoredNotes()
        val title = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())
        storedNotes.put(JSONObject().apply {
            put("title", title)
            put("body", content)
        })
        Prefs.putString(this, Prefs.NOTES, storedNotes.toString())
        refreshContent()
        toast(getString(R.string.sidebar_notes_created))
    }

    private fun deleteNote(index: Int) {
        val storedNotes = loadStoredNotes()
        if (index !in 0 until storedNotes.length()) return
        storedNotes.remove(index)
        Prefs.putString(this, Prefs.NOTES, storedNotes.toString())
        refreshContent()
        toast(getString(R.string.sidebar_notes_deleted))
    }

    private fun shareNote(title: String, body: String) {
        val text = if (body.isBlank()) title else "$title\n\n$body"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(
            Intent.createChooser(intent, getString(R.string.sidebar_notes_share))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun openNotesEditor(index: Int = -1) {
        startActivity(
            Intent(this, NotesActivity::class.java)
                .putExtra(NotesActivity.EXTRA_NOTE_INDEX, index)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        closePanel()
    }

    private fun clipboardEntry(item: String, position: Int, favorite: Boolean): View {
        val entry = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = tileDrawable(15f)
            setPadding(dp(11), dp(10), dp(11), dp(9))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.sidebar_clipboard_copy_description, item)
            setOnClickListener {
                haptic()
                copyText(item)
                toast(getString(R.string.sidebar_clipboard_copied))
            }
        }
        entry.addView(GlassUi.text(this@SidebarService, item, 12f, GlassUi.text(this@SidebarService)).apply {
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
        })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) }
        }
        actions.addView(GlassUi.text(this@SidebarService, "#$position", 9f, GlassUi.muted(this@SidebarService), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        actions.addView(compactButton(
            if (favorite) "★" else "☆",
            if (favorite) GlassUi.warning() else GlassUi.accent(this@SidebarService)
        ) {
            haptic()
            toggleClipboardFavorite(item)
        }.apply {
            contentDescription = getString(
                if (favorite) R.string.sidebar_clipboard_unfavorite else R.string.sidebar_clipboard_favorite
            )
        })
        actions.addView(compactButton(
            getString(R.string.sidebar_clipboard_copy),
            GlassUi.accent(this@SidebarService)
        ) {
            haptic()
            copyText(item)
            toast(getString(R.string.sidebar_clipboard_copied))
        })
        if (!favorite) {
            actions.addView(compactButton(
                getString(R.string.sidebar_clipboard_remove),
                GlassUi.danger()
            ) {
                haptic()
                removeClipboardItem(item)
            })
        }
        entry.addView(actions)
        return entry
    }

    private fun compactButton(label: String, color: Int, click: () -> Unit): TextView =
        GlassUi.text(this, label, 9.5f, color, true, Gravity.CENTER).apply {
            background = tileDrawable(11f)
            setPadding(dp(9), dp(6), dp(9), dp(6))
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(5) }
            setOnClickListener { click() }
        }

    private fun refreshContent() {
        val holder = contentHolder ?: return
        holder.removeAllViews()
        holder.addView(buildPageContent(panelPage))
        updateTabs()
    }

    private fun buildPageContent(page: PanelPage): View = when (page) {
        PanelPage.HOME -> buildHomeContent()
        PanelPage.APPS -> buildAppsContent()
        PanelPage.SYSTEM -> buildSystemContent()
        PanelPage.MEDIA -> buildMediaContent()
        PanelPage.NOTES -> buildNotesContent()
        PanelPage.CLIPBOARD -> buildClipboardContent()
    }

    private fun buildTabBar(): View {
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val pages = listOf(
            PanelPage.HOME to getString(R.string.sidebar_tab_home),
            PanelPage.APPS to getString(R.string.sidebar_tab_apps),
            PanelPage.SYSTEM to getString(R.string.sidebar_tab_system),
            PanelPage.MEDIA to getString(R.string.sidebar_tab_media),
            PanelPage.NOTES to getString(R.string.sidebar_tab_notes),
            PanelPage.CLIPBOARD to getString(R.string.sidebar_tab_clipboard)
        )
        pages.forEach { (page, label) ->
            val tab = GlassUi.text(this, label, 10.5f, GlassUi.muted(this), true, Gravity.CENTER).apply {
                background = tileDrawable(14f)
                setPadding(dp(11), dp(7), dp(11), dp(7))
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    rightMargin = dp(5)
                }
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener {
                    haptic()
                    if (panelPage == page) return@setOnClickListener
                    panelPage = page
                    refreshContent()
                }
            }
            tabViews[page] = tab
            holder.addView(tab)
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) }
            addView(holder)
        }
    }

    private fun updateTabs() {
        tabViews.forEach { (page, tab) ->
            val active = page == panelPage
            tab.setTextColor(if (active) Color.WHITE else GlassUi.muted(this))
            tab.background = if (active) GlassUi.pillDrawable(this) else tileDrawable(14f)
        }
    }

    private fun showMain() {
        panelPage = PanelPage.HOME
        refreshContent()
    }

    private fun showClipboard() {
        panelPage = PanelPage.CLIPBOARD
        refreshContent()
    }

    private fun showNotes() {
        panelPage = PanelPage.NOTES
        refreshContent()
    }

    private fun configuredApps(): List<String> = Prefs.getString(this, Prefs.APPS)
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() && packageManager.getLaunchIntentForPackage(it) != null }
        .take(8)

    private fun appLabel(packageName: String): String = runCatching {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(packageName.substringAfterLast('.'))

    private fun appIcon(packageName: String): Drawable? = runCatching {
        packageManager.getApplicationIcon(packageName)
    }.getOrNull()

    private fun percentage(value: Int, max: Int): String {
        val percent = ((value.coerceAtLeast(0) * 100f) / max.coerceAtLeast(1)).toInt()
        return getString(R.string.sidebar_percent, percent)
    }

    private fun launchApp(packageName: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            toast(getString(R.string.sidebar_app_unavailable))
            return
        }
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        closePanel()
    }

    private fun openCalculator() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(packageManager) != null) startActivity(intent)
        else toast(getString(R.string.sidebar_calculator_missing))
        closePanel()
    }

    private fun openClipboardManager() {
        startActivity(Intent(this, ClipboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        closePanel()
    }

    private fun rotationState(): Boolean = runCatching {
        Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) != 0
    }.getOrDefault(true)

    private fun toggleRotation() {
        if (!Settings.System.canWrite(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            toast(getString(R.string.sidebar_permission_needed))
            closePanel()
            return
        }
        val enabled = !rotationState()
        runCatching {
            Settings.System.putInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (enabled) 1 else 0)
        }
        rotationStatus?.apply {
            text = stateText(enabled)
            setTextColor(GlassUi.status(this@SidebarService, enabled))
        }
    }

    private fun airplaneState(): Boolean = runCatching {
        Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
    }.getOrDefault(false)

    private fun openAirplaneSettings() {
        startActivity(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        closePanel()
    }

    private fun batteryInfo(): Pair<Int, Boolean> {
        val manager = getSystemService(BatteryManager::class.java)
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        val batteryStatus = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(
            BatteryManager.EXTRA_STATUS,
            BatteryManager.BATTERY_STATUS_UNKNOWN
        )
        val charging = batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING ||
            batteryStatus == BatteryManager.BATTERY_STATUS_FULL
        return level to charging
    }

    private fun batteryColor(level: Int, charging: Boolean): Int = when {
        charging -> GlassUi.success()
        level <= 20 -> GlassUi.danger()
        level <= 50 -> GlassUi.warning()
        else -> GlassUi.success()
    }

    private fun powerSaveState(): Boolean =
        (getSystemService(POWER_SERVICE) as PowerManager).isPowerSaveMode

    private fun openBatterySettings() {
        startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        closePanel()
    }

    private fun loadRecordingState() {
        recordingActive = Prefs.getBoolean(this, Prefs.RECORDING_ACTIVE, false)
        recordingStartedAt = Prefs.getLong(this, Prefs.RECORDING_STARTED_AT, 0L)
    }

    private fun scheduleRecordingTicker() {
        mainHandler.removeCallbacks(recordingTicker)
        mainHandler.post(recordingTicker)
    }

    private fun recordingStatusText(): String {
        if (!recordingActive) return getString(R.string.sidebar_record_start)
        val elapsedSeconds = ((System.currentTimeMillis() - recordingStartedAt) / 1_000L).coerceAtLeast(0L)
        val hours = elapsedSeconds / 3_600L
        val minutes = (elapsedSeconds % 3_600L) / 60L
        val seconds = elapsedSeconds % 60L
        val formatted = if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
        return getString(
            R.string.sidebar_record_elapsed,
            "${getString(R.string.sidebar_record_stop)} $formatted"
        )
    }

    private fun recordingStatusColor(): Int =
        if (recordingActive) GlassUi.danger() else GlassUi.muted(this)

    private fun updateRecordingStatus() {
        val status = recordingStatusText()
        recordingStatus?.apply {
            text = status
            setTextColor(recordingStatusColor())
        }
        recordingTileView?.contentDescription =
            "${getString(R.string.sidebar_screen_record)}: $status"
    }

    private fun toggleRecording() {
        if (recordingActive) {
            runCatching { startService(ScreenRecordService.createStopIntent(this)) }
                .onFailure { toast(getString(R.string.sidebar_record_stop_failed)) }
        } else {
            startActivity(
                ScreenRecordActivity.createRequestIntent(this)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            closePanel()
        }
    }

    private fun shareLastRecording() {
        val uri = lastRecordingUri()
        if (uri == null) {
            toast(getString(R.string.sidebar_record_none))
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(getString(R.string.sidebar_screen_record), uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(
                Intent.createChooser(intent, getString(R.string.sidebar_record_share))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }.onFailure {
            toast(getString(R.string.sidebar_record_share_failed))
        }
    }

    private fun lastRecordingUri(): Uri? {
        val storedUri = Prefs.getString(this, Prefs.RECORDING_LAST_URI)
        if (storedUri.isNotBlank()) return runCatching { Uri.parse(storedUri) }.getOrNull()
        val storedPath = Prefs.getString(this, Prefs.RECORDING_LAST_PATH)
        if (storedPath.isBlank()) return null
        val file = File(storedPath)
        if (!file.exists()) return null
        return runCatching {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }.getOrNull()
    }

    private fun openTimer() {
        startActivity(Intent(AlarmClock.ACTION_SET_TIMER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        closePanel()
    }

    private fun stateText(on: Boolean): String =
        getString(if (on) R.string.sidebar_on else R.string.sidebar_off)

    private fun wifiState(): Boolean = runCatching {
        val manager = getSystemService(ConnectivityManager::class.java)
        val network = manager.activeNetwork ?: return@runCatching false
        manager.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)

    private fun toggleWifi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                val wifi = getSystemService(WIFI_SERVICE) as WifiManager
                wifi.isWifiEnabled = !wifi.isWifiEnabled
            }
        }
        val wifiOn = wifiState()
        wifiStatus?.apply {
            text = stateText(wifiOn)
            setTextColor(GlassUi.status(this@SidebarService, wifiOn))
        }
        closePanel()
    }

    private fun bluetoothAdapter(): BluetoothAdapter? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(BluetoothManager::class.java).adapter
        } else {
            @Suppress("DEPRECATION")
            BluetoothAdapter.getDefaultAdapter()
        }
    }.getOrNull()

    private fun bluetoothState(): Boolean = bluetoothAdapter()?.isEnabled == true

    private fun toggleBluetooth() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            closePanel()
            return
        }
        val adapter = bluetoothAdapter()
        if (adapter == null) {
            toast(getString(R.string.sidebar_bluetooth_unavailable))
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            closePanel()
            return
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                if (adapter.isEnabled) adapter.disable() else adapter.enable()
            }.onFailure {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        val bluetoothOn = bluetoothState()
        bluetoothStatus?.apply {
            text = stateText(bluetoothOn)
            setTextColor(GlassUi.status(this@SidebarService, bluetoothOn))
        }
        closePanel()
    }

    private fun registerTorchCallback() {
        if (torchCallbackRegistered) return
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        torchCallbackRegistered = runCatching {
            (getSystemService(CAMERA_SERVICE) as CameraManager).registerTorchCallback(torchCallback, null)
            true
        }.getOrDefault(false)
    }

    private fun stopTorch() {
        val id = torchCameraId ?: return
        runCatching {
            (getSystemService(CAMERA_SERVICE) as CameraManager).setTorchMode(id, false)
        }
        torchOn = false
        flashlightStatus?.apply {
            text = stateText(false)
            setTextColor(GlassUi.status(this@SidebarService, false))
        }
    }

    private fun toggleFlashlight() {
        registerTorchCallback()
        val manager = getSystemService(CAMERA_SERVICE) as CameraManager
        val id = torchCameraId ?: runCatching {
            manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull().also { torchCameraId = it }
        if (id == null) {
            toast(getString(R.string.sidebar_flashlight_unavailable))
            return
        }
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            toast(getString(R.string.sidebar_camera_permission_needed))
            return
        }
        val previous = torchOn
        val next = !previous
        runCatching {
            manager.setTorchMode(id, next)
            torchOn = next
            flashlightStatus?.apply {
                text = stateText(next)
                setTextColor(GlassUi.status(this@SidebarService, next))
            }
        }.onFailure {
            torchOn = previous
            flashlightStatus?.apply {
                text = stateText(previous)
                setTextColor(GlassUi.status(this@SidebarService, previous))
            }
            toast(getString(R.string.sidebar_flashlight_failed))
        }
    }

    private fun ringerLabel(): String {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        return when (audio.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "SIL"
            AudioManager.RINGER_MODE_VIBRATE -> "VIB"
            else -> "ON"
        }
    }

    private fun ringerColor(): Int {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        return when (audio.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> GlassUi.danger()
            AudioManager.RINGER_MODE_VIBRATE -> GlassUi.warning()
            else -> GlassUi.success()
        }
    }

    private fun toggleRinger() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val notificationManager = getSystemService(NotificationManager::class.java)
        if (!notificationManager.isNotificationPolicyAccessGranted) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            toast(getString(R.string.sidebar_permission_needed))
            closePanel()
            return
        }
        val next = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        @Suppress("DEPRECATION")
        audio.ringerMode = next
        silentStatus?.apply {
            text = ringerLabel()
            setTextColor(ringerColor())
        }
    }

    private fun brightnessMax(): Int = runCatching {
        Settings.System.getInt(contentResolver, "screen_brightness_max").coerceIn(1, 255)
    }.getOrDefault(255)

    private fun currentBrightness(): Int = runCatching {
        Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
    }.getOrDefault(128).coerceIn(0, brightnessMax())

    private fun setBrightness(value: Int) {
        if (!Settings.System.canWrite(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            toast(getString(R.string.sidebar_permission_needed))
            closePanel()
            return
        }
        runCatching {
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        }
    }

    private fun audioVolumeMax(stream: Int = AudioManager.STREAM_MUSIC): Int =
        (getSystemService(AUDIO_SERVICE) as AudioManager).getStreamMaxVolume(stream)

    private fun audioVolume(stream: Int = AudioManager.STREAM_MUSIC): Int =
        (getSystemService(AUDIO_SERVICE) as AudioManager).getStreamVolume(stream)

    private fun mediaKey(code: Int) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun copyText(text: String) {
        val clip = android.content.ClipData.newPlainText("HyperGlass", text)
        clipboardManager?.setPrimaryClip(clip)
    }

    private fun loadClipboardHistory() {
        runCatching {
            val array = JSONArray(Prefs.getString(this, Prefs.CLIPBOARD, "[]"))
            clipboardHistory.clear()
            for (i in 0 until array.length()) clipboardHistory.add(array.getString(i))
        }
    }

    private fun saveClipboardHistory() {
        val array = JSONArray()
        clipboardHistory.forEach { array.put(it) }
        Prefs.putString(this, Prefs.CLIPBOARD, array.toString())
    }

    private fun loadClipboardFavorites() {
        runCatching {
            val array = JSONArray(Prefs.getString(this, Prefs.CLIPBOARD_FAVORITES, "[]"))
            clipboardFavorites.clear()
            for (i in 0 until array.length()) {
                val item = array.getString(i)
                if (item.isNotBlank() && item !in clipboardFavorites) clipboardFavorites.add(item)
            }
        }
    }

    private fun saveClipboardFavorites() {
        val array = JSONArray()
        clipboardFavorites.forEach { array.put(it) }
        Prefs.putString(this, Prefs.CLIPBOARD_FAVORITES, array.toString())
    }

    private fun toggleClipboardFavorite(item: String) {
        val wasFavorite = clipboardFavorites.remove(item)
        if (!wasFavorite) clipboardFavorites.add(0, item)
        while (clipboardFavorites.size > 20) clipboardFavorites.removeAt(clipboardFavorites.lastIndex)
        saveClipboardFavorites()
        if (panelPage == PanelPage.CLIPBOARD) renderClipboardResults()
        toast(getString(
            if (wasFavorite) R.string.sidebar_clipboard_favorite_removed
            else R.string.sidebar_clipboard_favorite_added
        ))
    }

    private fun removeClipboardItem(item: String) {
        clipboardHistory.remove(item)
        saveClipboardHistory()
        if (panelPage == PanelPage.CLIPBOARD) renderClipboardResults()
        toast(getString(R.string.sidebar_clipboard_removed))
    }

    private fun clearClipboardHistory() {
        clipboardHistory.clear()
        saveClipboardHistory()
        if (panelPage == PanelPage.CLIPBOARD) renderClipboardResults()
        toast(getString(R.string.sidebar_clipboard_cleared))
    }

    private fun haptic() = GlassUi.haptic(this)

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

}
