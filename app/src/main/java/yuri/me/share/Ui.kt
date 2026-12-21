package yuri.me.share
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.widget.TextView
const val RED = 0xFFC50337.toInt()
const val NOIR = 0xFF02060E.toInt()
fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
fun Context.pill(label: String, color: Int = RED, tap: () -> Unit) = TextView(this).apply {
  text = label; textSize = 16f; setTextColor(-1); gravity = 17
  setPadding(dp(20), dp(14), dp(20), dp(14))
  background = GradientDrawable().apply { setColor(color); cornerRadius = dp(24).toFloat() }
  setOnClickListener { tap() }
}
