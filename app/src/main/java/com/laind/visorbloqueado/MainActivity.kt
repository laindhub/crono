package com.laind.visorbloqueado

import androidx.activity.ComponentActivity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val imageExecutor = Executors.newSingleThreadExecutor()
    private val slideIntervalMs = 8_000L
    private val exitDoublePressMs = 1_400L

    private var selectedImages: List<Uri> = emptyList()
    private var currentImageIndex = 0
    private var isViewing = false
    private var lastVolumeUpAt = 0L
    private var imageLoadToken = 0
    private lateinit var imageView: ImageView

    private val slideRunnable = object : Runnable {
        override fun run() {
            if (!isViewing || selectedImages.size < 2) return
            currentImageIndex = (currentImageIndex + 1) % selectedImages.size
            showCurrentImage()
            mainHandler.postDelayed(this, slideIntervalMs)
        }
    }

    private val pickImages = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult

        uris.forEach { uri ->
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            } catch (_: UnsupportedOperationException) {
            }
        }

        selectedImages = uris
        currentImageIndex = 0
        showViewer()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showHome()
    }

    private fun showHome() {
        isViewing = false
        mainHandler.removeCallbacks(slideRunnable)
        lastVolumeUpAt = 0L

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            setBackgroundColor(Color.rgb(8, 9, 11))
        }

        val title = TextView(this).apply {
            text = "Visor"
            setTextColor(Color.WHITE)
            textSize = 32f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            gravity = Gravity.CENTER
        }

        val description = TextView(this).apply {
            text = "Elegí las imágenes que querés dejar bloqueadas en pantalla.\n\nNo habrá gestos, zoom ni controles durante la visualización."
            setTextColor(Color.rgb(165, 169, 177))
            textSize = 15f
            gravity = Gravity.CENTER
            setLineSpacing(dp(5).toFloat(), 1f)
        }

        val selectButton = Button(this).apply {
            text = "Seleccionar imágenes"
            isAllCaps = false
            textSize = 16f
            setTextColor(Color.rgb(12, 13, 15))
            background = roundedBackground(Color.WHITE, dp(14).toFloat())
            setPadding(dp(20), dp(13), dp(20), dp(13))
            setOnClickListener { pickImages.launch(arrayOf("image/*")) }
        }

        val hint = TextView(this).apply {
            text = "SALIDA: subir volumen 2 veces"
            setTextColor(Color.rgb(112, 117, 126))
            textSize = 11f
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
        }

        root.addView(title, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
        root.addView(description, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(30) })
        root.addView(selectButton, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(28) })
        root.addView(hint, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
    }

    private fun showViewer() {
        if (selectedImages.isEmpty()) {
            showHome()
            return
        }

        isViewing = true
        currentImageIndex = 0
        lastVolumeUpAt = 0L

        imageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            setOnTouchListener { _, _ -> true }
            contentDescription = "Imagen bloqueada"
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(
                imageView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            setOnTouchListener { _, _ -> true }
            isClickable = true
            isFocusable = true
        }

        setContentView(root)
        enterImmersiveMode()
        showCurrentImage()

        mainHandler.removeCallbacks(slideRunnable)
        if (selectedImages.size > 1) {
            mainHandler.postDelayed(slideRunnable, slideIntervalMs)
        }
    }

    private fun showCurrentImage() {
        if (!isViewing || selectedImages.isEmpty()) return
        val uri = selectedImages[currentImageIndex]
        val token = ++imageLoadToken
        val width = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val height = resources.displayMetrics.heightPixels.coerceAtLeast(1)

        imageExecutor.execute {
            val bitmap = decodeForScreen(uri, width, height)
            runOnUiThread {
                if (isViewing && token == imageLoadToken && bitmap != null) {
                    imageView.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun decodeForScreen(uri: Uri, screenWidth: Int, screenHeight: Int): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val sourceSize = info.size
                    val scale = min(
                        1f,
                        min(
                            screenWidth.toFloat() / sourceSize.width.coerceAtLeast(1),
                            screenHeight.toFloat() / sourceSize.height.coerceAtLeast(1)
                        )
                    )
                    decoder.setTargetSize(
                        (sourceSize.width * scale).roundToInt().coerceAtLeast(1),
                        (sourceSize.height * scale).roundToInt().coerceAtLeast(1)
                    )
                    decoder.isMutableRequired = false
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val sample = calculateInSampleSize(bounds, screenWidth, screenHeight)
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val height = options.outHeight
        val width = options.outWidth
        var sample = 1
        if (height > reqHeight || width > reqWidth) {
            var halfHeight = height / 2
            var halfWidth = width / 2
            while (halfHeight / sample >= reqHeight && halfWidth / sample >= reqWidth) {
                sample *= 2
            }
        }
        return sample.coerceAtLeast(1)
    }

    private fun handleVolumeUp() {
        val now = SystemClock.elapsedRealtime()
        if (lastVolumeUpAt != 0L && now - lastVolumeUpAt <= exitDoublePressMs) {
            exitViewer()
        } else {
            lastVolumeUpAt = now
        }
    }

    private fun exitViewer() {
        imageLoadToken++
        isViewing = false
        mainHandler.removeCallbacks(slideRunnable)
        if (::imageView.isInitialized) imageView.setImageDrawable(null)
        showHome()
    }

    private fun enterImmersiveMode() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && isViewing) enterImmersiveMode()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isViewing) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        handleVolumeUp()
                    }
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_DOWN,
                KeyEvent.KEYCODE_BACK -> return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Back is intentionally disabled while images are locked")
    override fun onBackPressed() {
        if (!isViewing) super.onBackPressed()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        imageExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun roundedBackground(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
