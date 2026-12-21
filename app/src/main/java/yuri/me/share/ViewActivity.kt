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
  private var full = true
  private var doodling: View? = null
  private var vw = 0
  private var vh = 0

  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    val root = FrameLayout(this).apply { setBackgroundColor(NOIR) }
    video = SurfaceViewRenderer(this)
    root.addView(video, FrameLayout.LayoutParams(-1, -1, 17))
    video.init(egl.eglBaseContext, object : RendererCommon.RendererEvents {
      override fun onFirstFrameRendered() { shown = true }
      override fun onFrameResolutionChanged(w: Int, h: Int, r: Int) {
        runOnUiThread {
          vw = if (r % 180 == 0) w else h; vh = if (r % 180 == 0) h else w; fit()
        }
      }
    })
    root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> root.post { fit() } }
    video.setOnTouchListener { v, e ->
      val type = when (e.actionMasked) { 0 -> 0; 2 -> 1; 1, 3 -> 2; else -> -1 }
      val x = e.x / v.width; val y = e.y / v.height
      if (type >= 0) {
        if (doodling == null) send(type, x, y) else if (type < 2) raw(Pen.packet(type, x, y))
      }
      true
    }
    screen = root
    setContentView(root)
    val pingView = pingText()
    lateinit var bubble: Bubble
    bubble = Bubble(this, listOf(
      "Screenshot" to { send(6, 0f, 0f) }, "Back" to { send(3, 0f, 0f) }, "Home" to { send(4, 0f, 0f) },
      "Recents" to { send(5, 0f, 0f) }, "Rotate screen" to { send(8, 0f, 0f) }, "Chat" to { toggleChat() },
      "Doodle" to { toggleDoodle() }, "Full screen on/off" to { full = !full; bars() }, "End session" to { confirmEnd() }),
      { bubble.x to bubble.y }, { x, y -> bubble.x = x; bubble.y = y }, { root.width })
    root.addView(bubble, FrameLayout.LayoutParams(-2, -2)); bubble.y = dp(120).toFloat()
    root.addView(pingView, FrameLayout.LayoutParams(-2, -2, 8388661).apply { setMargins(0, dp(8), dp(8), 0) })
    fun tick() { peer?.ping { ms -> runOnUiThread { pingView.text = "$ms ms" } }; root.postDelayed({ if (!isDestroyed) tick() }, 2000) }
    connect()
    tick()
    Toast.makeText(this, "Connecting…", 0).show()
    root.postDelayed({ if (!shown) end("Couldn't connect. Check the code or add a TURN relay.") }, 30000)
  }

  private fun fit() {
    if (vw == 0) return
    val k = minOf(screen.width.toFloat() / vw, screen.height.toFloat() / vh)
    val w = (vw * k).toInt(); val h = (vh * k).toInt()
    if (video.layoutParams.width != w || video.layoutParams.height != h) video.layoutParams = FrameLayout.LayoutParams(w, h, 17)
  }
  @Suppress("DEPRECATION") private fun bars() { window.decorView.systemUiVisibility = if (full && chat == null) 5894 else 0 }
  override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) bars() }

  private fun toggleDoodle() {
    doodling?.let { raw(Pen.packet(4)); screen.removeView(it); doodling = null; return }
    raw(Pen.packet(3))
    val bar = doodleBar({ raw(Pen.packet(2)) }, { toggleDoodle() })
    screen.addView(bar, FrameLayout.LayoutParams(-1, -2, 80)); doodling = bar
  }
  private fun confirmEnd() {
    android.app.AlertDialog.Builder(this).setMessage("End this session?")
      .setPositiveButton("End session") { _, _ -> send(9, 0f, 0f); video.postDelayed({ finish() }, 200) }
      .setNegativeButton("Stay", null).show()
  }
  // Full screen: back goes to the shared phone
  @Deprecated("Deprecated in Java") override fun onBackPressed() {
    if (chat != null) toggleChat() else if (doodling != null) toggleDoodle() else if (full) send(3, 0f, 0f) else confirmEnd()
  }

  private lateinit var screen: FrameLayout
  private var chat: View? = null

  private fun popUp(s: String) {
    val b = bubble(s)
    screen.addView(b, FrameLayout.LayoutParams(-2, -2, 85).apply { setMargins(0, 0, dp(12), dp(24)) })
    b.floatAway { screen.removeView(b) }
  }

  private var cover: TextView? = null
  private fun sharerBusy(state: Int) {
    cover?.let { screen.removeView(it) }; cover = null
    if (state == 0) return
    val t = TextView(this).apply {
      text = if (state == 1) "In chat tab right now" else "Doodling right now. Your touch is paused."
      setTextColor(-1); textSize = if (state == 1) 22f else 14f
      gravity = if (state == 1) 17 else 49; setPadding(0, dp(40), 0, 0)
      if (state == 1) setBackgroundColor(NOIR) else setShadowLayer(6f, 0f, 0f, NOIR)
    }
    screen.addView(t, 1, FrameLayout.LayoutParams(-1, -1)); cover = t
  }

  // Full screen chat, laid out like the sharer's
  private fun toggleChat() {
    val open = chat
    if (open != null) {
      getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(open.windowToken, 0)
      screen.removeView(open); chat = null; bars(); return
    }
    val p = LinearLayout(this).apply {
      orientation = 1; isClickable = true; setPadding(dp(20), dp(32), dp(20), dp(12))
      background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(NOIR, RED))
    }
    p.addView(TextView(this).apply { text = "Yurime"; textSize = 32f; setTextColor(-1) })
    p.addView(Chat.panel(this), LinearLayout.LayoutParams(-1, 0, 1f))
    val tabs = LinearLayout(this)
    tabs.addView(pill("Screen", NOIR) { toggleChat() }, LinearLayout.LayoutParams(0, -2, 1f))
    tabs.addView(pill("Chat") {}, LinearLayout.LayoutParams(0, -2, 1f))
    p.addView(tabs, -1, -2)
    screen.addView(p, FrameLayout.LayoutParams(-1, -1)); chat = p
    bars() // system bars back on so the keyboard pushes the chat up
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
            val type = data.get().toInt()
            if (type == 11) { val state = data.get().toInt(); runOnUiThread { sharerBusy(state) }; return }
            if (type != 7) return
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

  private fun raw(b: ByteBuffer) { channel?.takeIf { it.state() == DataChannel.State.OPEN }?.send(DataChannel.Buffer(b, true)) }

  private fun send(t: Int, x: Float, y: Float) {
    val b = ByteBuffer.allocate(9).put(t.toByte()).putFloat(x).putFloat(y); b.flip()
    channel?.takeIf { it.state() == DataChannel.State.OPEN }?.send(DataChannel.Buffer(b, true))
  }

  override fun onDestroy() {
    Chat.clear(); signal?.close(); channel?.unregisterObserver(); channel?.close(); peer?.dispose(); video.release()
    super.onDestroy()
  }
}
