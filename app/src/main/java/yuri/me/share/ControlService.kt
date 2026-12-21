package yuri.me.share
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.provider.MediaStore
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

class ControlService : AccessibilityService() {
  companion object { var instance: ControlService? = null }
  private var stopButton: android.view.View? = null
  private var params: WindowManager.LayoutParams? = null
  private val extras = ArrayList<android.view.View>()
  private var doodle: DoodleView? = null
  private var doodleTools: android.view.View? = null
  private var pingView: android.widget.TextView? = null
  private var stroke: GestureDescription.StrokeDescription? = null
  private var lastX = 0f; private var lastY = 0f
  private val queue = ArrayDeque<Triple<Int, Float, Float>>()
  private var busy = false

  override fun onServiceConnected() { instance = this }
  override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
  override fun onInterrupt() {}
  override fun onUnbind(i: Intent?): Boolean { hideStop(); instance = null; return false }

  fun showStop() {
    hideStop()
    val p = params(-2, -2, 8 or 512).apply { x = realSize().x - dp(60); y = dp(80) }; params = p
    lateinit var stop: Bubble
    stop = Bubble(this, listOf("Stop sharing" to { stopService(Intent(this, ShareService::class.java)); Unit }),
      { p.x.toFloat() to p.y.toFloat() },
      { x, y -> p.x = x.toInt(); p.y = y.toInt(); if (stop.isAttachedToWindow) wm().updateViewLayout(stop, p) },
      { realSize().x }, "\u25A0")
    stopButton = stop
    val d = DoodleView(this); doodle = d
    overlay(d, params(-1, -1, 8 or 16 or 256 or 512))
    overlay(stop, p)
    val at = params(-2, -2, 8 or 512).apply { x = 0; y = dp(150) }
    lateinit var ball: Bubble
    ball = Bubble(this, listOf("Chat" to { openChat() }, "Doodle" to { toggleDoodle() },
      "Screenshot" to { cleanShot() }, "Rotate screen" to { rotate() }),
      { at.x.toFloat() to at.y.toFloat() },
      { x, y -> at.x = x.toInt(); at.y = y.toInt(); if (ball.isAttachedToWindow) wm().updateViewLayout(ball, at) },
      { realSize().x })
    overlay(ball, at)
    val t = pingText(); pingView = t
    overlay(t, params(-2, -2, 8 or 16).apply { gravity = 8388661; x = dp(8) })
  }
  private fun wm() = getSystemService(WindowManager::class.java)
  private fun params(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, -3).apply {
    gravity = 8388659
    if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = 1
  }
  private fun overlay(v: android.view.View, p: WindowManager.LayoutParams) {
    if (v !is DoodleView && v !== pingView) p.flags = p.flags or 8192
    wm().addView(v, p); extras.add(v)
  }
  private fun openChat() = startActivity(Intent(this, MainActivity::class.java).putExtra("chat", true)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))

  private fun toggleDoodle() {
    val d = doodle ?: return
    val p = d.layoutParams as WindowManager.LayoutParams
    val open = doodleTools
    if (open != null) {
      d.apply(0, 4, 0, 0f, 0f, 0f); wm().removeView(open); extras.remove(open); doodleTools = null; p.flags = p.flags or 16; Chat.doodling = false
    } else {
      p.flags = p.flags and 16.inv(); d.apply(0, 3, 0, 0f, 0f, 0f)
      val bar = doodleBar({ d.apply(0, 2, 0, 0f, 0f, 0f) }, { toggleDoodle() })
      overlay(bar, params(-1, -2, 8).apply { gravity = 80 }); doodleTools = bar; Chat.doodling = true
    }
    wm().updateViewLayout(d, p)
  }
  fun draw(op: Int, color: Int, width: Float, x: Float, y: Float) { doodle?.apply(1, op, color, width, x, y) }
  fun ping(s: String) { pingView?.text = s }

  private fun hideStop() { extras.forEach { wm().removeView(it) }; extras.clear(); Chat.doodling = false; doodle = null; doodleTools = null; pingView = null
    stopButton = null }
  override fun onDestroy() { hideStop(); instance = null; super.onDestroy() }

  // 0 down, 1 move, 2 up, 3 back, 4 home, 5 recents, 6 screenshot
  fun handle(type: Int, x: Float, y: Float) {
    // controller's touch and nav keys are paused while the sharer is in chat or doodle
    if (type <= 5 && Chat.busy != 0) { queue.clear(); return }
    when (type) {
      0, 1, 2 -> {
        if (type == 1 && queue.lastOrNull()?.first == 1) queue.removeLast()
        queue.addLast(Triple(type, x, y)); next()
      }
      3 -> performGlobalAction(GLOBAL_ACTION_BACK)
      4 -> performGlobalAction(GLOBAL_ACTION_HOME)
      5 -> performGlobalAction(GLOBAL_ACTION_RECENTS)
      6 -> cleanShot()
      8 -> rotate()
    }
  }

  // An overlay that asks for an orientation makes the whole screen follow it
  private fun rotate() {
    val v = stopButton ?: return; val p = params ?: return
    p.screenOrientation = if (resources.configuration.orientation == 1) 0 else 1
    getSystemService(WindowManager::class.java).updateViewLayout(v, p)
  }

  fun popUp(s: String) {
    val wm = getSystemService(WindowManager::class.java)
    val b = bubble(s)
    val box = android.widget.FrameLayout(this)
    box.addView(b, android.widget.FrameLayout.LayoutParams(-2, -2, 85))
    val p = WindowManager.LayoutParams(dp(320), dp(340), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, 8 or 16 or 8192, -3)
    p.gravity = 8388693; p.x = dp(12); p.y = dp(24)
    wm.addView(box, p)
    b.floatAway { if (box.isAttachedToWindow) wm.removeView(box) }
  }

  // Continued strokes let drags follow the finger live
  private fun next() {
    if (busy) return
    val (type, fx, fy) = queue.removeFirstOrNull() ?: return
    val m = resources.displayMetrics
    val size = android.graphics.Point()
    @Suppress("DEPRECATION") getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(size)
    val x = (fx.coerceIn(0f, 1f) * (size.x - 1)); val y = (fy.coerceIn(0f, 1f) * (size.y - 1))
    val path = Path()
    val more = type != 2
    val prev = stroke
    val s = if (type == 0 || prev == null) {
      path.moveTo(x, y); GestureDescription.StrokeDescription(path, 0, 10, more)
    } else {
      path.moveTo(lastX, lastY); path.lineTo(x, y); prev.continueStroke(path, 0, 10, more)
    }
    stroke = if (more) s else null; lastX = x; lastY = y; busy = true
    val sent = dispatchGesture(GestureDescription.Builder().addStroke(s).build(), object : GestureResultCallback() {
      override fun onCompleted(g: GestureDescription?) { busy = false; next() }
      override fun onCancelled(g: GestureDescription?) { busy = false; stroke = null; next() }
    }, null)
    if (!sent) { busy = false; stroke = null }
  }

  // Take our own buttons off the screen so they aren't black patches in the picture
  private fun cleanShot() {
    val mine = extras.filter { it !is DoodleView }
    mine.forEach { it.visibility = android.view.View.INVISIBLE }
    val h = android.os.Handler(mainLooper)
    h.postDelayed({ screenshot() }, 200)
    h.postDelayed({ mine.forEach { it.visibility = android.view.View.VISIBLE } }, 700)
  }

  private fun screenshot() {
    if (Build.VERSION.SDK_INT < 30) return toast("Screenshots need Android 11+")
    takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
      override fun onSuccess(r: ScreenshotResult) {
        val bmp = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace) ?: return
        val v = ContentValues().apply {
          put(MediaStore.Images.Media.DISPLAY_NAME, "yurime_${System.currentTimeMillis()}.png")
          put(MediaStore.Images.Media.MIME_TYPE, "image/png")
          put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Yurime")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return
        contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        r.hardwareBuffer.close(); toast("Screenshot saved")
      }
      override fun onFailure(code: Int) = toast("Screenshot failed")
    })
  }
  private fun toast(s: String) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }
}
