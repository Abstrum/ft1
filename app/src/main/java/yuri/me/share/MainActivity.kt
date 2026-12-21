package yuri.me.share
import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.*

class MainActivity : Activity() {
  private lateinit var body: LinearLayout
  private var sharing = true
  
  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2)
    if (intent.getBooleanExtra("chat", false)) sharing = false
    show()
  }
  override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (i.getBooleanExtra("chat", false)) { sharing = false; show() } }
  @Deprecated("Deprecated in Java") override fun onBackPressed() {
    if (!sharing) { sharing = true; show() } else if (ShareService.running) moveTaskToBack(true) else super.onBackPressed()
  }

  private fun show() {
    val root = LinearLayout(this).apply {
      orientation = 1; setPadding(dp(24), dp(48), dp(24), dp(24))
      background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(NOIR, RED))
    }
    root.addView(TextView(this).apply { text = "Yurime"; textSize = 40f; setTextColor(-1) })
    body = LinearLayout(this).apply { orientation = 1; gravity = 17 }
    root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
    // bottom switch: red light bar above the chosen side
    val bar = LinearLayout(this).apply {
      background = GradientDrawable().apply { setColor(NOIR); cornerRadius = dp(24).toFloat() }
    }
    listOf("Share" to true, (if (ShareService.running) "Chat" else "Control") to false).forEach { (name, side) ->
      val on = sharing == side
      val tab = LinearLayout(this).apply { orientation = 1; gravity = 1; setOnClickListener { sharing = side; show() } }
      tab.addView(android.view.View(this).apply { setBackgroundColor(if (on) RED else 0) }, LinearLayout.LayoutParams(dp(56), dp(4)))
      tab.addView(TextView(this).apply {
        text = name; textSize = 16f; gravity = 17; setTextColor(if (on) -1 else 0xFF888888.toInt())
        if (on) setShadowLayer(24f, 0f, 0f, RED)
      }, LinearLayout.LayoutParams(-1, dp(60)))
      bar.addView(tab, LinearLayout.LayoutParams(0, -2, 1f))
    }
    root.addView(bar)
    // chat stays private: it shows here but is black in the shared video
    val secure = android.view.WindowManager.LayoutParams.FLAG_SECURE
    if (!sharing && ShareService.running) window.addFlags(secure) else window.clearFlags(secure)
    Chat.chatOpen = !sharing && ShareService.running
    setContentView(root)
    if (sharing) sharePane() else if (ShareService.running) body.addView(Chat.panel(this), -1, -1) else controlPane()
  }

  private fun note(s: String) = TextView(this).apply { text = s; textSize = 16f; setTextColor(-1); gravity = 17; setPadding(0, dp(12), 0, dp(12)) }

  private fun sharePane() {
    if (ShareService.running) {
      body.addView(note("Session code\n${ShareService.code}"))
      body.addView(pill("Copy code") { getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("code", ShareService.code)) })
      body.addView(pill("Stop sharing", NOIR) { stopService(Intent(this, ShareService::class.java)); body.postDelayed({ show() }, 300) })
    } else {
      body.addView(note("Let another phone see and control this one."))
      body.addView(pill("Start sharing") {
        if (ControlService.instance == null) {
          accessibilityHelp()
        } else startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), 1)
      })
    }
  }

  private fun accessibilityHelp() {
    android.app.AlertDialog.Builder(this).setTitle("Turn on Yurime")
      .setMessage("1. Go to Installed apps > Yurime. Tap it even if it looks blocked.\n\n" +
        "2. Open Yurime's App info, tap \u22ee at the top right and choose Allow restricted settings.\n\n" +
        "3. Go back to Accessibility > Installed apps > Yurime, turn it on and tap Allow.")
      .setPositiveButton("Proceed") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
      .setNegativeButton("Cancel", null).show()
  }

  private fun controlPane() {
    val pin = EditText(this).apply { hint = "12-character code"; setTextColor(-1); setHintTextColor(-0x555556); inputType = 0x80001 or 0x1000 }
    body.addView(pin, -1, -2)
    body.addView(pill("Connect") {
      val c = pin.text.toString().trim().uppercase()
      if (c.length == 12) startActivity(Intent(this, ViewActivity::class.java).putExtra("code", c))
      else Toast.makeText(this, "Enter all 12 characters", 0).show()
    })
  }

  override fun onActivityResult(req: Int, res: Int, data: Intent?) {
    if (req != 1 || res != RESULT_OK || data == null) return
    startForegroundService(Intent(this, ShareService::class.java).putExtra("res", res).putExtra("data", data))
    body.postDelayed({ show() }, 500)
  }

  override fun onResume() { super.onResume(); if (::body.isInitialized) show() }
  override fun onPause() { Chat.chatOpen = false; super.onPause() }
  override fun onDestroy() {
    if (isFinishing && !ShareService.running) ControlService.instance?.disableSelf()
    super.onDestroy()
  }
}
