package io.github.adrielggmotion.toolbox

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * Makes QR codes from text, versions 1 to 20 with medium repair. Written from the ISO 18004 tables.
 */
object Qr {
    // For repair level M: repair bytes per block, blocks of the first kind, data bytes in those,
    // blocks of the second kind.
    private val plan =
        arrayOf(
            intArrayOf(10, 1, 16, 0),
            intArrayOf(16, 1, 28, 0),
            intArrayOf(26, 1, 44, 0),
            intArrayOf(18, 2, 32, 0),
            intArrayOf(24, 2, 43, 0),
            intArrayOf(16, 4, 27, 0),
            intArrayOf(18, 4, 31, 0),
            intArrayOf(22, 2, 38, 2),
            intArrayOf(22, 3, 36, 2),
            intArrayOf(26, 4, 43, 1),
            intArrayOf(30, 1, 50, 4),
            intArrayOf(22, 6, 36, 2),
            intArrayOf(22, 8, 37, 1),
            intArrayOf(24, 4, 40, 5),
            intArrayOf(24, 5, 41, 5),
            intArrayOf(28, 7, 45, 3),
            intArrayOf(28, 10, 46, 1),
            intArrayOf(26, 9, 43, 4),
            intArrayOf(26, 3, 44, 11),
            intArrayOf(26, 3, 41, 13),
        )
    private val exp = IntArray(512)
    private val log = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            exp[i] = x
            log[x] = i
            x = x shl 1
            if (x > 255) x = x xor 0x11D
        }
        for (i in 255 until 512) exp[i] = exp[i - 255]
    }

    /** Null when the text is too long. */
    fun make(text: String): Array<BooleanArray>? {
        val bytes = text.toByteArray()
        val v =
            (1..20).firstOrNull { ver ->
                plan[ver - 1].let { it[1] * it[2] + it[3] * (it[2] + 1) } * 8 >=
                    4 + (if (ver < 10) 8 else 16) + bytes.size * 8
            } ?: return null
        val p = plan[v - 1]
        val room = p[1] * p[2] + p[3] * (p[2] + 1)
        val bits = ArrayList<Boolean>()
        fun put(value: Int, n: Int) {
            for (i in n - 1 downTo 0) bits += value shr i and 1 == 1
        }
        put(4, 4)
        put(bytes.size, if (v < 10) 8 else 16)
        bytes.forEach { put(it.toInt() and 255, 8) }
        put(0, minOf(4, room * 8 - bits.size))
        while (bits.size % 8 != 0) bits += false
        val data =
            IntArray(room) { i ->
                if (i * 8 < bits.size)
                    (0..7).fold(0) { a, b -> a * 2 + if (bits[i * 8 + b]) 1 else 0 }
                else if ((i - bits.size / 8) % 2 == 0) 0xEC else 0x11
            }

        // Split into blocks, add repair bytes to each, then weave them together.
        val blocks = ArrayList<IntArray>()
        var at = 0
        repeat(p[1] + p[3]) { b ->
            val n = p[2] + if (b >= p[1]) 1 else 0
            blocks += data.copyOfRange(at, at + n)
            at += n
        }
        val gen = generator(p[0])
        val fix = blocks.map { rest(it, gen) }
        val all = ArrayList<Int>()
        for (i in 0..p[2]) blocks.forEach { if (i < it.size) all += it[i] }
        for (i in 0 until p[0]) fix.forEach { all += it[i] }

        val n = 17 + v * 4
        val m = Array(n) { BooleanArray(n) }
        val taken = Array(n) { BooleanArray(n) }
        fun set(x: Int, y: Int, on: Boolean) {
            if (x in 0 until n && y in 0 until n) {
                m[y][x] = on
                taken[y][x] = true
            }
        }
        for ((cx, cy) in listOf(3 to 3, n - 4 to 3, 3 to n - 4)) for (dy in -4..4) for (dx in
            -4..4) set(
            cx + dx,
            cy + dy,
            maxOf(Math.abs(dx), Math.abs(dy)).let { it != 2 && it != 4 },
        )
        for (i in 8 until n - 8) {
            set(i, 6, i % 2 == 0)
            set(6, i, i % 2 == 0)
        }
        val marks =
            if (v == 1) emptyList()
            else {
                val count = v / 7 + 2
                val step = (v * 4 + count * 2 + 1) / (count * 2 - 2) * 2
                listOf(6) + (0 until count - 1).map { n - 7 - it * step }.reversed()
            }
        for (cx in marks) for (cy in marks) if (
            !(cx == 6 && (cy == 6 || cy == n - 7) || cx == n - 7 && cy == 6)
        )
            for (dy in -2..2) for (dx in -2..2) set(
                cx + dx,
                cy + dy,
                maxOf(Math.abs(dx), Math.abs(dy)) != 1,
            )
        fun format(mask: Int) {
            val d = mask // Level M is 00.
            var r = d
            repeat(10) { r = (r shl 1) xor ((r shr 9) * 0x537) }
            val f = (d shl 10 or r) xor 0x5412
            fun b(i: Int) = f shr i and 1 == 1
            for (i in 0..5) set(8, i, b(i))
            set(8, 7, b(6))
            set(8, 8, b(7))
            set(7, 8, b(8))
            for (i in 9..14) set(14 - i, 8, b(i))
            for (i in 0..7) set(n - 1 - i, 8, b(i))
            for (i in 8..14) set(8, n - 15 + i, b(i))
            set(8, n - 8, true)
        }
        format(0)
        if (v >= 7) {
            var r = v
            repeat(12) { r = (r shl 1) xor ((r shr 11) * 0x1F25) }
            val f = v shl 12 or r
            for (i in 0..17) {
                val on = f shr i and 1 == 1
                set(n - 11 + i % 3, i / 3, on)
                set(i / 3, n - 11 + i % 3, on)
            }
        }
        var i = 0
        var x = n - 1
        while (x > 0) {
            if (x == 6) x--
            for (k in 0 until n) for (j in 0..1) {
                val xx = x - j
                val y = if ((x + 1 and 2) == 0) n - 1 - k else k
                if (!taken[y][xx] && i < all.size * 8) {
                    m[y][xx] = all[i shr 3] shr (7 - (i and 7)) and 1 == 1
                    i++
                }
            }
            x -= 2
        }
        val masks =
            listOf<(Int, Int) -> Boolean>(
                { a, b -> (a + b) % 2 == 0 },
                { _, b -> b % 2 == 0 },
                { a, _ -> a % 3 == 0 },
                { a, b -> (a + b) % 3 == 0 },
                { a, b -> (a / 3 + b / 2) % 2 == 0 },
                { a, b -> a * b % 2 + a * b % 3 == 0 },
                { a, b -> (a * b % 2 + a * b % 3) % 2 == 0 },
                { a, b -> ((a + b) % 2 + a * b % 3) % 2 == 0 },
            )
        fun flip(k: Int) {
            for (y in 0 until n) for (a in 0 until n) if (!taken[y][a] && masks[k](a, y))
                m[y][a] = !m[y][a]
        }
        val best =
            masks.indices.minBy { k ->
                flip(k)
                format(k)
                val s = ugly(m)
                flip(k)
                s
            }
        flip(best)
        format(best)
        return m
    }

    private fun generator(n: Int): IntArray {
        val r = IntArray(n).also { it[n - 1] = 1 }
        var root = 1
        repeat(n) {
            for (j in 0 until n) {
                r[j] = mul(r[j], root)
                if (j + 1 < n) r[j] = r[j] xor r[j + 1]
            }
            root = mul(root, 2)
        }
        return r
    }

    private fun rest(data: IntArray, gen: IntArray): IntArray {
        val r = IntArray(gen.size)
        for (b in data) {
            val f = b xor r[0]
            System.arraycopy(r, 1, r, 0, r.size - 1)
            r[r.size - 1] = 0
            for (i in r.indices) r[i] = r[i] xor mul(gen[i], f)
        }
        return r
    }

    private fun mul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]

    /** Long runs and blocks of one color make a code hard to read, so the calmest mask wins. */
    private fun ugly(m: Array<BooleanArray>): Int {
        val n = m.size
        var s = 0
        for (line in 0 until n) for (side in 0..1) {
            var run = 0
            var was = false
            for (i in 0 until n) {
                val v = if (side == 0) m[line][i] else m[i][line]
                if (i > 0 && v == was) {
                    run++
                    if (run == 5) s += 3 else if (run > 5) s++
                } else run = 1
                was = v
            }
        }
        for (y in 0 until n - 1) for (x in 0 until n - 1) if (
            m[y][x] == m[y][x + 1] && m[y][x] == m[y + 1][x] && m[y][x] == m[y + 1][x + 1]
        )
            s += 3
        return s + Math.abs(m.sumOf { r -> r.count { it } } * 20 - n * n * 10) / (n * n) * 10
    }
}

class QrView(c: Context) : View(c) {
    private var code: Array<BooleanArray>? = null
    private val dark = Paint().apply { color = Color.BLACK }

    fun set(text: String): Boolean {
        code = Qr.make(text)
        invalidate()
        return code != null
    }

    override fun onMeasure(w: Int, h: Int) {
        val s = MeasureSpec.getSize(w)
        setMeasuredDimension(s, s)
    }

    override fun onDraw(g: Canvas) {
        g.drawRoundRect(
            0f,
            0f,
            width.toFloat(),
            height.toFloat(),
            dpf(24),
            dpf(24),
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE },
        )
        val m = code ?: return
        val s = (width / (m.size + 8)).toFloat()
        val o =
            ((width - s * m.size) / 2)
                .toInt() // Whole pixels, or thin lines show between the blocks.
        for (y in m.indices) for (x in m.indices) if (m[y][x])
            g.drawRect(o + x * s, o + y * s, o + (x + 1) * s, o + (y + 1) * s, dark)
    }
}
