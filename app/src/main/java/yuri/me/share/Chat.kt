package yuri.me.share
import android.content.Context
import android.view.View
import android.widget.*

// Lives only in memory, wiped when the session ends
object Chat {
  private val log = StringBuilder()
  private var view: TextView? = null
  var send: ((String) -> Unit)? = null

  private fun add(line: String) { log.appendLine(line); view?.text = log }
  fun receive(s: String, popUp: (String) -> Unit) {
    add("Them: $s")
    val v = view
    if (v == null || !v.isShown || v.windowVisibility != View.VISIBLE) popUp(s)
  }
  fun clear() { log.clear(); view?.text = ""; send = null }

  fun panel(c: Context) = LinearLayout(c).apply {
    orientation = 1; setPadding(c.dp(12), c.dp(12), c.dp(12), c.dp(12))
    val t = TextView(c).apply { text = log; textSize = 16f; setTextColor(-1) }; view = t
    addView(ScrollView(c).apply { addView(t) }, LinearLayout.LayoutParams(-1, 0, 1f))
    val input = EditText(c).apply { hint = "Message"; setTextColor(-1); setHintTextColor(-0x555556) }
    addView(input, -1, -2)
    addView(c.pill("Send") {
      val s = input.text.toString().trim().take(500); val out = send
      if (s.isNotEmpty() && out != null) { out(s); add("You: $s"); input.setText("") }
    })
  }
}

fun Context.bubble(s: String) = TextView(this).apply {
  text = s; setTextColor(-1); textSize = 20f; maxWidth = dp(290); maxLines = 5
  setPadding(dp(20), dp(16), dp(20), dp(16))
  background = android.graphics.drawable.GradientDrawable().apply { setColor(RED); cornerRadius = dp(18).toFloat() }
}
fun View.floatAway(done: () -> Unit) = animate().translationY(-context.dp(180).toFloat()).alpha(0f).setDuration(4000).withEndAction(done).start()

fun chatPacket(s: String): java.nio.ByteBuffer = java.nio.ByteBuffer.wrap(byteArrayOf(7) + s.toByteArray())
