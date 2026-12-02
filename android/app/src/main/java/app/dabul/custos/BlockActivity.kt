package app.dabul.custos

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.CountDownTimer
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DateFormat
import java.util.Date

/** Full-screen stop page: adult block, limits, guardian unlock, and the "why are you opening this?" pause. */
class BlockActivity : Activity() {
    private val green = Color.parseColor("#E3B65B")      // amber buttons
    private val ink = Color.parseColor("#DCEFD9")        // pale phosphor text
    private val muted = Color.parseColor("#8BA49C")
    private val card = Color.parseColor("#2E3B43")
    private val line = Color.parseColor("#4A5D67")
    private val timers = mutableListOf<CountDownTimer>()

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun round(color: Int, r: Int, stroke: Int? = null) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat(); stroke?.let { setStroke(dp(1), it) } }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        render(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); render(i) }

    private fun render(i: Intent) {
        timers.forEach { it.cancel() }; timers.clear()
        val mode = i.getStringExtra("mode") ?: "adult"
        val site = i.getStringExtra("site") ?: ""
        val until = i.getLongExtra("until", 0)

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(26), dp(30), dp(26), dp(26)); background = round(card, 6, line) }
        val mark = android.widget.ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }
        col.addView(mark, LinearLayout.LayoutParams(dp(58), dp(58)).apply { bottomMargin = dp(16) })
        val title = TextView(this).apply { setTextColor(ink); typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f); gravity = Gravity.CENTER; isAllCaps = true; letterSpacing = 0.06f }
        val body = TextView(this).apply { setTextColor(muted); typeface = Typeface.MONOSPACE; setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); gravity = Gravity.CENTER; setLineSpacing(0f, 1.3f) }
        col.addView(title); col.addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        fun button(label: String, ghost: Boolean = false, delay: Int = 0, onClick: () -> Unit): Button {
            val bt = Button(this).apply {
                text = label; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); stateListAnimator = null
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); letterSpacing = 0.08f
                setTextColor(if (ghost) Color.parseColor("#7CC7BC") else Color.parseColor("#26302F")); background = if (ghost) round(Color.TRANSPARENT, 4, line) else round(green, 4)
                setOnClickListener { onClick() }
            }
            if (delay > 0) {
                bt.isEnabled = false; bt.alpha = .5f
                timers += object : CountDownTimer(delay * 1000L, 1000) {
                    override fun onTick(ms: Long) { bt.text = "$label (${(ms / 1000) + 1})" }
                    override fun onFinish() { bt.text = label; bt.isEnabled = true; bt.alpha = 1f }
                }.start()
            }
            col.addView(bt, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) })
            return bt
        }
        val spacer = View(this); col.addView(spacer, LinearLayout.LayoutParams(1, dp(8)))
        val clock = if (until > 0) DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(until)) else ""

        when (mode) {
            "adult" -> {
                title.text = "This one stays closed."
                body.text = "Put the phone down and get your body moving for two minutes. Stand up, drink water, step outside or message someone. The urge peaks and fades faster than it feels right now."
                button("Go to home screen") { goHome() }
            }
            "app" -> {
                title.text = "This app is blocked"
                body.text = "You chose to keep this one off your phone. Use the site in Chrome instead, where the feeds are filtered."
                button("Home screen") { goHome() }
            }
            "quiet" -> { title.text = "Quiet hours"; body.text = "Social apps rest at night. Back at $clock."; button("Home screen") { goHome() } }
            "daily" -> { title.text = "That's today's allowance"; body.text = "Your daily limit for this app is used. It resets at midnight."; button("Home screen") { goHome() } }
            "music-budget" -> { title.text = "Music break"; body.text = "This window's music is used up. Next window at $clock."; button("OK") { goHome() } }
            "music-closed" -> { title.text = "Music is off right now"; body.text = "It opens again at $clock."; button("OK") { goHome() } }
            "intention" -> {
                val name = mapOf("x" to "X", "instagram" to "Instagram", "facebook" to "Facebook")[site] ?: "this app"
                val secs = Engine.intentionNeeded(this, site).optInt("seconds", 8)
                title.text = "Why $name, right now?"
                body.text = "Pick the honest answer. One breath before you go in."
                val done = { reason: String -> Engine.intentionDone(this, site, reason); finish() }
                button("Reply to a message", delay = secs) { done("message") }
                button("See what friends posted", delay = secs) { done("friends") }
                button("Post or look up something specific", delay = secs) { done("specific") }
                button("Honestly, just bored", ghost = true) { Engine.intentionDone(this, site, "bored"); title.text = "Good call."; body.text = "You caught the habit before it caught you. Try: a German lesson, 10 CFA questions, one outreach email, or a 5-minute walk."; goHome(delayMs = 2500) }
            }
            "guard" -> {
                title.text = "Adult-filter password needed"
                body.text = "This setting protects your filters. Your guardian can unlock it for 10 minutes."
                val pw = EditText(this).apply {
                    hint = "Adult-filter password"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    setTextColor(ink); setHintTextColor(muted); background = round(Color.parseColor("#24303A"), 4, line); setPadding(dp(14), 0, dp(14), 0)
                }
                col.addView(pw, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(16) })
                lateinit var unlock: Button
                unlock = button("Unlock for 10 minutes") {
                    val p = pw.text.toString(); unlock.isEnabled = false
                    Thread {
                        val ok = Engine.checkPw(this, "adult", p)
                        runOnUiThread {
                            unlock.isEnabled = true
                            if (ok) { Engine.unlockFor(this, 10); finish() } else body.text = "Wrong password."
                        }
                    }.start()
                }
                button("Never mind", ghost = true) { goHome() }
            }
            else -> { title.text = "Not now"; button("Home screen") { goHome() } }
        }

        val outer = LinearLayout(this).apply { gravity = Gravity.CENTER; setBackgroundColor(Color.parseColor("#27323A")); setPadding(dp(20), dp(20), dp(20), dp(20)) }
        outer.addView(col, LinearLayout.LayoutParams(-1, -2))
        setContentView(outer)
    }

    private fun goHome(delayMs: Long = 0) {
        val go = { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
        if (delayMs > 0) window.decorView.postDelayed({ go() }, delayMs) else go()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { goHome() }   // back can't skip the page
    override fun onDestroy() { timers.forEach { it.cancel() }; super.onDestroy() }
}
