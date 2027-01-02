package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The way out: Volume Up, Up, Down, Up turns the outlet off.
 *
 * With Shizuku, a small script listens outside the app (assets/keys.sh), so it works over
 * everything, even when this app hangs. Without Shizuku the app listens to volume changes itself,
 * while it holds something on.
 */
object Rescue {
    const val COMBO = "UUDU"

    /** A nightly next to the normal app has its own script, so they don't stop each other's. */
    private val NAME =
        "android_toolbox" + if (app.packageName.endsWith(".nightly")) "_nightly" else ""
    private val FILE = "/data/local/tmp/$NAME"
    private val ALIVE = "'$NAME[.]s[h]'" // Written like this so it can't find itself.

    /** The person has seen how to get out. Nothing turns on before that. */
    var known: Boolean
        get() = home.getBoolean("rescue_known", false)
        set(v) {
            home.edit().putBoolean("rescue_known", v).apply()
        }

    // What the app hears by itself

    private var keys = ""
    private var last = 0L

    /** Takes over the buttons while someone is trying it out. */
    var practice: ((Char) -> Unit)? = null

    /** From every screen of the app. True when the press is used up. */
    fun key(e: KeyEvent): Boolean {
        val k =
            when (e.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> 'U'
                KeyEvent.KEYCODE_VOLUME_DOWN -> 'D'
                else -> return false
            }
        val fresh = e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0
        practice?.let {
            if (fresh) it(k)
            return true
        }
        if (fresh) press(k, e.eventTime)
        return false
    }

    private fun press(k: Char, at: Long) {
        if (at - last > 700) keys = ""
        last = at
        keys = (keys + k).takeLast(8)
        if (keys.endsWith(COMBO)) {
            keys = ""
            buzz()
            go()
        }
    }

    /** One press moves several streams at once, and only the first one counts. */
    val volume =
        object : BroadcastReceiver() {
            private var heard = 0L

            override fun onReceive(c: Context, i: Intent) {
                if (alive || practice != null) return
                val now = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", 0)
                val was = i.getIntExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", 0)
                val t = SystemClock.uptimeMillis()
                if (now == was || t - heard < 60) return
                heard = t
                press(if (now > was) 'U' else 'D', t)
            }
        }

    // Turning everything off

    private var done = 0L

    /**
     * [answer] hears true when the outlet is off, and false when this app is too stuck to do it.
     */
    fun go(answer: (Boolean) -> Unit = {}) {
        val now = SystemClock.elapsedRealtime()
        if (practice != null || now - done < 4000) return answer(true)
        done = now
        val end = CountDownLatch(1)
        var r = Res.OK
        Work.main.post {
            CountdownActivity.now?.finishWith(false)
            AppLock.release()
        }
        val count = Plugs.on().count { it.id !in Held.firm }
        Work.io {
            try {
                r = Outlet.cut(emptyList())
            } finally {
                end.countDown()
            }
        }
        Thread {
            val ok = end.await(4, TimeUnit.SECONDS)
            if (ok && count > 0) tell(r)
            answer(ok)
        }
            .start()
    }

    private fun tell(r: Res) {
        Bus.say(if (r.ok) "Everything is off" else r.msg ?: "Something is still on")
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                    "rescue",
                    "Turned off with the volume buttons",
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
                .apply { setSound(null, null) }
        )
        nm.notify(
            9,
            Notification.Builder(app, "rescue")
                .setSmallIcon(R.drawable.ic_power_off)
                .setAutoCancel(true)
                .setContentTitle("The outlet is off")
                .setContentText(
                    "Your tools are still plugged in. Tap to pick which ones come back."
                )
                .setContentIntent(
                    PendingIntent.getActivity(
                        app,
                        9,
                        Intent(app, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                )
                .build(),
        )
    }

    private fun buzz() =
        app.getSystemService(Vibrator::class.java).let {
            if (it.hasVibrator()) it.vibrate(VibrationEffect.createOneShot(250, 255))
        }

    /** The script had to stop this app and put the settings back alone. True once after that. */
    fun forced(): Boolean {
        val at =
            try {
                Settings.Global.getString(app.contentResolver, "${NAME}_rescue")?.toLongOrNull()
            } catch (_: SecurityException) {
                null
            } ?: return false
        if (at == home.getLong("rescue_seen", 0)) return false
        home.edit().putLong("rescue_seen", at).commit()
        // One from before this app was installed again says nothing about now.
        return at * 1000 > app.packageManager.getPackageInfo(app.packageName, 0).firstInstallTime
    }

    // The listener outside the app

    /** The script is running, as far as this app knows. */
    @Volatile
    var alive = false
        private set

    private var sent: String? = null
    private val later = Runnable { Work.slow { settle() } }

    fun sync() {
        Work.main.removeCallbacks(later)
        Work.main.postDelayed(later, 400)
    }

    /**
     * Starts the script when something is on, keeps its way back fresh, and stops it when nothing
     * is.
     */
    @Synchronized
    private fun settle() {
        if (!Shell.ready) {
            alive = false
            sent = null
            return
        }
        val any = Plugs.on().isNotEmpty()
        val job = if (any) ",${KeyTricks.wanted().joinToString(",")}," else ""
        val undo = if (any) wayBack() else ""
        val state = "${bootCount()}/${BuildInfo.CODE}/$job/$undo"
        if (state == sent) return
        val before = home.getString("rescue_job", "")
        val script = app.assets.open("keys.sh").bufferedReader().readText()
        val same = "${bootCount()}/${script.hashCode()}/${app.applicationInfo.sourceDir}/$job"
        if (!any) {
            if (sent != null || before != "") Shell.run("pkill -f $ALIVE; rm -f $FILE.*")
            home.edit().remove("rescue_job").apply()
            alive = false
            sent = state
            return
        }
        val o =
            Shell.run(
                "umask 077; rm -f $FILE.undo; printf %s ${q(undo)} > $FILE.undo; " +
                    if (before == same) "pgrep -f $ALIVE" else "false"
            )
        if (!o.ok) {
            val s =
                Shell.run(
                    "umask 077; f=$FILE; pkill -f $ALIVE; rm -f \$f.sh; printf %s ${q(script)} > \$f.sh; setsid sh \$f.sh ${app.packageName} '$job' ${q(app.applicationInfo.sourceDir)} </dev/null >/dev/null 2>&1 & sleep 1; pgrep -f $ALIVE"
                )
            if (!s.ok) {
                alive = false
                Trouble.note("rescue", "listener didn't start: ${s.reason}")
                return
            }
            home.edit().putString("rescue_job", same).apply()
        }
        alive = true
        sent = state
        Work.ui { Bus.redraw() }
    }

    /** The same things the outlet does, as plain commands, for when the app can't. */
    private fun wayBack() =
        Ledger.all()
            .reversed()
            .flatMap { e ->
                if (e.table == null || e.key == null) e.undo
                else
                    listOf(
                        if (e.before == null) "settings delete ${e.table} ${q(e.key)}"
                        else "settings put ${e.table} ${q(e.key)} ${q(e.before)}"
                    )
            }
            .joinToString("\n")

    // Showing it

    /** Runs [then] right away, or after the person has seen the way out for the first time. */
    fun first(a: Screen, then: () -> Unit) {
        if (known) then() else show(a, then)
    }

    fun show(a: Screen, then: (() -> Unit)? = null) {
        val c = a.c
        val d = a.sheet { close ->
            val art = KeysArt(a, c)
            addView(
                a.text(if (then != null) "First, the way out" else "The way out", 26, 800).apply {
                    isAccessibilityHeading = true
                }
            )
            wide(
                a.text(
                    "If something goes wrong, press the volume buttons like this. Everything turns off, even when you can't see the screen.",
                    16,
                    400,
                    c.soft,
                ),
                6,
            )
            addView(art, LinearLayout.LayoutParams(FILL, dp(196)).apply { topMargin = dp(16) })
            val say =
                a.text("Try it now. Nothing turns off here.", 17, 700).apply {
                    gravity = android.view.Gravity.CENTER
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                }
            wide(say, 14)
            wide(
                a.text(
                    "About half a second between presses is fine. " +
                        (if (Shell.ready)
                            "It works over any app, even if this one is stuck. After a restart it waits for Shizuku."
                        else
                            "Without Shizuku it only works while the volume isn't already at its end, and not if this app is stuck.") +
                        " It can't help if the whole phone is frozen. Then hold Power and Volume Down until it restarts.",
                    14,
                    400,
                    c.soft,
                ),
                12,
            )
            val ok =
                a.button(
                    if (then != null) "Got it, turn it on" else "Got it",
                    R.drawable.ic_check,
                    Screen.Style.MAIN,
                ) {
                    known = true
                    close()
                    then?.invoke()
                }
            wide(ok, 20)
            var typed = ""
            var at = 0L
            practice = { k ->
                val now = SystemClock.uptimeMillis()
                if (now - at > 1200) typed = ""
                at = now
                typed = (typed + k).takeLast(8)
                val n = (COMBO.length downTo 0).first { typed.endsWith(COMBO.take(it)) }
                art.show(n, k == 'U')
                if (n == COMBO.length) {
                    typed = ""
                    buzz()
                    say.text = "That's it. You know the way out."
                    say.setTextColor(c.main)
                } else if (n <= 1 && typed.length > 1) {
                    say.text = "Up, up, down, up"
                    say.setTextColor(c.ink)
                }
            }
        }
        d.setOnDismissListener { practice = null }
    }
}

/** Presses that the script heard. Only the shell can call it. */
class KeyReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val keys = i.getStringExtra("keys") ?: return
        val wait = goAsync()
        if (keys == "rescue")
            Rescue.go { ok ->
                wait.resultData = if (ok) "done" else "stuck"
                wait.finish()
            }
        else {
            KeyTricks.heard(keys)
            wait.finish()
        }
    }
}

/**
 * A phone from the side, its volume button, and the four presses. Shows them in a loop until
 * someone tries.
 */
@SuppressLint("ViewConstructor")
class KeysArt(c: Context, private val colors: Colors) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val arrow = Path()
    private var step = 0
    private var up = true
    private var push = 0f
    private var mine = false
    private val glow = FloatArray(4)
    private var move: android.animation.ValueAnimator? = null

    init {
        contentDescription = "Volume up, up, down, up"
    }

    private val demo =
        object : Runnable {
            override fun run() {
                if (mine) return
                if (step >= 4) {
                    set(0)
                    postDelayed(this, 900)
                    return
                }
                up = Rescue.COMBO[step] == 'U'
                press()
                set(step + 1)
                postDelayed(this, if (step == 4) 1500 else 520)
            }
        }

    fun show(n: Int, isUp: Boolean) {
        mine = true
        removeCallbacks(demo)
        up = isUp
        press()
        set(n)
    }

    private fun press() {
        move?.cancel()
        if (!motionAllowed()) {
            push = 0f
            invalidate()
            return
        }
        move =
            android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 320
                addUpdateListener {
                    push = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    private fun set(n: Int) {
        step = n
        for (i in glow.indices) {
            val to = if (i < n) 1f else 0f
            if (!motionAllowed()) glow[i] = to
            else if (glow[i] != to)
                android.animation.ValueAnimator.ofFloat(glow[i], to).apply {
                    duration = 220
                    interpolator = ease
                    addUpdateListener {
                        glow[i] = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (motionAllowed()) postDelayed(demo, 700) else set(4)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(demo)
        move?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(g: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        p.style = Paint.Style.FILL
        r.set(0f, 0f, w, h)
        p.color = colors.second
        g.drawRoundRect(r, dpf(28), dpf(28), p)
        g.save()
        val clip = Path().apply { addRoundRect(r, dpf(28), dpf(28), Path.Direction.CW) }
        g.clipPath(clip)
        val side = w * .3f
        val top = dpf(26)
        // The button first, so it slides behind the phone when pressed.
        val mid = h * .55f
        val tall = dpf(46)
        for (isUp in listOf(true, false)) {
            val in1 = if (isUp == up) push else 0f
            val a = if (isUp) mid - tall else mid
            r.set(side - dpf(10), a, side + dpf(9) - dpf(6) * in1, a + tall)
            p.color = Colors.mix(colors.onSecond, colors.main, .3f + .7f * in1)
            val k = dpf(5)
            g.drawRoundRect(r, k, k, p)
            if (isUp) g.drawRect(r.left, r.bottom - k, r.right, r.bottom, p)
            else g.drawRect(r.left, r.top, r.right, r.top + k, p)
        }
        r.set(-dpf(90), top, side, h + dpf(60))
        p.color = if (colors.dark) Colors.mix(colors.onSecond, colors.bg, .35f) else colors.onSecond
        g.drawRoundRect(r, dpf(34), dpf(34), p)
        r.inset(dpf(7), dpf(7))
        p.color = colors.bg
        g.drawRoundRect(r, dpf(28), dpf(28), p)
        g.restore()
        // Four presses.
        val from = side + dpf(26)
        val each = (w - from - dpf(14)) / 4
        val big = minOf(each * .4f, dpf(24))
        for (i in 0..3) {
            val x = from + each * (i + .5f)
            val y = h / 2
            val on = glow[i]
            p.style = Paint.Style.FILL
            p.color = Colors.mix(colors.bg, colors.main, on)
            g.drawCircle(x, y, big * (1 + .08f * on), p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dpf(3.4f)
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            p.color = Colors.mix(colors.ink, colors.onMain, on)
            val s = big * .42f * if (Rescue.COMBO[i] == 'U') 1 else -1
            arrow.rewind()
            arrow.moveTo(x, y + s)
            arrow.lineTo(x, y - s)
            arrow.moveTo(x - Math.abs(s) * .85f, y - s * .15f)
            arrow.lineTo(x, y - s)
            arrow.lineTo(x + Math.abs(s) * .85f, y - s * .15f)
            g.drawPath(arrow, p)
        }
    }
}
