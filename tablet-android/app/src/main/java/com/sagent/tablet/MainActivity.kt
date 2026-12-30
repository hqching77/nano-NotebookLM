package com.sagent.tablet

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText
    private lateinit var courseInput: EditText
    private lateinit var promptInput: EditText
    private lateinit var statusText: TextView

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            savePrefs()
            val svcIntent = Intent(this, OverlayService::class.java).apply {
                putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(OverlayService.EXTRA_RESULT_DATA, result.data)
            }
            startForegroundService(svcIntent)
            Toast.makeText(this, "Floating Ask AI started!", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, "Screen capture permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("sagent_prefs", Context.MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }

        val title = TextView(this).apply {
            text = "Sagent Tablet Interface"
            textSize = 24f
            setTextColor(Color.parseColor("#0F172A"))
        }

        val subtitle = TextView(this).apply {
            text = "Connect to your PC-hosted Study Agent, then tap the floating Ask AI button over any app to select an area and ask."
            textSize = 14f
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, 12, 0, 32)
        }

        urlInput = EditText(this).apply {
            hint = "PC sagent URL (e.g. http://192.168.1.100:8000)"
            setText(prefs.getString("server_url", "http://192.168.1.100:8000"))
        }

        courseInput = EditText(this).apply {
            hint = "Optional Course ID (e.g. linear_algebra)"
            setText(prefs.getString("course_id", ""))
        }

        promptInput = EditText(this).apply {
            hint = "Default prompt for screenshots"
            setText(
                prefs.getString(
                    "default_prompt",
                    "Explain what is shown in this screenshot clearly and concisely. If it is a problem or equation, solve it step by step.",
                ),
            )
        }

        statusText = TextView(this).apply {
            text = "Status: Not tested"
            setPadding(0, 16, 0, 24)
        }

        val testBtn = Button(this).apply {
            text = "1. Test Connection to PC"
            setOnClickListener {
                savePrefs()
                statusText.text = "Testing..."
                lifecycleScope.launch {
                    val (ok, msg) = SagentClient.checkHealth(urlInput.text.toString().trim())
                    statusText.text = if (ok) "Connected: $msg" else "Error: $msg"
                }
            }
        }

        val startBtn = Button(this).apply {
            text = "2. Start Floating 'Ask AI' Button"
            setOnClickListener {
                savePrefs()
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(
                        this@MainActivity,
                        "Please allow 'Display over other apps' first",
                        Toast.LENGTH_LONG,
                    ).show()
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName"),
                    )
                    startActivity(intent)
                    return@setOnClickListener
                }
                val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(mgr.createScreenCaptureIntent())
            }
        }

        val stopBtn = Button(this).apply {
            text = "Stop Floating Button"
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java))
                Toast.makeText(this@MainActivity, "Stopped", Toast.LENGTH_SHORT).show()
            }
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(urlInput)
        root.addView(courseInput)
        root.addView(promptInput)
        root.addView(statusText)
        root.addView(testBtn)
        root.addView(startBtn)
        root.addView(stopBtn)

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private fun savePrefs() {
        getSharedPreferences("sagent_prefs", Context.MODE_PRIVATE).edit()
            .putString("server_url", urlInput.text.toString().trim())
            .putString("course_id", courseInput.text.toString().trim())
            .putString("default_prompt", promptInput.text.toString().trim())
            .apply()
    }
}
