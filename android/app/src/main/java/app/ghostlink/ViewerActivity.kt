package app.ghostlink

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import org.webrtc.*
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/** Shows the other phone's screen and sends taps / swipes / Back / Home to it. */
class ViewerActivity : Activity() {
    private lateinit var renderer: SurfaceViewRenderer
    private lateinit var info: TextView
    private var sig: Signaling? = null
    private var pc: PeerConnection? = null
    private var dc: DataChannel? = null
    private var ice: IceBuffer? = null
    @Volatile private var videoW = 0
    @Volatile private var videoH = 0
    private var downX = 0f
    private var downY = 0f
    private var downT = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val code = intent.getStringExtra("code") ?: ""

        renderer = SurfaceViewRenderer(this)
        renderer.init(Rtc.eglBase.eglBaseContext, object : RendererCommon.RendererEvents {
            override fun onFirstFrameRendered() { runOnUiThread { info.visibility = View.GONE } }
            override fun onFrameResolutionChanged(w: Int, h: Int, rotation: Int) { videoW = w; videoH = h }
        })
        renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        renderer.setEnableHardwareScaler(true)
        renderer.setOnTouchListener { _, ev -> onTouch(ev); true }

        info = TextView(this).apply { text = "Connecting..."; setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.BLACK)
            listOf("BACK" to "back", "HOME" to "home", "RECENTS" to "recents", "CLOSE" to "").forEach { (label, cmd) ->
                addView(Button(context).apply {
                    text = label; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#1c1c1c"))
                    setOnClickListener { if (cmd.isEmpty()) finish() else sendJson(JSONObject().put("t", cmd)) }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 4, 4, 4) })
            }
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        val stage = FrameLayout(this)
        stage.addView(renderer, FrameLayout.LayoutParams(-1, -1))
        stage.addView(info, FrameLayout.LayoutParams(-1, -1))
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bar, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)

        Thread { try { connect(code) } catch (e: Exception) { runOnUiThread { info.text = "Could not connect: ${e.message}" } } }.start()
    }

    private fun connect(code: String) {
        val s = Signaling(getSharedPreferences("ghostlink", MODE_PRIVATE).getString("server", "") ?: "")
        sig = s
        val iceServers = s.iceServers()
        s.join(code)
        val f = Rtc.factory(this)
        val connection = f.createPeerConnection(Rtc.config(iceServers), object : PcAdapter() {
            override fun onIceCandidate(c: IceCandidate?) { if (c != null) s.send(Rtc.iceJson(c)) }
            override fun onDataChannel(ch: DataChannel?) { dc = ch }
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                (receiver?.track() as? VideoTrack)?.addSink(renderer)
            }
            override fun onIceConnectionChange(st: PeerConnection.IceConnectionState?) {
                when (st) {
                    PeerConnection.IceConnectionState.FAILED -> runOnUiThread { info.visibility = View.VISIBLE; info.text = "Connection failed (a TURN relay may be needed)" }
                    PeerConnection.IceConnectionState.DISCONNECTED -> runOnUiThread { info.visibility = View.VISIBLE; info.text = "Connection lost..." }
                    else -> {}
                }
            }
        }) ?: throw IllegalStateException("WebRTC could not start")
        pc = connection
        ice = IceBuffer { pc }

        s.onMessage = { m ->
            when (m.optString("type")) {
                "offer" -> connection.setRemoteDescription(object : SdpAdapter() {
                    override fun onSetSuccess() {
                        ice?.remoteSet()
                        connection.createAnswer(object : SdpAdapter() {
                            override fun onCreateSuccess(sdp: SessionDescription?) {
                                if (sdp == null) return
                                connection.setLocalDescription(SdpAdapter(), sdp)
                                s.send(JSONObject().put("type", "answer").put("sdp", sdp.description))
                            }
                        }, MediaConstraints())
                    }
                }, SessionDescription(SessionDescription.Type.OFFER, m.getString("sdp")))
                "ice" -> ice?.add(Rtc.iceFrom(m))
                "bye" -> runOnUiThread { info.visibility = View.VISIBLE; info.text = "The other phone stopped sharing" }
            }
        }
        s.startPolling()
        runOnUiThread { info.text = "Waiting for the other phone's screen..." }
    }

    private fun sendJson(o: JSONObject) {
        val ch = dc ?: return
        ch.send(DataChannel.Buffer(ByteBuffer.wrap(o.toString().toByteArray()), false))
    }

    /** View pixel -> 0..1 position inside the video (the picture is letter-boxed in the view). */
    private fun norm(x: Float, y: Float): Pair<Double, Double>? {
        if (videoW == 0 || videoH == 0) return null
        val vw = renderer.width.toFloat()
        val vh = renderer.height.toFloat()
        val sc = min(vw / videoW, vh / videoH)
        val dw = videoW * sc
        val dh = videoH * sc
        val nx = (x - (vw - dw) / 2f) / dw
        val ny = (y - (vh - dh) / 2f) / dh
        if (nx < 0f || nx > 1f || ny < 0f || ny > 1f) return null
        return nx.toDouble() to ny.toDouble()
    }

    private fun onTouch(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; downT = ev.eventTime }
            MotionEvent.ACTION_UP -> {
                val a = norm(downX, downY) ?: return
                val dt = ev.eventTime - downT
                val dist = hypot(ev.x - downX, ev.y - downY)
                if (dist < 24f * resources.displayMetrics.density) {
                    sendJson(JSONObject().put("t", if (dt > 500) "long" else "tap").put("x", a.first).put("y", a.second))
                } else {
                    val b = norm(ev.x, ev.y) ?: return
                    sendJson(JSONObject().put("t", "swipe").put("x1", a.first).put("y1", a.second)
                        .put("x2", b.first).put("y2", b.second).put("ms", dt.coerceIn(80, 1500)))
                }
            }
        }
    }

    override fun onDestroy() {
        try { sig?.close() } catch (_: Exception) { }
        try { dc?.close() } catch (_: Exception) { }
        try { pc?.close() } catch (_: Exception) { }
        try { renderer.release() } catch (_: Exception) { }
        super.onDestroy()
    }
}
