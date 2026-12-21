package yuri.me.share
import android.content.Context
import android.util.Base64
import org.webrtc.*
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.*
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// Introduces the two phones via ntfy.sh. Messages are encrypted with the session code.
class Signal(code: String) {
  private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
  private val topic = "yurime" + hash("t$code").take(16).joinToString("") { "%02x".format(it) }
  private val key = SecretKeySpec(hash("k$code"), "AES")
  @Volatile private var closed = false
  private var conn: HttpURLConnection? = null

  private fun cipher(mode: Int, iv: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(128, iv)) }

  fun send(msg: String) = Thread {
    try {
      val zip = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(msg.toByteArray()) } }.toByteArray()
      val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
      val body = Base64.encode(iv + cipher(1, iv).doFinal(zip), Base64.NO_WRAP)
      val c = URL("https://ntfy.sh/$topic").openConnection() as HttpURLConnection
      c.doOutput = true; c.outputStream.use { it.write(body) }; c.responseCode
    } catch (_: Exception) {}
  }.start()

  fun listen(onMsg: (String) -> Unit) = Thread {
    val seen = HashSet<String>()
    while (!closed) try {
      conn = URL("https://ntfy.sh/$topic/json?since=60s").openConnection() as HttpURLConnection
      conn!!.inputStream.bufferedReader().forEachLine { line ->
        val j = org.json.JSONObject(line)
        if (!closed && j.optString("event") == "message" && seen.add(j.getString("id"))) try {
          val d = Base64.decode(j.getString("message"), 0)
          val zip = cipher(2, d.copyOf(12)).doFinal(d.copyOfRange(12, d.size))
          onMsg(GZIPInputStream(zip.inputStream()).bufferedReader().readText())
        } catch (_: Exception) {}
      }
    } catch (_: Exception) { if (!closed) Thread.sleep(2000) }
  }.start()

  fun close() { closed = true; Thread { conn?.disconnect() }.start() }
}

fun rtcFactory(c: Context, egl: EglBase): PeerConnectionFactory {
  PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(c.applicationContext).createInitializationOptions())
  return PeerConnectionFactory.builder()
    .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
    .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext)).createPeerConnectionFactory()
}

fun Context.rtcConfig(): PeerConnection.RTCConfiguration {
  val ice = mutableListOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
  val url = getString(R.string.turn_url)
  if (url.isNotEmpty()) ice += PeerConnection.IceServer.builder(url)
    .setUsername(getString(R.string.turn_user)).setPassword(getString(R.string.turn_pass)).createIceServer()
  return PeerConnection.RTCConfiguration(ice).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }
}

open class Obs(private val gathered: () -> Unit, private val lost: () -> Unit) : PeerConnection.Observer {
  private val main = android.os.Handler(android.os.Looper.getMainLooper())
  private val drop = Runnable { lost() }
  override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {
    main.removeCallbacks(drop)
    if (s == PeerConnection.IceConnectionState.DISCONNECTED) main.postDelayed(drop, 15000)
    if (s == PeerConnection.IceConnectionState.FAILED) main.post(drop)
  }
  override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) { if (s == PeerConnection.IceGatheringState.COMPLETE) gathered() }
  override fun onSignalingChange(s: PeerConnection.SignalingState) {}
  override fun onIceConnectionReceivingChange(b: Boolean) {}
  override fun onIceCandidate(c: IceCandidate) {}
  override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
  override fun onAddStream(s: MediaStream) {}
  override fun onRemoveStream(s: MediaStream) {}
  override fun onDataChannel(d: DataChannel) {}
  override fun onRenegotiationNeeded() {}
  override fun onAddTrack(r: RtpReceiver, s: Array<out MediaStream>) {}
}

open class Sdp(private val made: (SessionDescription) -> Unit = {}, private val set: () -> Unit = {}) : SdpObserver {
  override fun onCreateSuccess(d: SessionDescription) = made(d)
  override fun onSetSuccess() = set()
  override fun onCreateFailure(e: String?) {}
  override fun onSetFailure(e: String?) {}
}
