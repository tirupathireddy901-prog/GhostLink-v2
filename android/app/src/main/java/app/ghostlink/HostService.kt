package app.ghostlink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import org.json.JSONObject
import org.webrtc.*
import java.nio.charset.StandardCharsets
import kotlin.math.max
import kotlin.math.min

/** Shares THIS phone: captures the screen, streams it with WebRTC and applies the viewer's touches. */
class HostService : Service() {
    companion object {
        const val EXTRA_DATA = "projection_data"
        const val ACTION_STOP = "app.ghostlink.STOP"
        @Volatile var code = ""
        @Volatile var status = "Not sharing"
        @Volatile var listener: ((String) -> Unit)? = null
        fun report(text: String) { status = text; listener?.invoke(text) }
    }

    private var sig: Signaling? = null
    private var pc: PeerConnection? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var helper: SurfaceTextureHelper? = null
    private var source: VideoSource? = null
    private var dc: DataChannel? = null
    private var ice: IceBuffer? = null
    @Volatile private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { shutdown(); stopSelf(); return START_NOT_STICKY }
        startAsForeground()
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        stopped = false
        Thread {
            try { begin(data) } catch (e: Exception) { report("Could not start: ${e.message}"); shutdown(); stopSelf() }
        }.start()
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("share", "Screen sharing", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 1, Intent(this, HostService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "share")
            .setContentTitle("GhostLink is sharing this screen")
            .setContentText("Tap to open. Use STOP to end sharing.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "STOP", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    private fun realSize(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }

    private fun begin(data: Intent) {
        report("Connecting to the server...")
        val s = Signaling(getSharedPreferences("ghostlink", MODE_PRIVATE).getString("server", "") ?: "")
        sig = s
        val iceServers = s.iceServers()
        s.createRoom()
        code = s.code

        val f = Rtc.factory(this)
        val connection = f.createPeerConnection(Rtc.config(iceServers), object : PcAdapter() {
            override fun onIceCandidate(c: IceCandidate?) { if (c != null) s.send(Rtc.iceJson(c)) }
            override fun onIceConnectionChange(st: PeerConnection.IceConnectionState?) {
                when (st) {
                    PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED ->
                        report("Connected - the other phone can see this screen")
                    PeerConnection.IceConnectionState.DISCONNECTED -> report("Connection lost, waiting...")
                    PeerConnection.IceConnectionState.FAILED -> report("Connection failed (a TURN relay may be needed)")
                    else -> {}
                }
            }
        }) ?: throw IllegalStateException("WebRTC could not start")
        pc = connection
        ice = IceBuffer { pc }

        // screen capture, max 1280 px on the long side
        val (w, h) = realSize()
        val scale = min(1f, 1280f / max(w, h))
        val cw = (w * scale).toInt() and 1.inv()
        val ch = (h * scale).toInt() and 1.inv()
        val src = f.createVideoSource(true)
        source = src
        val th = SurfaceTextureHelper.create("capture", Rtc.eglBase.eglBaseContext)
        helper = th
        val cap = ScreenCapturerAndroid(data, object : MediaProjection.Callback() {
            override fun onStop() { report("Screen sharing was stopped"); shutdown(); stopSelf() }
        })
        capturer = cap
        cap.initialize(th, this, src.capturerObserver)
        cap.startCapture(cw, ch, 30)
        connection.addTrack(f.createVideoTrack("screen", src), listOf("ghostlink"))

        // channel the viewer uses to send taps / swipes
        val channel = connection.createDataChannel("control", DataChannel.Init())
        dc = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(p0: Long) {}
            override fun onStateChange() {}
            override fun onMessage(b: DataChannel.Buffer) {
                val bytes = ByteArray(b.data.remaining()).also { b.data.get(it) }
                try {
                    val m = JSONObject(String(bytes, StandardCharsets.UTF_8))
                    val svc = GhostLinkControl.instance
                    if (svc == null) report("Remote control is OFF - enable GhostLink in Accessibility settings")
                    else svc.handle(m)
                } catch (_: Exception) { }
            }
        })

        s.onMessage = { m ->
            when (m.optString("type")) {
                "peer-joined" -> { report("Viewer joined, connecting..."); makeOffer(connection, s) }
                "answer" -> connection.setRemoteDescription(object : SdpAdapter() {
                    override fun onSetSuccess() { ice?.remoteSet(); limitBitrate(connection) }
                }, SessionDescription(SessionDescription.Type.ANSWER, m.getString("sdp")))
                "ice" -> ice?.add(Rtc.iceFrom(m))
                "bye" -> { report("Viewer left. Start sharing again for a new session."); shutdown(); stopSelf() }
            }
        }
        s.startPolling()
        report("Waiting for the other phone. Code: ${s.code}")
    }

    private fun makeOffer(connection: PeerConnection, s: Signaling) {
        connection.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                if (sdp == null) return
                connection.setLocalDescription(SdpAdapter(), sdp)
                s.send(JSONObject().put("type", "offer").put("sdp", sdp.description))
            }
        }, MediaConstraints())
    }

    private fun limitBitrate(connection: PeerConnection) {
        try {
            val sender = connection.senders.firstOrNull { it.track()?.kind() == "video" } ?: return
            val p = sender.parameters
            p.encodings.forEach { it.maxBitrateBps = 3_000_000; it.maxFramerate = 30 }
            sender.parameters = p
        } catch (_: Exception) { }
    }

    @Synchronized
    private fun shutdown() {
        if (stopped) return
        stopped = true
        try { sig?.close() } catch (_: Exception) { }
        try { capturer?.stopCapture() } catch (_: Exception) { }
        try { capturer?.dispose() } catch (_: Exception) { }
        try { dc?.close() } catch (_: Exception) { }
        try { pc?.close() } catch (_: Exception) { }
        try { helper?.dispose() } catch (_: Exception) { }
        try { source?.dispose() } catch (_: Exception) { }
        sig = null; pc = null; capturer = null; helper = null; source = null; dc = null
        code = ""
        if (!status.startsWith("Could not") && !status.contains("Viewer left")) report("Not sharing")
    }

    override fun onDestroy() { shutdown(); super.onDestroy() }
}
