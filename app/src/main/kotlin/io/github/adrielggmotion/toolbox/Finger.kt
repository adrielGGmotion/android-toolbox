package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.concurrent.thread

/**
 * A reader under the screen sees the finger by the light of the screen, and a filter changes that
 * light. So while the phone waits for a finger, the filter leaves that spot alone. This side knows
 * where the spot is and whether the phone is locked, [FingerWatch] notices when an app asks, and
 * [ScreenEngine] makes the room.
 */
object Finger {
    private val cfg = Cfg("finger")

    /** Phones without a reader have nothing to do here. */
    @Volatile
    var fits = app.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        internal set

    val ways =
        listOf(
            ScreenEngine.HOLE to "Clear spot",
            ScreenEngine.LIGHT to "Bright spot",
            ScreenEngine.PAUSE to "No filter",
        )
    var way: String
        get() = cfg.str("way", if (usual) ScreenEngine.HOLE else "off")
        set(v) = cfg.set("way", v)

    val on
        get() = fits && way != "off"

    /**
     * Most phones with a reader on the side or the back need none of this, so they start without
     * it.
     */
    private val usual: Boolean
        get() =
            props != null ||
                isSamsung && Regex("SM-([SNGF]|A3[2-9]|A[5-9])\\d+").containsMatchIn(Build.MODEL)

    /**
     * Where Android's own code says that it is: x, y and radius in pixels. Many phones leave this
     * empty.
     */
    private val props: FloatArray? by lazy {
        try {
            val r = Resources.getSystem()
            val id = r.getIdentifier("config_udfps_sensor_props", "array", "android")
            r.getIntArray(id)
                .takeIf { it.size >= 3 && it[2] > 0 }
                ?.let { p ->
                    val s = natural()
                    floatArrayOf(p[0] / s.first, p[1] / s.second, p[2] * 1.15f / s.first)
                }
        } catch (_: Resources.NotFoundException) {
            null
        }
    }

    /** The size of the upright screen. */
    private fun natural(): Pair<Float, Float> =
        ScreenLook.size().let { minOf(it.x, it.y).toFloat() to maxOf(it.x, it.y).toFloat() }

    /** Where the spot is, as parts of the upright screen, and its radius as a part of the width. */
    var at: FloatArray
        get() =
            floatArrayOf(
                    cfg.int("x", -1) / 1000f,
                    cfg.int("y", -1) / 1000f,
                    cfg.int("r", -1) / 1000f,
                )
                .takeIf { it[0] >= 0 } ?: props ?: guess() ?: floatArrayOf(.5f, .885f, .12f)
        set(v) {
            cfg.set("x", (v[0] * 1000).toInt())
            cfg.set("y", (v[1] * 1000).toInt())
            cfg.set("r", (v[2] * 1000).toInt())
        }

    val placed
        get() = cfg.int("x", -1) >= 0

    val source
        get() =
            if (placed) "placed by hand"
            else if (props != null) "from Android"
            else if (guess() != null) "from the reader" else "a guess"

    /** Samsung's driver tells how many millimeters above the bottom edge the reader sits. */
    private fun guess(): FloatArray? {
        val mm =
            home.getString("finger_mm", null)?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }
                ?: return null
        if (mm.size < 3 || mm[0] !in 3f..80f) return null
        val (w, h) = natural()
        val px = app.resources.displayMetrics.ydpi / 25.4f
        return floatArrayOf(.5f, 1 - (mm[0] + mm[2].coerceIn(0f, 12f) / 2) * px / h, .12f)
    }

    /** Asks once. Runs on the io thread. */
    private fun ask() {
        if (!isSamsung || home.contains("finger_mm") || !Shell.ready) return
        val said = Shell.run("cat /sys/class/fingerprint/fingerprint/position")
        home.edit().putString("finger_mm", if (said.ok) said.out.trim().take(80) else "").commit()
    }

    private val lockedNow: Boolean
        get() {
            val k = app.getSystemService(KeyguardManager::class.java)
            return k.isDeviceSecure &&
                (k.isKeyguardLocked ||
                    !app.getSystemService(PowerManager::class.java).isInteractive)
        }

    /** What the other side said the last time. */
    @Volatile
    var said = ""
        private set

    /** The phone gave no clear spot, and the whole filter waited instead. */
    val noSpot
        get() = way == ScreenEngine.HOLE && "finger: ${ScreenEngine.PAUSE}" in said

    @Volatile
    var seen = 0
        private set

    /** Runs on the io thread, after the filters changed. */
    fun sync() {
        val use = on && Held.all().any { it in ScreenLook.ids }
        if (use) ask() else if (!Shell.bound) return
        Shell.finger(use, use && lockedNow)?.let { (n, s) ->
            seen = n
            said = s
        }
    }

    /** The screen went off or on, or someone unlocked the phone. */
    fun locked() {
        if (on && Held.all().any { it in ScreenLook.ids }) Work.io { if (Shell.bound) sync() }
    }

    /** For the report. Only names of parts, nothing about the finger or the person. */
    fun facts(): List<String> =
        if (!fits) listOf("No fingerprint reader")
        else
            listOf(
                "Fingerprint: $way, ${at.joinToString(" ") { "%.3f".format(it) }} $source, asked $seen times, $said",
                "Reader says: ${home.getString("finger_mm", null)?.ifEmpty { "nothing" } ?: "not asked"}",
                "Reader parts: " +
                    android.hardware.fingerprint.FingerprintManager::class
                        .java
                        .methods
                        .map { it.name }
                        .filter { it.contains("sensor", true) || it.contains("udfps", true) }
                        .distinct()
                        .sorted()
                        .joinToString(" ")
                        .ifEmpty { "none" },
            )
}

/**
 * Runs inside Shizuku. Android writes a line in its log when a window gets the focus and when the
 * fingerprint reader starts or stops, so waiting for those lines costs almost nothing. The lines
 * are only compared, never kept.
 */
class FingerWatch(private val tell: (Boolean) -> String) {
    private val hand = Handler(HandlerThread("finger").apply { start() }.looper)
    private var log: Process? = null
    private var locked = false
    private var window = false
    private var reader = false
    private var told = false
    private var said = ""
    /** How many times an app asked for a finger. */
    var seen = 0
        private set

    private val late = Runnable {
        synchronized(this) {
            reader = false
            check()
        }
    }

    @Synchronized
    fun set(watch: Boolean, lock: Boolean): String {
        locked = watch && lock
        // Behind the lock screen everything is clear already, and with the screen off nobody asks.
        if (watch && !lock) listen() else hush()
        // Always again, because the filter may have changed under it.
        told = locked || window || reader
        said = tell(told)
        return said
    }

    private fun check() {
        val now = locked || window || reader
        if (now == told) return
        told = now
        if (now) seen++
        said = tell(now)
    }

    private fun hush() {
        log?.destroy()
        log = null
        window = false
        reader = false
        hand.removeCallbacks(late)
    }

    private fun listen() {
        if (log?.isAlive == true) return
        val p =
            ProcessBuilder(
                    "logcat",
                    "-b",
                    "events,system",
                    "-T",
                    "1",
                    "-v",
                    "raw",
                    "-e",
                    "Focus entering|(Started|Finishing).*[Ff]ingerprint",
                )
                .redirectErrorStream(true)
                .start()
        p.outputStream.close()
        log = p
        thread(isDaemon = true, name = "finger-log") {
            try {
                p.inputStream.bufferedReader().forEachLine { heard(it) }
            } catch (_: java.io.IOException) {}
        }
    }

    @Synchronized
    private fun heard(line: String) {
        if (log == null) return
        when (means(line)) {
            Sign.ASKS -> window = true
            Sign.OTHER -> window = false
            Sign.READS -> {
                reader = true
                hand.removeCallbacks(late)
                hand.postDelayed(late, 120_000)
            }
            Sign.DONE -> reader = false
            null -> return
        }
        check()
    }

    enum class Sign {
        ASKS,
        OTHER,
        READS,
        DONE,
    }

    companion object {
        private val asks =
            Regex("BiometricPrompt|biometrics\\.app|Fingerprint|Udfps", RegexOption.IGNORE_CASE)

        fun means(line: String): Sign? =
            when {
                "Focus entering" in line ->
                    if (asks.containsMatchIn(line.substringBefore(",reason"))) Sign.ASKS
                    else Sign.OTHER
                !line.trimStart().startsWith("[") || !line.contains("fingerprint", true) -> null
                "[Started]" in line ->
                    if (line.contains("Auth", true) || line.contains("Enroll", true)) Sign.READS
                    else null
                "[Finishing]" in line -> Sign.DONE
                else -> null
            }
    }
}

/** The bottom of a phone with a filter on it, and what each way does to the reader. */
private class SpotArt(c: Screen, private val way: String) : View(c) {
    private val colors = c.c
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = android.graphics.Path()
    private val print = c.getDrawable(R.drawable.ic_fingerprint)!!.mutate()

    override fun onDraw(g: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        clip.rewind()
        clip.addRoundRect(0f, 0f, w, h, dpf(13), dpf(13), android.graphics.Path.Direction.CW)
        g.clipPath(clip)
        val clear = way == ScreenEngine.PAUSE
        g.drawColor(if (clear) Color.rgb(214, 222, 240) else Color.rgb(96, 14, 14))
        val r = h * .36f
        if (!clear && way != "off") {
            p.color = if (way == ScreenEngine.LIGHT) Color.WHITE else Color.rgb(214, 222, 240)
            g.drawCircle(w / 2, h / 2, r, p)
        }
        val s = (r * .66f).toInt()
        print.setTint(
            if (way == "off") Color.rgb(200, 60, 50)
            else if (way == ScreenEngine.LIGHT) Color.rgb(150, 160, 175) else Color.rgb(50, 70, 120)
        )
        print.setBounds(
            (w / 2 - s).toInt(),
            (h / 2 - s).toInt(),
            (w / 2 + s).toInt(),
            (h / 2 + s).toInt(),
        )
        print.draw(g)
    }
}

fun Page.fingerSpot() {
    if (!Finger.fits) {
        note("This phone has no fingerprint reader, so there is nothing to do here.")
        return
    }
    val phone =
        PhoneArt(a, c) { g, w, h, p ->
            g.drawColor(Color.rgb(70, 12, 12))
            article(g, w, h * .8f, p, Color.rgb(170, 40, 32), 7)
            val (x, y, r) = Finger.at.let { Triple(it[0] * w, it[1] * h, it[2] * w) }
            val way = Finger.way
            if (way == ScreenEngine.PAUSE) {
                g.drawColor(c.bg)
                article(g, w, h * .8f, p, c.soft, 7)
            }
            if (way != "off") {
                p.color = if (way == ScreenEngine.LIGHT) Color.WHITE else Color.rgb(214, 222, 240)
                g.drawCircle(x, y, r * 1.25f, p)
            }
            a.getDrawable(R.drawable.ic_fingerprint)!!.mutate().run {
                setTint(if (way == "off") Color.rgb(200, 60, 50) else Color.rgb(50, 70, 120))
                val s = r * .95f
                setBounds((x - s).toInt(), (y - s).toInt(), (x + s).toInt(), (y + s).toInt())
                draw(g)
            }
        }
    hero(phone, 210)
    live { phone.invalidate() }
    fun put() {
        io {
            if (Held.all().any { it in ScreenLook.ids }) Held.resume() else Finger.sync()
            Bus.changed()
        }
    }

    gallery(
        "Over the reader",
        (Finger.ways + ("off" to "Nothing")).map { (id, n) -> Triple(id, n, SpotArt(a, id)) },
        64,
        { Finger.way },
    ) {
        Finger.way = it
        put()
    }
    val line = words("", 10)
    live {
        line.text =
            when (Finger.way) {
                ScreenEngine.HOLE ->
                    if (Finger.noSpot)
                        "This phone gives no clear spot for this filter, so the whole filter waits instead."
                    else "The filter leaves a round window there. You see the normal screen through it."
                ScreenEngine.LIGHT ->
                    "A white circle lights your finger. Try this one if the clear spot doesn't read."
                ScreenEngine.PAUSE ->
                    "The whole filter waits until you're done. The surest one, but bright at night."
                else -> "The filter stays over the reader. It may not know your finger then."
            }
    }

    val result =
        a.text(
            "Turns on a filter for a moment and asks for your finger. This never leaves the phone.",
            15,
            400,
            c.soft,
        )
    var stop: CancellationSignal? = null
    closing += { stop?.cancel() }
    card(18) {
        addView(a.text("Does it read?", 19, 700))
        wide(result, 4)
        wide(
            a.button("Try my finger", R.drawable.ic_fingerprint, Screen.Style.MAIN) {
                if (!Shell.ready) return@button ToolActions.needSheet(a, tool, Shell.needText())
                if (stop != null) return@button
                val s = CancellationSignal().also { stop = it }
                io {
                    val lent = Held.all().none { it in ScreenLook.colors }
                    if (lent) Held.turn("red", true)
                    val before = Finger.seen
                    fun end(words: (Boolean) -> String) = io {
                        Finger.sync()
                        val spotted = Finger.seen > before
                        if (lent) Held.turn("red", false)
                        Work.ui {
                            stop = null
                            result.text = words(spotted)
                        }
                        Bus.changed()
                    }
                    Work.ui {
                        if (a.isFinishing) return@ui end { "" }
                        val from = android.os.SystemClock.elapsedRealtime()
                        var misses = 0
                        try {
                            BiometricPrompt.Builder(a)
                                .setTitle("Does it read?")
                                .setSubtitle("Touch the reader like you always do")
                                .setConfirmationRequired(false)
                                .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK)
                                .setNegativeButton("Stop", a.mainExecutor) { _, _ ->
                                    end { "Stopped. Nothing was read." }
                                }
                                .build()
                                .authenticate(
                                    s,
                                    a.mainExecutor,
                                    object : BiometricPrompt.AuthenticationCallback() {
                                        override fun onAuthenticationFailed() {
                                            misses++
                                        }

                                        override fun onAuthenticationSucceeded(
                                            r: BiometricPrompt.AuthenticationResult
                                        ) {
                                            val t =
                                                (android.os.SystemClock.elapsedRealtime() - from) /
                                                    1000f
                                            end { spotted ->
                                                "It works. Read after %.1f seconds".format(t) +
                                                    (if (misses > 0)
                                                        ", with $misses ${if (misses == 1) "miss" else "misses"} first."
                                                    else ".") +
                                                    if (spotted || Finger.way == "off") ""
                                                    else
                                                        " But Android didn't tell that the question was there, so the filter never moved."
                                            }
                                        }

                                        override fun onAuthenticationError(
                                            code: Int,
                                            text: CharSequence?,
                                        ) {
                                            if (stop == null) return
                                            end {
                                                if (
                                                    code ==
                                                        BiometricPrompt
                                                            .BIOMETRIC_ERROR_NO_BIOMETRICS
                                                )
                                                    "Add a fingerprint in the phone's settings first."
                                                else if (misses > 0)
                                                    "It didn't read. Try another way above, or place the spot."
                                                else
                                                    text?.toString().orEmpty().ifEmpty {
                                                        "Stopped. Nothing was read."
                                                    }
                                            }
                                        }
                                    },
                                )
                        } catch (e: RuntimeException) {
                            end { "This phone can't ask right now." }
                        }
                    }
                }
            },
            14,
        )
    }

    val where = a.text("", 14, 400, c.soft)
    option(
        a.row {
            addView(a.icon(R.drawable.ic_point_scan, c.main, 22))
            gap(14)
            addView(
                a.column {
                    addView(a.text("Place the spot", 17, 600))
                    addView(where)
                },
                LinearLayout.LayoutParams(0, WRAP, 1f),
            )
            addView(a.icon(R.drawable.ic_chevron_right, c.soft, 22))
            minimumHeight = dp(60)
            foreground = pressable(null, c.ink, 6)
            role("android.widget.Button")
            setOnClickListener { lab("finger") }
        },
        6,
        6,
    )
    live {
        where.text =
            if (Finger.placed) "You put it there"
            else if (Finger.source == "a guess") "My best guess. Check it once."
            else "This phone told where it is"
    }
    note(
        "It works on the lock screen, and when an app asks for your finger. Rests while no filter is on."
    )
    how(
        "A reader under the screen sees your finger by the light of the pixels. Red or dim light fools it. Android's log says when it starts to look, and Shizuku lets the app read that line. For the clear spot, the filter moves to a live copy of the screen, and a second copy without colors, cut to a circle, goes above it.",
        "logcat -b events | grep input_focus",
    )
}

/** Full screen: drag the circle to where the reader is. */
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class FingerPlace(private val s: LabActivity) : FrameLayout(s) {
    private var at = Finger.at
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val print = s.getDrawable(R.drawable.ic_fingerprint)!!.mutate()
    private var dx = 0f
    private var dy = 0f

    init {
        setWillNotDraw(false)
        setBackgroundColor(Color.rgb(46, 10, 10))
        val ink = Color.rgb(255, 214, 206)
        addView(
            s.column {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(
                    s.text("Where is your reader?", 26, 800, ink).apply { gravity = Gravity.CENTER }
                )
                wide(
                    s.text("Drag the circle there. Your lock screen shows the place.", 16, 400, ink)
                        .apply { gravity = Gravity.CENTER },
                    6,
                )
                wide(
                    s.row {
                        gravity = Gravity.CENTER
                        addView(s.button("Smaller") { size(-.012f) })
                        gap(8)
                        addView(s.button("Bigger") { size(.012f) })
                    },
                    22,
                )
                addView(
                    s.button("Done", R.drawable.ic_check, Screen.Style.MAIN) {
                        Finger.at = at
                        Work.io {
                            if (Held.all().any { it in ScreenLook.ids }) Held.resume()
                            Bus.changed()
                        }
                        s.finish()
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(10) },
                )
            },
            LayoutParams(FILL, WRAP, Gravity.TOP).apply { setMargins(dp(24), dp(96), dp(24), 0) },
        )
    }

    private fun size(by: Float) {
        at = at.copyOf().also { it[2] = (it[2] + by).coerceIn(.06f, .25f) }
        invalidate()
    }

    override fun onDraw(g: Canvas) {
        val x = at[0] * width
        val y = at[1] * height
        val r = at[2] * width
        p.color = Color.rgb(224, 230, 246)
        g.drawCircle(x, y, r, p)
        print.setTint(Color.rgb(60, 80, 130))
        val k = r * .6f
        print.setBounds((x - k).toInt(), (y - k).toInt(), (x + k).toInt(), (y + k).toInt())
        print.draw(g)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // From anywhere: the circle jumps up to a far finger, and else follows from where
                // it was grabbed.
                val near =
                    Math.hypot(
                        (e.x - at[0] * width).toDouble(),
                        (e.y - at[1] * height).toDouble(),
                    ) < at[2] * width * 1.6
                dx = if (near) at[0] * width - e.x else 0f
                dy = if (near) at[1] * height - e.y else 0f
            }
        }
        at =
            at.copyOf().also {
                it[0] = ((e.x + dx) / width).coerceIn(.05f, .95f)
                it[1] = ((e.y + dy) / height).coerceIn(.4f, .98f)
            }
        invalidate()
        return true
    }
}
