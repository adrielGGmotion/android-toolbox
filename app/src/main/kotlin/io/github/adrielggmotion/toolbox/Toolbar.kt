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

/** The colors of the toolbar. The vibrant ones stand out over other apps. */
class BarColors(c: Colors, vibrant: Boolean) {
    val box = if (vibrant) c.on else c.surface
    val ink = if (vibrant) c.onOn else c.ink
    val fab = if (vibrant) c.thirdBox else c.on
    val onFab = if (vibrant) c.onThirdBox else c.onOn
    val picked = if (vibrant) c.surface else c.second
    val onPicked = if (vibrant) c.ink else c.onSecond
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
    private var turn: Spring? = null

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

    /** Another icon takes over, and the old one shrinks away. */
    fun swap(icon: Int, label: String) {
        contentDescription = label
        tooltipText = label
        turn(this, turn) { setImageResource(icon) }.also { turn = it }
    }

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

        /** Shrinks an icon, swaps it, and lets the new one spring up. */
        fun turn(v: ImageView, was: Spring?, change: () -> Unit): Spring {
            was?.stop()
            var done = false
            val m = android.graphics.Matrix()
            v.scaleType = ScaleType.MATRIX
            fun size(s: Float) {
                val d = v.drawable ?: return
                val w = d.intrinsicWidth.toFloat()
                val h = d.intrinsicHeight.toFloat()
                m.setScale(s, s, w / 2, h / 2)
                m.postTranslate(
                    (v.width - v.paddingLeft - v.paddingRight - w) / 2,
                    (v.height - v.paddingTop - v.paddingBottom - h) / 2,
                )
                v.imageMatrix = m
            }
            return Spring(0f, Spring.Kind.FAST) {
                    if (!done && it >= .35f) {
                        done = true
                        change()
                    }
                    size(if (!done) 1 - it / .35f * .7f else .3f + (it - .35f) / .65f * .7f)
                }
                .also { s ->
                    s.go(1f) {
                        if (!done) change()
                        v.scaleType = ScaleType.CENTER
                    }
                }
        }
    }
}

/** The button beside the toolbar. It's 56 wide, and 80 while the toolbar is closed. */
@SuppressLint("ViewConstructor")
class FabKey(c: Context, icon: Int, label: String, k: BarColors, click: () -> Unit) : ImageView(c) {
    private var turn: Spring? = null
    private val back = round(k.fab, 16)

    init {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(k.onFab)
        scaleType = ScaleType.CENTER
        background =
            RippleDrawable(ColorStateList.valueOf(fade(k.onFab, .1f)), back, round(Color.WHITE, 16))
        elevation = dpf(3)
        contentDescription = label
        tooltipText = label
        role("android.widget.Button")
        setOnClickListener {
            it.tick()
            click()
        }
    }

    fun swap(icon: Int, label: String) {
        contentDescription = label
        tooltipText = label
        turn = IconKey.turn(this, turn) { setImageResource(icon) }
    }

    private val push = Spring(0f, Spring.Kind.FAST, .3f) { translationY = it }

    /** A push down that comes back, in the direction the page goes. */
    fun dip() = push.go(0f, dpf(260))
}

/**
 * The toolbar: 64 high, fully round, 8 around what's in it. It closes into the button beside it,
 * and grows and shrinks when what it holds changes.
 */
@SuppressLint("ViewConstructor")
class FloatBar(c: Context, private val k: BarColors, private val fab: FabKey? = null) : ViewGroup(c) {
    private val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
    private var old: LinearLayout? = null
    private val box = GradientDrawable().apply { setColor(k.box) }
    private var full = 0f // The width of what it holds, with the space around it.

    /** 1 is open and 0 is closed, as in Material's own. */
    private val open = Spring(1f, Spring.Kind.FAST) { requestLayout() }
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
        clip.elevation = dpf(if (fab == null) 0 else 1)
        box.cornerRadius = dpf(32)
        hold.addView(row)
        clip.addView(hold)
        addView(clip)
        fab?.let { addView(it) }
    }

    val isOpen
        get() = open.goal == 1f

    fun open(on: Boolean, now: Boolean = false) {
        if (now || !motionAllowed()) open.jump(if (on) 1f else 0f) else open.go(if (on) 1f else 0f)
    }

    /** Puts these in it. The width follows with the same spring that opens the toolbar. */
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

    private fun side(): Int {
        val t = open.at
        return if (fab == null) 0 else (dpf(80) + (dpf(56) - dpf(80)) * t).toInt()
    }

    override fun onMeasure(w: Int, h: Int) {
        // The place stays the same while it opens, so nothing beside it has to move.
        val all = width.goal + if (fab == null) 0f else dpf(8 + 56)
        setMeasuredDimension(all.toInt(), dp(if (fab == null) 64 else 80))
        val bw = (full * open.at).toInt().coerceAtLeast(0)
        clip.measure(exact(bw), exact(dp(64)))
        hold.measure(exact(maxOf(0, bw - dp(16))), exact(dp(64)))
        for (i in 0 until hold.childCount) hold.getChildAt(i).measure(0, exact(dp(64)))
        fab?.measure(exact(side()), exact(side()))
    }

    private fun exact(n: Int) = MeasureSpec.makeMeasureSpec(n, MeasureSpec.EXACTLY)

    override fun onLayout(on: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val h = b - t
        val x = if (fab == null) 0 else dp(56 + 8)
        val y = (h - dp(64)) / 2
        clip.layout(x, y, x + clip.measuredWidth, y + dp(64))
        hold.layout(dp(8), 0, dp(8) + hold.measuredWidth, dp(64))
        for (i in 0 until hold.childCount) hold.getChildAt(i).let { it.layout(0, 0, it.measuredWidth, dp(64)) }
        clip.invalidateOutline()
        fab?.let {
            val s = it.measuredWidth
            it.layout(0, (h - s) / 2, s, (h + s) / 2)
        }
    }
}
