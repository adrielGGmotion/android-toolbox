package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

// Small reminders for the person holding the phone.

/**
 * The socket face in a ring that fills up. It looks away, and back at you when the time is over.
 */
class RingFace(c: Context, private val colors: Colors, private val thick: Float = dpf(8)) :
    View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val r = RectF()
    /** How much of the ring is there, from 0 to 1. */
    var part = 0f
        set(v) {
            field = v
            invalidate()
        }

    /** 0 looks at you, 1 looks far away. */
    var away = 0f
        set(v) {
            field = v
            invalidate()
        }

    var shut = 0f
    var track = fade(colors.onOn, .16f)

    override fun onDraw(g: Canvas) {
        val s = minOf(width, height).toFloat()
        val x = width / 2f
        val y = height / 2f
        p.style = Paint.Style.STROKE
        p.strokeWidth = thick
        p.color = track
        val o = s / 2 - thick / 2
        g.drawCircle(x, y, o, p)
        p.color = colors.main
        r.set(x - o, y - o, x + o, y + o)
        if (part > 0) g.drawArc(r, -90f, 360 * part.coerceAtMost(1f), false, p)
        p.style = Paint.Style.FILL
        val w = s * .56f
        val h = w * .8f
        r.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        g.drawPath(Socket.path(r), Socket.paint(colors.main, s * .1f))
        r.offset(w * .11f * away, -h * .08f * away)
        p.color = colors.onMain
        Socket.holes(g, r, p, shut)
    }
}

/**
 * Seen from the side: a head that follows the phone down. [flat] is 0 for an upright phone and 90
 * for one that lies flat.
 */
class NeckArt(
    c: Context,
    private val colors: Colors,
    private val ink: Int,
    private val limit: () -> Int,
) : View(c) {
    private val p =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private var shown = 20f
    var flat = 20f
        set(v) {
            field = v.coerceIn(-10f, 90f)
            invalidate()
        }

    override fun onDraw(g: Canvas) {
        // Follows slowly, so it doesn't shake with the hand.
        shown += (flat - shown) * .18f
        if (abs(flat - shown) > .3f) postInvalidateOnAnimation()
        val h = height.toFloat()
        val u = h / 10
        val x = width / 2f - u * 1.9f
        val low = (shown / 90).coerceIn(0f, 1f)
        val bad = shown > limit()
        val body = if (bad) colors.warn else colors.main
        val a = Math.toRadians(low * 62.0).toFloat()
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, w: Float, color: Int) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = w
            p.color = color
            g.drawLine(x1, y1, x2, y2, p)
        }
        // Back, neck and head
        val ny = h * .62f
        line(x - u * .5f, h + u, x, ny, u * 2.1f, ink)
        val hx = x + sin(a) * u * 2.9f
        val hy = ny - cos(a) * u * 2.9f
        line(x, ny, x + sin(a) * u * 1.5f, ny - cos(a) * u * 1.5f, u * 1.05f, body)
        p.style = Paint.Style.FILL
        p.color = ink
        g.drawCircle(hx, hy, u * 1.5f, p)
        g.save()
        g.rotate(Math.toDegrees(a.toDouble()).toFloat(), hx, hy)
        g.drawRoundRect(
            hx + u * 1.1f,
            hy - u * .1f,
            hx + u * 1.85f,
            hy + u * .5f,
            u * .3f,
            u * .3f,
            p,
        )
        g.restore()
        // Phone, arm and the look between them
        val px = x + u * (5.2f - low * .9f)
        val py = hy + (h * .84f - hy) * low * .72f + u * .2f
        line(x + u * .2f, h * .8f, px - u * .1f, py + u * .9f, u * .8f, fade(ink, .55f))
        p.style = Paint.Style.FILL
        p.color = fade(body, .5f)
        for (i in 1..3) {
            val t = i / 4f
            g.drawCircle(
                hx + u * 1.9f * cos(a) + (px - hx - u * 1.9f * cos(a)) * t,
                hy + u * .2f + u * 1.6f * sin(a) + (py - hy - u * .2f - u * 1.6f * sin(a)) * t,
                u * .13f,
                p,
            )
        }
        g.save()
        g.rotate(shown.coerceIn(0f, 90f) - 8f, px, py)
        p.color = body
        g.drawRoundRect(
            px - u * .24f,
            py - u * 1.5f,
            px + u * .24f,
            py + u * 1.5f,
            u * .22f,
            u * .22f,
            p,
        )
        g.restore()
    }
}

/** A card over any app that comes and goes by itself. Only one at a time. */
@SuppressLint("StaticFieldLeak") // Uses the application context only.
object Reminder {
    private var box: FrameLayout? = null
    private var gone: (() -> Unit)? = null
    val open
        get() = box != null

    fun label(s: String, size: Int, weight: Int, color: Int) =
        TextView(app).apply {
            text = s
            textSize = size.toFloat()
            typeface = Fonts.of(weight)
            setTextColor(color)
            setLineSpacing(0f, 1.05f)
        }

    /** With an edge, so it stands out over anything, this app's own colors included. */
    fun paper(c: Colors) = round(c.on, 34).apply { setStroke(dp(3), c.bg) }

    fun pill(s: String, c: Colors, click: () -> Unit) =
        label(s, 14, 600, c.onOn).apply {
            background = pressable(round(fade(c.onOn, .12f), 20), c.onOn, 20)
            setPadding(dp(16), dp(9), dp(16), dp(9))
            minHeight = dp(40)
            gravity = Gravity.CENTER
            role("android.widget.Button")
            setOnClickListener {
                it.tick()
                click()
            }
        }

    /**
     * False when something is there already, or Android says no. [whole] covers the screen, else
     * it's a card at the top.
     */
    fun show(v: View, whole: Boolean, c: Colors, end: () -> Unit): Boolean {
        if (box != null || !Sys.canDraw) return false
        val s = ScreenLook.size()
        val f = FrameLayout(app)
        val wide = minOf(s.x - dp(24), dp(400))
        f.addView(v, FrameLayout.LayoutParams(if (whole) wide else FILL, WRAP, Gravity.CENTER))
        if (whole) f.setBackgroundColor(c.bg)
        val lp =
            Windows.params(if (whole) -1 else wide, if (whole) -1 else -2).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                if (!whole) y = dp(46)
            }
        try {
            Windows.wm.addView(f, lp)
        } catch (e: RuntimeException) {
            android.util.Log.w(TAG, "no reminder", e)
            return false
        }
        box = f
        gone = end
        if (motionAllowed()) {
            f.alpha = 0f
            if (!whole) v.translationY = -dpf(70)
            else {
                v.scaleX = .9f
                v.scaleY = .9f
            }
            f.animate().alpha(1f).setDuration(200).start()
            v.animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(420)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.1f))
                .start()
        }
        return true
    }

    fun hide() {
        val f = box ?: return
        box = null
        gone?.invoke()
        gone = null
        val take = Runnable {
            try {
                Windows.wm.removeView(f)
            } catch (_: RuntimeException) {}
        }
        if (motionAllowed())
            f.animate()
                .alpha(0f)
                .translationY(-dpf(30))
                .setDuration(180)
                .withEndAction(take)
                .start()
        else take.run()
    }

    /** As an alarm, so it's felt in silent mode too. That's the whole point when you look away. */
    fun buzz(vararg ms: Long) {
        val v = app.getSystemService(Vibrator::class.java)
        if (!v.hasVibrator()) return
        val e = VibrationEffect.createWaveform(longArrayOf(0, *ms), -1)
        if (Build.VERSION.SDK_INT >= 33)
            v.vibrate(e, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else v.vibrate(e)
    }

    /** Not now: a call is on, the phone is locked, or it lies sideways for a video or a game. */
    fun bad(sideways: Boolean): Boolean =
        app.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL ||
            app.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            sideways && ScreenLook.size().let { it.x > it.y }

    fun awake() = app.getSystemService(PowerManager::class.java).isInteractive
}

/** Every 20 minutes of screen time, 20 seconds of looking far away. Runs on the main thread. */
object Breaks {
    private val cfg = Cfg("breaks")
    val every
        get() = cfg.int("every", 20) * 60_000L

    val rest
        get() = cfg.int("rest", 20)

    private var on = false
    private var used = 0L
    private var since = 0L
    private var darkAt = 0L
    private val due = Runnable { come() }
    private var frame: Runnable? = null

    /** Screen time until the next break, in ms. */
    val left: Long
        get() =
            (every - used - if (since == 0L) 0 else SystemClock.elapsedRealtime() - since)
                .coerceAtLeast(0)

    val today: Int
        get() = if (cfg.str("day", "") == day()) cfg.int("done", 0) else 0

    private fun day() = java.time.LocalDate.now().toString()

    fun set(value: Boolean): Res {
        if (value && !Sys.canDraw) return Res.fail("Allow drawing over apps in Access first.")
        onUi {
            if (value == on) {
                if (on) plan()
            } else {
                on = value
                used = 0
                since = 0
                if (on && Reminder.awake()) run() else pause()
            }
        }
        return Res.OK
    }

    private fun run() {
        if (since == 0L) since = SystemClock.elapsedRealtime()
        plan()
    }

    private fun pause() {
        if (since != 0L) {
            used += SystemClock.elapsedRealtime() - since
            since = 0
        }
        Work.main.removeCallbacks(due)
    }

    private fun plan() {
        Work.main.removeCallbacks(due)
        if (on && since != 0L) Work.main.postDelayed(due, left)
    }

    /** Starts to count again, [early] ms before a full round. */
    private fun again(early: Long = every) {
        used = (every - early).coerceAtLeast(0)
        since = 0
        if (on && Reminder.awake()) run()
    }

    fun screen(lit: Boolean) {
        if (!on) return
        if (!lit) {
            pause()
            darkAt = SystemClock.elapsedRealtime()
            if (frame != null) Reminder.hide()
            return
        }
        // The eyes rested on their own.
        if (darkAt != 0L && SystemClock.elapsedRealtime() - darkAt >= rest * 1000L) used = 0
        run()
    }

    private fun come() {
        if (!on) return
        if (Reminder.open || Reminder.bad(cfg.flag("sideways", true))) {
            Work.main.postDelayed(due, 30_000)
            return
        }
        if (!show()) again()
    }

    fun show(): Boolean {
        val whole = cfg.str("size", "card") == "whole"
        val c = Colors(app)
        val total = rest * 1000L
        val ring =
            RingFace(app, c, dpf(if (whole) 12 else 8)).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        val number =
            Reminder.label("$rest", if (whole) 64 else 38, 800, if (whole) c.main else c.onOn)
                .apply {
                    fontFeatureSettings = "tnum"
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
        val title =
            Reminder.label(
                    "Look far away",
                    if (whole) 30 else 20,
                    800,
                    if (whole) c.ink else c.onOn,
                )
                .apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val line =
            Reminder.label(
                if (cfg.flag("buzz", true)) "Out of a window, if you can. I'll buzz."
                else "Out of a window, if you can.",
                if (whole) 17 else 15,
                400,
                if (whole) c.soft else c.onOn,
            )
        var done = false
        fun leave(next: Long) {
            if (!done || Reminder.open) {
                again(next)
                Reminder.hide()
            }
        }
        val pills =
            LinearLayout(app).apply {
                gravity = if (whole) Gravity.CENTER else Gravity.START
                addView(Reminder.pill("In 5 minutes", c) { leave(5 * 60_000L) })
                gap(8)
                addView(Reminder.pill("Skip", c) { leave(every) })
            }
        val card =
            LinearLayout(app).apply {
                if (whole) {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(ring, LinearLayout.LayoutParams(dp(210), dp(210)))
                    wide(number, 18)
                    wide(title.apply { gravity = Gravity.CENTER }, 8)
                    wide(line.apply { gravity = Gravity.CENTER }, 4)
                    wide(pills, 28)
                } else {
                    background = Reminder.paper(c)
                    setPadding(dp(18), dp(16), dp(20), dp(16))
                    gravity = Gravity.CENTER_VERTICAL
                    addView(ring, LinearLayout.LayoutParams(dp(92), dp(92)))
                    gap(16)
                    addView(
                        LinearLayout(app).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(
                                LinearLayout(app).apply {
                                    gravity = Gravity.CENTER_VERTICAL
                                    addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
                                    addView(number)
                                }
                            )
                            wide(line)
                            wide(pills, 10)
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f),
                    )
                }
            }
        if (whole) ring.track = c.cardHigh
        if (
            !Reminder.show(card, whole, c) {
                frame?.let { Work.main.removeCallbacks(it) }
                frame = null
            }
        )
            return false
        Reminder.buzz(35)
        val from = SystemClock.elapsedRealtime()
        frame =
            object : Runnable {
                    override fun run() {
                        val t = SystemClock.elapsedRealtime() - from
                        ring.away = (t / 500f).coerceAtMost(1f)
                        // Blinks now and then. That's good for dry eyes too.
                        ring.shut =
                            ((t % 3200) - 3000).let { if (it < 0) 0f else 1 - abs(it - 100) / 100f }
                        ring.part = t.toFloat() / total
                        val s = ((total - t + 999) / 1000).coerceAtLeast(0)
                        if (number.text != "$s") number.text = "$s"
                        if (t < total) {
                            Work.main.postDelayed(this, 33)
                            return
                        }
                        done = true
                        ring.away = 0f
                        ring.shut = 0f
                        ring.part = 1f
                        title.text = "You can look back"
                        line.text =
                            if (on) "Next one after ${cfg.int("every", 20)} minutes"
                            else "That's how it goes"
                        number.visibility = View.INVISIBLE
                        pills.visibility = View.INVISIBLE
                        if (cfg.flag("buzz", true)) Reminder.buzz(120, 90, 220)
                        if (cfg.flag("sound", false)) ding()
                        if (on) {
                            cfg.set("done", today + 1)
                            cfg.set("day", day())
                        }
                        again()
                        Bus.redraw()
                        val close = Runnable { Reminder.hide() }
                        frame = close
                        Work.main.postDelayed(close, 2200)
                    }
                }
                .also { it.run() }
        return true
    }

    private fun ding() =
        try {
            val t = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            t.startTone(ToneGenerator.TONE_PROP_ACK, 220)
            Work.main.postDelayed({ t.release() }, 600)
            Unit
        } catch (e: RuntimeException) {
            android.util.Log.w(TAG, "no sound", e)
            Unit
        }
}

fun Page.eyeBreaks() {
    val ring =
        RingFace(a, c, dpf(10)).apply {
            track = c.cardHigh
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    hero(
        FrameLayout(a).apply {
            background = round(c.card, 28)
            addView(ring, FrameLayout.LayoutParams(dp(148), dp(148), Gravity.CENTER))
        },
        190,
    )
    val next =
        words("", 14).apply {
            gravity = Gravity.CENTER
            textSize = 16f
        }
    var beat = 0
    val tick =
        object : Runnable {
            override fun run() {
                val on = Held.isOn("breaks")
                val min = ((Breaks.left + 59_999) / 60_000).toInt()
                ring.part = if (on) 1 - Breaks.left / Breaks.every.toFloat() else 0f
                ring.shut = if (beat++ % 5 == 4) 1f else 0f
                if (ring.shut == 1f)
                    ring.postDelayed(
                        {
                            ring.shut = 0f
                            ring.invalidate()
                        },
                        140,
                    )
                ring.invalidate()
                next.visibility = if (on) View.VISIBLE else View.GONE
                next.text =
                    "Next one after $min ${if (min == 1) "minute" else "minutes"} of screen time" +
                        (Breaks.today.let {
                            if (it == 0) "" else "\n$it ${if (it == 1) "break" else "breaks"} today"
                        })
                ring.postDelayed(this, 1000)
            }
        }
    tick.run()
    live {
        ring.removeCallbacks(tick)
        tick.run()
    }
    closing += { ring.removeCallbacks(tick) }
    button("Try it now", R.drawable.ic_play_arrow, Screen.Style.TONE, 14) {
        if (!Sys.canDraw) ToolActions.needSheet(a, tool, tool.need.missing() ?: "")
        else if (!Reminder.open) Breaks.show()
    }
    chips("Every", listOf(10, 20, 30, 45, 60).map { it to "$it min" }, { cfg.int("every", 20) }) {
        save("every", it)
    }
    chips(
        "Look away for",
        listOf(10, 20, 30, 60).map { it to "$it sec" },
        { cfg.int("rest", 20) },
    ) {
        save("rest", it)
    }
    pick("Comes as", "size", "card", listOf("card" to "A card", "whole" to "The whole screen"))
    flag("Buzz when I can look back", "You feel it in silent mode too.", "buzz", true)
    flag("Sound too", "For when the phone lies on the table.", "sound", false)
    flag("Wait while the phone is sideways", "So videos and games go on.", "sideways", true)
    note(
        "Only counts while the screen is on. If you put the phone away for that long, it counts as a break."
    )
    how(
        "It's called 20-20-20: every 20 minutes, look at something about 6 meters away (20 feet) for 20 seconds. The muscles that focus your eyes let go, and you blink more. A timer runs while the screen is on, and nothing runs while it's off."
    )
}

/** How the phone is held, from the motion sensor. No camera. */
object Neck : SensorEventListener {
    private val cfg = Cfg("neck")
    val limit
        get() =
            when (cfg.str("strict", "normal")) {
                "calm" -> 68
                "strict" -> 48
                else -> 58
            }

    private val wait
        get() = cfg.int("after", 10) * 60_000L

    private val sm
        get() = app.getSystemService(SensorManager::class.java)

    private var on = false
    private var ear = false
    private var down = 0L
    private var last = 0L
    private val hand = Hand()
    private var card: NeckArt? = null
    private var title: TextView? = null
    private var up = 0L

    /** Turns raw numbers into how flat the phone lies, and if a hand holds it. */
    class Hand {
        private var x = 0f
        private var y = 0f
        private var z = 0f
        private var shake = .1f
        private var any = false
        /**
         * 0 is upright, 90 lies flat with the screen up. Below 0 the screen looks down, like in
         * bed.
         */
        var flat = 0f
            private set

        /** On a table nothing moves at all. A hand always does. */
        val held
            get() = shake > .05f

        fun feel(nx: Float, ny: Float, nz: Float) {
            if (!any) {
                x = nx
                y = ny
                z = nz
                any = true
            }
            shake += ((abs(nx - x) + abs(ny - y) + abs(nz - z)) - shake) * .15f
            x += (nx - x) * .5f
            y += (ny - y) * .5f
            z += (nz - z) * .5f
            flat = Math.toDegrees(atan2(z, hypot(x, y)).toDouble()).toFloat()
        }
    }

    val minutesDown
        get() = (down / 60_000).toInt()

    fun set(value: Boolean): Res {
        if (value && !Sys.canDraw) return Res.fail("Allow drawing over apps in Access first.")
        if (value && sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) == null)
            return Res.fail("This phone has no motion sensor.")
        onUi {
            if (value != on) {
                on = value
                down = 0
                listen(on && Reminder.awake())
            }
        }
        return Res.OK
    }

    fun screen(lit: Boolean) {
        if (on) {
            listen(lit)
            if (!lit && card != null) Reminder.hide()
        }
    }

    private fun listen(v: Boolean, quick: Boolean = false) {
        if (ear) sm.unregisterListener(this)
        ear = v
        last = 0
        // Twice a second, handed over in packs, so the processor can sleep in between. Quick only
        // while the card is there.
        if (v)
            sm.registerListener(
                this,
                sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER),
                if (quick) 60_000 else 500_000,
                if (quick) 0 else 4_000_000,
                Work.main,
            )
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        hand.feel(e.values[0], e.values[1], e.values[2])
        val now = e.timestamp / 1_000_000
        val step = if (last == 0L) 0 else (now - last).coerceIn(0, 3000)
        last = now
        val art = card
        if (art != null) {
            art.flat = hand.flat
            if (hand.flat < limit - 6) up += step else up = 0
            if (up > 900 && title?.text != GOOD) {
                title?.text = GOOD
                Reminder.buzz(60)
                Work.main.postDelayed({ if (card === art) Reminder.hide() }, 1500)
            }
            return
        }
        if (!on) return
        if (hand.held && hand.flat > limit) down += step
        else if (hand.held || hand.flat <= limit) down = (down - step * 2).coerceAtLeast(0)
        if (down >= wait) {
            down = 0
            if (!Reminder.open && !Reminder.bad(true)) show()
        }
    }

    private const val GOOD = "Much better"

    fun show(): Boolean {
        val c = Colors(app)
        val art =
            NeckArt(app, c, c.onOn) { limit }
                .apply {
                    flat = maxOf(hand.flat, limit + 8f)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
        val t =
            Reminder.label("Lift your phone a bit", 20, 800, c.onOn).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
        val box =
            LinearLayout(app).apply {
                background = pressable(Reminder.paper(c), c.onOn, 34)
                setPadding(dp(14), dp(14), dp(20), dp(14))
                gravity = Gravity.CENTER_VERTICAL
                addView(art, LinearLayout.LayoutParams(dp(112), dp(96)))
                gap(14)
                addView(
                    LinearLayout(app).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(t)
                        wide(
                            Reminder.label(
                                "Your neck has been down for a while. Tap to close.",
                                15,
                                400,
                                c.onOn,
                            ),
                            2,
                        )
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f),
                )
                role("android.widget.Button")
                setOnClickListener { Reminder.hide() }
            }
        up = 0
        if (
            !Reminder.show(box, false, c) {
                card = null
                title = null
                listen(on && Reminder.awake())
            }
        )
            return false
        card = art
        title = t
        listen(true, true)
        if (cfg.flag("buzz", true)) Reminder.buzz(40, 80, 40)
        Work.main.postDelayed({ if (card === art) Reminder.hide() }, 12_000)
        return true
    }
}

fun Page.neckCheck() {
    val art =
        NeckArt(a, c, c.soft) { Neck.limit }
            .apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    hero(
        FrameLayout(a).apply {
            background = round(c.card, 28)
            addView(art, FrameLayout.LayoutParams(FILL, dp(168), Gravity.CENTER))
        },
        190,
    )
    val now =
        words("", 14).apply {
            gravity = Gravity.CENTER
            textSize = 16f
        }
    val sm = a.getSystemService(SensorManager::class.java)
    val hand = Neck.Hand()
    val ear =
        object : SensorEventListener {
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}

            override fun onSensorChanged(e: SensorEvent) {
                hand.feel(e.values[0], e.values[1], e.values[2])
                art.flat = hand.flat
                val s =
                    if (hand.flat < -5) "Screen facing down. That's fine for your neck"
                    else if (hand.flat > Neck.limit) "Too low. Lift the phone a bit"
                    else "Good. Your head is up"
                if (now.text != s) now.text = s
            }
        }
    val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    if (sensor == null) now.text = "This phone has no motion sensor."
    else sm.registerListener(ear, sensor, SensorManager.SENSOR_DELAY_UI)
    closing += { sm.unregisterListener(ear) }
    live { art.invalidate() }
    button("Show me the reminder", R.drawable.ic_play_arrow, Screen.Style.TONE, 14) {
        if (!Sys.canDraw) ToolActions.needSheet(a, tool, tool.need.missing() ?: "")
        else if (!Reminder.open) Neck.show()
    }
    chips(
        "Remind me after",
        listOf(5, 10, 15, 20, 30).map { it to "$it min" },
        { cfg.int("after", 10) },
    ) {
        save("after", it)
    }
    pick(
        "How strict",
        "strict",
        "normal",
        listOf("calm" to "Relaxed", "normal" to "Normal", "strict" to "Strict"),
    )
    flag("Buzz with it", null, "buzz", true)
    note(
        "It guesses from how the phone is tilted. It can't see your neck, and lying down can fool it. On a table it stays quiet."
    )
    how(
        "The motion sensor says which way is down. Twice a second is enough, and only while the screen is on. No camera, and nothing is saved."
    )
}
