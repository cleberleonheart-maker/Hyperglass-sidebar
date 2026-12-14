package com.hyperglass.sidebar

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.FileProvider
import androidx.core.widget.doOnTextChanged
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class WifiQrActivity : AppCompatActivity() {

    private lateinit var ssidInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var openNetworkSwitch: SwitchCompat
    private lateinit var preview: ImageView
    private lateinit var statusText: TextView
    private lateinit var generateButton: TextView
    private lateinit var shareButton: TextView
    private var qrBitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        prefillSsid()
        bindActions()
    }

    override fun onResume() {
        super.onResume()
        GlassUi.applySystemBars(this)
    }

    private fun buildUi(): View {
        val root = ScrollView(this).apply {
            setBackgroundColor(if (GlassUi.dark(this@WifiQrActivity)) Color.parseColor("#0A101D") else Color.parseColor("#EEF3FA"))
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
        val back = GlassUi.text(this, "←", 22f, GlassUi.accent(this), true, Gravity.CENTER).apply {
            setPadding(dp(8), dp(8), dp(16), dp(8))
            contentDescription = getString(R.string.sidebar_back)
            setOnClickListener { finish() }
        }
        header.addView(back)
        header.addView(GlassUi.text(this, getString(R.string.wifi_qr_title), 21f, GlassUi.text(this), true))
        content.addView(header)

        val credentials = GlassUi.card(this).apply { setPadding(dp(16), dp(14), dp(16), dp(16)) }
        credentials.addView(fieldLabel(getString(R.string.wifi_qr_ssid)))
        ssidInput = EditText(this).apply {
            hint = getString(R.string.wifi_qr_ssid)
            setTextColor(GlassUi.text(this@WifiQrActivity))
            setHintTextColor(GlassUi.muted(this@WifiQrActivity))
            setTextSize(15f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_NEXT
            filters = arrayOf(InputFilter.LengthFilter(128))
            background = tileBackground()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(7) }
        }
        credentials.addView(ssidInput)

        credentials.addView(fieldLabel(getString(R.string.wifi_qr_password)).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        })
        passwordInput = EditText(this).apply {
            hint = getString(R.string.wifi_qr_password)
            setTextColor(GlassUi.text(this@WifiQrActivity))
            setHintTextColor(GlassUi.muted(this@WifiQrActivity))
            setTextSize(15f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            isSaveEnabled = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            filters = arrayOf(InputFilter.LengthFilter(256))
            background = tileBackground()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(7) }
        }
        credentials.addView(passwordInput)

        val openRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = tileBackground()
            setPadding(dp(12), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
        }
        openRow.addView(GlassUi.text(this, getString(R.string.wifi_qr_open_network), 13f, GlassUi.text(this), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        })
        openNetworkSwitch = SwitchCompat(this).apply {
            contentDescription = getString(R.string.wifi_qr_open_network)
            buttonTintList = android.content.res.ColorStateList.valueOf(GlassUi.accent(this@WifiQrActivity))
        }
        openRow.addView(openNetworkSwitch)
        credentials.addView(openRow)
        content.addView(credentials)

        generateButton = GlassUi.text(this, getString(R.string.wifi_qr_generate), 14f, Color.WHITE, true, Gravity.CENTER).apply {
            background = accentBackground()
            setPadding(dp(12), dp(14), dp(12), dp(14))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14) }
        }
        content.addView(generateButton)

        val previewCard = GlassUi.card(this).apply { setPadding(dp(16), dp(16), dp(16), dp(16)) }
        preview = ImageView(this).apply {
            setBackground(GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(18).toFloat()
            })
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
            contentDescription = getString(R.string.wifi_qr_generated)
            layoutParams = LinearLayout.LayoutParams(MATCH, dp(310))
        }
        previewCard.addView(preview)

        statusText = GlassUi.text(this, getString(R.string.wifi_qr_generated), 12f, GlassUi.success(), true, Gravity.CENTER).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) }
        }
        previewCard.addView(statusText)
        content.addView(previewCard)

        shareButton = GlassUi.text(this, getString(R.string.wifi_qr_share), 14f, Color.WHITE, true, Gravity.CENTER).apply {
            background = accentBackground()
            setPadding(dp(12), dp(14), dp(12), dp(14))
            isEnabled = false
            alpha = 0.45f
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) }
        }
        content.addView(shareButton)

        return root
    }

    private fun bindActions() {
        generateButton.setOnClickListener { generateQr() }
        ssidInput.doOnTextChanged { _, _, _, _ -> invalidateQr() }
        passwordInput.doOnTextChanged { _, _, _, _ -> invalidateQr() }
        openNetworkSwitch.setOnCheckedChangeListener { _, checked ->
            passwordInput.isEnabled = !checked
            passwordInput.alpha = if (checked) 0.45f else 1f
            invalidateQr()
        }
        passwordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                generateQr()
                true
            } else {
                false
            }
        }
        shareButton.setOnClickListener { shareQr() }
    }

    private fun generateQr() {
        val ssid = ssidInput.text?.toString().orEmpty()
        if (ssid.isBlank()) {
            ssidInput.error = getString(R.string.wifi_qr_missing_ssid)
            ssidInput.requestFocus()
            return
        }
        ssidInput.error = null
        val password = passwordInput.text?.toString().orEmpty()
        val content = buildWifiUri(ssid, password, openNetworkSwitch.isChecked)
        val bitmap = try {
            createQrBitmap(content)
        } catch (_: WriterException) {
            Log.e("WifiQrActivity", "Unable to generate QR code")
            invalidateQr()
            return
        }
        qrBitmap?.takeIf { it !== bitmap }?.recycle()
        qrBitmap = bitmap
        preview.setImageBitmap(bitmap)
        statusText.visibility = View.VISIBLE
        shareButton.isEnabled = true
        shareButton.alpha = 1f
    }

    private fun buildWifiUri(ssid: String, password: String, openNetwork: Boolean): String = buildString {
        append("WIFI:T:")
        append(if (openNetwork) "nopass" else "WPA")
        append(";S:")
        append(escapeWifiValue(ssid))
        if (!openNetwork && password.isNotEmpty()) {
            append(";P:")
            append(escapeWifiValue(password))
        }
        append(";;")
    }

    private fun escapeWifiValue(value: String): String = buildString(value.length) {
        value.forEach { character ->
            if (character == '\\' || character == ';' || character == ',' || character == ':' || character == '"') {
                append('\\')
            }
            append(character)
        }
    }

    private fun createQrBitmap(content: String): Bitmap {
        val size = 720
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            size,
            size,
            mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2
            )
        )
        val pixels = IntArray(matrix.width * matrix.height)
        for (y in 0 until matrix.height) {
            val offset = y * matrix.width
            for (x in 0 until matrix.width) {
                pixels[offset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    }

    private fun invalidateQr() {
        val previousBitmap = qrBitmap
        preview.setImageDrawable(null)
        qrBitmap = null
        previousBitmap?.recycle()
        statusText.visibility = View.GONE
        shareButton.isEnabled = false
        shareButton.alpha = 0.45f
    }

    private fun shareQr() {
        val bitmap = qrBitmap ?: return
        try {
            val imageFile = writeQrPng(bitmap)
            val uri = FileProvider.getUriForFile(this, providerAuthority, imageFile)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(contentResolver, getString(R.string.wifi_qr_generated), uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, getString(R.string.wifi_qr_share)).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(chooser)
        } catch (_: IOException) {
            Log.e("WifiQrActivity", "Unable to write QR share image")
        } catch (_: IllegalArgumentException) {
            Log.e("WifiQrActivity", "FileProvider integration required for $providerAuthority")
        }
    }

    private fun writeQrPng(bitmap: Bitmap): File {
        val directory = File(cacheDir, "wifi_qr")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Unable to create QR cache directory")
        }
        directory.listFiles()?.forEach { it.delete() }
        val imageFile = File(directory, "wifi_qr.png")
        FileOutputStream(imageFile).use { output ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                throw IOException("Unable to write QR image")
            }
        }
        return imageFile
    }

    @Suppress("DEPRECATION")
    private fun prefillSsid() {
        val currentSsid = runCatching {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wifiManager?.connectionInfo?.ssid?.trim().orEmpty()
        }.getOrNull().orEmpty()
        if (currentSsid.isEmpty() || currentSsid.equals("<unknown ssid>", ignoreCase = true)) return
        val ssid = if (currentSsid.length >= 2 && currentSsid.startsWith('"') && currentSsid.endsWith('"')) {
            currentSsid.substring(1, currentSsid.length - 1)
        } else {
            currentSsid
        }
        if (ssid.isNotBlank() && ssidInput.text.isNullOrBlank()) {
            ssidInput.setText(ssid)
        }
    }

    private fun fieldLabel(label: String): TextView =
        GlassUi.text(this, label, 12f, GlassUi.muted(this), true).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }

    private fun tileBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(GlassUi.tile(this), GlassUi.tile(this))).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), GlassUi.withAlpha(GlassUi.accent(this@WifiQrActivity), 40))
        }

    private fun accentBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(GlassUi.accent(this@WifiQrActivity), GlassUi.withAlpha(GlassUi.accent(this@WifiQrActivity), 150))).apply {
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), GlassUi.withAlpha(Color.WHITE, 100))
        }

    private val providerAuthority: String
        get() = "$packageName.fileprovider"

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
