package com.hyperglass.sidebar

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ScreenRecordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var mediaRecorder: MediaRecorder? = null
    private var outputDescriptor: ParcelFileDescriptor? = null
    private var outputUri: android.net.Uri? = null
    private var outputFile: File? = null
    private var recordingStarted = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopRecording()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRecording()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (mediaRecorder == null) startRecording(intent)
            }
            else -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    override fun onDestroy() {
        releaseResources()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun startRecording(intent: Intent) {
        try {
            startForegroundNotification()
        } catch (error: Exception) {
            Log.e(TAG, "Unable to enter the mediaProjection foreground state", error)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData = getResultData(intent)
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            Log.e(TAG, "Missing MediaProjection consent data")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val projectionManager = getSystemService(MediaProjectionManager::class.java)
        if (projectionManager == null) {
            Log.e(TAG, "MediaProjectionManager is unavailable")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        try {
            val projection = projectionManager.getMediaProjection(resultCode, resultData)
                ?: throw IOException("MediaProjection consent is invalid")
            mediaProjection = projection

            val (width, height) = displaySize()
            val recorder = createRecorder()
            mediaRecorder = recorder
            configureRecorder(recorder, width, height)
            recorder.prepare()

            projection.registerCallback(projectionCallback, mainHandler)
            virtualDisplay = projection.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                width,
                height,
                resources.displayMetrics.densityDpi,
                virtualDisplayFlags(),
                recorder.surface,
                null,
                mainHandler
            )

            recorder.start()
            recordingStarted = true
            markRecordingStarted()
        } catch (error: Exception) {
            Log.e(TAG, "Unable to start screen recording", error)
            releaseResources()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    @Suppress("DEPRECATION")
    private fun createRecorder(): MediaRecorder = MediaRecorder()

    private fun configureRecorder(recorder: MediaRecorder, width: Int, height: Int) {
        recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        recorder.setVideoSize(width, height)
        recorder.setVideoFrameRate(VIDEO_FRAME_RATE)
        recorder.setVideoEncodingBitRate(
            (width.toLong() * height.toLong() * VIDEO_BITS_PER_PIXEL)
                .coerceIn(MIN_VIDEO_BIT_RATE.toLong(), MAX_VIDEO_BIT_RATE.toLong())
                .toInt()
        )
        prepareOutput(recorder)
    }

    private fun prepareOutput(recorder: MediaRecorder) {
        val fileName = recordingFileName()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, VIDEO_MIME_TYPE)
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/$MEDIA_STORE_DIRECTORY"
                )
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                values
            ) ?: throw IOException("Unable to create a MediaStore video entry")
            outputUri = uri
            val descriptor = contentResolver.openFileDescriptor(uri, "w")
                ?: throw IOException("Unable to open the MediaStore video entry")
            outputDescriptor = descriptor
            recorder.setOutputFile(descriptor.fileDescriptor)
        } else {
            val externalMovies = getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            val moviesDirectory = externalMovies ?: File(filesDir, Environment.DIRECTORY_MOVIES)
            if (!moviesDirectory.exists() && !moviesDirectory.mkdirs()) {
                throw IOException("Unable to create the Movies directory")
            }
            val file = File(moviesDirectory, fileName)
            outputFile = file
            recorder.setOutputFile(file.absolutePath)
        }
    }

    private fun stopRecording() {
        releaseResources()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseResources() {
        val recorder = mediaRecorder
        val projection = mediaProjection
        val display = virtualDisplay
        val descriptor = outputDescriptor
        val uri = outputUri
        val file = outputFile
        val started = recordingStarted

        mediaRecorder = null
        mediaProjection = null
        virtualDisplay = null
        outputDescriptor = null
        outputUri = null
        outputFile = null
        recordingStarted = false

        var stopped = false
        if (recorder != null) {
            if (started) {
                try {
                    recorder.stop()
                    stopped = true
                } catch (error: RuntimeException) {
                    Log.e(TAG, "Unable to stop MediaRecorder cleanly", error)
                }
            }
            try {
                recorder.reset()
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to reset MediaRecorder", error)
            }
            try {
                recorder.release()
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to release MediaRecorder", error)
            }
        }

        try {
            display?.release()
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to release VirtualDisplay", error)
        }

        if (projection != null) {
            try {
                projection.unregisterCallback(projectionCallback)
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to unregister the MediaProjection callback", error)
            }
            try {
                projection.stop()
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to stop MediaProjection", error)
            }
        }

        try {
            descriptor?.close()
        } catch (error: IOException) {
            Log.e(TAG, "Unable to close the output file", error)
        }

        if (started && stopped && publishOutput(uri, file)) {
            if (uri != null) Prefs.putString(this, Prefs.RECORDING_LAST_URI, uri.toString())
            if (file != null) Prefs.putString(this, Prefs.RECORDING_LAST_PATH, file.absolutePath)
        } else {
            discardOutput(uri, file)
        }
        Prefs.putBoolean(this, Prefs.RECORDING_ACTIVE, false)
        notifyRecordingState()
    }

    private fun markRecordingStarted() {
        Prefs.putBoolean(this, Prefs.RECORDING_ACTIVE, true)
        Prefs.putLong(this, Prefs.RECORDING_STARTED_AT, System.currentTimeMillis())
        notifyRecordingState()
    }

    private fun notifyRecordingState() {
        sendBroadcast(
            Intent(ACTION_STATE_CHANGED)
                .setPackage(packageName)
                .putExtra(EXTRA_RECORDING_ACTIVE, Prefs.getBoolean(this, Prefs.RECORDING_ACTIVE, false))
                .putExtra(EXTRA_RECORDING_STARTED_AT, Prefs.getLong(this, Prefs.RECORDING_STARTED_AT, 0L))
        )
    }

    private fun publishOutput(uri: android.net.Uri?, file: File?): Boolean {
        return try {
            if (uri != null) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                contentResolver.update(uri, values, null, null)
            } else if (file != null) {
                android.media.MediaScannerConnection.scanFile(
                    this,
                    arrayOf(file.absolutePath),
                    arrayOf(VIDEO_MIME_TYPE),
                    null
                )
            }
            true
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to publish the recorded video", error)
            false
        }
    }

    private fun discardOutput(uri: android.net.Uri?, file: File?) {
        if (uri != null) {
            try {
                contentResolver.delete(uri, null, null)
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to delete the MediaStore entry", error)
            }
        }
        if (file != null && file.exists() && !file.delete()) {
            Log.e(TAG, "Unable to delete the recorded video")
        }
    }

    private fun startForegroundNotification() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
    }

    private fun buildNotification(): android.app.Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            1,
            createStopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.screen_record_notification_text))
            .setContentIntent(open)
            .addAction(R.mipmap.ic_launcher, getString(R.string.screen_record_stop), stop)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.screen_record_channel_name), NotificationManager.IMPORTANCE_LOW)
        channel.setSound(null, null)
        manager.createNotificationChannel(channel)
    }

    private fun virtualDisplayFlags(): Int {
        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            flags or DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR
        } else {
            flags
        }
    }

    private fun displaySize(): Pair<Int, Int> {
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val width: Int
        val height: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            width = bounds.width()
            height = bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            width = metrics.widthPixels
            height = metrics.heightPixels
        }
        return (width / 2 * 2).coerceAtLeast(2) to (height / 2 * 2).coerceAtLeast(2)
    }

    @Suppress("DEPRECATION")
    private fun getResultData(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

    private fun recordingFileName(): String =
        "HyperGlass_${SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())}.mp4"

    companion object {
        const val ACTION_START = "com.hyperglass.sidebar.action.SCREEN_RECORD_START"
        const val ACTION_STOP = "com.hyperglass.sidebar.action.SCREEN_RECORD_STOP"
        const val ACTION_STATE_CHANGED = "com.hyperglass.sidebar.action.SCREEN_RECORD_STATE_CHANGED"
        const val EXTRA_RECORDING_ACTIVE = "com.hyperglass.sidebar.extra.RECORDING_ACTIVE"
        const val EXTRA_RECORDING_STARTED_AT = "com.hyperglass.sidebar.extra.RECORDING_STARTED_AT"
        const val EXTRA_RESULT_CODE = "com.hyperglass.sidebar.extra.MEDIA_PROJECTION_RESULT_CODE"
        const val EXTRA_RESULT_DATA = "com.hyperglass.sidebar.extra.MEDIA_PROJECTION_RESULT_DATA"
        const val CHANNEL_ID = "hyperglass_screen_recording"
        const val NOTIFICATION_ID = 2025
        private const val TAG = "ScreenRecordService"
        private const val VIRTUAL_DISPLAY_NAME = "HyperGlassScreenRecorder"
        private const val MEDIA_STORE_DIRECTORY = "HyperGlass"
        private const val VIDEO_MIME_TYPE = "video/mp4"
        private const val VIDEO_FRAME_RATE = 30
        private const val VIDEO_BITS_PER_PIXEL = 6
        private const val MIN_VIDEO_BIT_RATE = 4_000_000
        private const val MAX_VIDEO_BIT_RATE = 16_000_000

        fun createStartIntent(context: Context, resultCode: Int, resultData: Intent): Intent =
            Intent(context, ScreenRecordService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, resultData)

        fun createStopIntent(context: Context): Intent =
            Intent(context, ScreenRecordService::class.java).setAction(ACTION_STOP)
    }
}
