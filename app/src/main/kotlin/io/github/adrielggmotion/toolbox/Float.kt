package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.AudioManager
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

/** A socket that floats over every app. Tap, double tap and hold each do what you pick. */
@SuppressLint("StaticFieldLeak")
object FloatButton {
    private var view: FloatView? = null

    fun set(on: Boolean): Res {
        if (on && !Sys.canDraw) return Res.fail("Allow drawing over apps in Access first.")
        onUi {
            view?.leave()
            view = null
            if (on) view = FloatView(app).also { it.enter() }
        }
        return Res.OK
    }
}

@SuppressLint("ClickableViewAccessibility")
private class FloatView(c: Context) : View(c) {
    private val cfg = Cfg("float")
    private val colors = Colors(c)
    private val size = dp(cfg.int("size", 52))
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val face = resources.getDrawable(R.drawable.ic_socket, null).mutate()
    private val lp = Windows.params(size, size).apply { gravity = Gravity.TOP or Gravity.START }
    private var down = 0f
    private var dx = 0f
    private var dy = 0f
    private var sx = 0f
    private var sy = 0f
    private var moved = false
    private var taps = 0L
    private var grow = 0f
    private val rest = Runnable {
        animate().alpha(cfg.int("faint", 45) / 100f).setDuration(400).start()
    }
    private val hold = Runnable {
        if (!moved) {
            held = true
            thunk(true)
            act("hold", "outlet")
        }
    }
    private var held = false
    private val one = Runnable { act("tap", "panel") }

    init {
        contentDescription = "Floating button"
    }

    fun enter() {
        val s = ScreenLook.size()
        place(s.x, s.y)
        Windows.wm.addView(this, lp)
        if (motionAllowed()) {
            scaleX = 0f
            scaleY = 0f
            animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(320)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.6f))
                .start()
        }
        postDelayed(rest, 2500)
    }

    fun leave() {
        removeCallbacks(rest)
        removeCallbacks(hold)
        removeCallbacks(one)
        try {
            Windows.wm.removeView(this)
        } catch (_: RuntimeException) {}
    }

    /** Kept as a side and a part of the height, so it stays in reach after the phone turns. */
    private fun place(w: Int, h: Int) {
        lp.x = if (cfg.flag("left", false)) dp(4) else w - size - dp(4)
        lp.y = (h * cfg.int("high", 40) / 100).coerceIn(dp(40), h - size - dp(60))
    }

    override fun onConfigurationChanged(n: Configuration) {
        super.onConfigurationChanged(n)
        post {
            val s = ScreenLook.size()
            place(s.x, s.y)
            if (isAttachedToWindow) Windows.wm.updateViewLayout(this, lp)
        }
    }

    override fun onDraw(g: Canvas) {
        val r = size / 2f
        p.color = Color.argb(40, 0, 0, 0)
        g.drawCircle(r, r + dpf(1), r - dpf(1), p)
        p.color = Colors.mix(colors.on, colors.main, grow)
        g.drawCircle(r, r, r - dpf(3), p)
        val q = (size * .27f).toInt()
        face.setTint(Colors.mix(colors.onOn, colors.onMain, grow))
        face.setBounds(q, q, size - q, size - q)
        face.draw(g)
    }

    private fun press(on: Boolean) {
        android.animation.ValueAnimator.ofFloat(grow, if (on) 1f else 0f).apply {
            duration = 140
            addUpdateListener {
                grow = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        animate().alpha(1f).setDuration(80).start()
        removeCallbacks(rest)
        if (!on) postDelayed(rest, 2500)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dx = lp.x - e.rawX
                dy = lp.y - e.rawY
                sx = e.rawX
                sy = e.rawY
                moved = false
                held = false
                press(true)
                postDelayed(hold, 420)
            }
            MotionEvent.ACTION_MOVE -> {
                if (
                    !moved &&
                        !held &&
                        Math.hypot((e.rawX - sx).toDouble(), (e.rawY - sy).toDouble()) > dp(9)
                ) {
                    moved = true
                    removeCallbacks(hold)
                }
                if (moved) {
                    lp.x = (e.rawX + dx).toInt()
                    lp.y = (e.rawY + dy).toInt()
                    Windows.wm.updateViewLayout(this, lp)
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                press(false)
                if (moved) settle() else if (!held) tapped()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                press(false)
                if (moved) settle()
            }
        }
        return true
    }

    private fun tapped() {
        tick()
        if (cfg.str("twice", "").isEmpty()) return one.run()
        val now = SystemClock.uptimeMillis()
        if (now - taps < 280) {
            removeCallbacks(one)
            taps = 0
            act("twice", "")
        } else {
            taps = now
            postDelayed(one, 290)
        }
    }

    private fun act(key: String, def: String) {
        val id = cfg.str(key, def)
        if (id == "panel") {
            app.startActivity(
                android.content
                    .Intent(app, ModesSheetActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        if (id.isNotEmpty())
            Work.io {
                Acts.run(id).let(Bus::report)
                Bus.changed()
            }
    }

    /** Slides to the nearer side. */
    private fun settle() {
        val s = ScreenLook.size()
        val left = lp.x + size / 2 < s.x / 2
        cfg.set("left", left)
        lp.y = lp.y.coerceIn(dp(40), s.y - size - dp(60))
        cfg.set("high", lp.y * 100 / s.y)
        val to = if (left) dp(4) else s.x - size - dp(4)
        if (!motionAllowed()) {
            lp.x = to
            Windows.wm.updateViewLayout(this, lp)
            return
        }
        android.animation.ValueAnimator.ofInt(lp.x, to).apply {
            duration = 340
            interpolator = android.view.animation.OvershootInterpolator(1.1f)
            addUpdateListener {
                if (isAttachedToWindow) {
                    lp.x = it.animatedValue as Int
                    Windows.wm.updateViewLayout(this@FloatView, lp)
                }
            }
            start()
        }
    }
}

fun Page.floatButton() {
    val phone =
        PhoneArt(a, c) { g, w, h, p ->
            article(g, w, h, p, c.soft, 9)
            val r = w * (.06f + cfg.int("size", 52) / 900f)
            val x = if (cfg.flag("left", false)) r + w * .03f else w - r - w * .03f
            val y = h * (cfg.int("high", 40) / 100f).coerceIn(.08f, .85f) + r
            p.color = fade(c.main, cfg.int("faint", 45) / 100f)
            g.drawCircle(x, y, r, p)
            p.color = c.onMain
            for (o in listOf(-.42f to -.15f, .42f to -.15f, 0f to .3f)) g.drawCircle(
                x + r * o.first,
                y + r * o.second,
                r * .15f,
                p,
            )
        }
    hero(phone, 190)
    live { phone.invalidate() }
    act("Tap", "tap", "panel")
    act("Double tap", "twice")
    act("Hold", "hold", "outlet")
    knob("Size", "size", 36, 80, 52, 4) { "$it dp" }
    knob("At rest", "faint", 10, 100, 45, 5) { "$it% visible" }
    note("Drag it anywhere. It rests at the nearer side.")
    if (!Shell.ready) note("Some actions need Shizuku. Media and this app's own tools don't.")
}

/**
 * Lets the sound fade and ends the day. Only counts while something keeps the phone awake, and
 * music does.
 */
object SleepTimer {
    @Volatile
    var until = 0L
        private set

    private var fading: Thread? = null
    private val audio
        get() = app.getSystemService(AudioManager::class.java)

    private val due = Runnable { end() }
    val left: Int
        get() =
            if (until == 0L) 0
            else ((until - System.currentTimeMillis() + 59_999) / 60_000).toInt().coerceAtLeast(0)

    fun set(on: Boolean) {
        Work.main.removeCallbacks(due)
        fading?.interrupt()
        fading = null
        until = 0L
        if (!on) return
        val ms = Cfg("sleep").int("minutes", 30) * 60_000L
        until = System.currentTimeMillis() + ms
        Work.main.postDelayed(due, ms)
    }

    private fun end() {
        val c = Cfg("sleep")
        fading =
            Thread {
                val was = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                try {
                    if (c.flag("fade", true) && audio.isMusicActive)
                        for (v in was - 1 downTo 0) {
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                            Thread.sleep(20_000L / maxOf(was, 1))
                        }
                    audio.dispatchMediaKeyEvent(
                        KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE)
                    )
                    audio.dispatchMediaKeyEvent(
                        KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE)
                    )
                    Thread.sleep(1200)
                    if (c.flag("noise", true))
                        Work.io { if (Held.isOn("noise")) Held.turn("noise", false) }
                    if (c.flag("quiet", false))
                        Work.io { Plugs.of("quiet")?.let { if (!it.isOn()) it.turn(true) } }
                    if (c.flag("off", true) && Shell.ready) Shell.run("input keyevent 223")
                    Work.io {
                        Held.turn("sleep", false)
                        Bus.changed()
                    }
                } catch (_: InterruptedException) {
                    // Turned off while it was fading, so the sound comes back right here.
                } finally {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, was, 0)
                }
            }
                .apply { start() }
    }
}

fun Page.sleepTimer() {
    val big =
        a.text("", 56, 800, c.main).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            fontFeatureSettings = "tnum"
        }
    val line = a.text("", 16, 500, c.soft).apply { gravity = Gravity.CENTER }
    card(18) {
        addView(big, LinearLayout.LayoutParams(FILL, WRAP))
        addView(line, LinearLayout.LayoutParams(FILL, WRAP))
    }
    val tick =
        object : Runnable {
            override fun run() {
                val on = Held.isOn("sleep")
                val s =
                    if (on)
                        ((SleepTimer.until - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
                    else cfg.int("minutes", 30) * 60L
                big.text = "%d:%02d".format(s / 60, s % 60)
                line.text =
                    if (on && s == 0L) "Good night"
                    else if (on) "until everything is quiet"
                    else "minutes of music, a video or noise"
                big.postDelayed(this, 500)
            }
        }
    tick.run()
    closing += { big.removeCallbacks(tick) }
    chips(
        "After",
        listOf(5, 15, 30, 45, 60, 90).map { it to "$it min" },
        { cfg.int("minutes", 30) },
    ) {
        save("minutes", it)
    }
    flag("Fade the sound", "Takes 20 seconds, then your volume goes back up.", "fade", true)
    flag("Stop Noise too", null, "noise", true)
    flag("Screen off", "Needs Shizuku.", "off", true)
    flag("Do not disturb until I turn it off", "Uses Quiet levels.", "quiet", false)
    note("Pausing works with any app that listens to headphone buttons.")
}
