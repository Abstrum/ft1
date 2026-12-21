package yuri.me.share
import android.content.Context
import android.graphics.*
import android.view.*
import android.widget.*
import org.webrtc.PeerConnection
import java.nio.ByteBuffer

fun PeerConnection.ping(cb: (Int) -> Unit) = getStats { r ->
  r.statsMap.values.firstOrNull { it.type == "candidate-pair" && it.members["nominated"] == true }
    ?.let { p -> (p.members["currentRoundTripTime"] as? Double)?.let { cb((it * 1000).toInt()) } }
}
fun Context.pingText() = TextView(this).apply { textSize = 11f; setTextColor(Color.GREEN); setShadowLayer(3f, 0f, 0f, Color.BLACK) }

// A ball that tucks half into the side when idle
class Bubble(c: Context, items: List<Pair<String, () -> Unit>>, private val pos: () -> Pair<Float, Float>,
             private val move: (Float, Float) -> Unit, private val wide: () -> Int, icon: String = "\u2630") : LinearLayout(c) {
  private val menu = GridLayout(c).apply { columnCount = 2; visibility = GONE }
  private val tuck = Runnable {
    val (x, y) = pos(); val half = c.dp(26).toFloat()
    move(if (x + half < wide() / 2) -half else wide() - half, y); alpha = 0.45f
  }
  init {
    orientation = 1
    var dx = 0f; var dy = 0f; var sx = 0f; var sy = 0f; var dragged = false
    val ball = c.pill(icon) {}.apply { setPadding(0, 0, 0, 0) }
    ball.setOnTouchListener { _, e ->
      when (e.actionMasked) {
        0 -> { wake(); removeCallbacks(tuck); val (x, y) = pos(); dx = x - e.rawX; dy = y - e.rawY; sx = e.rawX; sy = e.rawY; dragged = false }
        2 -> if (dragged || Math.hypot((e.rawX - sx).toDouble(), (e.rawY - sy).toDouble()) > c.dp(8)) { dragged = true; move(e.rawX + dx, e.rawY + dy) }
        1, 3 -> {
          if (!dragged) {
            menu.visibility = if (menu.visibility == GONE) VISIBLE else GONE
            if (menu.visibility == VISIBLE) {
              // keep the whole menu on screen
              val (x, y) = pos()
              val tall = c.dp(60 + 56 * ((items.size + 1) / 2))
              move(x.coerceIn(0f, maxOf(0, wide() - c.dp(if (items.size > 1) 296 else 150)).toFloat()), y.coerceIn(0f, maxOf(0, c.resources.displayMetrics.heightPixels - tall).toFloat()))
            }
          }
          rest()
        }
      }
      true
    }
    addView(ball, c.dp(52), c.dp(52))
    items.forEach { (n, run) -> val key = c.pill(n, 0xEE1A1018.toInt()) { menu.visibility = GONE; rest(); run() }
      key.textSize = 14f; key.maxLines = 1; key.setPadding(c.dp(4), c.dp(14), c.dp(4), c.dp(14))
      menu.addView(key, GridLayout.LayoutParams().apply { width = c.dp(144); setMargins(c.dp(2), c.dp(2), c.dp(2), c.dp(2)) })
    }
    addView(menu, -2, -2)
    rest()
  }
  private fun wake() { alpha = 1f; val (x, y) = pos(); move(x.coerceIn(0f, maxOf(0, wide() - context.dp(52)).toFloat()), y) }
  private fun rest() { removeCallbacks(tuck); if (menu.visibility == GONE) postDelayed(tuck, 3000) }
}

object Pen {
  val colors = intArrayOf(RED, Color.YELLOW, Color.GREEN, Color.WHITE)
  var color = 0 // 4 is the eraser
  var width = 0.012f
  fun packet(op: Int, x: Float = 0f, y: Float = 0f): ByteBuffer {
    val b = ByteBuffer.allocate(15).put(10).put(op.toByte()).put(color.toByte()).putFloat(width).putFloat(x).putFloat(y)
    b.flip(); return b
  }
}

fun Context.realSize() = Point().also { @Suppress("DEPRECATION") getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(it) }

// The single shared layer lives on the sharer; the controller sees it through the video
class DoodleView(c: Context) : View(c) {
  private class Line(val color: Int, val width: Float) { val pts = ArrayList<PointF>() }
  private val lines = Array(2) { ArrayList<Line>() }
  private val visible = BooleanArray(2)
  private val current = arrayOfNulls<Line>(2)
  // op: 0 start, 1 move, 2 clear own, 3 show own, 4 hide own
  fun apply(who: Int, op: Int, color: Int, width: Float, x: Float, y: Float) {
    when (op) {
      2 -> { lines[who].clear(); current[who] = null }
      3, 4 -> { visible[who] = op == 3; current[who] = null }
      else -> {
        if (op == 0) current[who] = Line(color, width).also { lines[who].add(it) }
        current[who]?.pts?.add(PointF(x, y))
      }
    }
    invalidate()
  }
  override fun onTouchEvent(e: MotionEvent): Boolean {
    val s = context.realSize()
    if (e.actionMasked == 0 || e.actionMasked == 2) apply(0, if (e.actionMasked == 0) 0 else 1, Pen.color, Pen.width, e.rawX / s.x, e.rawY / s.y)
    return true
  }
  override fun onDraw(c: Canvas) {
    val s = context.realSize(); val at = IntArray(2); getLocationOnScreen(at)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    for (who in 0..1) {
      if (!visible[who]) continue
      c.saveLayer(null, null)
      c.translate(-at[0].toFloat(), -at[1].toFloat())
      for (l in lines[who]) {
      val erase = l.color == 4
      p.xfermode = if (erase) PorterDuffXfermode(PorterDuff.Mode.CLEAR) else null
      p.color = if (erase) Color.BLACK else Pen.colors[l.color]
      p.strokeWidth = l.width * s.x * (if (erase) 3 else 1)
      val path = Path()
      l.pts.forEachIndexed { i, q -> if (i == 0) { path.moveTo(q.x * s.x, q.y * s.y); path.lineTo(q.x * s.x + 0.1f, q.y * s.y) } else path.lineTo(q.x * s.x, q.y * s.y) }
        c.drawPath(path, p)
      }
      c.restore()
    }
  }
}

fun Context.doodleBar(clear: () -> Unit, done: () -> Unit) = LinearLayout(this).apply {
  orientation = 1
  fun row() = LinearLayout(context).apply { gravity = 17 }.also { addView(it, -1, -2) }
  fun LinearLayout.key(t: String, color: Int = NOIR, tap: () -> Unit) = addView(context.pill(t, color, tap).apply { textSize = 13f; maxLines = 1; setPadding(0, context.dp(14), 0, context.dp(14)) }, LinearLayout.LayoutParams(0, -2, 1f))
  row().apply { Pen.colors.forEachIndexed { i, col -> key("", col) { Pen.color = i } }; key("Eraser") { Pen.color = 4 } }
  row().apply {
    key("Thin") { Pen.width = maxOf(0.004f, Pen.width / 1.5f) }; key("Thick") { Pen.width = minOf(0.06f, Pen.width * 1.5f) }
    key("Clear", RED, clear); key("Done", RED, done)
  }
}
