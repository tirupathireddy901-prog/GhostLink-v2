package app.ghostlink

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var server: EditText
    private lateinit var codeInput: EditText
    private lateinit var status: TextView
    private lateinit var code: TextView
    private lateinit var deviceStatus: TextView
    private lateinit var deviceList: TextView
    @Volatile private var directoryRunning = false
    private var directoryThread: Thread? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(text: String, size: Float = 14f, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun button(text: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        this.text = text; isAllCaps = true
        setTextColor(if (primary) Color.BLACK else Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (primary) Color.WHITE else Color.parseColor("#1c1c1c"))
        }
        setOnClickListener { onClick() }
    }

    private fun field(hint: String) = EditText(this).apply {
        this.hint = hint; setHintTextColor(Color.GRAY); setTextColor(Color.WHITE)
        background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(Color.parseColor("#101010")); setStroke(dp(1), Color.parseColor("#2c2c2c")) }
        setPadding(dp(12), dp(10), dp(12), dp(10)); setSingleLine()
    }

    private fun card(vararg views: android.view.View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(Color.parseColor("#121212")); setStroke(dp(1), Color.parseColor("#232323")) }
        setPadding(dp(16), dp(14), dp(16), dp(16))
        views.forEach { addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("ghostlink", Context.MODE_PRIVATE)

        server = field("https://your-server.example.com").apply { setText(prefs.getString("server", "")); inputType = InputType.TYPE_TEXT_VARIATION_URI }
        codeInput = field("Code of the other phone").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS }
        status = label("Not sharing", 13f, Color.parseColor("#9a9a9a"))
        deviceStatus = label("Device dashboard: waiting for registration", 12f, Color.parseColor("#8a8a8a"))
        deviceList = label("No devices loaded yet", 14f, Color.WHITE)
        code = label("", 30f, Color.WHITE, true).apply { gravity = Gravity.CENTER }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(24))
            addView(label("GhostLink", 26f, Color.WHITE, true))
            addView(label("See and control a phone over the internet", 13f, Color.parseColor("#8a8a8a")))
            addView(deviceStatus, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(card(label("MY DEVICES", 11f, Color.parseColor("#8a8a8a"), true), deviceList, button("Refresh devices", false) { refreshDeviceList() }), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(card(label("SERVER", 11f, Color.parseColor("#8a8a8a"), true), server), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
            addView(card(
                label("SHARE THIS PHONE", 11f, Color.parseColor("#8a8a8a"), true),
                button("1. Allow remote touch (Accessibility)", false) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                button("2. Start sharing", true) { startSharing() },
                code, status,
                button("Stop sharing", false) { startService(Intent(this@MainActivity, HostService::class.java).setAction(HostService.ACTION_STOP)) }
            ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(card(
                label("VIEW ANOTHER PHONE", 11f, Color.parseColor("#8a8a8a"), true),
                codeInput,
                button("Open", true) { openViewer() }
            ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(label("Only share with people you trust. Sharing shows a permanent notification and you can stop it any time.", 11f, Color.parseColor("#6f6f6f")),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(col, ViewGroup.LayoutParams(-1, -2)) })

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun saveServer(): Boolean {
        val s = server.text.toString().trim()
        if (!s.startsWith("https://")) { status.text = "Enter your server address starting with https://"; return false }
        getSharedPreferences("ghostlink", Context.MODE_PRIVATE).edit().putString("server", s).apply()
        return true
    }

    private fun startSharing() {
        if (!saveServer()) return
        val pm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION") startActivityForResult(pm.createScreenCaptureIntent(), 100)
    }

    private fun openViewer() {
        if (!saveServer()) return
        val c = codeInput.text.toString().trim()
        if (c.length < 6) { status.text = "Type the code shown on the other phone"; return }
        startActivity(Intent(this, ViewerActivity::class.java).putExtra("code", c))
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 100 && resultCode == RESULT_OK && data != null) {
            startForegroundService(Intent(this, HostService::class.java).putExtra(HostService.EXTRA_DATA, data))
        } else if (requestCode == 100) {
            status.text = "Screen sharing was not allowed"
        }
    }

    override fun onResume() {
        super.onResume()
        startDeviceHeartbeat()
        HostService.listener = { text -> runOnUiThread { show(text) } }
        show(HostService.status)
    }

    override fun onPause() {
        directoryRunning = false
        directoryThread?.interrupt()
        directoryThread = null
        HostService.listener = null
        super.onPause()
    }

    private fun startDeviceHeartbeat() {
        if (directoryRunning) return
        val base = getSharedPreferences("ghostlink", Context.MODE_PRIVATE).getString("server", "") ?: ""
        if (!base.startsWith("https://")) {
            deviceStatus.text = "Set the Render server address to register this phone"
            return
        }
        directoryRunning = true
        directoryThread = Thread {
            while (directoryRunning) {
                try {
                    val name = DeviceRegistry.heartbeat(this, base)
                    runOnUiThread { deviceStatus.text = "$name • dashboard presence active"; refreshDeviceList() }
                } catch (e: Exception) {
                    runOnUiThread { deviceStatus.text = "Dashboard registration waiting for server" }
                }
                try { Thread.sleep(30000) } catch (_: InterruptedException) { break }
            }
            directoryRunning = false
        }.apply { name = "GhostLink-device-heartbeat"; start() }
    }

    private fun refreshDeviceList() {
        val base = getSharedPreferences("ghostlink", Context.MODE_PRIVATE).getString("server", "") ?: ""
        if (!base.startsWith("https://")) { deviceList.text = "Set the HTTPS server address first."; return }
        Thread {
            try {
                val result = DeviceRegistry.listDevices(base)
                runOnUiThread { deviceList.text = result }
            } catch (e: Exception) {
                runOnUiThread { deviceList.text = "Could not load devices. Check the server connection." }
            }
        }.start()
    }

    private fun show(text: String) {
        status.text = text
        code.text = HostService.code.chunked(3).joinToString(" ")
    }
}
