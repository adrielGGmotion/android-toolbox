package io.github.adrielggmotion.toolbox

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

// The cards of the settings: groups with big corners outside and small ones inside.

/** One card. With an [ink] it can be pressed, and goes round while it is. */
class Piece(val view: View, val color: Int, val ink: Int? = null, val wide: Float = 1f)

@SuppressLint("ViewConstructor")
class Cards(c: Context) : LinearLayout(c) {
    private val lines = ArrayList<List<Pair<Piece, GradientDrawable>>>()

    init {
        orientation = VERTICAL
    }

    fun line(vararg pieces: Piece): Cards {
        val made = pieces.map { it to GradientDrawable().apply { setColor(it.color) } }
        lines += made
        val top = if (lines.size == 1) 0 else dp(GAP)
        if (made.size == 1)
            addView(dress(made[0]), LayoutParams(FILL, WRAP).apply { topMargin = top })
        else
            addView(
                LinearLayout(context).apply {
                    made.forEachIndexed { i, p ->
                        addView(
                            dress(p),
                            LayoutParams(0, FILL, p.first.wide).apply {
                                if (i > 0) marginStart = dp(GAP)
                            },
                        )
                    }
                },
                LayoutParams(FILL, WRAP).apply { topMargin = top },
            )
        lines.forEachIndexed { y, l ->
            l.forEachIndexed { x, p -> p.second.cornerRadii = corners(x, y, 0f) }
        }
        return this
    }

    private fun corners(x: Int, y: Int, t: Float): FloatArray {
        val last = lines[y].lastIndex
        fun r(big: Boolean) = dpf(if (big) BIG else SMALL + (BIG - SMALL) * t)
        val tl = r(y == 0 && x == 0)
        val tr = r(y == 0 && x == last)
        val bl = r(y == lines.lastIndex && x == 0)
        val br = r(y == lines.lastIndex && x == last)
        return floatArrayOf(tl, tl, tr, tr, br, br, bl, bl)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun dress(p: Pair<Piece, GradientDrawable>): View {
        val (piece, back) = p
        val v = piece.view
        v.background = back
        v.tag = back
        val ink = piece.ink ?: return v
        v.background = RippleDrawable(ColorStateList.valueOf(fade(ink, .14f)), back, null)
        var at = 0f
        var run: ValueAnimator? = null
        v.setOnTouchListener { _, e ->
            val to =
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> 1f
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL -> 0f
                    else -> return@setOnTouchListener false
                }
            run?.cancel()
            val y = lines.indexOfFirst { l -> l.any { it.first === piece } }
            val x = lines[y].indexOfFirst { it.first === piece }
            if (motionAllowed())
                run =
                    ValueAnimator.ofFloat(at, to).apply {
                        duration = if (to == 1f) 140 else 360
                        interpolator = ease
                        addUpdateListener {
                            at = it.animatedValue as Float
                            back.cornerRadii = corners(x, y, at)
                        }
                        start()
                    }
            false
        }
        return v
    }

    companion object {
        const val BIG = 32
        const val SMALL = 6
        const val GAP = 3
    }
}

/** For pictures in a card: they end where the card does. */
fun Canvas.insideCard(v: View) {
    val r = (v.tag as? GradientDrawable)?.cornerRadii ?: return
    clipPath(
        Path().apply {
            addRoundRect(0f, 0f, v.width.toFloat(), v.height.toFloat(), r, Path.Direction.CW)
        }
    )
}

/**
 * Material's nine sided cookie: a star with nine points where every corner is as round as it gets.
 * One [turn] goes from bump to bump.
 */
fun Path.cookie(x: Float, y: Float, size: Float, turn: Float = 0f) {
    val out = size / .938f
    fun px(i: Int, l: Float) = x + l * cos((i * 20.0 - 90 + turn * 40) * Math.PI / 180).toFloat()
    fun py(i: Int, l: Float) = y + l * sin((i * 20.0 - 90 + turn * 40) * Math.PI / 180).toFloat()
    fun l(i: Int) = if (i % 2 == 0) out else out * .8f
    rewind()
    for (i in 0..18) {
        val hx = px(i, l(i))
        val hy = py(i, l(i))
        val mx = (hx + px(i + 1, l(i + 1))) / 2
        val my = (hy + py(i + 1, l(i + 1))) / 2
        if (i == 0) moveTo(mx, my) else quadTo(hx, hy, mx, my)
    }
    close()
}

/** An icon in a cookie. */
@SuppressLint("ViewConstructor")
class Badge(c: Context, res: Int, box: Int, ink: Int, private val size: Int = 44) : View(c) {
    private val glyph = c.getDrawable(res)!!.mutate().apply { setTint(ink) }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = box }
    private val shape = Path()

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(size), dp(size))

    override fun onDraw(g: Canvas) {
        shape.cookie(width / 2f, height / 2f, width / 2f)
        g.drawPath(shape, p)
        val i = (width * .25f).toInt()
        glyph.setBounds(i, i, width - i, height - i)
        glyph.draw(g)
    }
}

/** What this app is: its face in the middle of its tools. A tap brings up other tools. */
@SuppressLint("ViewConstructor")
class ToolsArt(a: Screen) : LinearLayout(a) {
    private val c = a.c
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var icons = Toolbox.tools.shuffled()
    private var next = icons
    private val drawn = HashMap<Int, android.graphics.drawable.Drawable>()
    private var wave = 1f
    private var shut = 0f
    private var run: ValueAnimator? = null

    private fun tone(id: Int) = context.getColor(id)

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        setPadding(dp(24), dp(206), dp(24), dp(22))
        addView(a.text("Android Toolbox", 32, 800, c.onThird).apply { letterSpacing = -.02f })
        addView(
            a.text(
                    "${Toolbox.tools.size} small tools for your phone, in one box. No root, no internet, no ads and no trackers.",
                    17,
                    500,
                    c.onThird,
                )
                .apply { alpha = .85f },
            LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) },
        )
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            mix()
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val blink =
        object : Runnable {
            override fun run() {
                if (!isShown || !hasWindowFocus() || !motionAllowed()) return
                wink()
                again()
            }
        }

    private fun wink() =
        ValueAnimator.ofFloat(0f, 1f, 0f).apply {
            duration = 190
            addUpdateListener {
                shut = it.animatedValue as Float
                invalidate()
            }
            start()
        }

    private fun again() {
        removeCallbacks(blink)
        postDelayed(blink, 2600L + (Math.random() * 6000).toLong())
    }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has) again() else removeCallbacks(blink)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (hasWindowFocus()) again()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blink)
        super.onDetachedFromWindow()
    }

    private fun mix() {
        run?.cancel()
        icons = next
        next = Toolbox.tools.shuffled()
        if (!motionAllowed()) {
            icons = next
            invalidate()
            return
        }
        wink()
        run =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 900
                interpolator = null
                addUpdateListener {
                    wave = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    override fun onDraw(g: Canvas) {
        g.insideCard(this)
        // Flat topped hexagons. The face takes the place of seven of them.
        val w = dpf(66)
        val h = dpf(58)
        val gap = dpf(6)
        val dx = w * .75f + gap * .87f
        val dy = h + gap
        val x0 = width - dpf(134)
        val y0 = dpf(112)
        var n = 0
        for (col in -6..3) for (row in -3..5) {
            val x = x0 + col * dx
            val y = y0 + (row + if (col % 2 != 0) .5f else 0f) * dy
            val far = hypot(x - x0, y - y0)
            if (far < dy * 1.2f || x < -w || x > width + w || y < -h) continue
            // They fade before the words begin.
            val see =
                (1.32f - y / dpf(150)).coerceIn(0f, 1f) * (1.15f - far / dpf(330)).coerceIn(0f, 1f)
            val i = n++
            if (see <= .02f) continue
            val t = ((wave * 1.8f) - far / dpf(330)).coerceIn(0f, .8f) / .8f
            val flip = kotlin.math.abs(1 - 2 * t).coerceAtLeast(.02f)
            val tool = (if (t < .5f) icons else next)[i % icons.size]
            g.save()
            g.translate(x, y)
            g.scale(flip, 1f)
            box.set(-w / 2, -h / 2, w / 2, h / 2)
            g.drawPath(
                Socket.path(box),
                Socket.paint(Colors.mix(c.third, c.onThird, .13f * see), dpf(12)),
            )
            val d = drawn.getOrPut(tool.icon) { context.getDrawable(tool.icon)!!.mutate() }
            val s = dp(13)
            d.setBounds(-s, -s, s, s)
            d.setTint(Colors.mix(c.third, c.onThird, .72f * see))
            d.draw(g)
            g.restore()
        }
        // The same face as on the home screen of the phone.
        val fw = dpf(152)
        val fh = dpf(128)
        box.set(x0 - fw / 2, y0 - fh / 2, x0 + fw / 2, y0 + fh / 2)
        g.save()
        g.translate(0f, dpf(6))
        g.drawPath(Socket.path(box), Socket.paint(Colors.mix(c.third, c.onThird, .45f), dpf(26)))
        g.restore()
        g.drawPath(Socket.path(box), Socket.paint(tone(android.R.color.system_accent3_10), dpf(26)))
        box.inset(dpf(15), dpf(13))
        g.drawPath(
            Socket.path(box),
            Socket.paint(tone(android.R.color.system_accent3_100), dpf(20)),
        )
        p.color = tone(android.R.color.system_accent3_900)
        box.inset(dpf(-8), dpf(-8))
        Socket.holes(g, box, p, shut)
    }
}

/** The four presses, big enough to read from across the room. */
@SuppressLint("ViewConstructor")
class PressArt(a: Screen) : View(a) {
    private val c = a.c
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val up = a.getDrawable(R.drawable.ic_arrow_upward)!!.mutate()
    private val down = a.getDrawable(R.drawable.ic_arrow_downward)!!.mutate()

    init {
        contentDescription = "Volume up, up, down, up"
    }

    override fun onMeasure(w: Int, h: Int) {
        val wide = MeasureSpec.getSize(w)
        setMeasuredDimension(wide, (minOf(wide / 4f, dpf(92))).toInt())
    }

    override fun onDraw(g: Canvas) {
        val step = minOf(width / 4f, dpf(92))
        val left = (width - step * 4) / 2
        Rescue.COMBO.forEachIndexed { i, k ->
            val x = left + step * (i + .5f)
            val r = step * .46f
            p.color = if (k == 'U') c.main else context.getColor(android.R.color.system_accent3_200)
            shape.cookie(x, height / 2f, r, i * .5f)
            g.drawPath(shape, p)
            val d = if (k == 'U') up else down
            val s = (r * .48f).toInt()
            d.setBounds(x.toInt() - s, height / 2 - s, x.toInt() + s, height / 2 + s)
            d.setTint(
                if (k == 'U') c.onMain else context.getColor(android.R.color.system_accent3_900)
            )
            d.draw(g)
        }
    }
}
