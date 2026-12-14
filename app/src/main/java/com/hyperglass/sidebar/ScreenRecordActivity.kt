package com.hyperglass.sidebar

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat

class ScreenRecordActivity : Activity() {

    private var consentRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        window.setContentView(View(this))
        if (savedInstanceState == null) requestConsent()
    }

    override fun onResume() {
        super.onResume()
        if (!consentRequested) requestConsent()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CODE) return
        if (resultCode == RESULT_OK && data != null) {
            try {
                ContextCompat.startForegroundService(
                    this,
                    ScreenRecordService.createStartIntent(this, resultCode, data)
                )
            } catch (error: Exception) {
                Log.e(TAG, "Unable to start the screen recording service", error)
            }
        } else {
            Log.w(TAG, "Screen recording consent was not granted")
        }
        finish()
    }

    private fun requestConsent() {
        if (consentRequested || isFinishing) return
        consentRequested = true
        val manager = getSystemService(MediaProjectionManager::class.java)
        if (manager == null) {
            Log.e(TAG, "MediaProjectionManager is unavailable")
            finish()
            return
        }
        try {
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CODE)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to request screen recording consent", error)
            finish()
        }
    }

    companion object {
        const val ACTION_REQUEST = "com.hyperglass.sidebar.action.SCREEN_RECORD_REQUEST"
        private const val REQUEST_CODE = 4107
        private const val TAG = "ScreenRecordActivity"

        fun createRequestIntent(context: Context): Intent =
            Intent(context, ScreenRecordActivity::class.java).setAction(ACTION_REQUEST)
    }
}
