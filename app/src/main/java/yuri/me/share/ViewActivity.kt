package yuri.me.share
import android.app.Activity
import android.os.Bundle
import android.view.*
import android.widget.*
import org.webrtc.*
import java.nio.ByteBuffer

class ViewActivity : Activity() {
  private val egl by lazy { EglBase.create() }
  private var peer: PeerConnection? = null
  private var channel: DataChannel? = null
  private var signal: Signal? = null
  private lateinit var video: SurfaceViewRenderer
  private var shown = false

  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    val root = FrameLayout(this).apply { setBackgroundColor(NOIR) }
    video = SurfaceViewRenderer(this)
    root.addView(video, FrameLayout.LayoutParams(-1, -1, 17))
    video.init(egl.eglBaseContext, object : RendererCommon.RendererEvents {
      override fun onFirstFrameRendered() { shown = true }
      override fun onFrameResolutionChanged(w: Int, h: Int, r: Int) {
        runOnUiThread {
          val vw = if (r % 180 == 0) w else h; val vh = if (r % 180 == 0) h else w
          val k = minOf(root.width.toFloat() / vw, root.height.toFloat() / vh)
          video.layoutParams = FrameLayout.LayoutParams((vw * k).toInt(), (vh * k).toInt(), 17)
        }
      }
    })
    video.setOnTouchListener { v, e ->
      val type = when (e.actionMasked) { 0 -> 0; 2 -> 1; 1, 3 -> 2; else -> -1 }
      if (type >= 0) send(type, e.x / v.width, e.y / v.height)
      true
    }
    screen = root
    addTools(root)
    setContentView(root)
    connect()
    Toast.makeText(this, "Connecting…", 0).show()
    root.postDelayed({ if (!shown) end("Couldn't connect. Check the code or add a TURN relay.") }, 30000)
  }

  private lateinit var screen: FrameLayout
  private var chat: View? = null

  private fun popUp(s: String) {
    val b = bubble(s)
    screen.addView(b, FrameLayout.LayoutParams(-2, -2, 85).apply { setMargins(0, 0, dp(12), dp(24)) })
    b.floatAway { screen.removeView(b) }
  }

  private fun toggleChat() {
    val open = chat
    if (open != null) { screen.removeView(open); chat = null; return }
    val p = Chat.panel(this).apply { setBackgroundColor(NOIR) }
    screen.addView(p, FrameLayout.LayoutParams(-1, screen.height * 3 / 5, 80)); chat = p
  }

  private fun end(why: String) { if (!isFinishing) { Toast.makeText(this, why, 1).show(); finish() } }

  private fun connect() {
    val sig = Signal(intent.getStringExtra("code") ?: ""); signal = sig
    var sent = false
    fun publish() = runOnUiThread { val d = peer?.localDescription; if (!sent && d != null) { sent = true; sig.send("a" + d.description) } }
    val pc = rtcFactory(this, egl).createPeerConnection(rtcConfig(), object : Obs({ publish() }, { end("Session ended") }) {
      override fun onAddTrack(r: RtpReceiver, s: Array<out MediaStream>) { (r.track() as? VideoTrack)?.addSink(video) }
      override fun onDataChannel(d: DataChannel) {
        channel = d
        runOnUiThread { Chat.send = { d.send(DataChannel.Buffer(chatPacket(it), true)) } }
        d.registerObserver(object : DataChannel.Observer {
          override fun onBufferedAmountChange(l: Long) {}
          override fun onStateChange() { if (d.state() == DataChannel.State.CLOSED) runOnUiThread { end("Session ended") } }
          override fun onMessage(b: DataChannel.Buffer) {
            val data = b.data
            if (data.get().toInt() != 7) return
            val s = Charsets.UTF_8.decode(data).toString()
            runOnUiThread { Chat.receive(s) { popUp(it) } }
          }
        })
      }
    })!!
    peer = pc
    sig.listen { msg -> runOnUiThread {
      if (!isDestroyed && msg.startsWith("o") && pc.remoteDescription == null) {
        pc.setRemoteDescription(Sdp(set = {
          pc.createAnswer(Sdp(made = { pc.setLocalDescription(Sdp(), it); video.postDelayed({ publish() }, 4000) }), MediaConstraints())
        }), SessionDescription(SessionDescription.Type.OFFER, msg.drop(1)))
      }
    } }
    sig.send("hi")
  }

  private fun addTools(root: FrameLayout) {
    val menu = LinearLayout(this).apply { orientation = 1; visibility = View.GONE }
    listOf("Screenshot" to 6, "Back" to 3, "Home" to 4, "Recents" to 5, "Rotate screen" to 8).forEach { (n, t) -> menu.addView(pill(n, 0xEE1A1018.toInt()) { send(t, 0f, 0f) }) }
    menu.addView(pill("Chat", 0xEE1A1018.toInt()) { toggleChat() })
    menu.addView(pill("End session") { finish() })
    val box = LinearLayout(this).apply { orientation = 1 }
    val bubble = pill("Tools") { menu.visibility = if (menu.visibility == View.GONE) View.VISIBLE else View.GONE }
    var dx = 0f; var dy = 0f; var moved = false
    bubble.setOnTouchListener { v, e ->
      if (e.actionMasked == 0) { dx = box.x - e.rawX; dy = box.y - e.rawY; moved = false }
      else if (e.actionMasked == 2 && (moved || Math.hypot((e.rawX + dx - box.x).toDouble(), (e.rawY + dy - box.y).toDouble()) > dp(8))) {
        moved = true; box.x = e.rawX + dx; box.y = e.rawY + dy
      } else if (e.actionMasked == 1 && !moved) v.performClick()
      true
    }
    box.addView(bubble); box.addView(menu)
    root.addView(box, FrameLayout.LayoutParams(-2, -2))
  }

  private fun send(t: Int, x: Float, y: Float) {
    val b = ByteBuffer.allocate(9).put(t.toByte()).putFloat(x).putFloat(y); b.flip()
    channel?.takeIf { it.state() == DataChannel.State.OPEN }?.send(DataChannel.Buffer(b, true))
  }

  override fun onDestroy() {
    Chat.clear(); signal?.close(); channel?.unregisterObserver(); channel?.close(); peer?.dispose(); video.release()
    super.onDestroy()
  }
}
