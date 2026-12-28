package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.View
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

// More full screen views for LabActivity.

/** A clock for a dark room. It moves a bit every minute, so nothing burns in. */
class NightClockView(private val a: Screen) : View(a) {
    private val cfg = Cfg("clock")
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val again = Runnable { invalidate() }

    override fun onDraw(g: Canvas) {
        g.drawColor(Color.BLACK)
        val now = Calendar.getInstance()
        val m = now.get(Calendar.MINUTE)
        val seconds = cfg.flag("seconds", false)
        val face = cfg.str("face", "digits")
        p.color = cfg.int("color", Color.rgb(150, 20, 10))
        val wide = minOf(width, height).toFloat()
        val cx = width / 2f + cos(m * .7).toFloat() * dpf(14)
        val cy = height / 2f + sin(m * 1.1).toFloat() * dpf(26)
        p.textAlign = Paint.Align.CENTER
        when (face) {
            "hands" -> {
                val r = wide * .36f
                p.style = Paint.Style.STROKE
                p.strokeCap = Paint.Cap.ROUND
                fun hand(turn: Double, long: Float, thick: Float) {
                    p.strokeWidth = dpf(thick)
                    g.drawLine(
                        cx,
                        cy,
                        cx + sin(turn * 2 * Math.PI).toFloat() * r * long,
                        cy - cos(turn * 2 * Math.PI).toFloat() * r * long,
                        p,
                    )
                }
                p.strokeWidth = dpf(3)
                for (i in 0 until 12) {
                    val t = i / 12.0 * 2 * Math.PI
                    val s = if (i % 3 == 0) .88f else .95f
                    g.drawLine(
                        cx + sin(t).toFloat() * r * s,
                        cy - cos(t).toFloat() * r * s,
                        cx + sin(t).toFloat() * r,
                        cy - cos(t).toFloat() * r,
                        p,
                    )
                }
                hand((now.get(Calendar.HOUR) + m / 60.0) / 12, .52f, 8f)
                hand(m / 60.0, .8f, 5f)
                if (seconds) hand(now.get(Calendar.SECOND) / 60.0, .86f, 1.5f)
                p.style = Paint.Style.FILL
            }
            "words" -> {
                p.typeface = Fonts.of(700)
                val lines = words(now.get(Calendar.HOUR_OF_DAY), m).split('\n')
                p.textSize = minOf(wide * .14f, wide * .84f / (lines.maxOf { it.length } * .56f))
                lines.forEachIndexed { i, l ->
                    g.drawText(
                        l,
                        cx,
                        cy + p.textSize * 1.1f * (i - (lines.size - 1) / 2f) + p.textSize * .35f,
                        p,
                    )
                }
            }
            else -> {
                p.typeface = Fonts.of(800)
                p.fontFeatureSettings = "tnum"
                val h =
                    now.get(Calendar.HOUR_OF_DAY).let {
                        if (DateFormat.is24HourFormat(a)) it else (it + 11) % 12 + 1
                    }
                val s = "%d:%02d".format(h, m)
                p.textSize = wide * .34f
                g.drawText(s, cx, cy + p.textSize * .35f, p)
                if (seconds) {
                    p.textSize = wide * .08f
                    g.drawText("%02d".format(now.get(Calendar.SECOND)), cx, cy + wide * .26f, p)
                }
            }
        }
        removeCallbacks(again)
        postDelayed(
            again,
            if (seconds) 1000L - now.get(Calendar.MILLISECOND)
            else 60_000L - (now.get(Calendar.SECOND) * 1000 + now.get(Calendar.MILLISECOND)),
        )
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(again)
        super.onDetachedFromWindow()
    }

    companion object {
        private val n =
            listOf(
                "twelve",
                "one",
                "two",
                "three",
                "four",
                "five",
                "six",
                "seven",
                "eight",
                "nine",
                "ten",
                "eleven",
            )

        /** Rounded to five minutes, the way people say it. */
        fun words(hour: Int, minute: Int): String {
            val five = (minute + 2) / 5
            val h = n[(hour + if (five > 6) 1 else 0) % 12]
            return when (five) {
                0 -> "$h\no'clock"
                3 -> "quarter past\n$h"
                6 -> "half past\n$h"
                9 -> "quarter to\n$h"
                12 -> "$h\no'clock"
                in 1..5 ->
                    "${listOf("", "five", "ten", "", "twenty", "twenty-five")[five]} past\n$h"
                else -> "${listOf("twenty-five", "twenty", "", "ten", "five")[five - 7]} to\n$h"
            }
        }
    }
}

class RulerView(private val a: Screen) : View(a) {
    private val p =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Fonts.of(700)
            textSize = dpf(18)
        }
    private var line = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        line = e.y
        invalidate()
        return true
    }

    override fun onDraw(g: Canvas) {
        g.drawColor(a.c.bg)
        val inch = Cfg("ruler").str("unit", "cm") == "in"
        val step = if (inch) Rulers.mm(25.4f) / 16 else Rulers.mm(1f)
        val big = if (inch) 16 else 10
        p.color = a.c.ink
        p.strokeWidth = dpf(1.5f)
        var i = 0
        while (i * step < height) {
            val y = i * step
            val w =
                if (i % big == 0) .34f
                else if (i % (big / 2) == 0) .24f else if (inch && i % 4 == 0) .18f else .13f
            g.drawLine(0f, y, width * w, y, p)
            if (i % big == 0 && i > 0) g.drawText("${i / big}", width * .37f, y + dpf(6), p)
            i++
        }
        if (line > 0) {
            p.color = a.c.main
            p.strokeWidth = dpf(3)
            g.drawLine(0f, line, width.toFloat(), line, p)
            val big2 =
                Paint(p).apply {
                    textSize = dpf(40)
                    textAlign = Paint.Align.RIGHT
                    typeface = Fonts.of(800)
                }
            val v = line / Rulers.mm(if (inch) 25.4f else 10f)
            g.drawText(
                if (inch) "%.2f in".format(v) else "%.1f cm".format(v),
                width - dpf(24),
                if (line > height * .85f) line - dpf(16) else line + dpf(48),
                big2,
            )
        } else
            g.drawText(
                "Slide your finger to measure",
                width * .45f,
                height / 2f,
                Paint(p).apply {
                    color = a.c.soft
                    textSize = dpf(15)
                    typeface = Fonts.of(500)
                },
            )
    }
}

/** A bubble when the phone lies down, a horizon when it stands. */
class LevelView(private val a: Screen) : View(a), SensorEventListener {
    private val sm = a.getSystemService(SensorManager::class.java)
    private val p =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            fontFeatureSettings = "tnum"
        }
    private val v = floatArrayOf(0f, 0f, 9.8f)
    private val zero = floatArrayOf(0f, 0f)
    private var had = false
    private val none = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) == null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onDetachedFromWindow() {
        sm.unregisterListener(this)
        super.onDetachedFromWindow()
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        for (i in 0..2) v[i] += (e.values[i] - v[i]) * if (had) .15f else 1f
        had = true
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            if (zero[0] != 0f || zero[1] != 0f) {
                zero[0] = 0f
                zero[1] = 0f
            } else {
                zero[0] = v[0]
                zero[1] = v[1]
            }
            performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
            invalidate()
        }
        return true
    }

    override fun onDraw(g: Canvas) {
        g.drawColor(a.c.bg)
        val cx = width / 2f
        val cy = height / 2f
        p.typeface = Fonts.of(800)
        if (none) {
            p.color = a.c.soft
            p.textSize = dpf(18)
            g.drawText("This phone can't feel movement.", cx, cy, p)
            return
        }
        val flat = abs(v[2]) > 7f
        val tilt: Double
        if (flat) {
            val x = v[0] - zero[0]
            val y = v[1] - zero[1]
            tilt =
                Math.toDegrees(atan2(hypot(x, y), sqrt(maxOf(0f, 96f - x * x - y * y))).toDouble())
            val r = minOf(width, height) * .34f
            p.color = a.c.card
            g.drawCircle(cx, cy, r, p)
            val good = tilt < .4
            val k = minOf(1f, (hypot(x, y) / 2.2f))
            val at = atan2(-y, x)
            p.color = if (good) a.c.main else a.c.third
            g.drawCircle(cx + cos(at) * k * r * .74f, cy - sin(-at) * k * r * .74f, r * .24f, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dpf(2)
            p.color = a.c.soft
            g.drawCircle(cx, cy, r * .27f, p)
            p.style = Paint.Style.FILL
        } else {
            var t = Math.toDegrees(atan2(v[0], v[1]).toDouble())
            t -= Math.round(t / 90) * 90
            tilt = abs(t)
            g.save()
            g.rotate(-t.toFloat(), cx, cy)
            p.color = if (tilt < .4) a.c.main else a.c.third
            g.drawRect(-width.toFloat(), cy, width * 2f, height * 2f, p)
            g.restore()
        }
        p.color = a.c.ink
        p.textSize = dpf(56)
        g.drawText("%.1f°".format(tilt), cx, height * .16f, p)
        p.typeface = Fonts.of(500)
        p.textSize = dpf(15)
        p.color = a.c.soft
        g.drawText(
            if (zero[0] != 0f || zero[1] != 0f) "Zero is where you tapped. Tap to forget it."
            else "Tap to make this the zero",
            cx,
            height * .94f,
            p,
        )
    }
}

/** A still picture of the screen under a magnifier. */
class EyeView(private val a: Screen, private val pic: Bitmap) : View(a) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hard = Paint().apply { isFilterBitmap = false }
    private var x = -1f
    private var y = 0f
    private val clip = Path()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        x = e.x.coerceIn(0f, width - 1f)
        y = (e.y - dpf(70)).coerceIn(0f, height - 1f)
        invalidate()
        if (e.actionMasked == MotionEvent.ACTION_UP) done()
        return true
    }

    private fun color() =
        pic.getPixel(
            (x / width * pic.width).toInt().coerceIn(0, pic.width - 1),
            (y / height * pic.height).toInt().coerceIn(0, pic.height - 1),
        )

    private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)

    private fun done() {
        val h = hex(color())
        val c = Cfg("eye")
        c.set(
            "seen",
            (listOf(h) + c.str("seen", "").split(',').filter { it.isNotEmpty() && it != h })
                .take(12)
                .joinToString(","),
        )
        a.getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Color", h))
        a.say("$h copied. Swipe back to leave.")
    }

    override fun onDraw(g: Canvas) {
        g.drawBitmap(pic, null, Rect(0, 0, width, height), hard)
        if (x < 0) {
            x = width / 2f
            y = height / 2f
        }
        val r = dpf(74)
        val cx = x.coerceIn(r + dpf(6), width - r - dpf(6))
        val cy = (y).coerceIn(r + dpf(6), height - r - dpf(6))
        val px = x / width * pic.width
        val py = y / height * pic.height
        val n = 7.5f
        clip.rewind()
        clip.addCircle(cx, cy, r, Path.Direction.CW)
        g.save()
        g.clipPath(clip)
        g.drawColor(Color.BLACK)
        val left = px.toInt() + .5f - n
        val top = py.toInt() + .5f - n
        val s = r / n
        // Whole pixels, drawn as squares.
        for (i in 0..15) for (j in 0..15) {
            val ix = left.toInt() + i
            val iy = top.toInt() + j
            if (ix !in 0 until pic.width || iy !in 0 until pic.height) continue
            p.color = pic.getPixel(ix, iy)
            g.drawRect(
                cx + (ix - px.toInt() - .5f) * s,
                cy + (iy - py.toInt() - .5f) * s,
                cx + (ix - px.toInt() + .5f) * s + 1,
                cy + (iy - py.toInt() + .5f) * s + 1,
                p,
            )
        }
        g.restore()
        val c = color()
        p.style = Paint.Style.STROKE
        p.strokeWidth = dpf(10)
        p.color = c
        g.drawCircle(cx, cy, r, p)
        p.strokeWidth = dpf(2)
        p.color = Color.WHITE
        g.drawCircle(cx, cy, r + dpf(6), p)
        g.drawRect(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2, p)
        p.style = Paint.Style.FILL
        val box =
            RectF(cx - dpf(56), 0f, cx + dpf(56), dpf(38)).apply {
                offset(0f, if (cy + r + dpf(60) < height) cy + r + dpf(14) else cy - r - dpf(52))
            }
        p.color = Color.argb(235, 20, 20, 22)
        g.drawRoundRect(box, dpf(19), dpf(19), p)
        p.color = Color.WHITE
        p.typeface = Fonts.of(700)
        p.textSize = dpf(17)
        p.textAlign = Paint.Align.CENTER
        g.drawText(hex(c), cx, box.centerY() + dpf(6), p)
    }

    companion object {
        fun load(): Bitmap? =
            try {
                BitmapFactory.decodeFile(Eyedropper.file.path)?.also { Eyedropper.file.delete() }
            } catch (_: Exception) {
                null
            }
    }
}
