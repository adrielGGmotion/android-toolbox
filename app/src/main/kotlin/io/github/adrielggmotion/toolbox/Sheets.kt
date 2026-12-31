package io.github.adrielggmotion.toolbox

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import java.util.Random
import kotlin.math.hypot

/**
 * Everything that is drawn above the screen and stays still: textures, covers, lines, crosshairs.
 * The app and the helper process both draw from here, so it only uses a Canvas and a line of text
 * like "texture:paper:40|cover:10,0,0,0".
 */
object Sheets {
    val textures =
        listOf(
            "paper" to "Paper",
            "lines" to "Scan lines",
            "tube" to "Old TV",
            "edge" to "Dark edges",
            "canvas" to "Fabric",
            "dust" to "Film dust",
        )
    val grids =
        listOf(
            "thirds" to "Thirds",
            "golden" to "Golden",
            "center" to "Center",
            "eight" to "Squares",
            "columns" to "Columns",
        )
    val crosses =
        listOf(
            "dot" to "Dot",
            "plus" to "Plus",
            "gap" to "Open plus",
            "ring" to "Ring",
            "tee" to "T",
        )

    fun draw(c: Canvas, w: Int, h: Int, spec: String, density: Float) {
        for (part in spec.split('|')) {
            val p = part.split(':')
            when (p[0]) {
                "texture" -> texture(c, w, h, p[1], p[2].toInt() / 100f, density)
                "grid" ->
                    grid(c, w.toFloat(), h.toFloat(), p[1], p[2].toInt(), p[3].toInt(), density)
                "cross" ->
                    cross(
                        c,
                        w / 2f + p[4].toInt() * density,
                        h / 2f + p[5].toInt() * density,
                        p[1],
                        p[2].toInt() * density,
                        p[3].toInt(),
                    )
                "cover" ->
                    cover(c, w.toFloat(), h.toFloat(), p[1].split(',').map { it.toFloat() / 100f })
            }
        }
    }

    private fun texture(c: Canvas, w: Int, h: Int, kind: String, k: Float, d: Float) {
        fun tile(b: Bitmap) =
            c.drawPaint(
                Paint().apply {
                    shader = BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                }
            )
        fun grain(size: Int, soft: Int, shade: (Random) -> Int) {
            val r = Random(4)
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val v = IntArray(size * size) { shade(r) }
            for (y in 0 until size) for (x in 0 until size) {
                var sum = 0
                for (i in 0 until soft) sum +=
                    v[y * size + (x + i) % size] + v[(y + i) % size * size + x]
                val s = sum / (soft * 2)
                b.setPixel(
                    x,
                    y,
                    if (s < 0) Color.argb(minOf(255, -s), 30, 22, 10)
                    else Color.argb(minOf(255, s), 255, 246, 226),
                )
            }
            tile(b)
        }
        when (kind) {
            // Paper is a warm wash with fibers in it, so white stops looking like a lamp.
            "paper" -> {
                c.drawColor(Color.argb((k * 70).toInt(), 214, 190, 142))
                grain(256, 5) { ((it.nextFloat() - .62f) * 330 * k).toInt() }
            }
            "canvas" -> {
                val s = maxOf(2, (d * 1.3f).toInt())
                val b = Bitmap.createBitmap(s * 4, s * 4, Bitmap.Config.ARGB_8888)
                for (y in 0 until s * 4) for (x in 0 until s * 4) b.setPixel(
                    x,
                    y,
                    Color.argb(
                        (k * if ((x / s + y / s * 2) % 4 < 2) 110 else 25).toInt(),
                        20,
                        14,
                        8,
                    ),
                )
                tile(b)
            }
            "lines",
            "tube" -> {
                val s = maxOf(2, d.toInt())
                val wide = s * 3
                val b =
                    Bitmap.createBitmap(
                        if (kind == "tube") wide else 1,
                        s * 2,
                        Bitmap.Config.ARGB_8888,
                    )
                for (y in 0 until b.height) for (x in 0 until b.width) {
                    val dark = if (y >= s) .75f else 0f
                    b.setPixel(
                        x,
                        y,
                        if (kind == "lines") Color.argb(dark * k, 0f, 0f, 0f)
                        else {
                            // Thin red, green and blue stripes, the way a tube draws.
                            val n = x / s
                            if (dark > 0) Color.argb(dark * k, 0f, 0f, 0f)
                            else
                                Color.argb(
                                    .32f * k,
                                    if (n == 0) 1f else 0f,
                                    if (n == 1) 1f else 0f,
                                    if (n == 2) 1f else 0f,
                                )
                        },
                    )
                }
                tile(b)
                if (kind == "tube") edges(c, w, h, k * .7f)
            }
            "dust" -> {
                val r = Random(11)
                val p =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeCap = Paint.Cap.ROUND
                    }
                repeat((60 + 140 * k).toInt()) {
                    p.color =
                        if (r.nextInt(3) == 0) Color.argb((k * 150).toInt(), 0, 0, 0)
                        else Color.argb((k * 170).toInt(), 255, 250, 235)
                    p.strokeWidth = d * (.5f + r.nextFloat() * 1.6f)
                    val x = r.nextFloat() * w
                    val y = r.nextFloat() * h
                    if (r.nextInt(12) == 0)
                        c.drawArc(
                            x,
                            y,
                            x + d * 30,
                            y + d * 22,
                            r.nextInt(360).toFloat(),
                            120f,
                            false,
                            p.apply { strokeWidth = d * .7f },
                        )
                    else c.drawPoint(x, y, p)
                }
                p.color = Color.argb((k * 70).toInt(), 255, 250, 235)
                p.strokeWidth = d * .7f
                for (n in 0..2) {
                    val x = w * (.18f + n * .31f)
                    c.drawLine(x, 0f, x + d * 3, h.toFloat(), p)
                }
            }
            else -> edges(c, w, h, k)
        }
    }

    private fun edges(c: Canvas, w: Int, h: Int, k: Float) {
        val big = hypot(w / 2f, h / 2f)
        c.save()
        c.translate(w / 2f, h / 2f)
        c.scale(w / minOf(w, h).toFloat(), h / minOf(w, h).toFloat())
        val r = minOf(w, h) * .74f
        c.drawRect(
            -big,
            -big,
            big,
            big,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    RadialGradient(
                        0f,
                        0f,
                        r,
                        intArrayOf(0, 0, Color.argb((k * 235).toInt(), 0, 0, 0)),
                        floatArrayOf(0f, .55f, 1f),
                        Shader.TileMode.CLAMP,
                    )
            },
        )
        c.restore()
    }

    private fun grid(c: Canvas, w: Float, h: Float, kind: String, step: Int, color: Int, d: Float) {
        val p =
            Paint().apply {
                this.color = color
                strokeWidth = maxOf(1f, d * .75f)
            }
        fun x(k: Float) = c.drawLine(w * k, 0f, w * k, h, p)
        fun y(k: Float) = c.drawLine(0f, h * k, w, h * k, p)
        when (kind) {
            "thirds" -> {
                x(1 / 3f)
                x(2 / 3f)
                y(1 / 3f)
                y(2 / 3f)
            }
            "golden" -> {
                x(.382f)
                x(.618f)
                y(.382f)
                y(.618f)
            }
            "center" -> {
                x(.5f)
                y(.5f)
            }
            "columns" -> {
                val n = maxOf(2, step / 4)
                for (i in 1 until n) x(i / n.toFloat())
            }
            else -> {
                val s = maxOf(4, step) * d
                var v = s
                while (v < w) {
                    c.drawLine(v, 0f, v, h, p)
                    v += s
                }
                v = s
                while (v < h) {
                    c.drawLine(0f, v, w, v, p)
                    v += s
                }
            }
        }
    }

    fun cross(c: Canvas, x: Float, y: Float, kind: String, s: Float, color: Int) {
        // A dark rim keeps it visible on bright things.
        for (rim in listOf(true, false)) {
            val t = s * .11f
            val p =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = if (rim) Color.argb(170, 0, 0, 0) else color
                    strokeWidth = if (rim) t * 2.4f else t
                    style = Paint.Style.STROKE
                }
            val gap = s * .28f
            val r = s / 2
            when (kind) {
                "dot" ->
                    c.drawCircle(
                        x,
                        y,
                        r * .3f + if (rim) t * .7f else 0f,
                        p.apply { style = Paint.Style.FILL },
                    )
                "ring" -> {
                    c.drawCircle(x, y, r, p)
                    c.drawCircle(
                        x,
                        y,
                        if (rim) t * 1.7f else t,
                        Paint(p).apply { style = Paint.Style.FILL },
                    )
                }
                "plus" -> {
                    c.drawLine(x - r, y, x + r, y, p)
                    c.drawLine(x, y - r, x, y + r, p)
                }
                else -> {
                    c.drawLine(x - r - gap, y, x - gap, y, p)
                    c.drawLine(x + gap, y, x + r + gap, y, p)
                    if (kind == "gap") c.drawLine(x, y - r - gap, x, y - gap, p)
                    c.drawLine(x, y + gap, x, y + r + gap, p)
                }
            }
        }
    }

    private fun cover(c: Canvas, w: Float, h: Float, k: List<Float>) {
        val p =
            Paint().apply {
                color = Color.BLACK
                blendMode = BlendMode.SRC
            }
        c.drawRect(0f, 0f, w, h * k[0], p)
        c.drawRect(0f, h * (1 - k[1]), w, h, p)
        c.drawRect(0f, 0f, w * k[2], h, p)
        c.drawRect(w * (1 - k[3]), 0f, w, h, p)
    }
}

/** Color looks for the whole screen. Each one is 9 numbers and 3 to add, in linear light. */
object Looks {
    /** [dark] is for what is dark already, so a look made for white pages doesn't light it up. */
    class Look(
        val id: String,
        val name: String,
        val m: FloatArray,
        private val dark: FloatArray? = null,
    ) {
        /** True when the look turns white pages dark. */
        val flips = dark != null

        fun on(darkApps: Boolean) = if (darkApps && dark != null) dark else m
    }

    private const val R = .2126f
    private const val G = .7152f
    private const val B = .0722f

    /** Turns brightness into a walk from one color to another. */
    private fun duo(dark: FloatArray, light: FloatArray): FloatArray {
        val d = FloatArray(3) { light[it] - dark[it] }
        return floatArrayOf(
            R * d[0],
            R * d[1],
            R * d[2],
            G * d[0],
            G * d[1],
            G * d[2],
            B * d[0],
            B * d[1],
            B * d[2],
            dark[0],
            dark[1],
            dark[2],
        )
    }

    /** Bright lines on a deep page, whichever way around the app draws them. */
    private fun lines(id: String, name: String, bright: FloatArray, deep: FloatArray) =
        Look(id, name, duo(bright, deep), duo(deep, bright))

    private fun rows(r: List<Float>, g: List<Float>, b: List<Float>) =
        floatArrayOf(r[0], g[0], b[0], r[1], g[1], b[1], r[2], g[2], b[2], r[3], g[3], b[3])

    val all =
        listOf(
            Look(
                "ink",
                "E-ink",
                duo(floatArrayOf(.015f, .015f, .013f), floatArrayOf(.76f, .74f, .67f)),
            ),
            Look(
                "sepia",
                "Old photo",
                duo(floatArrayOf(.02f, .01f, .004f), floatArrayOf(1f, .80f, .52f)),
            ),
            Look(
                "noir",
                "Noir",
                FloatArray(12) { i -> if (i < 9) floatArrayOf(R, G, B)[i / 3] * 1.55f else -.09f },
            ),
            lines(
                "blue",
                "Blueprint",
                floatArrayOf(.86f, .94f, 1f),
                floatArrayOf(.006f, .045f, .27f),
            ),
            lines(
                "amber",
                "Amber terminal",
                floatArrayOf(1f, .42f, 0f),
                floatArrayOf(.012f, .006f, 0f),
            ),
            lines(
                "green",
                "Green terminal",
                floatArrayOf(.10f, 1f, .16f),
                floatArrayOf(.002f, .012f, .003f),
            ),
            Look(
                "pocket",
                "Pocket console",
                duo(floatArrayOf(.005f, .040f, .005f), floatArrayOf(.33f, .50f, .006f)),
            ),
            Look(
                "cyan",
                "Cyanotype",
                duo(floatArrayOf(.002f, .02f, .09f), floatArrayOf(.82f, .93f, .92f)),
            ),
            Look(
                "infra",
                "Infrared",
                rows(
                    listOf(.1f, 1.15f, -.2f, 0f),
                    listOf(.75f, .1f, .15f, 0f),
                    listOf(.05f, .1f, .85f, 0f),
                ),
            ),
            Look(
                "vapor",
                "Neon night",
                rows(
                    listOf(.85f, .05f, .40f, .015f),
                    listOf(.12f, .52f, .10f, 0f),
                    listOf(.38f, .22f, .85f, .045f),
                ),
            ),
            Look(
                "dusk",
                "Sunset",
                rows(
                    listOf(1.05f, .06f, 0f, .02f),
                    listOf(.05f, .72f, .02f, 0f),
                    listOf(.02f, .10f, .46f, .01f),
                ),
            ),
            Look(
                "ice",
                "Winter",
                rows(
                    listOf(.70f, .04f, .02f, 0f),
                    listOf(.02f, .90f, .04f, .004f),
                    listOf(.02f, .10f, 1.05f, .02f),
                ),
            ),
            Look(
                "faded",
                "Faded print",
                rows(
                    listOf(.62f, .20f, .03f, .05f),
                    listOf(.07f, .72f, .04f, .042f),
                    listOf(.06f, .18f, .52f, .05f),
                ),
            ),
            Look(
                "candy",
                "Candy",
                rows(
                    listOf(1.5f, -.35f, -.02f, .03f),
                    listOf(-.15f, 1.15f, -.05f, 0f),
                    listOf(-.10f, -.15f, 1.35f, .03f),
                ),
            ),
            Look(
                "swap",
                "Other planet",
                rows(listOf(0f, 0f, 1f, 0f), listOf(1f, 0f, 0f, 0f), listOf(0f, 1f, 0f, 0f)),
            ),
        )

    fun of(id: String) = all.firstOrNull { it.id == id } ?: all[0]
}
