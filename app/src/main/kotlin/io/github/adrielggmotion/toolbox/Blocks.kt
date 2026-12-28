package io.github.adrielggmotion.toolbox

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import kotlin.math.sin

// The bigger building blocks of a tool page.

/**
 * Options that belong together: cards with a hairline of space between them, round on the outside.
 */
@SuppressLint("ViewConstructor")
class Stack(c: Context, private val colors: Colors) : LinearLayout(c) {
    init {
        orientation = VERTICAL
    }

    fun item(v: View) {
        v.background = round(colors.card, SMALL)
        addView(v, LayoutParams(FILL, WRAP))
    }

    /** A row in a list that is filled in later. */
    fun line(v: LinearLayout) {
        v.setPadding(dp(18), dp(9), dp(16), dp(9))
        item(v)
    }

    override fun onMeasure(w: Int, h: Int) {
        shape()
        super.onMeasure(w, h)
    }

    /** Hidden options don't count, so the corners always fit what you see. */
    private fun shape() {
        val seen = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        seen.forEachIndexed { i, v ->
            val top = dpf(if (i == 0) BIG else SMALL)
            val bottom = dpf(if (i == seen.lastIndex) BIG else SMALL)
            (v.background as? GradientDrawable)?.cornerRadii =
                floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
            (v.layoutParams as LayoutParams).topMargin = if (i == 0) 0 else dp(3)
        }
    }

    private companion object {
        const val BIG = 26
        const val SMALL = 6
    }
}

/**
 * Children in even rows that always reach both sides. The widest one decides how many fit next to
 * each other.
 */
@SuppressLint("ViewConstructor")
class Grid(
    c: Context,
    private val gap: Int = dp(6),
    private val most: Int = 5,
    private val least: Int = 2,
) : ViewGroup(c) {
    private var rows: List<Int> = emptyList()

    /** 7 things with room for 4 become 4 and 3, and 5 become 3 and 2, so nobody ends up alone. */
    private fun split(n: Int, fit: Int): List<Int> {
        if (n == 0) return emptyList()
        val lines = (n + fit - 1) / fit
        return List(lines) { n / lines + if (it < n % lines) 1 else 0 }
    }

    /** The least room something needs: its longest word, because words don't break. */
    private fun word(v: View): Int =
        when (v) {
            is android.widget.TextView ->
                v.text.split(' ', '\n').maxOf { v.paint.measureText(it) }.toInt() +
                    v.paddingLeft +
                    v.paddingRight +
                    2
            is ViewGroup ->
                (0 until v.childCount).maxOf { word(v.getChildAt(it)) } +
                    v.paddingLeft +
                    v.paddingRight
            else -> v.minimumWidth
        }

    private fun shown() =
        (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val all = shown()
        all.forEach { it.measure(free, free) }
        val widest = all.maxOfOrNull { it.measuredWidth } ?: 0
        var fit = ((w + gap) / (widest + gap)).coerceIn(1, most)
        val need = all.maxOfOrNull { word(it) } ?: 0
        fun room(n: Int) = (w - gap * (n - 1)) / n >= need
        while (fit > 1 && !room(fit)) fit--
        while (fit < minOf(least, all.size) && room(fit + 1)) fit++
        // Long names use two lines before anything has to stand alone in a row.
        if (fit < most && all.size > fit && split(all.size, fit).last() == 1 && room(fit + 1)) fit++
        rows = split(all.size, fit)
        var i = 0
        var h = 0
        for (n in rows) {
            val each = MeasureSpec.makeMeasureSpec((w - gap * (n - 1)) / n, MeasureSpec.EXACTLY)
            val line = all.subList(i, i + n)
            line.forEach { it.measure(each, free) }
            val tall = line.maxOf { it.measuredHeight }
            line.forEach {
                if (it.measuredHeight != tall)
                    it.measure(each, MeasureSpec.makeMeasureSpec(tall, MeasureSpec.EXACTLY))
            }
            h += tall + if (i == 0) 0 else gap
            i += n
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val all = shown()
        var i = 0
        var y = 0
        for (n in rows) {
            val line = all.subList(i, minOf(i + n, all.size))
            line.forEachIndexed { k, v ->
                val x = k * (v.measuredWidth + gap)
                val left =
                    if (layoutDirection == LAYOUT_DIRECTION_RTL) width - x - v.measuredWidth else x
                v.layout(left, y, left + v.measuredWidth, y + v.measuredHeight)
            }
            y += (line.maxOfOrNull { it.measuredHeight } ?: 0) + gap
            i += n
        }
    }
}

/**
 * The picture on pages that have no better one: the tool as a plug, and a wall socket. Off, the
 * plug lies beside it. On, it's in. You can also push it in yourself. Tools without a switch are
 * always plugged in.
 */
@SuppressLint("ViewConstructor")
class PlugArt(
    c: Context,
    private val colors: Colors,
    res: Int,
    tone: Int,
    private val flip: ((Boolean) -> Unit)?,
) : View(c) {
    private val glyph = c.getDrawable(res)!!.mutate()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val cable = Path()
    private val hue1 =
        when (tone % 3) {
            0 -> colors.main
            1 -> if (colors.dark) colors.onThird else Colors.mix(colors.third, colors.onThird, .5f)
            else -> if (colors.dark) colors.onSecond else Colors.mix(colors.main, colors.onOn, .55f)
        }
    private val back1 =
        when (tone % 3) {
            0 -> colors.on
            1 ->
                if (colors.dark) Colors.mix(colors.bg, colors.third, .8f)
                else Colors.mix(colors.third, colors.bg, .45f)
            else -> colors.second
        }
    private var t = if (flip == null) 1f else 0f
    private var spark = 0f
    private var shut = 0f
    private var anim: ValueAnimator? = null
    private var on = flip == null
    private var downX = 0f
    private var downT = 0f
    private var drag = false

    init {
        importantForAccessibility =
            IMPORTANT_FOR_ACCESSIBILITY_NO // The switch right below does the same.
        if (flip == null) postDelayed({ sparks() }, 420)
    }

    fun set(value: Boolean) {
        if (value == on && !drag) return
        on = value
        if (!isLaidOut || !motionAllowed()) {
            anim?.cancel()
            t = if (on) 1f else 0f
            invalidate()
            return
        }
        slide(if (on) 1f else 0f)
        if (on) postDelayed({ if (on) sparks() }, 170)
    }

    private fun slide(to: Float) {
        anim?.cancel()
        anim =
            ValueAnimator.ofFloat(t, to).apply {
                duration = 420
                interpolator = if (to == 1f) spring else ease
                addUpdateListener {
                    t = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    private fun sparks() {
        if (!motionAllowed() || !isAttachedToWindow) return
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520
            addUpdateListener {
                spark = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun blink() {
        if (!motionAllowed()) return
        ValueAnimator.ofFloat(0f, 1f, 0f).apply {
            duration = 170
            addUpdateListener {
                shut = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private val home
        get() = width * .24f

    private val wall
        get() = width * if (flip == null) .5f else .70f

    override fun onDraw(g: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val k = t.coerceIn(0f, 1f)
        val back = Colors.mix(colors.card, back1, k)
        p.style = Paint.Style.FILL
        p.color = back
        g.drawRoundRect(0f, 0f, w, h, dpf(28), dpf(28), p)

        // The plate on the wall
        val ph = h * .78f
        val pw = ph * 1.12f
        val cy = h / 2
        p.color = fade(Color.BLACK, if (colors.dark) .22f else .07f)
        g.drawRoundRect(
            wall - pw / 2,
            cy - ph / 2 + dpf(4),
            wall + pw / 2,
            cy + ph / 2 + dpf(4),
            dpf(24),
            dpf(24),
            p,
        )
        p.color =
            Colors.mix(
                back,
                if (colors.dark) Color.WHITE else colors.bg,
                if (colors.dark) .10f else .72f,
            )
        g.drawRoundRect(wall - pw / 2, cy - ph / 2, wall + pw / 2, cy + ph / 2, dpf(24), dpf(24), p)
        val sh = h * .46f
        val sw = sh * 1.32f
        box.set(wall - sw / 2, cy - sh / 2, wall + sw / 2, cy + sh / 2)
        g.drawPath(
            Socket.path(box),
            Socket.paint(Colors.mix(back, hue1, if (colors.dark) .30f else .20f), h * .08f),
        )
        p.color = Colors.mix(back, colors.onOn, .72f)
        if (shut == 0f) Socket.holes(g, box, p)
        else {
            g.save()
            g.scale(1f, 1f - .9f * shut, box.centerX(), box.centerY())
            Socket.holes(g, box, p)
            g.restore()
        }

        // The plug, with its cable behind it
        val x = home + (wall - home) * t
        val y = cy + (1 - k) * h * .05f
        val hue = Colors.mix(Colors.mix(colors.cardHigh, colors.soft, .28f), hue1, k)
        cable.rewind()
        cable.moveTo(-dpf(12), h * .93f)
        cable.cubicTo(
            x * .30f,
            h * (.98f + .06f * (1 - k)),
            x * .42f,
            y + h * .02f,
            x - sw * .30f,
            y,
        )
        p.style = Paint.Style.STROKE
        p.strokeWidth = dpf(8)
        p.strokeCap = Paint.Cap.ROUND
        p.color = Colors.mix(hue, back, .30f)
        g.drawPath(cable, p)
        p.style = Paint.Style.FILL
        box.inset(dpf(3), dpf(3))
        box.offset(x - wall, y - cy)
        g.drawPath(Socket.path(box), Socket.paint(hue, h * .08f))
        val s = (sh * .52f).toInt()
        glyph.setBounds(
            (x - s / 2).toInt(),
            (y - s / 2).toInt(),
            (x + s / 2).toInt(),
            (y + s / 2).toInt(),
        )
        glyph.setTint(
            Colors.mix(
                colors.ink,
                if (Color.luminance(hue1) > .4f) Color.rgb(20, 20, 20) else Color.WHITE,
                k,
            )
        )
        glyph.draw(g)

        if (spark > 0f && spark < 1f) {
            p.color = fade(hue1, 1 - spark)
            p.strokeWidth = dpf(4)
            for (a in intArrayOf(-62, -38, -14, 14, 38, 62)) {
                g.save()
                g.rotate(a.toFloat(), wall, cy)
                val from = wall + pw * .60f + dpf(16) * spark
                g.drawLine(from, cy, from + dpf(12) * (1 - spark), cy, p)
                g.restore()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downT = t
                drag = false
            }
            MotionEvent.ACTION_MOVE -> {
                val d = e.x - downX
                if (!drag && flip != null && kotlin.math.abs(d) > dp(8)) {
                    drag = true
                    anim?.cancel()
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                if (drag) {
                    val was = t
                    t = (downT + d / (wall - home)).coerceIn(0f, 1f)
                    if (was < .98f && t >= .98f) thunk(true)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!drag) {
                    blink()
                    performClick()
                    return true
                }
                val want = t > .55f
                drag = false
                if (want != on) flip!!(want)
                // Some tools ask something first, so it goes back until the tool really is on.
                slide(if (on) 1f else 0f)
            }
            MotionEvent.ACTION_CANCEL -> {
                drag = false
                slide(if (on) 1f else 0f)
            }
        }
        return true
    }
}

/** A small phone, standing up, with something drawn on its screen. */
@SuppressLint("ViewConstructor")
class PhoneArt(
    c: Context,
    private val colors: Colors,
    private val paint: (Canvas, Float, Float, Paint) -> Unit,
) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    var turn = 0f
        set(v) {
            field = v
            invalidate()
        }

    fun turnTo(v: Float) {
        if (!isLaidOut || !motionAllowed()) {
            turn = v
            return
        }
        ValueAnimator.ofFloat(turn, v).apply {
            duration = 420
            interpolator = spring
            addUpdateListener { turn = it.animatedValue as Float }
            start()
        }
    }

    override fun onDraw(g: Canvas) {
        p.style = Paint.Style.FILL
        p.color = colors.card
        g.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), dpf(28), dpf(28), p)
        val h = height - dpf(28)
        val w = h * .52f
        g.save()
        g.rotate(turn, width / 2f, height / 2f)
        g.translate((width - w) / 2, dpf(14))
        p.color = Colors.mix(colors.soft, colors.bg, .25f)
        g.drawRoundRect(-dpf(4), -dpf(4), w + dpf(4), h + dpf(4), dpf(20), dpf(20), p)
        clip.rewind()
        clip.addRoundRect(0f, 0f, w, h, dpf(16), dpf(16), Path.Direction.CW)
        g.clipPath(clip)
        p.color = colors.bg
        g.drawRect(0f, 0f, w, h, p)
        paint(g, w, h, p)
        g.restore()
    }
}

/** Lines that look like an article. */
fun article(g: Canvas, w: Float, h: Float, p: Paint, ink: Int, lines: Int = 11) {
    p.color = ink
    val step = h / (lines + 2)
    for (i in 0 until lines) {
        val y = step * (i + 1.4f)
        val end = if (i % 4 == 3) .55f else .88f - .04f * (i % 3)
        g.drawRoundRect(w * .12f, y, w * end, y + step * .34f, step, step, p)
    }
}

/** The status bar as it would look, on a strip of wallpaper. */
@SuppressLint("ViewConstructor")
class StatusArt(
    private val s: Screen,
    private val left: () -> List<Any>,
    private val right: () -> List<Any>,
) : View(s) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.of(650) }
    private val icons = HashMap<Int, android.graphics.drawable.Drawable>()

    override fun onDraw(g: Canvas) {
        val c = s.c
        p.color = c.on
        g.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), dpf(28), dpf(28), p)
        // A hill, so it reads as the top of a home screen.
        p.color = Colors.mix(c.on, c.main, .16f)
        val hill =
            Path().apply {
                moveTo(0f, height * .86f)
                cubicTo(
                    width * .3f,
                    height * .5f,
                    width * .55f,
                    height * 1.05f,
                    width.toFloat(),
                    height * .62f,
                )
                lineTo(width.toFloat(), height.toFloat())
                lineTo(0f, height.toFloat())
                close()
            }
        g.save()
        g.clipPath(
            Path().apply {
                addRoundRect(
                    0f,
                    0f,
                    width.toFloat(),
                    height.toFloat(),
                    dpf(28),
                    dpf(28),
                    Path.Direction.CW,
                )
            }
        )
        g.drawPath(hill, p)
        g.restore()
        p.color = c.onOn
        p.textSize = dpf(17)
        val y = dpf(38)
        var x = dpf(24)
        for (v in left()) x += put(g, v, x, y) + dpf(6)
        x = width - dpf(24)
        for (v in right().reversed()) {
            x -= size(v)
            put(g, v, x, y)
            x -= dpf(6)
        }
    }

    private fun size(v: Any) = if (v is String) p.measureText(v) else dpf(20)

    private fun put(g: Canvas, v: Any, x: Float, y: Float): Float {
        if (v is String) g.drawText(v, x, y + dpf(6), p)
        else
            icons
                .getOrPut(v as Int) { s.getDrawable(v)!!.mutate().apply { setTint(s.c.onOn) } }
                .let {
                    it.setBounds(
                        x.toInt(),
                        (y - dpf(10)).toInt(),
                        (x + dpf(20)).toInt(),
                        (y + dpf(10)).toInt(),
                    )
                    it.draw(g)
                }
        return size(v)
    }
}

/** Lets a view push in a little while a finger is on it. */
@SuppressLint("ClickableViewAccessibility")
fun View.springy() {
    setOnTouchListener { v, e ->
        if (motionAllowed())
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate()
                        .scaleX(.965f)
                        .scaleY(.965f)
                        .setDuration(110)
                        .setInterpolator(ease)
                        .start()
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL ->
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(320)
                        .setInterpolator(spring)
                        .start()
            }
        false
    }
}

/** Things of a new page come in one after the other. */
fun ViewGroup.arrive(from: Int = 0) {
    if (!motionAllowed()) return
    val all =
        (from until childCount)
            .map { getChildAt(it) }
            .filter { it.visibility == View.VISIBLE }
            .take(9)
    all.forEachIndexed { i, v ->
        v.alpha = 0f
        v.translationY = dpf(22 + 5 * i)
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(30L + 28L * i)
            .setDuration(340)
            .setInterpolator(ease)
            .withEndAction { v.animate().startDelay = 0 }
            .start()
    }
}

/** A cable that was touched swings a few times and hangs still again. */
class Sway(private val draw: () -> Unit) {
    var at = 0f
        private set

    private var run: ValueAnimator? = null

    fun push(force: Float) {
        if (!motionAllowed() || kotlin.math.abs(force) < .04f) return
        val from = (at + force).coerceIn(-1f, 1f)
        run?.cancel()
        run =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100
                interpolator = null
                addUpdateListener {
                    val t = it.animatedValue as Float
                    at = from * (1 - t) * (1 - t) * sin(t * 3 * 2 * Math.PI + Math.PI / 2).toFloat()
                    draw()
                }
                start()
            }
    }
}
