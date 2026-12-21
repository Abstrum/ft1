package yuri.me.share
import android.content.Context
import android.view.View
import android.widget.*

// Lives only in memory, wiped when the session ends
object Chat {
  private val log = ArrayList<Pair<Boolean, String>>() // true = mine
  private var list: LinearLayout? = null
  var send: ((String) -> Unit)? = null

  // What the sharer is busy with: 0 nothing, 1 chat, 2 doodle
  var status: ((Int) -> Unit)? = null
  var chatOpen = false
    set(v) { field = v; publish() }
  var doodling = false
    set(v) { field = v; publish() }
  val busy get() = if (chatOpen) 1 else if (doodling) 2 else 0
  fun publish() { status?.invoke(busy) }

  private fun add(mine: Boolean, text: String) { log.add(mine to text); list?.let { row(it, mine, text) } }
  private fun row(box: LinearLayout, mine: Boolean, text: String) {
    val c = box.context
    val b = c.bubble(text).apply {
      textSize = 16f; maxLines = 100
      setTextColor(if (mine) NOIR else -1)
      background = android.graphics.drawable.GradientDrawable().apply { setColor(if (mine) -1 else 0xE61A1018.toInt()); cornerRadius = c.dp(18).toFloat() }
    }
    box.addView(b, LinearLayout.LayoutParams(-2, -2).apply { gravity = if (mine) 8388613 else 8388611; topMargin = c.dp(8) })
  }
  fun receive(s: String, popUp: (String) -> Unit) {
    add(false, s)
    val v = list
    if (v == null || !v.isShown || v.windowVisibility != View.VISIBLE) popUp(s)
  }
  fun clear() { log.clear(); list?.removeAllViews(); send = null; status = null; doodling = false }

  fun panel(c: Context) = LinearLayout(c).apply {
    orientation = 1; setPadding(c.dp(4), c.dp(8), c.dp(4), c.dp(8))
    val box = LinearLayout(c).apply { orientation = 1 }; list = box
    log.forEach { row(box, it.first, it.second) }
    val scroll = ScrollView(c).apply { addView(box, -1, -2) }
    // stay on the newest message when one arrives or the keyboard opens
    val down = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scroll.post { scroll.fullScroll(View.FOCUS_DOWN) } }
    box.addOnLayoutChangeListener(down); scroll.addOnLayoutChangeListener(down)
    addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    val line = LinearLayout(c).apply { gravity = 16 }
    val input = EditText(c).apply { hint = "Message"; setTextColor(-1); setHintTextColor(-0x555556); maxLines = 4 }
    line.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
    line.addView(c.pill("Send") {
      val s = input.text.toString().trim().take(500); val out = send
      if (s.isNotEmpty() && out != null) { out(s); add(true, s); input.setText("") }
    })
    addView(line, -1, -2)
  }
}

fun Context.bubble(s: String) = TextView(this).apply {
  text = s; setTextColor(-1); textSize = 20f; maxWidth = dp(290); maxLines = 5
  setPadding(dp(20), dp(16), dp(20), dp(16))
  background = android.graphics.drawable.GradientDrawable().apply { setColor(RED); cornerRadius = dp(18).toFloat() }
}
fun View.floatAway(done: () -> Unit) = animate().translationY(-context.dp(180).toFloat()).alpha(0f).setDuration(4000).withEndAction(done).start()

fun chatPacket(s: String): java.nio.ByteBuffer = java.nio.ByteBuffer.wrap(byteArrayOf(7) + s.toByteArray())
