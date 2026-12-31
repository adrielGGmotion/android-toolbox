package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Material 3 Expressive's floating toolbar, without its library. Sizes, shapes, colors and springs
// are the ones in Compose Material 3: FloatingToolbar.kt, IconButton.kt and their tokens.

/**
 * A real spring, the kind Material 3 Expressive moves with. When it gets a new goal on the way, it
 * keeps its speed.
 */
class Spring(at: Float, private val kind: Kind, private val small: Float = .005f, private val show: (Float) -> Unit) :
    Choreographer.FrameCallback {
    /** Where things go bounces a little. How they look (corners, color) never does. */
    enum class Kind(val damping: Float, val stiffness: Float) {
        FAST(.6f, 800f),
        MOVE(.8f, 380f),
        SLOW(.8f, 200f),
        LOOK(1f, 1600f),
        SLOW_LOOK(1f, 800f),
    }

    var at = at
        private set

    var goal = at
        private set

    var speed = 0f
        private set

    var still = true
        private set

    private var time = 0L
    private var then: (() -> Unit)? = null

    fun go(to: Float, kick: Float = 0f, done: (() -> Unit)? = null) {
        then = done
        goal = to
        if (!motionAllowed()) return jump(to)
        speed += kick
        if (!still) return
        still = false
        time = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun jump(to: Float) {
        stop()
        goal = to
        at = to
        show(to)
        then?.also { then = null }?.invoke()
    }

    /** Starts over from [from], and keeps the speed out of it. */
    fun restart(from: Float) {
        stop()
        at = from
        goal = from
    }

    fun stop() {
        Choreographer.getInstance().removeFrameCallback(this)
        still = true
        speed = 0f
    }

    override fun doFrame(now: Long) {
        // The first frame counts as one that took its normal time.
        val t = if (time == 0L) .008f else ((now - time) / 1e9f).coerceIn(0f, .064f)
        time = now
        step(t)
        if (abs(at - goal) < small && abs(speed) < small * 12) return jump(goal)
        Choreographer.getInstance().postFrameCallback(this)
        show(at)
    }

    private fun step(t: Float) {
        val w = sqrt(kind.stiffness)
        val x = at - goal
        val z = kind.damping
        val e = exp(-z * w * t)
        if (z >= 1f) {
            val b = speed + w * x
            at = goal + (x + b * t) * e
            speed = (b - w * (x + b * t)) * e
        } else {
            val d = w * sqrt(1 - z * z)
            val b = (speed + z * w * x) / d
            val s = sin(d * t)
            val c = cos(d * t)
            at = goal + e * (x * c + b * s)
            speed = e * ((b * d - z * w * x) * c - (x * d + z * w * b) * s)
        }
    }
}

/**
 * The colors of Material's vibrant toolbar, the one with the most character: all of it has a color, one
 * key in it is filled, and the button beside it has a third color.
 */
class BarColors(c: Colors) {
    val box = c.on
    val ink = c.onOn
    val picked = c.surface
    val onPicked = c.ink
    val main = c.main
    val onMain = c.onMain
    val button = c.third
    val onButton = c.onThird
}

/** Material's sizes for icon buttons, and the corners each has while it's picked or pressed. */
enum class KeySize(val tall: Int, val square: Int, val pressed: Int) {
    SMALL(40, 12, 8),

    /**
     * As high as the toolbar has room for. A picked one stays round, so its sides run along the
     * toolbar's own.
     */
    BAR(48, 24, 12),
}

/**
 * An icon button. It's round, gets squarer while it's picked, and even more so under the finger. In a
 * [KeyGroup] it also gets wider then. One with [text] can open up and show it.
 */
@SuppressLint("ViewConstructor")
class IconKey(
    c: Context,
    icon: Int,
    label: String,
    private var box: Int,
    private var ink: Int,
    private val wide: Int = 48,
    private val size: KeySize = KeySize.SMALL,
    private val text: String? = null,
    click: (IconKey) -> Unit,
) : ImageView(c) {
    private val back = round(box, 0)
    private val mask = round(Color.WHITE, 0)
    private val half = minOf(if (size == KeySize.SMALL && wide == 48) 40 else wide, size.tall) / 2f
    private val corners = FloatArray(8)

    /** In a joined group the side that touches the next key hardly has corners. */
    private var flatStart = false
    private var flatEnd = false
    private val start = Spring(half, Spring.Kind.FAST, .02f) { bend(START, it) }
    private val end = Spring(half, Spring.Kind.FAST, .02f) { bend(END, it) }
    private var tint: Spring? = null

    private val letters =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Fonts.of(700)
            textSize = android.util.TypedValue.applyDimension(2, 15f, resources.displayMetrics)
        }
    private val more = if (text == null) 0f else letters.measureText(text) + dpf(6)

    /** How far it is open, with its text. */
    private val said = Spring(0f, Spring.Kind.FAST) { moved() }

    /** Its width right now, and the one it's on its way to. */
    val span
        get() = dpf(wide) + more * said.at

    val goal
        get() = dpf(wide) + more * said.goal

    /** How much it is pressed. It always gets most of the way, also when the tap was short. */
    var squeeze = 0f
        private set

    private var down = false
    private val press: Spring =
        Spring(0f, Spring.Kind.FAST) {
            squeeze = it
            moved()
        }

    private fun moved() {
        (parent as? KeyGroup)?.requestLayout()
        invalidate()
    }

    init {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(ink)
        scaleType = ScaleType.CENTER
        val high = maxOf(48, size.tall)
        val side = if (size == KeySize.SMALL && wide == 48) 4 else 0
        val over = (high - size.tall) / 2
        background =
            InsetDrawable(
                RippleDrawable(ColorStateList.valueOf(fade(ink, .1f)), back, mask),
                dp(side),
                dp(over),
                dp(side),
                dp(over),
            )
        contentDescription = label
        tooltipText = label
        role("android.widget.Button")
        layoutParams = LinearLayout.LayoutParams(dp(wide), dp(high))
        bend(START, half)
        bend(END, half)
        setOnClickListener {
            it.tick()
            click(this)
        }
    }

    private fun bend(which: IntArray, r: Float) {
        for (i in which) corners[i] = dpf(maxOf(0f, r))
        back.cornerRadii = corners
        mask.cornerRadii = corners
    }

    /** Joins it to a key before it or after it. */
    fun join(before: Boolean, after: Boolean) = apply {
        flatStart = before
        flatEnd = after
        start.jump(corner(before))
        end.jump(corner(after))
    }

    private val joined
        get() = flatStart || flatEnd

    private fun corner(flat: Boolean) =
        when {
            joined && isSelected && !down -> half
            flat -> if (down) 4f else 8f
            joined -> half
            down -> size.pressed.toFloat()
            isSelected -> size.square.toFloat()
            else -> half
        }

    private fun rest() {
        start.go(corner(flatStart))
        end.go(corner(flatEnd))
    }

    private val letGo = Runnable {
        down = false
        rest()
        press.go(0f)
    }
    private var since = 0L

    override fun setPressed(on: Boolean) {
        val was = isPressed
        super.setPressed(on)
        if (on == was) return
        val now = SystemClock.uptimeMillis()
        removeCallbacks(letGo)
        if (on) {
            since = now
            down = true
            rest()
            press.go(1f)
        } else postDelayed(letGo, maxOf(0L, since + SEEN - now))
    }

    /** Picked keys have another shape and color. */
    fun pick(on: Boolean, box: Int, ink: Int) = apply {
        isSelected = on
        rest()
        paint(box, ink)
    }

    /** Opens it up, so its text shows beside the icon. */
    fun say(on: Boolean, now: Boolean = false) = apply {
        val to = if (on) 1f else 0f
        if (now) said.jump(to) else said.go(to)
    }

    fun paint(box: Int, ink: Int) {
        if (box == this.box && ink == this.ink) return
        val b = this.box
        val i = this.ink
        this.box = box
        this.ink = ink
        tint?.stop()
        tint =
            Spring(0f, Spring.Kind.LOOK) {
                val t = it.coerceIn(0f, 1f)
                back.setColor(blend(b, box, t))
                imageTintList = ColorStateList.valueOf(blend(i, ink, t))
            }
                .also { it.go(1f) }
    }

    override fun onDraw(g: Canvas) {
        val t = said.at.coerceIn(0f, 1f)
        g.save()
        g.translate(-more * said.at / 2, 0f)
        super.onDraw(g)
        g.restore()
        if (text == null || t < .02f) return
        letters.color = imageTintList?.defaultColor ?: ink
        // It comes in once there's room for it.
        letters.alpha = ((t * 1.6f - .6f).coerceIn(0f, 1f) * 255).toInt()
        val x = width / 2f - more * said.at / 2 + dpf(12 + 6)
        g.drawText(text, x, height / 2f - (letters.ascent() + letters.descent()) / 2, letters)
    }

    companion object {
        /** By then a press is three quarters of the way there. Android's own taps are shorter. */
        const val SEEN = 90L

        private val START = intArrayOf(0, 1, 6, 7)
        private val END = intArrayOf(2, 3, 4, 5)

        fun blend(a: Int, b: Int, t: Float): Int {
            fun of(x: Int, y: Int) = (x + (y - x) * t).toInt()
            return Color.argb(
                of(Color.alpha(a), Color.alpha(b)),
                // Clear has no color of its own, so it doesn't pull the other one to black.
                of(Color.red(if (Color.alpha(a) == 0) b else a), Color.red(if (Color.alpha(b) == 0) a else b)),
                of(Color.green(if (Color.alpha(a) == 0) b else a), Color.green(if (Color.alpha(b) == 0) a else b)),
                of(Color.blue(if (Color.alpha(a) == 0) b else a), Color.blue(if (Color.alpha(b) == 0) a else b)),
            )
        }
    }
}

/**
 * Material's loading indicator: seven shapes that turn into each other, each with a small bounce, and
 * a quarter turn at each change.
 */
class Morph {
    private val start = SystemClock.uptimeMillis()
    private val shape = Path()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    /** [size] is that of the place around it. */
    fun draw(g: Canvas, x: Float, y: Float, size: Float, color: Int) {
        val t = SystemClock.uptimeMillis() - start
        val n = (t / EACH).toInt()
        val s = (t % EACH) / 1000f
        // Where a spring with a damping of .6 and a stiffness of 200 is by now.
        val w = sqrt(200f)
        val d = w * .8f
        val at = 1 - exp(-.6f * w * s) * (cos(d * s) + .75f * sin(d * s))
        val a = SHAPES[n % SHAPES.size]
        val b = SHAPES[(n + 1) % SHAPES.size]
        val r = size * SCALE
        shape.rewind()
        for (j in a.indices) {
            val l = r * (a[j] + (b[j] - a[j]) * at)
            val o = 2 * Math.PI * j / a.size
            val px = x + l * cos(o).toFloat()
            val py = y + l * sin(o).toFloat()
            if (j == 0) shape.moveTo(px, py) else shape.lineTo(px, py)
        }
        shape.close()
        p.color = color
        g.save()
        g.rotate((at + n + 1) * 90 + t % TURN * 360f / TURN, x, y)
        g.drawPath(shape, p)
        g.restore()
    }

    private companion object {
        const val EACH = 650L
        const val TURN = 4666L

        /** 38 of 48, and a bit less so no shape leaves its place while it turns. */
        const val SCALE = 38 / 48f * .833f

        /**
         * Soft burst, cookie with nine sides, pentagon, pill, sunny, cookie with four sides and
         * oval, from MaterialShapes.kt: how far the edge is from the middle, all the way around.
         */
        val SHAPES =
            listOf(
                    "')0:AA:0)')0:AA:0)')0:AA:0)')0:AA:0)')0:AA:0)')0:AA:0)')0:AA:0)')0:AA:0)')0:AA:0)')0:AA:0)",
                    "?<98:>BDDCA=::<@CEEDA=;;=ADEEC@<::=ACDDB>:89<?BBB@<867:>@A@?<7558<?@@?<8557<?@A@>:768<@BBB",
                    ">;988789;=@DHJJIGC@><;::;<>@CGIJJHD@=;987889;>ACCCA=9520.-,,-./1479::9741/.-,,-.0259=ACCCA",
                    "@>=;986431000023579:<>?ABCDEFGGHHIIHHHGFFECCA@>=;986431000023579:<>?ABCDEFGGHHIIHHHGFFECCA",
                    "B@;62/.159?AA<73/.048>AA>840./37<AA?951./26;@B@;62/.159?AA<73/.048>AA>840./37<AA?951./26;@",
                    "235:AHMRVYZ[[YWTPKD=742248=DKPTWY[[ZXVRMHA:53235:AHMRVYZ[[YWTPKD=742248=DKPTWY[[ZXVRMHA:53",
                    "630-+)'&%\$\$##\$\$%&(*,.148;?CGLOSVXZZYWUQNIEA=9630-+)'&%\$\$##\$\$%&(*,.148;?CGLOSVXZZYWUQNIEA=9",
                )
                .map { s -> FloatArray(s.length) { .38f + (s[it] - '#') * .22f / 56 } }
    }
}

/**
 * Material's button group. The key under the finger gets 15% wider, and the ones beside it make room.
 */
@SuppressLint("ViewConstructor")
class KeyGroup(c: Context, private val space: Int) : ViewGroup(c) {
    init {
        clipChildren = false
        clipToPadding = false
    }

    private val all
        get() = (0 until childCount).map { getChildAt(it) }

    private val gaps
        get() = dpf(space) * maxOf(0, childCount - 1)

    /** Its width right now, and the one it's on its way to. */
    val span
        get() = gaps + all.sumOf { ((it as? IconKey)?.span ?: wide(it)).toDouble() }.toFloat()

    val goal
        get() = gaps + all.sumOf { ((it as? IconKey)?.goal ?: wide(it)).toDouble() }.toFloat()

    private fun wide(v: View): Float {
        val l = v.layoutParams
        v.measure(getChildMeasureSpec(0, 0, l.width), getChildMeasureSpec(0, 0, l.height))
        return v.measuredWidth.toFloat()
    }

    override fun onMeasure(w: Int, h: Int) {
        val high = all.maxOfOrNull { wide(it).let { _ -> it.measuredHeight } } ?: 0
        setMeasuredDimension(resolveSize(span.roundToInt(), w), resolveSize(high, h))
    }

    override fun onLayout(on: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val all = all
        val n = all.size
        val sizes = FloatArray(n) { (all[it] as? IconKey)?.span ?: wide(all[it]) }
        for (i in 0 until n) {
            val much = (all[i] as? IconKey)?.squeeze ?: 0f
            val sides = listOf(i - 1, i + 1).filter { it in 0 until n }
            if (much == 0f || sides.isEmpty()) continue
            val grow = much * minOf(RATIO * sizes[i] / sides.size, dpf(24))
            for (s in sides) sizes[s] -= grow
            sizes[i] += grow * sides.size
        }
        var at = 0f
        for ((i, v) in all.withIndex()) {
            val h = v.measuredHeight
            val x = at.roundToInt()
            v.place(x, (b - t - h) / 2, (at + sizes[i]).roundToInt() - x, h)
            at += sizes[i] + dpf(space)
        }
    }

    /** What's in it springs up, one after the other. */
    fun pop(from: Float = 0f, wait: Long = 0) {
        if (!motionAllowed()) return
        for ((i, v) in all.withIndex()) v.pop(from, wait + 35L * i)
    }

    private companion object {
        const val RATIO = .15f
    }
}

/** Springs up to its full size. */
fun View.pop(from: Float = 0f, wait: Long = 0) {
    if (!motionAllowed()) return
    fun size(t: Float) {
        scaleX = t
        scaleY = t
    }
    size(from)
    val s = Spring(from, Spring.Kind.FAST) { size(it) }
    postDelayed({ s.go(1f) }, wait)
}

/**
 * The toolbar itself: 64 high, fully round, 8 around what's in it. It grows and shrinks with that, and
 * it comes out of the button beside it.
 */
@SuppressLint("ViewConstructor")
class Pill(c: Context, k: BarColors) : ViewGroup(c) {
    private var row = KeyGroup(c, 4)
    private var old: KeyGroup? = null
    private val clip = FrameLayout(c)

    /** What doesn't fit ends before the space at the sides, as in Material's own. */
    private val hold = FrameLayout(c)
    private val back = GradientDrawable().apply { setColor(k.box) }
    private val open = Spring(0f, Spring.Kind.FAST) { requestLayout() }

    /** From the width it had to the one it gets. */
    private val swap = Spring(1f, Spring.Kind.FAST) { requestLayout() }
    private var was = 0f
    private val fresh = Spring(1f, Spring.Kind.LOOK) {
        row.alpha = it.coerceIn(0f, 1f)
        old?.alpha = 1 - it.coerceIn(0f, 1f)
    }

    init {
        clipChildren = false
        clipToPadding = false
        back.cornerRadius = dpf(HIGH / 2)
        clip.background = back
        clip.outlineProvider = Rounded { dpf(HIGH / 2) }
        clip.clipToOutline = true
        clip.elevation = dpf(3)
        clip.isClickable = true // Between the keys is still the toolbar.
        hold.addView(row)
        clip.addView(hold)
        addView(clip)
    }

    val span
        get() = maxOf(0f, open.at) * (was + (row.span - was) * swap.at + dpf(16))

    val goal
        get() = if (open.goal == 0f) 0f else row.goal + dpf(16)

    fun open(on: Boolean, now: Boolean = false) {
        val to = if (on) 1f else 0f
        if (on && !now) row.pop(.4f, 60)
        if (now) open.jump(to) else open.go(to)
    }

    /** Puts these in it. The width follows with a spring. */
    fun fill(vararg v: View) {
        val next = KeyGroup(context, 4)
        for (x in v) next.addView(x)
        old?.let {
            it.removeAllViews()
            hold.removeView(it)
        }
        was = row.span
        old = row
        row = next
        hold.addView(next)
        if (open.goal == 0f) {
            fresh.jump(1f)
            swap.jump(1f)
            gone()
            return
        }
        next.pop(.4f)
        fresh.restart(0f)
        fresh.go(1f, done = ::gone)
        swap.restart(0f)
        swap.go(1f)
    }

    private fun gone() {
        old?.let {
            it.removeAllViews()
            hold.removeView(it)
        }
        old = null
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(span.roundToInt(), dp(HIGH))

    override fun onLayout(on: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        clip.place(0, 0, w, dp(HIGH))
        clip.visibility = if (w < dp(8)) INVISIBLE else VISIBLE
        hold.place(dp(8), 0, maxOf(0, w - dp(16)), dp(HIGH))
        for (i in 0 until hold.childCount)
            hold.getChildAt(i).let {
                it.measure(0, exact(dp(HIGH)))
                it.layout(0, 0, it.measuredWidth, dp(HIGH))
            }
        clip.invalidateOutline()
    }

    companion object {
        const val HIGH = 64
    }
}

private class Rounded(private val r: () -> Float) : ViewOutlineProvider() {
    override fun getOutline(v: View, o: Outline) =
        o.setRoundRect(0, 0, v.width, v.height, minOf(r(), minOf(v.width, v.height) / 2f))
}

/**
 * The button beside the toolbar. It's 56 big, and 80 when it's the one that matters. It gets round
 * under the finger, and while it works Material's loading shapes turn in it.
 */
@SuppressLint("ViewConstructor")
class Fab(c: Context, icon: Int, label: String, private var box: Int, private var ink: Int, click: () -> Unit) :
    View(c) {
    private val back = GradientDrawable().apply { setColor(box) }
    private var sign: Drawable = c.getDrawable(icon)!!.mutate()
    private val big = Spring(0f, Spring.Kind.FAST) { requestLayout() }

    /** 1 is round. */
    private val round = Spring(0f, Spring.Kind.FAST) { shape() }
    private val seen = Spring(0f, Spring.Kind.FAST) { show(it) }
    private val press = Spring(0f, Spring.Kind.FAST) { show(seen.at) }
    private val working = Spring(0f, Spring.Kind.FAST) { invalidate() }
    private var tint: Spring? = null
    private var morph: Morph? = null
    private var down = false
    private var since = 0L
    private var paint = ink

    init {
        background = RippleDrawable(ColorStateList.valueOf(fade(ink, .1f)), back, null)
        outlineProvider = Rounded { corner() }
        clipToOutline = true
        elevation = dpf(3)
        contentDescription = label
        tooltipText = label
        role("android.widget.Button")
        show(0f)
        setOnClickListener {
            it.tick()
            click()
        }
    }

    private val size
        get() = dpf(LEAST) + (dpf(MOST) - dpf(LEAST)) * big.at

    /** How much room it takes, with the space before it. */
    val span
        get() = (size + dpf(8)) * maxOf(0f, seen.at)

    val goal
        get() = if (seen.goal == 0f) 0f else dpf(if (big.goal == 1f) MOST else LEAST) + dpf(8)

    fun show(on: Boolean, now: Boolean = false) {
        isClickable = on
        val to = if (on) 1f else 0f
        if (now) seen.jump(to) else seen.go(to)
    }

    fun big(on: Boolean) {
        big.go(if (on) 1f else 0f)
    }

    private fun show(t: Float) {
        val s = maxOf(0f, t) * (1 - .06f * press.at)
        scaleX = s
        scaleY = s
        visibility = if (t < .02f) INVISIBLE else VISIBLE
        requestLayout()
    }

    private fun corner(): Float {
        val rest = dpf(16) + dpf(8) * big.at
        return (rest + (size / 2 - rest) * round.at).coerceIn(0f, size / 2)
    }

    private fun shape() {
        back.cornerRadius = corner()
        invalidateOutline()
        invalidate()
    }

    private fun rest() = round.go(if (down || busy) 1f else 0f)

    private val letGo = Runnable {
        down = false
        rest()
        press.go(0f)
    }

    override fun setPressed(on: Boolean) {
        val was = isPressed
        super.setPressed(on)
        if (on == was) return
        val now = SystemClock.uptimeMillis()
        removeCallbacks(letGo)
        if (on) {
            since = now
            down = true
            rest()
            press.go(1f)
        } else postDelayed(letGo, maxOf(0L, since + IconKey.SEEN - now))
    }

    fun paint(box: Int, ink: Int) {
        if (box == this.box && ink == this.ink) return
        val b = this.box
        val i = this.ink
        this.box = box
        this.ink = ink
        tint?.stop()
        tint =
            Spring(0f, Spring.Kind.LOOK) {
                val t = it.coerceIn(0f, 1f)
                back.setColor(IconKey.blend(b, box, t))
                paint = IconKey.blend(i, ink, t)
                invalidate()
            }
                .also { it.go(1f) }
    }

    /** Its icon turns into Material's loading shape. */
    var busy = false
        set(on) {
            if (field == on) return
            field = on
            rest()
            if (!motionAllowed()) return
            if (on) morph = Morph()
            working.go(if (on) 1f else 0f)
        }

    override fun onMeasure(w: Int, h: Int) = size.roundToInt().let { setMeasuredDimension(it, it) }

    override fun onSizeChanged(w: Int, h: Int, a: Int, b: Int) = shape()

    override fun onDraw(g: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val t = working.at
        val r = dpf(12) * (1 + .17f * big.at) * maxOf(0f, 1 - t)
        if (r > .5f) {
            sign.setTint(paint)
            sign.setBounds((x - r).toInt(), (y - r).toInt(), (x + r).toInt(), (y + r).toInt())
            sign.draw(g)
        }
        if (t <= .01f && !busy) morph = null
        val m = morph ?: return
        m.draw(g, x, y, dpf(52) * maxOf(0f, t), paint)
        postInvalidateOnAnimation()
    }

    companion object {
        const val LEAST = 56
        const val MOST = 80
    }
}

/**
 * A toolbar and the button beside it, and a picture before them when there is one. When one of them
 * gets bigger the others move over, and all of it stays in the middle.
 */
@SuppressLint("ViewConstructor")
class Dock(c: Context, private val pill: Pill, private val fab: Fab, private val picture: View? = null) :
    ViewGroup(c) {
    private val long = Spring(0f, Spring.Kind.MOVE, .5f) { requestLayout() }

    /** Before all of it is there, and while it leaves, the picture stays where it is. */
    private var leaving = true

    init {
        clipChildren = false
        clipToPadding = false
        picture?.let { addView(it) }
        addView(pill)
        addView(fab)
    }

    private val first
        get() = picture?.let { it.layoutParams.width + dpf(12) } ?: 0f

    /** Makes the place for all of it, so nothing moves aside later. */
    fun ready(button: Boolean = true) {
        leaving = true
        pill.open(true, true)
        fab.show(button, true)
        long.jump(first + pill.goal + fab.goal)
        pill.open(false, true)
        fab.show(false, true)
    }

    /** The button springs up, and the toolbar comes out of it. */
    fun open(button: Boolean = true) {
        if (button) fab.show(true)
        val go = Runnable {
            if (!isAttachedToWindow) return@Runnable
            leaving = false
            pill.open(true)
        }
        if (button && motionAllowed()) postDelayed(go, 110) else go.run()
    }

    fun close() {
        leaving = true
        pill.open(false)
        postDelayed({ if (leaving) fab.show(false) }, 90)
    }

    override fun onMeasure(w: Int, h: Int) {
        val high = maxOf(dp(Fab.MOST), (picture?.layoutParams?.height ?: 0) + dp(8))
        setMeasuredDimension(MeasureSpec.getSize(w), resolveSize(high, h))
    }

    override fun onLayout(on: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val to = first + pill.goal + fab.goal
        if (!leaving && abs(to - long.goal) > .5f) long.go(to)
        val h = b - t
        val left = (r - l - long.at) / 2
        val right = left + long.at
        val mid = h - dp(Fab.MOST) / 2
        picture?.let {
            val p = it.layoutParams
            it.place(left.roundToInt(), h - dp(8) - p.height, p.width, p.height)
        }
        fab.measure(0, 0)
        val s = fab.measuredWidth
        fab.layout((right - s).roundToInt(), mid - s / 2, (right - s).roundToInt() + s, mid - s / 2 + s)
        pill.measure(0, 0)
        val x = (right - fab.span - pill.measuredWidth).roundToInt()
        pill.layout(x, mid - dp(Pill.HIGH / 2), x + pill.measuredWidth, mid + dp(Pill.HIGH / 2))
    }
}

private fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)

/**
 * A size and a place at once, from the outside in. A parent that is placed can measure what's in it
 * again, so sizes from before that don't count.
 */
private fun View.place(x: Int, y: Int, w: Int, h: Int) {
    measure(exact(maxOf(0, w)), exact(h))
    layout(x, y, x + maxOf(0, w), y + h)
}
