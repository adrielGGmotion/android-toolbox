package io.github.adrielggmotion.toolbox

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

const val FILL = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun dp(v: Number): Int = (v.toFloat() * app.resources.displayMetrics.density).roundToInt()

fun dpf(v: Number): Float = v.toFloat() * app.resources.displayMetrics.density

/** Gabarito, by Naipe Foundry. One variable file covers every weight. */
object Fonts {
    private val cache = HashMap<Int, Typeface>()

    fun of(weight: Int): Typeface =
        cache.getOrPut(weight) {
            Typeface.Builder(app.assets, "fonts/gabarito.ttf")
                .setFontVariationSettings("'wght' $weight")
                .setWeight(weight)
                .build() ?: Typeface.DEFAULT_BOLD
        }
}

/**
 * The wallpaper colors that Android made, sorted by the job they do here. With "Pure black" on, the
 * dark theme has no colors at all: black, white, and a few grays where things need an edge.
 */
class Colors(c: Context) {
    val dark =
        c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    /** Black and white, without the colors of the wallpaper. */
    val mono = dark && home.getBoolean("black", false)
    private val get = { id: Int -> c.getColor(id) }

    private fun pick(light: Int, night: Int, gray: Int) =
        if (mono) gray(gray) else get(if (dark) night else light)

    val bg = pick(android.R.color.system_neutral1_10, android.R.color.system_neutral1_900, 0)
    val card =
        if (mono) gray(20)
        else if (dark) mix(bg, get(android.R.color.system_neutral1_800), .7f)
        else get(android.R.color.system_neutral1_50)
    val cardHigh =
        if (mono) gray(38)
        else if (dark) mix(bg, get(android.R.color.system_neutral1_700), .75f)
        else get(android.R.color.system_neutral1_100)
    val ink = pick(android.R.color.system_neutral1_900, android.R.color.system_neutral1_50, 255)
    val soft = pick(android.R.color.system_neutral2_700, android.R.color.system_neutral2_200, 190)
    val line = pick(android.R.color.system_neutral2_200, android.R.color.system_neutral2_700, 62)
    val main = pick(android.R.color.system_accent1_600, android.R.color.system_accent1_200, 255)
    val onMain = pick(android.R.color.system_accent1_0, android.R.color.system_accent1_800, 0)
    val on = pick(android.R.color.system_accent1_100, android.R.color.system_accent1_700, 56)
    val onOn = pick(android.R.color.system_accent1_900, android.R.color.system_accent1_100, 255)
    val second = pick(android.R.color.system_accent2_100, android.R.color.system_accent2_700, 46)
    val onSecond = pick(android.R.color.system_accent2_900, android.R.color.system_accent2_100, 255)
    val third = pick(android.R.color.system_accent3_200, android.R.color.system_accent3_600, 68)
    val onThird = pick(android.R.color.system_accent3_900, android.R.color.system_accent3_50, 255)

    /** The third color for art: bright in the light theme and in the dark one. */
    val glow = if (mono) Color.WHITE else get(android.R.color.system_accent3_200)
    val onGlow = if (mono) Color.BLACK else get(android.R.color.system_accent3_900)

    /** The face of the outlet, and the plate around it. */
    val face = if (mono) gray(214) else get(android.R.color.system_accent3_100)
    val plate = if (mono) Color.WHITE else get(android.R.color.system_accent3_10)

    /**
     * Material's surface container, which Android 14 and newer have by name. In the dark it's one
     * step lighter, because a shadow doesn't show there.
     */
    val surface =
        if (mono) gray(28)
        else if (android.os.Build.VERSION.SDK_INT >= 34)
            get(
                if (dark) android.R.color.system_surface_container_high_dark
                else android.R.color.system_surface_container_light
            )
        else if (dark)
            mix(
                get(android.R.color.system_neutral1_900),
                get(android.R.color.system_neutral1_800),
                .8f,
            )
        else
            mix(
                get(android.R.color.system_neutral1_50),
                get(android.R.color.system_neutral1_100),
                .4f,
            )
    val warn = if (dark) Color.rgb(255, 180, 171) else Color.rgb(186, 26, 26)
    val warnBox = if (dark) Color.rgb(92, 25, 22) else Color.rgb(255, 218, 214)
    val onWarnBox = if (dark) Color.rgb(255, 218, 214) else Color.rgb(65, 0, 2)

    companion object {
        private fun gray(v: Int) = Color.rgb(v, v, v)

        fun mix(a: Int, b: Int, t: Float) =
            Color.rgb(
                (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
                (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
                (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
            )
    }
}

fun fade(color: Int, alpha: Float) =
    Color.argb((alpha * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))

fun round(color: Int, radius: Number): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpf(radius)
    }

fun pressable(base: Drawable?, ink: Int, radius: Number): Drawable =
    RippleDrawable(ColorStateList.valueOf(fade(ink, .14f)), base, round(Color.WHITE, radius))

val spring = PathInterpolator(.3f, 1.5f, .4f, 1f)
val ease = PathInterpolator(.2f, 0f, 0f, 1f)

/** False when the person turned animations off in Android. */
fun motionAllowed() = ValueAnimator.areAnimatorsEnabled()

/** Every screen of the app: colors, edge to edge, and one place for short messages. */
abstract class Screen : Activity() {
    lateinit var c: Colors
        private set

    lateinit var root: FrameLayout
        private set

    private val changed = { onChanged() }
    private var snack: TextView? = null
    var insetTop = 0
        private set

    var insetBottom = 0
        private set

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        c = Colors(this)
        if (c.mono) theme.applyStyle(R.style.Mono, true)
        window.setDecorFitsSystemWindows(false)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(c.bg))
        root = if (scrims) Scrims() else FrameLayout(this)
        root.setOnApplyWindowInsetsListener { v, i ->
            val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val k = i.getInsets(WindowInsets.Type.ime())
            insetTop = s.top
            insetBottom = maxOf(s.bottom, k.bottom)
            v.setPadding(s.left, 0, s.right, 0)
            onInsets()
            i
        }
        setContentView(root)
        val bars =
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (c.dark) 0 else bars, bars)
    }

    open fun onInsets() {}

    /** Keeps the clock and the navigation buttons readable while a page scrolls under them. */
    open val scrims
        get() = true

    /** Not needed where a bar already stands behind the navigation buttons. */
    open val footScrim
        get() = true

    private inner class Scrims : FrameLayout(this@Screen) {
        private val top =
            android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(c.bg, fade(c.bg, .9f), fade(c.bg, 0f)),
            )
        private val bottom =
            android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(c.bg, fade(c.bg, .9f), fade(c.bg, 0f)),
            )

        override fun dispatchDraw(g: Canvas) {
            super.dispatchDraw(g)
            top.setBounds(0, 0, width, insetTop + dp(10))
            top.draw(g)
            if (!footScrim) return
            bottom.setBounds(0, height - insetBottom - dp(14), width, height)
            bottom.draw(g)
        }
    }

    /** Something changed on the phone or in the app: show the present state. */
    open fun onChanged() {}

    override fun onResume() {
        super.onResume()
        Bus.watch(changed)
        Bus.speaker = ::say
        onChanged()
    }

    override fun dispatchKeyEvent(e: android.view.KeyEvent) =
        Rescue.key(e) || super.dispatchKeyEvent(e)

    override fun onPause() {
        Bus.unwatch(changed)
        Bus.speaker = null
        super.onPause()
    }

    fun say(text: String) {
        snack?.let { root.removeView(it) }
        val v =
            text(text, 15, 500, c.bg).apply {
                background = round(c.ink, 22)
                setPadding(dp(20), dp(14), dp(20), dp(14))
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                elevation = dpf(6)
            }
        root.addView(
            v,
            FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply {
                    setMargins(dp(20), 0, dp(20), insetBottom + dp(96))
                },
        )
        snack = v
        v.translationY = dpf(30)
        v.alpha = 0f
        v.animate().translationY(0f).alpha(1f).setDuration(220).setInterpolator(ease).start()
        v.postDelayed(
            { v.animate().alpha(0f).setDuration(180).withEndAction { root.removeView(v) }.start() },
            2500L + text.length * 45L,
        )
    }

    // Small builders. They keep every screen on the same few text sizes and shapes.

    fun text(s: CharSequence, size: Number, weight: Int = 400, color: Int = c.ink): TextView =
        TextView(this).apply {
            text = s
            textSize = size.toFloat()
            typeface = Fonts.of(weight)
            setTextColor(color)
            setLineSpacing(0f, 1.08f)
        }

    fun icon(res: Int, color: Int, size: Number = 24): ImageView =
        ImageView(this).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(color)
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        }

    /** Mode cards grow with the text size of the phone. */
    fun modeHeight() = dp(92 + 42 * (resources.configuration.fontScale - 1).coerceAtLeast(0f))

    fun column(block: LinearLayout.() -> Unit = {}) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            block()
        }

    fun row(block: LinearLayout.() -> Unit = {}) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            block()
        }

    enum class Style {
        MAIN,
        TONE,
        PLAIN,
        WARN,
    }

    fun button(
        label: String,
        icon: Int? = null,
        style: Style = Style.TONE,
        click: (View) -> Unit,
    ): TextView {
        val (box, fg) =
            when (style) {
                Style.MAIN -> c.main to c.onMain
                Style.TONE -> c.second to c.onSecond
                Style.PLAIN -> Color.TRANSPARENT to c.main
                Style.WARN -> c.warnBox to c.onWarnBox
            }
        val art = icon?.let {
            getDrawable(it)!!.mutate().apply {
                setTint(fg)
                setBounds(0, 0, dp(20), dp(20))
            }
        }
        return IconText(this, art).apply {
            text = label
            textSize = 16f
            typeface = Fonts.of(600)
            setTextColor(fg)
            setLineSpacing(0f, 1.08f)
            gravity = Gravity.CENTER
            minHeight = dp(52)
            val side = dp(if (art != null) 34 else 22)
            setPadding(side, dp(10), side, dp(10))
            background = pressable(round(box, 26), fg, 26)
            role("android.widget.Button")
            setOnClickListener(click)
        }
    }

    fun iconButton(
        res: Int,
        label: String,
        box: Int = c.card,
        fg: Int = c.ink,
        click: (View) -> Unit,
    ) =
        ImageView(this).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(fg)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = pressable(round(box, 24), fg, 24)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            contentDescription = label
            tooltipText = label
            role("android.widget.Button")
            setOnClickListener(click)
        }

    @SuppressLint("SetTextI18n")
    fun field(hint: String, value: String = "", number: Boolean = false, done: (String) -> Unit) =
        EditText(this).apply {
            this.hint = hint
            setText(value)
            textSize = 16f
            typeface = Fonts.of(500)
            setTextColor(c.ink)
            setHintTextColor(fade(c.soft, .75f))
            background = round(c.cardHigh, 18)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            minHeight = dp(52)
            maxLines = 4
            inputType =
                if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                else
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            typeface = Fonts.of(500)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, _, _ ->
                done(text.toString())
                false
            }
        }

    /** Android swaps the font when the kind of a box changes, so it's put back. */
    fun EditText.manyLines(lines: Int, type: Int = inputType) {
        val face = typeface
        maxLines = lines
        inputType = type or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        typeface = face
    }

    /** A sheet from the bottom. [fill] gets a way to close it. */
    fun sheet(fill: LinearLayout.(close: () -> Unit) -> Unit): Dialog {
        val d = Dialog(this, R.style.Sheet)
        val body = column {
            background =
                GradientDrawable().apply {
                    setColor(c.bg)
                    val r = dpf(32)
                    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                }
            setPadding(dp(24), dp(12), dp(24), dp(20) + insetBottom)
            addView(
                View(this@Screen).apply { background = round(c.line, 2) },
                LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(16)
                },
            )
        }
        val scroll =
            ScrollView(this).apply {
                addView(body)
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
        d.setContentView(scroll)
        body.fill { d.dismiss() }
        d.window?.apply {
            setGravity(Gravity.BOTTOM)
            setLayout(minOf(FILL.let { resources.displayMetrics.widthPixels }, dp(560)), WRAP)
            setDecorFitsSystemWindows(false)
            // Down to the edge of the glass, behind the navigation buttons.
            attributes = attributes.apply { fitInsetsTypes = WindowInsets.Type.statusBars() }
            if (!c.dark)
                insetsController?.setSystemBarsAppearance(
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                )
        }
        d.setOnKeyListener { _, _, e -> Rescue.key(e) }
        if (!isFinishing) d.show()
        return d
    }

    fun confirm(title: String, body: String, yes: String, danger: Boolean = false, go: () -> Unit) =
        sheet { close ->
            addView(text(title, 24, 700))
            addView(
                text(body, 16, 400, c.soft),
                LinearLayout.LayoutParams(FILL, WRAP).apply {
                    topMargin = dp(8)
                    bottomMargin = dp(20)
                },
            )
            addView(
                row {
                    addView(
                        button("Cancel", style = Style.TONE) { close() },
                        LinearLayout.LayoutParams(0, WRAP, 1f),
                    )
                    addView(
                        button(yes, style = if (danger) Style.WARN else Style.MAIN) {
                            close()
                            go()
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(10) },
                    )
                }
            )
        }

    fun open(i: Intent, fail: String = "This phone doesn't have that screen.") =
        try {
            startActivity(i)
        } catch (e: Exception) {
            say(fail)
        }

    fun openOverlayAccess() =
        open(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:$packageName"),
            )
        )
}

fun View.role(cls: String, checked: Boolean? = null) {
    accessibilityDelegate =
        object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: AccessibilityNodeInfo,
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = cls
                if (checked != null) {
                    info.isCheckable = true
                    info.isChecked = host.isSelected
                }
            }
        }
}

fun View.tick() = performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)

fun View.thunk(on: Boolean) =
    performHapticFeedback(
        if (android.os.Build.VERSION.SDK_INT >= 34)
            (if (on) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.TOGGLE_OFF)
        else HapticFeedbackConstants.CONFIRM
    )

fun LinearLayout.gap(h: Number) = addView(View(context), LinearLayout.LayoutParams(dp(h), dp(h)))

fun LinearLayout.wide(v: View, top: Number = 0) {
    addView(v, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(top) })
}

/** The Brazilian wall socket: a long hexagon. It holds every tool icon in the app. */
object Socket {
    fun path(r: RectF): Path =
        Path().apply {
            val nose = minOf(r.height() * .30f, r.width() * .24f)
            moveTo(r.left, r.centerY())
            lineTo(r.left + nose, r.top)
            lineTo(r.right - nose, r.top)
            lineTo(r.right, r.centerY())
            lineTo(r.right - nose, r.bottom)
            lineTo(r.left + nose, r.bottom)
            close()
        }

    fun paint(color: Int, corner: Float) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            pathEffect = CornerPathEffect(corner)
        }

    /** Three round holes. With the middle one a little lower, it looks surprised. */
    fun holes(canvas: Canvas, r: RectF, p: Paint, shut: Float = 0f) {
        val hole = r.height() * .085f
        val dx = r.width() * .19f
        for (x in floatArrayOf(r.centerX() - dx, r.centerX() + dx)) {
            val y = r.centerY() - r.height() * .05f
            canvas.drawOval(
                x - hole,
                y - hole * (1 - .85f * shut),
                x + hole,
                y + hole * (1 - .85f * shut),
                p,
            )
        }
        canvas.drawCircle(r.centerX(), r.centerY() + r.height() * .10f, hole, p)
    }
}

/** A tool icon in a socket. Fills with color when the tool is on. */
class SocketIcon(c: Context, private val colors: Colors, res: Int) : View(c) {
    private val glyph = c.getDrawable(res)!!.mutate()
    private val box = RectF()
    private var t = 0f
    private var anim: ValueAnimator? = null
    var offBox = colors.cardHigh
    var on = false
        private set

    fun set(value: Boolean, animate: Boolean = true) {
        if (value == on) return
        on = value
        anim?.cancel()
        if (!animate || !motionAllowed() || !isAttachedToWindow) {
            t = if (on) 1f else 0f
            invalidate()
            return
        }
        anim =
            ValueAnimator.ofFloat(t, if (on) 1f else 0f).apply {
                duration = 320
                interpolator = if (on) spring else ease
                addUpdateListener {
                    t = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val k = t.coerceIn(0f, 1f)
        box.set(0f, 0f, w, h)
        val s = 1f + .08f * (t - k)
        canvas.save()
        canvas.scale(s, s, w / 2, h / 2)
        canvas.drawPath(
            Socket.path(box),
            Socket.paint(Colors.mix(offBox, colors.main, k), h * .16f),
        )
        val g = (h * .5f).toInt()
        glyph.setBounds(
            ((w - g) / 2).toInt(),
            ((h - g) / 2).toInt(),
            ((w + g) / 2).toInt(),
            ((h + g) / 2).toInt(),
        )
        glyph.setTint(Colors.mix(colors.soft, colors.onMain, k))
        glyph.draw(canvas)
        canvas.restore()
    }
}

/** Centered words with an icon right beside them, however wide the button is. */
class IconText(c: Context, private val art: Drawable?) : TextView(c) {
    fun tint(color: Int) {
        art?.setTint(color)
    }

    override fun onDraw(canvas: Canvas) {
        val words = layout
        if (art == null || words == null) return super.onDraw(canvas)
        val turn = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1
        val push = turn * dpf(13)
        canvas.save()
        canvas.translate(push, 0f)
        super.onDraw(canvas)
        canvas.restore()
        val half = (0 until words.lineCount).maxOf { words.getLineWidth(it) } / 2
        val x = width / 2f + push - turn * (half + dpf(16)) - dpf(10)
        canvas.save()
        canvas.translate(x, height / 2f - dpf(10))
        art.draw(canvas)
        canvas.restore()
    }
}

class SwitchView(
    c: Context,
    private val colors: Colors,
    label: String,
    private val flip: (Boolean) -> Unit,
) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var t = 0f
    private var anim: ValueAnimator? = null

    init {
        contentDescription = label
        role("android.widget.Switch", true)
        isFocusable = true
        setOnClickListener {
            val to = !isSelected
            set(to)
            thunk(to)
            flip(to)
        }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(56), dp(48))

    fun set(on: Boolean) {
        if (on == isSelected) return
        isSelected = on
        anim?.cancel()
        val to = if (on) 1f else 0f
        if (!isAttachedToWindow || !motionAllowed()) {
            t = to
            invalidate()
            return
        }
        anim =
            ValueAnimator.ofFloat(t, to).apply {
                duration = 260
                interpolator = spring
                addUpdateListener {
                    t = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    override fun onDraw(canvas: Canvas) {
        val k = t.coerceIn(0f, 1f)
        val h = dpf(32)
        val top = (height - h) / 2
        p.color = Colors.mix(colors.cardHigh, colors.main, k)
        canvas.drawRoundRect(0f, top, width.toFloat(), top + h, h / 2, h / 2, p)
        if (k < 1f) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = dpf(2)
            p.color = fade(colors.soft, .6f * (1 - k))
            canvas.drawRoundRect(
                dpf(1),
                top + dpf(1),
                width - dpf(1),
                top + h - dpf(1),
                h / 2,
                h / 2,
                p,
            )
            p.style = Paint.Style.FILL
        }
        p.color = Colors.mix(colors.soft, colors.onMain, k)
        val r = dpf(8 + 4 * k)
        canvas.drawCircle(h / 2 + (width - h) * t, height / 2f, r, p)
    }
}

/** A thick slider with a bar for a handle, as Material does it now. */
@SuppressLint("ViewConstructor")
class SliderView(
    c: Context,
    private val colors: Colors,
    private val label: String,
    private val min: Int,
    private val max: Int,
    private val step: Int,
    start: Int,
    private val format: (Int) -> String,
    private val moved: (Int, done: Boolean) -> Unit,
) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var downX = 0f
    private var from = 0
    private var dragging = false
    private var press = 0f
    private var pressing: ValueAnimator? = null

    /** The value that changes nothing. The color grows from there to both sides. */
    var mid: Int? = null
        set(v) {
            field = v
            invalidate()
        }

    /** Colors along the way, for sliders that choose one. */
    var track: ((Float) -> Int)? = null
        set(v) {
            field = v
            invalidate()
        }

    private fun press(on: Boolean) {
        pressing?.cancel()
        if (!motionAllowed()) {
            press = if (on) 1f else 0f
            invalidate()
            return
        }
        pressing =
            ValueAnimator.ofFloat(press, if (on) 1f else 0f).apply {
                duration = 160
                addUpdateListener {
                    press = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    var value = start.coerceIn(min, max)
        private set

    var shown: (Int) -> Unit = {}

    init {
        isFocusable = true
        setPadding(dp(4), 0, dp(4), 0)
        accessibilityDelegate =
            object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.SeekBar"
                    info.contentDescription = label
                    info.stateDescription = format(value)
                    info.rangeInfo =
                        AccessibilityNodeInfo.RangeInfo(
                            AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
                            min.toFloat(),
                            max.toFloat(),
                            value.toFloat(),
                        )
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
                }

                override fun performAccessibilityAction(
                    host: View,
                    action: Int,
                    args: Bundle?,
                ): Boolean =
                    when (action) {
                        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> {
                            stepBy(1)
                            true
                        }
                        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> {
                            stepBy(-1)
                            true
                        }
                        else -> super.performAccessibilityAction(host, action, args)
                    }
            }
    }

    private fun stepBy(dir: Int) {
        val jump = maxOf(step, (max - min) / 20 / step * step)
        set(value + dir * jump)
        moved(value, true)
    }

    override fun onKeyDown(code: Int, e: android.view.KeyEvent): Boolean =
        when (code) {
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                stepBy(1)
                true
            }
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                stepBy(-1)
                true
            }
            else -> super.onKeyDown(code, e)
        }

    fun set(v: Int) {
        value = v.coerceIn(min, max)
        stateDescription = format(v)
        shown(v)
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(48))

    override fun onDraw(canvas: Canvas) {
        val h = dpf(34)
        val top = (height - h) / 2
        val l = paddingLeft.toFloat()
        val r = (width - paddingRight).toFloat()
        val x = l + (r - l) * (value - min) / (max - min).toFloat()
        val gap = dpf(7)
        val round = dpf(12)
        val before = x - gap > l + dpf(2)
        val after = x + gap < r - dpf(2)
        val m = mid
        val paint = track
        if (paint != null) {
            p.shader =
                android.graphics.LinearGradient(
                    l,
                    0f,
                    r,
                    0f,
                    IntArray(13) { paint(it / 12f) },
                    null,
                    android.graphics.Shader.TileMode.CLAMP,
                )
            if (before) canvas.drawPath(bar(l, top, x - gap, top + h, round, dpf(3)), p)
            if (after) canvas.drawPath(bar(x + gap, top, r, top + h, dpf(3), round), p)
            p.shader = null
        } else if (m != null) {
            val z = l + (r - l) * (m - min) / (max - min).toFloat()
            p.color = colors.second
            if (before) canvas.drawPath(bar(l, top, x - gap, top + h, round, dpf(3)), p)
            if (after) canvas.drawPath(bar(x + gap, top, r, top + h, dpf(3), round), p)
            p.color = colors.main
            if (value > m && x - gap > z)
                canvas.drawPath(bar(z, top, x - gap, top + h, dpf(3), dpf(3)), p)
            if (value < m && x + gap < z)
                canvas.drawPath(bar(x + gap, top, z, top + h, dpf(3), dpf(3)), p)
            if (value != m) {
                p.color = fade(colors.onSecond, .45f)
                canvas.drawCircle(z + if (value > m) -dpf(7) else dpf(7), height / 2f, dpf(2), p)
            }
        } else {
            p.color = colors.main
            if (before) canvas.drawPath(bar(l, top, x - gap, top + h, round, dpf(3)), p)
            p.color = colors.second
            if (after) canvas.drawPath(bar(x + gap, top, r, top + h, dpf(3), round), p)
        }
        p.color = colors.main
        val w = dpf(2.5f - 1f * press)
        canvas.drawRoundRect(x - w, dpf(1), x + w, height - dpf(1), w, w, p)
    }

    private fun bar(l: Float, t: Float, r: Float, b: Float, a: Float, z: Float) =
        Path().apply {
            val left = minOf(a, (r - l) / 2)
            val right = minOf(z, (r - l) / 2)
            addRoundRect(
                l,
                t,
                r,
                b,
                floatArrayOf(left, left, right, right, right, right, left, left),
                Path.Direction.CW,
            )
        }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                from = value
                dragging = false
                press(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.x - downX) > dp(6)) {
                    dragging = true
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) go(e.x, false)
            }
            MotionEvent.ACTION_UP -> {
                press(false)
                go(e.x, true)
                dragging = false
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                press(false)
                letGo()
            }
        }
        return true
    }

    /** The finger is gone without lifting here, or the page is. What it chose still counts. */
    private fun letGo() {
        if (dragging && value != from) moved(value, true)
        dragging = false
    }

    override fun onDetachedFromWindow() {
        letGo()
        super.onDetachedFromWindow()
    }

    private fun go(x: Float, done: Boolean) {
        val f = ((x - paddingLeft) / (width - paddingLeft - paddingRight)).coerceIn(0f, 1f)
        val v = min + ((max - min) * f / step).roundToInt() * step
        if (v.coerceIn(min, max) != value) {
            set(v)
            tick()
            if (!done) moved(value, false)
        }
        // A touch that ends where it began has nothing to change.
        if (done && value != from) moved(value, true)
        invalidate()
    }
}

/** Puts children side by side and wraps to the next line. */
class Flow(c: Context, private val gap: Int = dp(8)) : ViewGroup(c) {
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        place(w, false)
        setMeasuredDimension(w, place(w, false))
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        place(r - l, true)
    }

    private fun place(w: Int, layout: Boolean): Int {
        var x = 0
        var y = 0
        var line = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == GONE) continue
            if (!layout)
                v.measure(
                    MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                )
            if (x > 0 && x + v.measuredWidth > w) {
                x = 0
                y += line + gap
                line = 0
            }
            if (layout) {
                val left =
                    if (layoutDirection == LAYOUT_DIRECTION_RTL) w - x - v.measuredWidth else x
                v.layout(left, y, left + v.measuredWidth, y + v.measuredHeight)
            }
            x += v.measuredWidth + gap
            line = maxOf(line, v.measuredHeight)
        }
        return y + line
    }
}

/** One choice of a few. The chosen one is rounder and filled. */
class Chip(c: Context, private val colors: Colors, label: String, click: (Chip) -> Unit) :
    TextView(c) {
    private val box = round(colors.cardHigh, 12)
    private var t = 0f
    private var anim: ValueAnimator? = null

    init {
        text = label
        textSize = 15f
        typeface = Fonts.of(550)
        gravity = Gravity.CENTER
        minHeight = dp(44)
        minWidth = dp(48)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = pressable(box, colors.ink, 22)
        role("android.widget.RadioButton", true)
        setOnClickListener {
            tick()
            click(this)
        }
        paint()
    }

    override fun setSelected(selected: Boolean) {
        if (selected == isSelected) return
        super.setSelected(selected)
        anim?.cancel()
        val to = if (selected) 1f else 0f
        if (!isLaidOut || !motionAllowed()) {
            t = to
            paint()
            return
        }
        anim =
            ValueAnimator.ofFloat(t, to).apply {
                duration = 240
                interpolator = ease
                addUpdateListener {
                    t = it.animatedValue as Float
                    paint()
                }
                start()
            }
    }

    private fun paint() {
        box.cornerRadius = dpf(12 + 10 * t)
        box.setColor(Colors.mix(colors.cardHigh, colors.main, t))
        setTextColor(Colors.mix(colors.ink, colors.onMain, t))
    }
}
