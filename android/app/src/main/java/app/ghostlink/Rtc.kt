package app.ghostlink

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.*

/** Shared WebRTC setup used by both the host (screen owner) and the viewer. */
object Rtc {
    val eglBase: EglBase by lazy { EglBase.create() }
    private var factory: PeerConnectionFactory? = null

    @Synchronized
    fun factory(ctx: Context): PeerConnectionFactory {
        factory?.let { return it }
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext).createInitializationOptions()
        )
        val f = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
        factory = f
        return f
    }

    fun config(ice: JSONArray): PeerConnection.RTCConfiguration {
        val servers = ArrayList<PeerConnection.IceServer>()
        for (i in 0 until ice.length()) {
            val o = ice.getJSONObject(i)
            val urls = o.get("urls")
            val list = if (urls is JSONArray) (0 until urls.length()).map { urls.getString(it) } else listOf(urls.toString())
            val b = PeerConnection.IceServer.builder(list)
            if (o.has("username")) b.setUsername(o.getString("username"))
            if (o.has("credential")) b.setPassword(o.getString("credential"))
            servers.add(b.createIceServer())
        }
        return PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
    }

    fun iceJson(c: IceCandidate): JSONObject = JSONObject()
        .put("type", "ice").put("candidate", c.sdp).put("sdpMid", c.sdpMid).put("sdpMLineIndex", c.sdpMLineIndex)

    fun iceFrom(m: JSONObject) = IceCandidate(m.optString("sdpMid"), m.optInt("sdpMLineIndex"), m.getString("candidate"))
}

/** ICE candidates can arrive before the remote description is set; hold them until it is. */
class IceBuffer(private val pc: () -> PeerConnection?) {
    private val pending = ArrayList<IceCandidate>()
    private var ready = false

    @Synchronized fun add(c: IceCandidate) { if (ready) pc()?.addIceCandidate(c) else pending.add(c) }
    @Synchronized fun remoteSet() { ready = true; pending.forEach { pc()?.addIceCandidate(it) }; pending.clear() }
}

open class SdpAdapter : SdpObserver {
    override fun onCreateSuccess(p0: SessionDescription?) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(p0: String?) {}
    override fun onSetFailure(p0: String?) {}
}

open class PcAdapter : PeerConnection.Observer {
    override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
    override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {}
    override fun onIceConnectionReceivingChange(p0: Boolean) {}
    override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
    override fun onIceCandidate(p0: IceCandidate?) {}
    override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
    override fun onAddStream(p0: MediaStream?) {}
    override fun onRemoveStream(p0: MediaStream?) {}
    override fun onDataChannel(p0: DataChannel?) {}
    override fun onRenegotiationNeeded() {}
}
