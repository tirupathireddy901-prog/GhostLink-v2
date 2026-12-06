package app.ghostlink

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject

/**
 * Performs the taps / swipes / Back / Home that the viewer sends. Android only allows this through an
 * accessibility service, so the user has to switch it on once (Settings > Accessibility > GhostLink).
 */
class GhostLinkControl : AccessibilityService() {
    companion object {
        @Volatile var instance: GhostLinkControl? = null
    }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private fun screenSize(): Pair<Float, Float> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width().toFloat() to b.height().toFloat()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels.toFloat() to m.heightPixels.toFloat()
        }
    }

    private fun stroke(path: Path, ms: Long) {
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms.coerceAtLeast(1)))
            .build()
        dispatchGesture(g, null, null)
    }

    /** m.x / m.y are 0..1 fractions of the screen, so the viewer's size does not matter. */
    fun handle(m: JSONObject) {
        val (w, h) = screenSize()
        fun fraction(key: String): Float? {
            if (!m.has(key) || m.isNull(key)) return null
            val v = m.optDouble(key, Double.NaN)
            return if (v.isFinite() && v in 0.0..1.0) v.toFloat() else null
        }
        when (m.optString("t")) {
            "tap", "long" -> {
                val x = fraction("x") ?: return
                val y = fraction("y") ?: return
                stroke(Path().apply { moveTo(x * w, y * h) }, if (m.optString("t") == "long") 700 else 60)
            }
            "swipe" -> {
                val x1 = fraction("x1") ?: return
                val y1 = fraction("y1") ?: return
                val x2 = fraction("x2") ?: return
                val y2 = fraction("y2") ?: return
                stroke(Path().apply { moveTo(x1 * w, y1 * h); lineTo(x2 * w, y2 * h) }, m.optLong("ms", 300).coerceIn(60, 2000))
            }
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        }
    }
}
