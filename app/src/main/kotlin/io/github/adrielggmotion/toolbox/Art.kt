package io.github.adrielggmotion.toolbox

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * A small beach with a jangada, the sail raft of Ceará. It's painted through the same math as the
 * real screen, so it shows what a color tool will do before it does it.
 */
class BeachView(c: Context, private val radius: Float = dpf(28)) : View(c) {
    var matrix: FloatArray = ScreenEngine.IDENTITY
        set(v) {
            field = v
            invalidate()
        }

    var dots = 0
        set(v) {
            field = v
            dotPaint = if (v == 0) null else Dots.paint(v, 0, dp(3))
            invalidate()
        }

    private var dotPaint: Paint? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val clip = Path()

    private fun col(r: Int, g: Int, b: Int) = ScreenLook.shade(matrix, Color.rgb(r, g, b))

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        clip.rewind()
        clip.addRoundRect(0f, 0f, w, h, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        val sea = h * .58f

        p.shader =
            LinearGradient(
                0f,
                0f,
                0f,
                sea,
                intArrayOf(col(46, 134, 193), col(122, 204, 214), col(255, 214, 140)),
                floatArrayOf(0f, .6f, 1f),
                Shader.TileMode.CLAMP,
            )
        canvas.drawRect(0f, 0f, w, sea, p)
        p.shader = null
        // Sun with its glow on the water
        val sx = w * .74f
        p.color = col(255, 236, 170)
        canvas.drawCircle(sx, sea - h * .10f, h * .13f, p)
        p.color = col(255, 196, 64)
        canvas.drawCircle(sx, sea - h * .10f, h * .10f, p)
        // Far clouds
        p.color = col(236, 248, 250)
        cloud(canvas, w * .30f, h * .20f, h * .055f)
        cloud(canvas, w * .90f, h * .13f, h * .040f)

        p.shader =
            LinearGradient(
                0f,
                sea,
                0f,
                h * .84f,
                col(20, 138, 150),
                col(64, 196, 184),
                Shader.TileMode.CLAMP,
            )
        canvas.drawRect(0f, sea, w, h, p)
        p.shader = null
        p.color = col(255, 214, 120)
        for (i in 0..4) {
            val y = sea + h * (.025f + i * .045f)
            val half = h * (.09f - i * .012f)
            canvas.drawRoundRect(sx - half, y, sx + half, y + h * .014f, h, h, p)
        }
        jangada(canvas, w * .47f, sea + h * .13f, h * .46f)

        // Wet sand, foam, dry sand
        dune(canvas, w, h, .80f, .035f, col(246, 252, 248))
        dune(canvas, w, h, .825f, .035f, col(214, 164, 104))
        dune(canvas, w, h, .87f, .05f, col(244, 206, 142))
        palm(canvas, w * .10f, h * .98f, h * .72f)
        dotPaint?.let { canvas.drawPaint(it) }
        canvas.restore()
    }

    private fun cloud(c: Canvas, x: Float, y: Float, s: Float) {
        c.drawRoundRect(x - s * 2.4f, y, x + s * 2.4f, y + s, s, s, p)
        c.drawRoundRect(x - s * 1.1f, y - s * .7f, x + s * 1.5f, y + s * .6f, s, s, p)
    }

    private fun dune(c: Canvas, w: Float, h: Float, top: Float, bend: Float, color: Int) {
        p.color = color
        path.rewind()
        path.moveTo(0f, h * (top + bend))
        path.cubicTo(
            w * .3f,
            h * (top - bend),
            w * .6f,
            h * (top + bend * 2.2f),
            w,
            h * (top - bend * .4f),
        )
        path.lineTo(w, h)
        path.lineTo(0f, h)
        path.close()
        c.drawPath(path, p)
    }

    private fun jangada(c: Canvas, x: Float, base: Float, s: Float) {
        p.color = col(16, 104, 118)
        c.drawOval(x - s * .42f, base - s * .01f, x + s * .46f, base + s * .07f, p)
        // The curved mast and its one big sail
        path.rewind()
        path.moveTo(x - s * .10f, base - s * .04f)
        path.quadTo(x - s * .16f, base - s * .62f, x + s * .10f, base - s * 1.0f)
        path.quadTo(x + s * .10f, base - s * .42f, x + s * .46f, base - s * .16f)
        path.quadTo(x + s * .16f, base - s * .10f, x - s * .10f, base - s * .12f)
        path.close()
        p.color = col(255, 250, 240)
        c.drawPath(path, p)
        c.save()
        c.clipPath(path)
        p.color = col(232, 74, 62)
        c.drawRect(x - s, base - s * .62f, x + s, base - s * .48f, p)
        p.color = col(250, 170, 40)
        c.drawRect(x - s, base - s * .44f, x + s, base - s * .38f, p)
        c.restore()
        path.rewind()
        path.moveTo(x - s * .38f, base - s * .05f)
        path.quadTo(x, base + s * .03f, x + s * .42f, base - s * .07f)
        path.lineTo(x + s * .36f, base + s * .02f)
        path.quadTo(x, base + s * .08f, x - s * .32f, base + s * .02f)
        path.close()
        p.color = col(140, 84, 48)
        c.drawPath(path, p)
    }

    private fun palm(c: Canvas, x: Float, base: Float, s: Float) {
        p.color = col(116, 74, 46)
        path.rewind()
        path.moveTo(x - s * .045f, base)
        path.quadTo(x - s * .02f, base - s * .5f, x + s * .12f, base - s * .86f)
        path.lineTo(x + s * .155f, base - s * .85f)
        path.quadTo(x + s * .05f, base - s * .5f, x + s * .045f, base)
        path.close()
        c.drawPath(path, p)
        val tx = x + s * .135f
        val ty = base - s * .86f
        val leaves =
            arrayOf(
                -.52f to .16f,
                -.44f to -.10f,
                -.16f to -.24f,
                .20f to -.24f,
                .46f to -.08f,
                .50f to .18f,
            )
        for ((i, l) in leaves.withIndex()) {
            p.color = if (i % 2 == 0) col(26, 122, 78) else col(38, 152, 92)
            val ex = tx + l.first * s
            val ey = ty + l.second * s
            path.rewind()
            path.moveTo(tx, ty)
            path.quadTo((tx + ex) / 2, minOf(ty, ey) - s * .15f, ex, ey)
            path.quadTo((tx + ex) / 2, minOf(ty, ey) - s * .02f, tx, ty + s * .03f)
            path.close()
            c.drawPath(path, p)
        }
        p.color = col(150, 96, 40)
        c.drawCircle(tx - s * .03f, ty + s * .045f, s * .035f, p)
        c.drawCircle(tx + s * .035f, ty + s * .05f, s * .035f, p)
    }
}

/**
 * Two balls, one at 60 steps a second and one at full speed. You see the difference, or you don't.
 */
class RaceView(c: Context, private val colors: Colors, private val measured: (Int) -> Unit) :
    View(c), Choreographer.FrameCallback {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var start = 0L
    private var now = 0L
    private var frames = 0
    private var since = 0L

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start = System.nanoTime()
        since = start
        frames = 0
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(this)
        super.onDetachedFromWindow()
    }

    override fun doFrame(t: Long) {
        now = t
        frames++
        if (t - since > 1_000_000_000L) {
            measured(Math.round(frames * 1e9 / (t - since)).toInt())
            frames = 0
            since = t
        }
        if (isShown) invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(canvas: Canvas) {
        val lane = height / 2f
        val secs = (now - start) / 1e9
        val rates = doubleArrayOf(30.0, 0.0)
        for (i in 0..1) {
            val y = lane * i
            p.color = colors.cardHigh
            canvas.drawRoundRect(
                0f,
                y + dpf(4),
                width.toFloat(),
                y + lane - dpf(4),
                dpf(20),
                dpf(20),
                p,
            )
            val t = if (rates[i] > 0) Math.floor(secs * rates[i]) / rates[i] else secs
            val r = lane * .26f
            val from = dpf(104)
            val span = width - r * 2 - dp(12) - from
            val k = (t * .45) % 1.0
            p.color = if (i == 0) colors.soft else colors.main
            canvas.drawCircle((from + r + span * k).toFloat(), y + lane / 2, r, p)
            p.color = colors.soft
            p.textSize = dpf(13)
            p.typeface = Fonts.of(600)
            canvas.drawText(
                if (i == 0) "30 Hz" else "Your screen",
                dpf(20),
                y + lane / 2 + dpf(5),
                p,
            )
        }
    }
}

/**
 * One socket of the power strip. A tool that is on hangs in it by its cable; pull it down to
 * unplug.
 */
@SuppressLint("ViewConstructor")
class StripSocket(
    c: Context,
    private val colors: Colors,
    private val tool: Tool?,
    private val index: Int,
    fresh: Boolean,
    private val pulled: () -> Unit,
) : View(c) {
    private val glyph = tool?.let { c.getDrawable(it.icon)!!.mutate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val name =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Fonts.of(600)
            textSize = dpf(13)
            textAlign = Paint.Align.CENTER
            color = colors.ink
        }
    private val box = RectF()
    private val cable = Path()
    private var drop = if (fresh && motionAllowed()) 1f else 0f
    private var from = 0f
    private var held = false
    private val hold = Runnable {
        held = true
        isPressed = false
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        performLongClick()
    }

    /** Pulled out with a tap. The plug hangs under its socket until it's put back. */
    var out = false
        set(v) {
            if (field == v) return
            field = v
            say()
            if (!isLaidOut) {
                drop = rest
                invalidate()
            } else {
                glide(rest, if (v) 300 else 240)
                postDelayed({ swing(if (index % 2 == 0) .6f else -.6f) }, 90)
            }
        }

    private val rest
        get() = if (out) OUT else 0f

    private fun say() {
        if (tool != null)
            contentDescription =
                "${tool.name}, " +
                    if (out) "pulled out" else if (live) "plugged in" else "plugged in, off"
    }

    private var downY = 0f
    private var downX = 0f
    private var dragging = false
    private var power = 1f
    private val sway = Sway { invalidate() }
    private var shut = 0f
    private val blink =
        object : Runnable {
            override fun run() {
                if (!isShown || !hasWindowFocus() || !motionAllowed()) return
                ValueAnimator.ofFloat(0f, 1f, 0f).apply {
                    duration = 190
                    addUpdateListener {
                        shut = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
                again()
            }
        }

    private fun again() {
        removeCallbacks(blink)
        if (tool == null) postDelayed(blink, 2600L + (Math.random() * 7000).toLong())
    }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has) again() else removeCallbacks(blink)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blink)
        removeCallbacks(hold)
        super.onDetachedFromWindow()
    }

    fun swing(force: Float) = sway.push(force)

    /** Without power the plug stays in its socket, but pale. */
    var live = true
        set(v) {
            if (field == v) return
            field = v
            say()
            if (!isLaidOut || !motionAllowed()) {
                power = if (v) 1f else 0f
                invalidate()
                return
            }
            // One after the other, like the lights in a hall.
            ValueAnimator.ofFloat(power, if (v) 1f else 0f).apply {
                duration = 260
                startDelay = 55L * index.coerceAtMost(8)
                addUpdateListener {
                    power = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
            postDelayed({ swing(if (index % 2 == 0) .35f else -.35f) }, 55L * index.coerceAtMost(8))
        }

    init {
        if (tool == null) importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        else {
            say()
            isFocusable = true
            role("android.widget.Button")
            // Pulling is hard to do with a screen reader.
            addAccessibilityAction("Remove from the outlet")
        }
    }

    private fun addAccessibilityAction(label: String) {
        accessibilityDelegate =
            object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    v: View,
                    i: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(v, i)
                    i.className = "android.widget.Button"
                    i.addAction(
                        android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                            R.drawable.ic_close,
                            label,
                        )
                    )
                }

                override fun performAccessibilityAction(
                    v: View,
                    action: Int,
                    args: android.os.Bundle?,
                ): Boolean {
                    if (action == R.drawable.ic_close) {
                        pulled()
                        return true
                    }
                    return super.performAccessibilityAction(v, action, args)
                }
            }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (drop > rest) {
            glide(rest, 420)
            postDelayed({ swing(.7f) }, 260)
        }
    }

    private fun glide(to: Float, ms: Long, end: () -> Unit = {}) {
        ValueAnimator.ofFloat(drop, to).apply {
            duration = if (motionAllowed()) ms else 0
            interpolator = if (to == 1f) ease else spring
            addUpdateListener {
                drop = it.animatedValue as Float
                invalidate()
                if (to == 1f && drop == to) end()
            }
            start()
        }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(94), dp(HEIGHT))

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val top = dpf(BAR_TOP)
        val bh = dpf(BAR_H)
        val sw = dpf(74)
        val sh = dpf(58)
        box.set(cx - sw / 2, top + (bh - sh) / 2, cx + sw / 2, top + (bh + sh) / 2)
        val recess =
            Colors.mix(
                colors.on,
                if (colors.dark) Color.BLACK else colors.main,
                if (colors.dark) .35f else .16f,
            )
        canvas.drawPath(Socket.path(box), Socket.paint(recess, dpf(10)))
        p.color = Colors.mix(colors.on, colors.onOn, .78f)
        Socket.holes(canvas, box, p, if (tool == null) shut else 0f)
        if (tool == null || glyph == null) return

        val dy = drop * dpf(96)
        val full =
            when (index % 3) {
                0 -> colors.main
                1 -> colors.onOn
                else ->
                    if (colors.mono) colors.main
                    else if (colors.dark) colors.third
                    else Colors.mix(colors.third, colors.onThird, .45f)
            }
        val hue = Colors.mix(full, colors.on, .72f * (1 - power))
        // The cable first, so the plug sits on it
        cable.rewind()
        val by = box.bottom + dy - dpf(8)
        cable.moveTo(cx, by)
        val side = if (index % 2 == 0) 1 else -1
        val s = sway.at * dpf(26)
        cable.cubicTo(
            cx,
            by + dpf(34),
            cx + side * dpf(30) + s * .7f,
            height - dpf(30),
            cx + side * dpf(14) + s,
            height + dpf(20),
        )
        p.style = Paint.Style.STROKE
        p.strokeWidth = dpf(6)
        p.strokeCap = Paint.Cap.ROUND
        p.color = Colors.mix(hue, colors.bg, .25f)
        canvas.drawPath(cable, p)
        p.style = Paint.Style.FILL
        box.inset(dpf(3), dpf(3))
        box.offset(0f, dy)
        canvas.drawPath(Socket.path(box), Socket.paint(hue, dpf(10)))
        val g = dpf(26).toInt()
        val fg = if (Color.luminance(hue) > .4f) Color.rgb(20, 20, 20) else Color.WHITE
        glyph.setTint(Colors.mix(Colors.mix(colors.onOn, colors.on, .3f), fg, power))
        glyph.setBounds(
            (cx - g / 2).toInt(),
            (box.centerY() - g / 2).toInt(),
            (cx + g / 2).toInt(),
            (box.centerY() + g / 2).toInt(),
        )
        glyph.draw(canvas)
        val label =
            android.text.TextUtils.ellipsize(
                    tool.name,
                    android.text.TextPaint(name),
                    width - dpf(6),
                    android.text.TextUtils.TruncateAt.END,
                )
                .toString()
        // The name stays while the plug only hangs there.
        name.alpha =
            ((1 - ((drop - rest) / (1 - rest)).coerceIn(0f, 1f)) * (.6f + .4f * power) * 255)
                .toInt()
        canvas.drawText(label, cx, top - dpf(9), name)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (tool == null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.y
                downX = e.x
                dragging = false
                held = false
                isPressed = true
                from = drop
                postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                // The page and the strip can both scroll, so they wait until it's clear that this
                // isn't a pull.
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (held) return true
                val d = e.y - downY
                if (kotlin.math.hypot(d, e.x - downX) > dp(8)) removeCallbacks(hold)
                val side = kotlin.math.abs(e.x - downX)
                if (!dragging && d > dp(8) && d > side) dragging = true
                else if (!dragging && (d < -dp(8) || side > dp(8)))
                    parent.requestDisallowInterceptTouchEvent(false)
                if (dragging) {
                    val before = drop
                    drop = (from + d / dpf(96)).coerceIn(0f, 1f)
                    if (before < pull && drop >= pull) thunk(false)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                isPressed = false
                removeCallbacks(hold)
                if (held) {} else if (!dragging) performClick()
                else if (drop >= pull) glide(1f, 120) { pulled() } else glide(rest, 260)
            }
            MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                removeCallbacks(hold)
                if (!held) glide(rest, 260)
            }
        }
        return true
    }

    private val pull
        get() = rest + (1 - rest) * PULL

    companion object {
        const val HEIGHT = 170
        const val BAR_TOP = 30
        const val BAR_H = 80
        private const val PULL = .42f
        private const val OUT = .5f
    }
}

/** The body of the strip, behind the sockets. It runs off the right edge of the screen. */
class StripBody(private val colors: Colors) : android.graphics.drawable.Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val b = bounds
        val top = b.top + dpf(StripSocket.BAR_TOP)
        val h = dpf(StripSocket.BAR_H)
        p.color = Colors.mix(colors.on, Color.BLACK, if (colors.dark) .35f else .14f)
        canvas.drawRoundRect(
            b.left.toFloat(),
            top + dpf(5),
            b.right + dpf(60),
            top + h + dpf(5),
            dpf(26),
            dpf(26),
            p,
        )
        p.color = colors.on
        canvas.drawRoundRect(b.left.toFloat(), top, b.right + dpf(60), top + h, dpf(26), dpf(26), p)
    }

    override fun setAlpha(a: Int) {}

    override fun setColorFilter(f: android.graphics.ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * The rocker at the start of the strip. Off stops every tool but leaves it plugged in, on brings
 * them back.
 */
class Rocker(c: Context, private val colors: Colors) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var t = 0f
    private var moving: ValueAnimator? = null

    fun set(on: Boolean, any: Boolean) {
        isEnabled = any
        lit = on
        contentDescription = if (on) "Outlet, on" else "Outlet, off"
        isSelected = on
    }

    var lit = false
        private set(v) {
            if (field == v) return
            field = v
            moving?.cancel()
            val to = if (v) 1f else 0f
            if (!isLaidOut || !motionAllowed()) {
                t = to
                invalidate()
                return
            }
            moving =
                ValueAnimator.ofFloat(t, to).apply {
                    duration = 200
                    addUpdateListener {
                        t = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
        }

    init {
        contentDescription = "Outlet, off"
        isEnabled = false
        role("android.widget.Switch", true)
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(58), dp(StripSocket.HEIGHT))

    override fun onDraw(canvas: Canvas) {
        val top = dpf(StripSocket.BAR_TOP + 12)
        val h = dpf(StripSocket.BAR_H - 24)
        val l = dpf(14)
        val r = width - dpf(6)
        p.color = Colors.mix(colors.on, Color.BLACK, if (colors.dark) .55f else .35f)
        canvas.drawRoundRect(l, top, r, top + h, dpf(10), dpf(10), p)
        val inset = dpf(4)
        val off = Colors.mix(colors.on, Color.BLACK, .22f)
        val glow = if (colors.mono) Color.WHITE else Color.rgb(255, 92, 40)
        val half = (h - inset * 2) / 2
        p.color = Colors.mix(off, glow, t)
        canvas.drawRoundRect(l + inset, top + inset, r - inset, top + h - inset, dpf(7), dpf(7), p)
        // The pressed half is in shade
        p.color = fade(Color.BLACK, .28f)
        val y = top + inset + half * (1 - t)
        canvas.drawRoundRect(l + inset, y, r - inset, y + half, dpf(7), dpf(7), p)
        p.color =
            if (colors.mono) Colors.mix(colors.soft, Color.BLACK, t)
            else fade(Color.WHITE, .5f + .5f * t)
        val cx = (l + r) / 2
        canvas.drawRoundRect(
            cx - dpf(1.2f),
            top + inset + half * .28f,
            cx + dpf(1.2f),
            top + inset + half * .72f,
            dpf(2),
            dpf(2),
            p,
        )
        p.style = Paint.Style.STROKE
        p.strokeWidth = dpf(2.2f)
        canvas.drawCircle(cx, top + inset + half * 1.5f, dpf(4), p)
        p.style = Paint.Style.FILL
    }
}

/** A sound wave of the real noise, or of a buzz pattern. */
class WaveView(c: Context, private val color: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var levels: FloatArray = FloatArray(0)
        set(v) {
            field = v
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        p.color = color
        val n = levels.size
        if (n == 0) return
        val step = width / n.toFloat()
        for (i in 0 until n) {
            val h = maxOf(dpf(4), levels[i] * height)
            val x = step * i + step * .2f
            canvas.drawRoundRect(
                x,
                (height - h) / 2,
                x + step * .6f,
                (height + h) / 2,
                step,
                step,
                p,
            )
        }
    }

    companion object {
        fun of(pcm: ShortArray, bars: Int): FloatArray {
            val chunk = pcm.size / bars
            val peaks =
                FloatArray(bars) { b ->
                    var m = 0
                    for (i in 0 until 400) m =
                        maxOf(m, abs(pcm[b * chunk + i * (chunk / 400)].toInt()))
                    m / 32_000f
                }
            val top = peaks.max()
            return FloatArray(bars) { (peaks[it] / top) * (.55f + .45f * abs(sin(it * 1.3f))) }
        }
    }
}

/** Five points you can pull up and down, joined by one line: the shape of the sound. */
@android.annotation.SuppressLint("ViewConstructor")
class CurveView(
    c: Context,
    private val colors: Colors,
    private val names: List<String>,
    private val change: (Int, Int) -> Unit,
) : View(c) {
    private val at = IntArray(names.size)
    private val seen = FloatArray(names.size)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = android.graphics.Path()
    private var held = -1
    private val top
        get() = dpf(26)

    private val bottom
        get() = height - dpf(34)

    init {
        minimumHeight = dp(210)
        isFocusable = true
        contentDescription = "Shape of the sound"
        role("android.widget.SeekBar")
    }

    fun set(i: Int, v: Int) {
        if (at[i] == v && seen[i] == v.toFloat()) return
        at[i] = v
        if (held == i || !motionAllowed() || !isAttachedToWindow) {
            seen[i] = v.toFloat()
            invalidate()
            return
        }
        android.animation.ValueAnimator.ofFloat(seen[i], v.toFloat())
            .apply {
                duration = 260
                interpolator = ease
                addUpdateListener {
                    seen[i] = it.animatedValue as Float
                    invalidate()
                }
            }
            .start()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(210))

    private fun x(i: Int) = dpf(18) + (width - dpf(36)) * (i + .5f) / names.size

    private fun y(v: Float) = bottom - (v + 12) / 24 * (bottom - top)

    override fun onDraw(canvas: Canvas) {
        p.style = Paint.Style.FILL
        p.color = fade(colors.soft, .25f)
        canvas.drawRect(dpf(8), y(0f) - dpf(1) / 2, width - dpf(8), y(0f) + dpf(1) / 2, p)
        line.rewind()
        line.moveTo(0f, y(seen[0]))
        line.lineTo(x(0), y(seen[0]))
        for (i in 1 until names.size) {
            val m = (x(i - 1) + x(i)) / 2
            line.cubicTo(m, y(seen[i - 1]), m, y(seen[i]), x(i), y(seen[i]))
        }
        line.lineTo(width.toFloat(), y(seen.last()))
        p.style = Paint.Style.STROKE
        p.strokeWidth = dpf(4)
        p.strokeCap = Paint.Cap.ROUND
        p.color = colors.main
        canvas.drawPath(line, p)
        p.style = Paint.Style.FILL
        line.lineTo(width.toFloat(), bottom)
        line.lineTo(0f, bottom)
        line.close()
        p.color = fade(colors.main, .14f)
        canvas.drawPath(line, p)
        p.textAlign = Paint.Align.CENTER
        p.typeface = Fonts.of(700)
        for (i in names.indices) {
            val r = dpf(if (held == i) 15 else 11)
            p.color = colors.card
            canvas.drawCircle(x(i), y(seen[i]), r + dpf(4), p)
            p.color = colors.main
            canvas.drawCircle(x(i), y(seen[i]), r, p)
            p.textSize =
                13 *
                    resources.displayMetrics.density *
                    minOf(resources.configuration.fontScale, 1.3f)
            p.color = colors.soft
            canvas.drawText(names[i], x(i), height - dpf(8), p)
            val v = Math.round(seen[i])
            if (v != 0) {
                p.color = colors.main
                canvas.drawText(
                    if (v > 0) "+$v" else "$v",
                    x(i),
                    y(seen[i]) + if (seen[i] > 8) dpf(34) else -dpf(20),
                    p,
                )
            }
        }
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                val i = names.indices.minBy { Math.abs(x(it) - e.x) }
                if (Math.abs(y(seen[i]) - e.y) > dpf(44)) return false
                held = i
                parent.requestDisallowInterceptTouchEvent(true)
                tick()
                invalidate()
            }
            android.view.MotionEvent.ACTION_MOVE ->
                if (held >= 0) {
                    val v = Math.round((bottom - e.y) / (bottom - top) * 24 - 12).coerceIn(-12, 12)
                    if (v != at[held]) {
                        if (v == 0) tick()
                        set(held, v)
                        change(held, v)
                    }
                }
            android.view.MotionEvent.ACTION_UP,
            android.view.MotionEvent.ACTION_CANCEL -> {
                held = -1
                invalidate()
            }
        }
        return true
    }
}
