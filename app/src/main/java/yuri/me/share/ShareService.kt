package yuri.me.share
import android.app.*
import android.content.Intent
import android.hardware.display.VirtualDisplay
import android.media.*
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.WindowManager
import org.webrtc.*
import java.nio.ByteBuffer
import java.security.SecureRandom

class ShareService : Service() {
  companion object { @Volatile var running = false; var code = "" }
  private val egl by lazy { EglBase.create() }
  private var capturer: ScreenCapturerAndroid? = null
  private var peer: PeerConnection? = null
  private var signal: Signal? = null
  private var offered = false
  private var helper: SurfaceTextureHelper? = null

  private fun size(): Triple<Int, Int, Int> {
    val m = android.util.DisplayMetrics()
    @Suppress("DEPRECATION") getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(m)
    val k = minOf(1f, 960f / maxOf(m.widthPixels, m.heightPixels))
    return Triple((m.widthPixels * k).toInt() / 2 * 2, (m.heightPixels * k).toInt() / 2 * 2, m.densityDpi)
  }

  // Resize the existing capture on rotation: Android 14 forbids creating a second one
  override fun onConfigurationChanged(c: android.content.res.Configuration) {
    super.onConfigurationChanged(c)
    val cap = capturer ?: return
    val (w, h, dpi) = size()
    try {
      val f = ScreenCapturerAndroid::class.java.getDeclaredField("virtualDisplay").apply { isAccessible = true }
      helper?.setTextureSize(w, h)
      (f.get(cap) as? android.hardware.display.VirtualDisplay)?.resize(w, h, dpi)
    } catch (_: Exception) {}
  }
  private val main = Handler(Looper.getMainLooper())

  override fun onBind(i: Intent?): IBinder? = null

  override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
    if (i == null || i.action == "stop" || running) { if (i?.action == "stop" || i == null) stopSelf(); return START_NOT_STICKY }
    getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("s", "Sharing", 3))
    val stop = PendingIntent.getService(this, 0, Intent(this, ShareService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
    val n = Notification.Builder(this, "s").setSmallIcon(android.R.drawable.ic_menu_share).setContentTitle("Yurime is sharing your screen")
      .addAction(Notification.Action.Builder(null, "Stop now", stop).build()).setOngoing(true).build()
    if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, 32) else startForeground(1, n)
    @Suppress("DEPRECATION") val data = i.getParcelableExtra<Intent>("data")!!
    running = true
    val abc = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    val rnd = SecureRandom()
    code = (1..12).map { abc[rnd.nextInt(abc.length)] }.joinToString("")
    ControlService.instance?.showStop()
    start(data)
    return START_NOT_STICKY
  }

  private fun start(data: Intent) {
    val factory = rtcFactory(this, egl)
    var sent = false
    fun publish() = main.post { val d = peer?.localDescription; if (!sent && d != null) { sent = true; signal?.send("o" + d.description) } }
    val pc = factory.createPeerConnection(rtcConfig(), Obs({ publish() }, { gone() }))!!
    peer = pc
    val source = factory.createVideoSource(true)
    capturer = ScreenCapturerAndroid(data, object : MediaProjection.Callback() { override fun onStop() { main.post { stopSelf() } } })
    helper = SurfaceTextureHelper.create("cap", egl.eglBaseContext)
    capturer!!.initialize(helper, this, source.capturerObserver)
    val (w, h, _) = size()
    capturer!!.startCapture(w, h, 60)
    val sender = pc.addTrack(factory.createVideoTrack("screen", source))
    val params = sender.parameters
    params.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
    params.encodings.forEach { it.maxBitrateBps = 2_500_000; it.maxFramerate = 60 }
    sender.parameters = params
    val channel = pc.createDataChannel("touch", DataChannel.Init())
    channel.registerObserver(object : DataChannel.Observer {
      override fun onBufferedAmountChange(l: Long) {}
      override fun onStateChange() {
        if (channel.state() == DataChannel.State.CLOSED) main.post { gone() }
        if (channel.state() == DataChannel.State.OPEN) main.post { Chat.publish() }
      }
      override fun onMessage(b: DataChannel.Buffer) {
        val d: ByteBuffer = b.data
        val type = d.get().toInt()
        if (type == 9) main.post { gone() }
        else if (type == 10) {
          val op = d.get().toInt(); val color = d.get().toInt(); val wid = d.float; val x = d.float; val y = d.float
          main.post { if (running) ControlService.instance?.draw(op, color.coerceIn(0, 4), wid, x, y) }
        } else if (type == 7) {
          val s = Charsets.UTF_8.decode(d).toString()
          main.post { if (running) Chat.receive(s) { ControlService.instance?.popUp(it) } }
        } else {
          val x = d.float; val y = d.float
          main.post { if (running) ControlService.instance?.handle(type, x, y) }
        }
      }
    })
    Chat.send = { channel.send(DataChannel.Buffer(chatPacket(it), true)) }
    fun tick() { peer?.ping { ms -> main.post { ControlService.instance?.ping("$ms ms") } }; main.postDelayed({ tick() }, 2000) }
    tick()
    Chat.status = { channel.send(DataChannel.Buffer(ByteBuffer.wrap(byteArrayOf(11, it.toByte())), true)) }
    signal = Signal(code)
    signal!!.listen { msg -> main.post {
      if (msg == "hi" && !offered) {
        offered = true
        pc.createOffer(Sdp(made = { pc.setLocalDescription(Sdp(), it); main.postDelayed({ publish() }, 4000) }), MediaConstraints())
      } else if (msg.startsWith("a") && pc.remoteDescription == null) {
        pc.setRemoteDescription(Sdp(), SessionDescription(SessionDescription.Type.ANSWER, msg.drop(1)))
      }
    } }
  }

  private fun gone() {
    if (!running) return
    running = false
    android.widget.Toast.makeText(this, "Controller disconnected", android.widget.Toast.LENGTH_LONG).show()
    getSystemService(NotificationManager::class.java).notify(2, Notification.Builder(this, "s")
      .setSmallIcon(android.R.drawable.ic_menu_share).setContentTitle("Controller disconnected. Sharing ended.").build())
    stopSelf()
  }

  // Both the kill switch and a dropped link end up here
  override fun onDestroy() {
    running = false
    Chat.clear()
    main.removeCallbacksAndMessages(null)
    try { signal?.close(); capturer?.stopCapture(); peer?.dispose() } catch (_: Exception) {}
    ControlService.instance?.disableSelf()
    super.onDestroy()
  }
  override fun onTaskRemoved(i: Intent?) { stopSelf() }
}
