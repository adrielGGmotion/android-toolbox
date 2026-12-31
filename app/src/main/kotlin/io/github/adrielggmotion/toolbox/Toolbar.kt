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

/** The toolbar's standard colors: calm, with one key that stands out. */
class BarColors(c: Colors) {
    val box = c.surface
    val ink = c.ink
    val picked = c.second
    val onPicked = c.onSecond
    val main = c.main
    val onMain = c.onMain
}

/** Material's sizes for icon buttons, and the corners each has while it's picked or pressed. */
enum class KeySize(val tall: Int, val square: Int, val pressed: Int) {
    SMALL(40, 12, 8),
    MEDIUM(56, 16, 12),
}

/**
 * An icon button. It's round, gets squarer while it's picked, and even more so under the finger. In a
 * [KeyGroup] it also gets wider then.
 */
@SuppressLint("ViewConstructor")
class IconKey(
    c: Context,
    icon: Int,
    label: String,
    private var box: Int,
    private var ink: Int,
    wide: Int = 48,
    private val size: KeySize = KeySize.SMALL,
    click: (IconKey) -> Unit,
) : ImageView(c) {
    private val back = round(box, 0)
    private val mask = round(Color.WHITE, 0)
    private val half = minOf(if (size == KeySize.SMALL && wide == 48) 40 else wide, size.tall) / 2f
    private val corners = FloatArray(8)

    /** In a joined group the side that touches the next key hardly has corners. */
    private var flatTop = false
    private var flatEnd = false
    private val top = Spring(half, Spring.Kind.LOOK, .02f) { bend(0, it) }
    private val end = Spring(half, Spring.Kind.LOOK, .02f) { bend(4, it) }
    private var tint: Spring? = null

    /** How much it is pressed. It always gets most of the way, also when the tap was short. */
    var squeeze = 0f
        private set

    private var down = false
    private val press: Spring =
        Spring(0f, Spring.Kind.FAST) {
            squeeze = it
            (parent as? KeyGroup)?.requestLayout()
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
        bend(0, half)
        bend(4, half)
        setOnClickListener {
            it.tick()
            click(this)
        }
    }

    private fun bend(from: Int, r: Float) {
        for (i in from until from + 4) corners[i] = dpf(r)
        back.cornerRadii = corners
        mask.cornerRadii = corners
    }

    /** Joins it to a key above it or below it. */
    fun join(above: Boolean, below: Boolean) = apply {
        flatTop = above
        flatEnd = below
        top.jump(corner(above))
        end.jump(corner(below))
    }

    private fun corner(flat: Boolean) =
        when {
            flat -> if (down) 4f else 8f
            flatTop || flatEnd -> half
            down -> size.pressed.toFloat()
            isSelected -> size.square.toFloat()
            else -> half
        }

    private fun rest() {
        top.go(corner(flatTop))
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
    fun pick(on: Boolean, box: Int, ink: Int) {
        isSelected = on
        rest()
        paint(box, ink)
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

    private var morph: Morph? = null
    private val working =
        Spring(0f, Spring.Kind.FAST) {
            imageAlpha = ((1 - it).coerceIn(0f, 1f) * 255).toInt()
            shape(it)
        }
    private var grown = 0f

    private fun shape(t: Float) {
        grown = t
        if (t <= .01f && !busy) morph = null
        invalidate()
    }

    /** Its icon turns into Material's loading shape. */
    var busy = false
        set(on) {
            if (field == on) return
            field = on
            if (!motionAllowed()) return
            if (on) morph = Morph()
            working.go(if (on) 1f else 0f)
        }

    override fun onDraw(g: Canvas) {
        super.onDraw(g)
        val m = morph ?: return
        m.draw(g, width / 2f, height / 2f, dpf(48) * maxOf(0f, grown), ink)
        postInvalidateOnAnimation()
    }

    companion object {
        /** By then a press is three quarters of the way there. Android's own taps are shorter. */
        private const val SEEN = 90L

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
class KeyGroup(c: Context, private val space: Int, private val tall: Boolean = false) : ViewGroup(c) {
    /** In a tall group, the parts of the height that each key gets. */
    var parts: (Int) -> Float = { 1f }

    init {
        clipChildren = false
        clipToPadding = false
    }

    private fun size(v: View) = if (tall) v.measuredHeight else v.measuredWidth

    override fun onMeasure(w: Int, h: Int) {
        var long = dp(space) * maxOf(0, childCount - 1)
        var deep = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val l = v.layoutParams
            v.measure(getChildMeasureSpec(0, 0, l.width), getChildMeasureSpec(0, 0, l.height))
            long += size(v)
            deep = maxOf(deep, if (tall) v.measuredWidth else v.measuredHeight)
        }
        setMeasuredDimension(
            resolveSize(if (tall) deep else long, w),
            resolveSize(if (tall) long else deep, h),
        )
    }

    override fun onLayout(on: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val n = childCount
        val all = (0 until n).map { getChildAt(it) }
        val sizes =
            if (tall) {
                val room = b - t - dp(space) * (n - 1)
                val sum = (0 until n).sumOf { parts(it).toDouble() }.toFloat()
                IntArray(n) { (room * parts(it) / sum).toInt() }
            } else
                IntArray(n) {
                    val p = all[it].layoutParams
                    if (p.width > 0) p.width else size(all[it])
                }
        for (i in 0 until n) {
            val much = (all[i] as? IconKey)?.squeeze ?: 0f
            val sides = listOf(i - 1, i + 1).filter { it in 0 until n }
            if (much == 0f || sides.isEmpty()) continue
            val grow = (much * minOf(RATIO * sizes[i] / sides.size, dpf(24))).roundToInt()
            for (s in sides) sizes[s] -= grow
            sizes[i] += grow * sides.size
        }
        var at = 0
        for ((i, v) in all.withIndex()) {
            if (tall) v.place(0, at, r - l, sizes[i])
            else {
                val h = v.measuredHeight
                v.place(at, (b - t - h) / 2, sizes[i], h)
            }
            at += sizes[i] + dp(space)
        }
    }

    /** What's in it springs up, one after the other. */
    fun pop(from: Float = 0f) {
        if (!motionAllowed()) return
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            fun size(t: Float) {
                v.scaleX = t
                v.scaleY = t
            }
            size(from)
            val s = Spring(from, Spring.Kind.FAST) { size(it) }
            v.postDelayed({ s.go(1f) }, 35L * i)
        }
    }

    private companion object {
        const val RATIO = .15f
    }
}

/**
 * The toolbar: 64 high, fully round, 8 around what's in it. It grows and shrinks when what it holds
 * changes.
 */
@SuppressLint("ViewConstructor")
class FloatBar(c: Context, k: BarColors) : ViewGroup(c) {
    private val row = KeyGroup(c, 0)
    private var old: KeyGroup? = null
    private val box = GradientDrawable().apply { setColor(k.box) }
    private var full = 0f // The width of what it holds, with the space around it.

    private val width = Spring(0f, Spring.Kind.FAST, .5f) {
        full = it
        requestLayout()
    }
    private val fresh = Spring(1f, Spring.Kind.LOOK) {
        inner.alpha = it.coerceIn(0f, 1f)
        old?.alpha = 1 - it.coerceIn(0f, 1f)
    }
    private var inner = row
    private val clip = FrameLayout(c)

    /** What doesn't fit ends before the space at the sides, as in Material's own. */
    private val hold = FrameLayout(c)

    init {
        clipChildren = false
        clipToPadding = false
        clip.background = box
        clip.outlineProvider =
            object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) =
                    o.setRoundRect(0, 0, v.width, v.height, minOf(v.width, v.height) / 2f)
            }
        clip.clipToOutline = true
        box.cornerRadius = dpf(32)
        hold.addView(row)
        clip.addView(hold)
        addView(clip)
    }

    /** Puts these in it. The width follows with a spring. */
    fun fill(vararg v: View) {
        val next = KeyGroup(context, 0)
        for (x in v) next.addView(x)
        next.measure(0, 0)
        val to = next.measuredWidth + dpf(16)
        old?.let { hold.removeView(it) }
        val first = inner.childCount == 0
        old = if (first) null else inner
        if (first) hold.removeView(inner)
        inner = next
        hold.addView(next)
        if (first) {
            fresh.jump(1f)
            width.jump(to)
            return
        }
        fresh.jump(0f)
        fresh.go(1f) {
            old?.let { hold.removeView(it) }
            old = null
        }
        width.go(to)
    }

    override fun onMeasure(w: Int, h: Int) {
        // The place stays the same while it grows, so nothing beside it has to move.
        setMeasuredDimension(width.goal.toInt(), dp(64))
    }

    override fun onLayout(on: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = full.toInt().coerceAtLeast(0)
        clip.place(0, 0, w, dp(64))
        hold.place(dp(8), 0, maxOf(0, w - dp(16)), dp(64))
        hold.free(dp(64))
        clip.invalidateOutline()
    }
}

private fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)

/**
 * A size and a place at once, from the outside in. A parent that is placed can measure what's in it
 * again, so sizes from before that don't count.
 */
private fun View.place(x: Int, y: Int, w: Int, h: Int) {
    measure(exact(w), exact(h))
    layout(x, y, x + w, y + h)
}

/** What's in it may be wider than itself. */
private fun ViewGroup.free(h: Int) {
    for (i in 0 until childCount)
        getChildAt(i).let {
            it.measure(0, exact(h))
            it.layout(0, 0, it.measuredWidth, h)
        }
}

/**
 * The same toolbar with a picture at its start, all in one piece. While the picture grows it turns
 * into a small card, with its keys in a column beside the picture.
 */
@SuppressLint("ViewConstructor")
class PictureBar(c: Context, k: BarColors, private val picture: View) : ViewGroup(c) {
    private val back = GradientDrawable().apply { setColor(k.box) }
    private val clip = FrameLayout(c)

    /** The keys of the toolbar end before its round side. */
    private val hold = FrameLayout(c)
    private val side = KeyGroup(c, 2, true)
    private var row = KeyGroup(c, GROUP)
    private var old: KeyGroup? = null
    private var round = dpf(HIGH / 2)

    /** Which key of the card has more room: 0 is the first one, 1 the last one. */
    private var leaning = 1f
    private val lean =
        Spring(1f, Spring.Kind.FAST) {
            leaning = it
            side.requestLayout()
        }

    /** 0 is only the picture, 1 has all the keys. */
    private val open = Spring(0f, Spring.Kind.FAST) { requestLayout() }

    /** 0 is the toolbar, 1 is the card. */
    private val card =
        Spring(0f, Spring.Kind.MOVE) {
            hold.alpha = (1 - it * 2.2f).coerceIn(0f, 1f)
            side.alpha = (it * 2.4f - .9f).coerceIn(0f, 1f)
            side.visibility = if (it < .05f) INVISIBLE else VISIBLE
            requestLayout()
        }
    private val keys = Spring(0f, Spring.Kind.FAST, .5f) { requestLayout() }
    private val fresh =
        Spring(1f, Spring.Kind.LOOK) {
            row.alpha = it.coerceIn(0f, 1f)
            old?.alpha = 1 - it.coerceIn(0f, 1f)
        }

    init {
        clipChildren = false
        clipToPadding = false
        clip.background = back
        clip.outlineProvider =
            object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, round)
            }
        clip.clipToOutline = true
        clip.elevation = dpf(4)
        clip.isClickable = true // Between the keys is still the toolbar.
        side.visibility = INVISIBLE
        side.isClickable = true
        clip.addView(hold)
        clip.addView(side)
        clip.addView(picture)
        addView(clip)
    }

    fun open(on: Boolean, now: Boolean = false) {
        val to = if (on) 1f else 0f
        if (on) row.pop()
        if (now) open.jump(to) else open.go(to)
    }

    fun card(on: Boolean) = card.go(if (on) 1f else 0f)

    fun fill(vararg v: View) {
        val next = KeyGroup(context, GROUP)
        for (x in v) next.addView(x)
        next.measure(0, 0)
        if (open.goal > 0f) next.pop(.5f)
        old?.let { hold.removeView(it) }
        old = row
        row = next
        hold.addView(next)
        fresh.restart(0f)
        fresh.go(1f) {
            old?.let { hold.removeView(it) }
            old = null
        }
        if (keys.goal == 0f) keys.jump(next.measuredWidth.toFloat()) else keys.go(next.measuredWidth.toFloat())
    }

    /** The two keys beside the picture while it's a card, joined as one. */
    fun column(a: IconKey, b: IconKey) {
        side.parts = { if (it == 0) 1.6f - .6f * leaning else 1f + .6f * leaning }
        side.addView(a.join(false, true))
        side.addView(b.join(true, false))
    }

    fun lean(last: Boolean) = lean.go(if (last) 1f else 0f)

    private fun mix(a: Int, b: Int, t: Float) = (dpf(a) + (dpf(b) - dpf(a)) * t).toInt()

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))

    override fun onLayout(on: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val at = card.at
        val bar = dpf(START + W + START) + (keys.at + dpf(GAP + IN - START)) * open.at
        val w = (bar + (dpf(CARD_W) - bar) * at).toInt()
        val h = mix(HIGH, CARD_H, at)
        round = minOf(dpf(HIGH / 2) + (dpf(CARD_ROUND) - dpf(HIGH / 2)) * at, h / 2f, w / 2f)
        back.cornerRadius = round
        clip.place((r - l - w) / 2, b - t - h - dp(4), w, h)
        val ph = mix(H, CARD_PIC_H, at)
        picture.place(mix(START, IN, at), (h - ph) / 2, mix(W, CARD_PIC, at), ph)
        val x = mix(START + W + GAP, IN + CARD_PIC + IN, at)
        hold.place(x, 0, maxOf(0, w - x - dp(IN)), h)
        hold.free(h)
        side.place(x, (h - dp(CARD_PIC_H)) / 2, dp(SIDE), dp(CARD_PIC_H))
        clip.invalidateOutline()
    }

    companion object {
        // The toolbar: medium keys with 8 around them and between them.
        private const val HIGH = 72
        private const val IN = 8
        private const val GROUP = 8

        // The picture in it.
        private const val W = 40
        private const val H = 52
        private const val START = 14
        private const val GAP = 10

        // The card.
        private const val CARD_H = 148
        const val CARD_PIC = 64
        const val CARD_PIC_H = CARD_H - 2 * IN
        private const val SIDE = 56
        private const val CARD_W = IN + CARD_PIC + IN + SIDE + IN
        private const val CARD_ROUND = 28
    }
}
