package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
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

/**
 * An icon button: 40 high in a place of 48. It's round, gets corners of 8 under the finger, and
 * corners of 12 while it's picked.
 */
@SuppressLint("ViewConstructor")
class IconKey(
    c: Context,
    icon: Int,
    label: String,
    private var box: Int,
    private var ink: Int,
    wide: Int = 48,
    click: (IconKey) -> Unit,
) : ImageView(c) {
    private val back = round(box, 20)
    private val mask = round(Color.WHITE, 20)
    private val corner =
        Spring(20f, Spring.Kind.LOOK, .02f) {
            back.cornerRadius = dpf(it)
            mask.cornerRadius = dpf(it)
        }
    private var tint: Spring? = null

    init {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(ink)
        scaleType = ScaleType.CENTER
        val side = if (wide > 48) 0 else (wide - 40) / 2
        background =
            InsetDrawable(
                RippleDrawable(ColorStateList.valueOf(fade(ink, .1f)), back, mask),
                dp(side),
                dp(4),
                dp(side),
                dp(4),
            )
        contentDescription = label
        tooltipText = label
        role("android.widget.Button")
        layoutParams = LinearLayout.LayoutParams(dp(wide), dp(48))
        setOnClickListener {
            it.tick()
            click(this)
        }
    }

    private fun rest() =
        corner.go(if (isPressed) 8f else if (isSelected) 12f else 20f)

    override fun setPressed(on: Boolean) {
        val was = isPressed
        super.setPressed(on)
        if (on != was) rest()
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

    private val push = Spring(0f, Spring.Kind.FAST, .3f) { scrollY = -it.toInt() }

    /** The icon gives a push down and comes back. */
    fun dip() = push.go(0f, dpf(260))

    companion object {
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
 * The toolbar: 64 high, fully round, 8 around what's in it. It grows and shrinks when what it holds
 * changes.
 */
@SuppressLint("ViewConstructor")
class FloatBar(c: Context, k: BarColors) : ViewGroup(c) {
    private val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
    private var old: LinearLayout? = null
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
        val next = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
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
    private val side = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private var row = LinearLayout(c)
    private var old: LinearLayout? = null
    private var round = dpf(32)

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
        if (now) open.jump(to) else open.go(to)
    }

    fun card(on: Boolean) = card.go(if (on) 1f else 0f)

    fun fill(vararg v: View) {
        val next = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        for (x in v) next.addView(x)
        next.measure(0, 0)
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

    /** The keys beside the picture while it's a card. The last one takes the room that is left. */
    fun column(vararg v: View) {
        for (x in v) side.addView(x, LinearLayout.LayoutParams(dp(48), 0, if (x === v.last()) 1.6f else 1f))
    }

    private fun mix(a: Int, b: Int, t: Float) = (dpf(a) + (dpf(b) - dpf(a)) * t).toInt()

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))

    override fun onLayout(on: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val at = card.at
        val bar = dpf(START + W + END) + (keys.at + dpf(GAP + 8 - END)) * open.at
        val w = (bar + (dpf(CARD_W) - bar) * at).toInt()
        val h = mix(64, CARD_H, at)
        round = minOf(dpf(32) + (dpf(CARD_ROUND) - dpf(32)) * at, h / 2f, w / 2f)
        back.cornerRadius = round
        clip.place((r - l - w) / 2, b - t - h - dp(4), w, h)
        val ph = mix(H, CARD_H - 2 * CARD_IN, at)
        picture.place(mix(START, CARD_IN, at), (h - ph) / 2, mix(W, CARD_PIC, at), ph)
        val x = mix(START + W + GAP, CARD_IN + CARD_PIC + 5, at)
        hold.place(x, 0, maxOf(0, w - x - dp(8)), h)
        hold.free(h)
        val sh = dp(CARD_H - 2 * SIDE_IN)
        side.place(x, (h - sh) / 2, dp(48), sh)
        clip.invalidateOutline()
    }

    companion object {
        // The picture in the toolbar.
        const val W = 36
        const val H = 46
        private const val START = 18
        private const val END = 18
        private const val GAP = 6

        // The card.
        const val CARD_H = 140
        const val CARD_PIC = 58
        private const val CARD_IN = 10
        private const val SIDE_IN = 6
        private const val CARD_W = CARD_IN + CARD_PIC + 5 + 48 + 6
        private const val CARD_ROUND = 20
    }
}
