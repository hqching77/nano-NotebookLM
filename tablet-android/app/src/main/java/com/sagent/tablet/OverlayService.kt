package com.sagent.tablet

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import kotlin.math.abs

class OverlayService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "sagent_overlay_channel"
        private const val NOTIF_ID = 1001
    }

    private lateinit var windowManager: WindowManager
    private var mediaProjection: MediaProjection? = null
    private var floatingButton: View? = null
    private var cropView: View? = null
    private var answerCard: View? = null
    private var minimizedTab: View? = null
    private var lastCroppedJpeg: ByteArray? = null
    private var activePromptKey: String = "explain"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val resultData: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)

        if (resultCode == Activity.RESULT_OK && resultData != null) {
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection?.stop()
            val proj = mgr.getMediaProjection(resultCode, resultData)
            proj?.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        mediaProjection = null
                    }
                },
                mainHandler,
            )
            mediaProjection = proj
            showFloatingAskButton()
        } else {
            Toast.makeText(this, "Screen capture permission required", Toast.LENGTH_SHORT).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val mgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sagent Ask AI Overlay",
            NotificationManager.IMPORTANCE_LOW,
        )
        mgr.createNotificationChannel(channel)
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Sagent Ask AI is active")
            .setContentText("Tap the floating Ask AI button to capture and ask.")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .build()
        startForeground(NOTIF_ID, notif)
    }

    private fun showFloatingAskButton() {
        if (floatingButton != null) return

        val pill = TextView(this).apply {
            text = "Ask AI"
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(36, 22, 36, 22)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2563EB"))
                cornerRadius = 999f
                setStroke(2, Color.parseColor("#93C5FD"))
            }
            elevation = 12f
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 24
            y = 240
        }

        var downX = 0f
        var downY = 0f
        var initX = 0
        var initY = 0
        var moved = false

        pill.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    initX = params.x
                    initY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    params.x = initX - dx
                    params.y = initY + dy
                    windowManager.updateViewLayout(pill, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        beginScreenshotAndCrop()
                    }
                    true
                }
                else -> false
            }
        }

        floatingButton = pill
        windowManager.addView(pill, params)
    }

    private fun beginScreenshotAndCrop() {
        removeAnswerCard()
        floatingButton?.visibility = View.INVISIBLE

        // Give the system a brief moment to hide the floating pill before capturing
        mainHandler.postDelayed({
            captureScreen { bitmap ->
                if (bitmap == null) {
                    floatingButton?.visibility = View.VISIBLE
                    Toast.makeText(this, "Could not capture screen", Toast.LENGTH_SHORT).show()
                    return@captureScreen
                }
                showCropOverlay(bitmap)
            }
        }, 140)
    }

    private fun captureScreen(onCaptured: (Bitmap?) -> Unit) {
        val projection = mediaProjection
        if (projection == null) {
            onCaptured(null)
            return
        }

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        var virtualDisplay: VirtualDisplay? = null

        var delivered = false
        var frameCount = 0
        var lastBitmap: Bitmap? = null

        fun finishWith(bmp: Bitmap?) {
            if (delivered) return
            delivered = true
            virtualDisplay?.release()
            reader.close()
            mainHandler.post { onCaptured(bmp) }
        }

        val timeoutRunnable = Runnable {
            if (!delivered) {
                finishWith(lastBitmap)
                lastBitmap = null
            }
        }
        mainHandler.postDelayed(timeoutRunnable, 1500)

        reader.setOnImageAvailableListener({ ir ->
            if (delivered) return@setOnImageAvailableListener
            val image = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
            frameCount++
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width
                val full = Bitmap.createBitmap(
                    width + rowPadding / pixelStride,
                    height,
                    Bitmap.Config.ARGB_8888,
                )
                full.copyPixelsFromBuffer(buffer)
                val clean = Bitmap.createBitmap(full, 0, 0, width, height)
                full.recycle()

                // First 1-2 frames from MediaProjection are often blank/black on tablets
                if (isAllBlack(clean) && frameCount < 10) {
                    lastBitmap?.recycle()
                    lastBitmap = clean
                } else {
                    mainHandler.removeCallbacks(timeoutRunnable)
                    lastBitmap?.recycle()
                    lastBitmap = null
                    finishWith(clean)
                }
            } catch (_: Exception) {
                mainHandler.removeCallbacks(timeoutRunnable)
                lastBitmap?.recycle()
                lastBitmap = null
                finishWith(null)
            } finally {
                image.close()
            }
        }, mainHandler)

        virtualDisplay = projection.createVirtualDisplay(
            "SagentCapture",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler,
        )
    }

    private fun isAllBlack(bmp: Bitmap): Boolean {
        val stepX = (bmp.width / 12).coerceAtLeast(1)
        val stepY = (bmp.height / 12).coerceAtLeast(1)
        var y = stepY / 2
        while (y < bmp.height) {
            var x = stepX / 2
            while (x < bmp.width) {
                val px = bmp.getPixel(x, y)
                if ((px and 0x00FFFFFF) != 0) return false
                x += stepX
            }
            y += stepY
        }
        return true
    }

    private fun showCropOverlay(screenshot: Bitmap) {
        removeCropOverlay()

        val view = CropOverlayView(
            context = this,
            screenshot = screenshot,
            onRegionSelected = { rect ->
                removeCropOverlay()
                floatingButton?.visibility = View.VISIBLE
                cropAndSend(screenshot, rect)
            },
            onCancelled = {
                removeCropOverlay()
                screenshot.recycle()
                floatingButton?.visibility = View.VISIBLE
            },
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )

        cropView = view
        windowManager.addView(view, params)
    }

    private fun cropAndSend(screenshot: Bitmap, rect: Rect) {
        val cropped = Bitmap.createBitmap(
            screenshot,
            rect.left,
            rect.top,
            rect.width(),
            rect.height(),
        )
        screenshot.recycle()

        val baos = ByteArrayOutputStream()
        cropped.compress(Bitmap.CompressFormat.JPEG, 88, baos)
        cropped.recycle()
        val jpegBytes = baos.toByteArray()
        lastCroppedJpeg = jpegBytes
        sendCroppedWithMode(jpegBytes, activePromptKey)
    }

    private fun promptForMode(modeKey: String): String {
        val prefs = getSharedPreferences("sagent_prefs", Context.MODE_PRIVATE)
        val defaultExplain = prefs.getString(
            "default_prompt",
            "Explain what is shown in this screenshot clearly and concisely. If it is a problem or equation, solve it step by step.",
        )!!
        return when (modeKey) {
            "correct" -> "Check if my work/solution in this screenshot is correct. Point out any mistakes clearly, or confirm if it is completely right."
            "guide" -> "Don't tell me the final answer. Guide me step by step with hints and leading questions so I can solve it myself."
            else -> defaultExplain
        }
    }

    private fun sendCroppedWithMode(jpegBytes: ByteArray, modeKey: String) {
        activePromptKey = modeKey
        val prefs = getSharedPreferences("sagent_prefs", Context.MODE_PRIVATE)
        val serverUrl = prefs.getString("server_url", "http://192.168.1.100:8000")!!
        val courseId = prefs.getString("course_id", "")
        val prompt = promptForMode(modeKey)
        val modeLabel = when (modeKey) {
            "correct" -> "Correct?"
            "guide" -> "Guide me"
            else -> "Explain"
        }

        showAnswerCard("Thinking ($modeLabel)...", "Study Agent • $modeLabel")

        serviceScope.launch {
            val res = SagentClient.askWithScreenshot(
                baseUrl = serverUrl,
                jpegBytes = jpegBytes,
                question = prompt,
                courseId = courseId,
            )
            val header = if (res.ok && res.model.isNotBlank()) "$modeLabel • ${res.model}" else "Study Agent • $modeLabel"
            showAnswerCard(res.answer, header)
        }
    }

    private fun makeChipButton(label: String, selected: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(if (selected) Color.WHITE else Color.parseColor("#1E293B"))
            setPadding(24, 12, 24, 12)
            background = GradientDrawable().apply {
                setColor(if (selected) Color.parseColor("#2563EB") else Color.parseColor("#E2E8F0"))
                cornerRadius = 999f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(0, 0, 12, 0)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun showAnswerCard(text: String, title: String = "Study Agent") {
        removeAnswerCard()

        val dm = resources.displayMetrics
        val isLandscape = dm.widthPixels > dm.heightPixels
        val panelWidth = (dm.widthPixels * if (isLandscape) 0.42f else 0.80f).toInt()
        val panelHeight = (dm.heightPixels * 0.82f).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F8FAFC"))
                cornerRadius = 28f
                setStroke(3, Color.parseColor("#CBD5E1"))
            }
            elevation = 18f
        }

        val params = WindowManager.LayoutParams(
            panelWidth,
            panelHeight,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 16
            y = 72
        }

        // Draggable header bar
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, 0, 4, 10)
        }
        val titleView = TextView(this).apply {
            this.text = title
            textSize = 14f
            setTextColor(Color.parseColor("#0F172A"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val copyBtn = makeChipButton("Copy", false) {
            val cb = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cb.setPrimaryClip(ClipData.newPlainText("Sagent Answer", text))
            Toast.makeText(this@OverlayService, "Copied", Toast.LENGTH_SHORT).show()
        }
        val minBtn = makeChipButton("Hide", false) {
            minimizeAnswerCard()
        }
        val closeBtn = makeChipButton("✕", false) {
            removeAnswerCard()
        }
        headerRow.addView(titleView)
        headerRow.addView(copyBtn)
        headerRow.addView(minBtn)
        headerRow.addView(closeBtn)

        // Drag the side panel by its title
        var downX = 0f
        var downY = 0f
        var initX = 0
        var initY = 0
        titleView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    initX = params.x
                    initY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initX - (event.rawX - downX).toInt()
                    params.y = initY + (event.rawY - downY).toInt()
                    runCatching { windowManager.updateViewLayout(container, params) }
                    true
                }
                else -> false
            }
        }

        // Quick prompt preset row: Explain | Correct? | Guide me
        val promptRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 4, 0, 12)
        }
        promptRow.addView(makeChipButton("Explain", activePromptKey == "explain") {
            lastCroppedJpeg?.let { sendCroppedWithMode(it, "explain") }
        })
        promptRow.addView(makeChipButton("Correct?", activePromptKey == "correct") {
            lastCroppedJpeg?.let { sendCroppedWithMode(it, "correct") }
        })
        promptRow.addView(makeChipButton("Guide me", activePromptKey == "guide") {
            lastCroppedJpeg?.let { sendCroppedWithMode(it, "guide") }
        })

        val webView = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.builtInZoomControls = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            loadDataWithBaseURL(
                "https://cdn.jsdelivr.net/",
                buildMarkdownLatexHtml(text),
                "text/html",
                "utf-8",
                null,
            )
        }

        container.addView(headerRow)
        container.addView(promptRow)
        container.addView(webView)

        answerCard = container
        windowManager.addView(container, params)
    }

    private fun minimizeAnswerCard() {
        answerCard?.visibility = View.GONE
        if (minimizedTab != null) return

        val tab = TextView(this).apply {
            text = "◀ AI"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(28, 22, 24, 22)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F172A"))
                cornerRadii = floatArrayOf(32f, 32f, 0f, 0f, 0f, 0f, 32f, 32f)
                setStroke(2, Color.parseColor("#38BDF8"))
            }
            elevation = 14f
            setOnClickListener {
                restoreAnswerCard()
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            x = 0
            y = 0
        }
        minimizedTab = tab
        windowManager.addView(tab, params)
    }

    private fun restoreAnswerCard() {
        minimizedTab?.let {
            runCatching { windowManager.removeView(it) }
            minimizedTab = null
        }
        answerCard?.visibility = View.VISIBLE
    }

    private fun buildMarkdownLatexHtml(markdown: String): String {
        val escapedJson = JSONObject.quote(markdown)
        return """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <link rel="stylesheet" href="https://cdn.jsdelivr.net/npm/katex@0.16.11/dist/katex.min.css" />
              <script src="https://cdn.jsdelivr.net/npm/marked@12.0.2/marked.min.js"></script>
              <script src="https://cdn.jsdelivr.net/npm/katex@0.16.11/dist/katex.min.js"></script>
              <script src="https://cdn.jsdelivr.net/npm/katex@0.16.11/dist/contrib/auto-render.min.js"></script>
              <style>
                body {
                  margin: 10px 4px 16px 4px;
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Noto Sans SC", sans-serif;
                  font-size: 16px;
                  line-height: 1.65;
                  color: #1e293b;
                  background: transparent;
                  word-wrap: break-word;
                }
                h1, h2, h3 { color: #0f172a; margin-top: 14px; margin-bottom: 6px; }
                p { margin: 8px 0; }
                code {
                  background: #e2e8f0;
                  padding: 2px 5px;
                  border-radius: 5px;
                  font-size: 0.92em;
                }
                pre {
                  background: #0f172a;
                  color: #f8fafc;
                  padding: 12px;
                  border-radius: 10px;
                  overflow-x: auto;
                }
                pre code { background: transparent; color: inherit; padding: 0; }
                blockquote {
                  margin: 8px 0;
                  padding: 6px 12px;
                  border-left: 4px solid #3b82f6;
                  background: #eff6ff;
                  border-radius: 6px;
                }
                .katex-display { overflow-x: auto; overflow-y: hidden; padding: 4px 0; }
                table { border-collapse: collapse; width: 100%; margin: 10px 0; }
                th, td { border: 1px solid #cbd5e1; padding: 6px 8px; text-align: left; }
                th { background: #f1f5f9; }
              </style>
            </head>
            <body>
              <div id="content"></div>
              <script>
                (function() {
                  var raw = $escapedJson;
                  var el = document.getElementById("content");
                  // Protect math blocks from marked so backslashes/underscores survive intact
                  var mathStore = [];
                  function stash(m) {
                    var idx = mathStore.length;
                    mathStore.push(m);
                    return "%%MATH_BLOCK_" + idx + "%%";
                  }
                  var protectedText = raw
                    .replace(/\$\$[\s\S]*?\$\$/g, stash)
                    .replace(/\\\[[\s\S]*?\\\]/g, stash)
                    .replace(/\\\([\s\S]*?\\\)/g, stash)
                    .replace(/\$(?!\s)([^$\n]+?)(?<!\s)\$/g, stash);

                  if (window.marked) {
                    el.innerHTML = marked.parse(protectedText, { breaks: true });
                  } else {
                    el.textContent = raw;
                  }

                  el.innerHTML = el.innerHTML.replace(/%%MATH_BLOCK_(\d+)%%/g, function(_, i) {
                    return mathStore[Number(i)];
                  });

                  if (window.renderMathInElement) {
                    renderMathInElement(el, {
                      delimiters: [
                        { left: "$$", right: "$$", display: true },
                        { left: "\\[", right: "\\]", display: true },
                        { left: "\\(", right: "\\)", display: false },
                        { left: "$", right: "$", display: false }
                      ],
                      throwOnError: false
                    });
                  }
                })();
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    private fun removeCropOverlay() {
        cropView?.let {
            runCatching { windowManager.removeView(it) }
            cropView = null
        }
    }

    private fun removeAnswerCard() {
        minimizedTab?.let {
            runCatching { windowManager.removeView(it) }
            minimizedTab = null
        }
        answerCard?.let {
            runCatching { windowManager.removeView(it) }
            answerCard = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        removeCropOverlay()
        removeAnswerCard()
        floatingButton?.let {
            runCatching { windowManager.removeView(it) }
            floatingButton = null
        }
        mediaProjection?.stop()
        mediaProjection = null
    }
}
