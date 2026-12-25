package io.github.adrielggmotion.toolbox

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Who made this: three cards in one group, round on the outside. The picture is inside the app, so nothing is loaded from anywhere. */
@SuppressLint("ViewConstructor")
class MeCards(private val a: Screen) : LinearLayout(a) {
    private val pink = a.getColor(android.R.color.system_accent3_200) // The same in dark, where it can shine.

    init {
        orientation = VERTICAL
        addView(Cookie(a, pink), LayoutParams(FILL, WRAP))
        addView(LinearLayout(a).apply {
            addView(piece("Profile", "GitHub profile", R.drawable.ic_person, a.c.main, a.c.onMain, false, "https://github.com/adrielGGmotion"), LayoutParams(0, FILL, 1f).apply { marginEnd = dp(GAP) })
            addView(piece("Sponsor", "GitHub Sponsors", R.drawable.ic_favorite, pink, a.getColor(android.R.color.system_accent3_900), true, "https://github.com/sponsors/adrielGGmotion"), LayoutParams(0, FILL, 1f))
        }, LayoutParams(FILL, WRAP).apply { topMargin = dp(GAP) })
    }

    /** One of the two cards below. Its corners go round while it's pressed. */
    @SuppressLint("ClickableViewAccessibility")
    private fun piece(label: String, says: String, icon: Int, box: Int, ink: Int, last: Boolean, page: String): View {
        val back = GradientDrawable().apply { setColor(box) }
        fun corners(t: Float) {
            fun r(at: Int) = dpf(at + (BIG - at) * t)
            val left = r(if (last) SMALL else BIG)
            val right = r(if (last) BIG else SMALL)
            val top = r(SMALL)
            back.cornerRadii = floatArrayOf(top, top, top, top, right, right, left, left)
        }
        corners(0f)
        val b = a.button(label, icon) { a.open(Intent(Intent.ACTION_VIEW, Uri.parse(page)), "This phone has no browser to open it with.") } as IconText
        b.background = pressable(back, ink, BIG)
        b.setTextColor(ink)
        b.tint(ink)
        b.textSize = 18f
        b.minimumHeight = dp(76)
        b.contentDescription = "$says, opens in the browser"
        var at = 0f
        var run: ValueAnimator? = null
        b.setOnTouchListener { _, e ->
            val to = when (e.actionMasked) { MotionEvent.ACTION_DOWN -> 1f; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 0f; else -> return@setOnTouchListener false }
            run?.cancel()
            if (motionAllowed()) run = ValueAnimator.ofFloat(at, to).apply {
                duration = if (to == 1f) 140 else 360
                interpolator = ease
                addUpdateListener { at = it.animatedValue as Float; corners(at) }
                start()
            }
            false
        }
        return b
    }

    companion object { const val BIG = 32; const val SMALL = 6; const val GAP = 3 }
}

/** The picture in a cookie with nine bumps, on more cookies. They turn like a knob, and the picture stays upright. */
@SuppressLint("ViewConstructor")
private class Cookie(a: Screen, private val pink: Int) : LinearLayout(a) {
    private val c = a.c
    private val face = BitmapFactory.decodeResource(resources, R.drawable.me, BitmapFactory.Options().apply { inScaled = false })
    private val photo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val clip = Path()
    private var x = 0f
    private var y = 0f
    private var r = 0f
    private var turn = 0f // In bumps: at 1 every cookie looks like it did at 0.
    private var bloom = if (motionAllowed()) 0f else 1f
    private var run: ValueAnimator? = null
    private var speed: VelocityTracker? = null
    private val slop = ViewConfiguration.get(a).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var held = false

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        setPadding(dp(24), dp(214), dp(24), dp(22))
        addView(a.text("Made by", 16, 500, c.onOn))
        addView(a.text("Adriel", 46, 800, c.onOn).apply { letterSpacing = -.03f; includeFontPadding = false })
        addView(a.text("adrielGGmotion", 17, 500, c.onOn).apply { alpha = .8f })
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        r = minOf(w * .315f, dpf(118))
        x = w - r * 1.22f
        y = r * 1.24f
        val s = r * 2 / minOf(face.width, face.height)
        photo.shader = BitmapShader(face, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(x - face.width * s / 2, y - face.height * s / 2) })
        }
        val big = dpf(MeCards.BIG)
        val small = dpf(MeCards.SMALL)
        clip.rewind()
        clip.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), floatArrayOf(big, big, big, big, small, small, small, small), Path.Direction.CW)
        if (bloom == 0f && run == null) spin(0f, 1f, 1100) { bloom = it }
    }

    override fun onDraw(g: Canvas) {
        g.save()
        g.clipPath(clip)
        g.drawColor(c.on)
        val open = bloom
        layer(g, 1.86f, -.35f, .5f, Colors.mix(c.on, c.main, if (c.dark) .16f else .14f), open)
        layer(g, 1.50f, .55f, .25f, Colors.mix(c.on, c.main, if (c.dark) .42f else .36f), open)
        layer(g, 1.22f, -.8f, .5f, pink, open)
        layer(g, 1.08f, 1f, 0f, c.on, open)
        cookie(x, y, r * (.8f + .2f * open), turn + open)
        g.drawPath(shape, photo)
        g.restore()
    }

    private fun layer(g: Canvas, size: Float, ratio: Float, shift: Float, color: Int, open: Float) {
        p.color = color
        cookie(x, y, r * (1f + (size - 1f) * open), turn * ratio + shift + open * (1 + ratio))
        g.drawPath(shape, p)
    }

    /** Material's nine sided cookie: a star with nine points where every corner is as round as it gets. */
    private fun cookie(x: Float, y: Float, size: Float, turn: Float) {
        val out = size / .938f
        fun point(i: Int): Pair<Float, Float> {
            val l = if (i % 2 == 0) out else out * .8f
            val angle = (i * 20.0 - 90 + turn * 40) * Math.PI / 180
            return x + l * cos(angle).toFloat() to y + l * sin(angle).toFloat()
        }
        shape.rewind()
        var here = point(0)
        val before = point(-1 + 18)
        shape.moveTo((before.first + here.first) / 2, (before.second + here.second) / 2)
        for (i in 0 until 18) {
            val next = point(i + 1)
            shape.quadTo(here.first, here.second, (here.first + next.first) / 2, (here.second + next.second) / 2)
            here = next
        }
        shape.close()
    }

    // Turning it

    private fun turnTo(t: Float) {
        if (floor(t) != floor(turn)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        turn = t
        invalidate()
    }

    private fun spin(from: Float, to: Float, time: Long, step: (Float) -> Unit) {
        run?.cancel()
        run = ValueAnimator.ofFloat(from, to).apply {
            duration = time
            interpolator = if (time > 1000) android.view.animation.PathInterpolator(.05f, .8f, .15f, 1f) else spring
            addUpdateListener { step(it.animatedValue as Float); invalidate() }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (hypot(e.x - x, e.y - y) > r * 1.5f) return false
                downX = e.x; downY = e.y; lastX = e.x; held = false
                speed = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_MOVE -> {
                // Up and down still scrolls the page.
                if (!held && abs(e.x - downX) > slop && abs(e.x - downX) > abs(e.y - downY)) {
                    held = true
                    run?.cancel(); bloom = 1f
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                if (held) { turnTo(turn + (e.x - lastX) / (r * BUMP) * if (downY > y) -1 else 1); lastX = e.x }
            }
            MotionEvent.ACTION_UP -> {
                speed?.addMovement(e)
                speed?.computeCurrentVelocity(1000)
                val v = speed?.xVelocity ?: 0f
                val push = if (held) (v / (r * BUMP) * .35f * if (downY > y) -1 else 1).coerceIn(-14f, 14f) else 1f
                val end = (turn + push).roundToInt().toFloat()
                run?.cancel(); bloom = 1f
                if (motionAllowed()) spin(turn, end, if (abs(push) > 2) 1400 else 420) { turnTo(it) } else turnTo(end)
                speed?.recycle(); speed = null
            }
            MotionEvent.ACTION_CANCEL -> { speed?.recycle(); speed = null; if (held) turnTo(turn.roundToInt().toFloat()) }
        }
        speed?.addMovement(e)
        return true
    }

    private companion object { const val BUMP = .698f /* 40 degrees, the way from one bump to the next */ }
}
