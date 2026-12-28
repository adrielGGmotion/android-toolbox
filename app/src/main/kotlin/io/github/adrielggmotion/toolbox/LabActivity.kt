package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.util.Random

/** Full screen tests and the screen lamp. Everything lives only while it's open. */
class LabActivity : Screen() {
    override val scrims
        get() = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes =
            window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
        when (intent.getStringExtra(TEST)) {
            "burn" ->
                flat(
                    listOf(128, 64, 190, 30).map { Color.rgb(it, it, it) } +
                        Color.rgb(255, 150, 170),
                    "Tap for the next gray",
                )
            "bands" -> root.addView(Bands(this))
            "touch" -> root.addView(Touch(this))
            "fix" -> {
                bright(1f)
                root.addView(Fix(this))
            }
            "wipe" -> wipe()
            "lamp" -> lamp()
            "clock" -> {
                bright(Cfg("clock").int("light", 6) / 100f)
                root.addView(NightClockView(this).apply { setOnClickListener { finish() } })
            }
            "ruler" -> root.addView(RulerView(this))
            "level" -> root.addView(LevelView(this))
            "finger" -> root.addView(FingerPlace(this))
            "eye" -> EyeView.load()?.let { root.addView(EyeView(this, it)) } ?: finish()
            else ->
                flat(
                    listOf(Color.WHITE, Color.RED, Color.GREEN, Color.BLUE, Color.BLACK),
                    "Tap for the next color",
                )
        }
    }

    private fun bright(v: Float) {
        window.attributes = window.attributes.apply { screenBrightness = v }
    }

    private fun flat(colors: List<Int>, hint: String) {
        var i = 0
        val label =
            text("$hint. Swipe back to leave.", 16, 500, Color.GRAY).apply {
                gravity = Gravity.CENTER
            }
        root.setBackgroundColor(colors[0])
        root.addView(label, FrameLayout.LayoutParams(FILL, WRAP, Gravity.CENTER))
        root.setOnClickListener {
            label.visibility = View.GONE
            i = (i + 1) % colors.size
            root.setBackgroundColor(colors[i])
        }
    }

    private class Bands(c: Context) : View(c) {
        private val p = Paint()

        override fun onDraw(canvas: Canvas) {
            val ramps =
                intArrayOf(Color.WHITE, Color.RED, Color.GREEN, Color.BLUE, Color.rgb(60, 60, 60))
            val h = height / ramps.size.toFloat()
            for ((i, color) in ramps.withIndex()) {
                p.shader =
                    LinearGradient(
                        0f,
                        0f,
                        width.toFloat(),
                        0f,
                        Color.BLACK,
                        color,
                        Shader.TileMode.CLAMP,
                    )
                canvas.drawRect(0f, h * i, width.toFloat(), h * (i + 1), p)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility", "ViewConstructor")
    private class Touch(private val a: Screen) : View(a) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val hit = HashSet<Int>()
        private val fingers = HashMap<Int, FloatArray>()
        private var cols = 9
        private var rows = 18
        private var most = 0

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            rows = Math.round(h / (w / cols.toFloat()))
            systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> fingers.clear()
                MotionEvent.ACTION_POINTER_UP -> fingers.remove(e.getPointerId(e.actionIndex))
                else ->
                    for (i in 0 until e.pointerCount) {
                        for (h in 0 until e.historySize) mark(
                            e.getHistoricalX(i, h),
                            e.getHistoricalY(i, h),
                        )
                        mark(e.getX(i), e.getY(i))
                        fingers[e.getPointerId(i)] = floatArrayOf(e.getX(i), e.getY(i))
                    }
            }
            most = maxOf(most, fingers.size)
            invalidate()
            return true
        }

        private fun mark(x: Float, y: Float) {
            val c = (x / width * cols).toInt().coerceIn(0, cols - 1)
            val r = (y / height * rows).toInt().coerceIn(0, rows - 1)
            hit += r * cols + c
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(a.c.bg)
            val w = width / cols.toFloat()
            val h = height / rows.toFloat()
            for (r in 0 until rows) for (c in 0 until cols) {
                p.color = if (r * cols + c in hit) a.c.main else a.c.card
                canvas.drawRoundRect(
                    c * w + dpf(1.5f),
                    r * h + dpf(1.5f),
                    (c + 1) * w - dpf(1.5f),
                    (r + 1) * h - dpf(1.5f),
                    dpf(7),
                    dpf(7),
                    p,
                )
            }
            p.color = fade(a.c.third, .75f)
            fingers.values.forEach { canvas.drawCircle(it[0], it[1], dpf(46), p) }
            p.typeface = Fonts.of(700)
            p.textAlign = Paint.Align.CENTER
            p.textSize = dpf(20)
            p.color = a.c.ink
            val left = cols * rows - hit.size
            canvas.drawText(
                if (left == 0) "Every square works" else "$left squares left",
                width / 2f,
                height / 2f,
                p,
            )
            canvas.drawText("Most fingers at once: $most", width / 2f, height / 2f + dpf(28), p)
        }
    }

    @SuppressLint("ClickableViewAccessibility", "ViewConstructor")
    private class Fix(c: Context) : View(c) {
        private val rnd = Random()
        private val noise = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        private val px = IntArray(48 * 48)
        private val colors =
            intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE, Color.BLACK)
        private val box = RectF()
        private val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.GRAY
                textAlign = Paint.Align.CENTER
                textSize = dpf(16)
                typeface = Fonts.of(500)
            }
        private var x = -1f
        private var y = 0f

        override fun onTouchEvent(e: MotionEvent): Boolean {
            x = e.x
            y = e.y - dp(40)
            return true
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.BLACK)
            if (x < 0) {
                x = width / 2f
                y = height / 2f
            }
            for (i in px.indices) px[i] = colors[rnd.nextInt(colors.size)]
            noise.setPixels(px, 0, 48, 0, 0, 48, 48)
            val r = dpf(60)
            box.set(x - r, y - r, x + r, y + r)
            canvas.drawBitmap(noise, null, box, null)
            canvas.drawText(
                "Drag it over the pixel and leave it for ten minutes.",
                width / 2f,
                height - dpf(48),
                p,
            )
            postInvalidateOnAnimation()
        }
    }

    private fun wipe() {
        root.setBackgroundColor(Color.BLACK)
        var left = 30
        val n =
            text("30", 90, 800, Color.rgb(90, 90, 90)).apply {
                gravity = Gravity.CENTER
                fontFeatureSettings = "tnum"
            }
        val t =
            text("Wipe away. Touches are ignored.", 17, 500, Color.rgb(120, 120, 120)).apply {
                gravity = Gravity.CENTER
            }
        root.addView(
            column {
                gravity = Gravity.CENTER
                addView(n, LinearLayout.LayoutParams(FILL, WRAP))
                wide(t, 6)
            },
            FrameLayout.LayoutParams(FILL, FILL),
        )
        root.isClickable = true
        root.post { root.systemGestureExclusionRects = listOf(Rect(0, 0, root.width, root.height)) }
        blocked = true
        n.postDelayed(
            object : Runnable {
                override fun run() {
                    left--
                    n.text = left.toString()
                    if (left > 0) n.postDelayed(this, 1000)
                    else {
                        blocked = false
                        finish()
                    }
                }
            },
            1000,
        )
    }

    private var blocked = false

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!blocked) @Suppress("DEPRECATION") super.onBackPressed()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun lamp() {
        val cfg = Cfg("lamp")
        var level = cfg.int("level", 100) / 100f
        root.setBackgroundColor(cfg.int("color", Color.rgb(255, 214, 170)))
        bright(maxOf(.01f, level))
        val hint =
            text("Slide up or down for more or less light", 16, 500, Color.argb(140, 0, 0, 0))
                .apply { gravity = Gravity.CENTER }
        root.addView(
            hint,
            FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM).apply { bottomMargin = dp(60) },
        )
        hint.animate().alpha(0f).setStartDelay(3500).setDuration(600).start()
        var from = 0f
        var was = level
        root.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    from = e.y
                    was = level
                }
                MotionEvent.ACTION_MOVE -> {
                    level = (was + (from - e.y) / (v.height * .7f)).coerceIn(.01f, 1f)
                    bright(level)
                }
                MotionEvent.ACTION_UP -> cfg.set("level", (level * 100).toInt())
            }
            true
        }
    }

    companion object {
        const val TEST = "test"
    }
}
