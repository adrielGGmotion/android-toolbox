package io.github.adrielggmotion.toolbox

import kotlin.math.abs

/**
 * Takes the scroll bar out of a long screenshot. It doesn't move with the page, so each picture has
 * it in another place, and joined they'd leave pieces of it all the way down.
 *
 * Where two pictures show the same row but not the same right edge, one of them has the bar there.
 * It gets the edge of the other one.
 */
class ScrollBar(private val w: Int, private val h: Int, private val x0: Int) {
    private val wide = w - x0

    /** A part of it, the handle or its rail: from which column to which, and its colors there. */
    private class Part(
        val from: Int,
        val to: Int,
        val colors: IntArray,
        /** What was behind it in one row, with one pixel more on both sides. */
        val behind: IntArray,
    )

    private val parts = ArrayList<Part>()

    fun read(s: Stitch.Shot) {
        if (s.edge.isEmpty()) s.edge = IntArray(wide * h)
        for (y in 0 until h) for (x in 0 until wide) s.edge[y * wide + x] = at(s, x, y)
    }

    /** [b] shows the page [shift] rows further down than [a]. */
    fun compare(a: Stitch.Shot, b: Stitch.Shot, shift: Int) {
        var rows = 0
        var color = 0
        for (y in shift until h) {
            val z = y - shift
            if (a.sums[y] != b.sums[z]) continue
            val p = y * wide
            val q = z * wide
            var l = 0
            while (l < wide && far(a.edge[p + l], b.edge[q + l]) < SAME) l++
            if (l == wide) continue
            var r = wide - 1
            while (far(a.edge[p + r], b.edge[q + r]) < SAME) r--
            if (r - l > w / 24 || l < 2 || r > wide - 2) continue
            // The one without the bar goes on from what is beside it.
            val mid = (l + r) / 2
            val side = a.edge[p + l - 2]
            val da = far(a.edge[p + mid], side)
            val db = far(b.edge[q + mid], side)
            if (abs(da - db) < SAME) continue
            val inA = da > db
            val has = if (inA) a.edge else b.edge
            val not = if (inA) b.edge else a.edge
            val i = if (inA) p else q
            val o = if (inA) q else p
            for (x in l - 1..r + 1) paint(if (inA) a else b, x, if (inA) y else z, not[o + x])

            val c = has[i + mid]
            if (far(c, color) > NEAR) rows = 0
            color = c
            // Its ends may be round, so the first rows don't show how wide it is.
            if (++rows != 12 || parts.size == 4) continue
            if (parts.any { mid in it.from..it.to && far(it.colors[mid - it.from], c) <= NEAR })
                continue
            parts +=
                Part(
                    l,
                    r,
                    IntArray(r - l + 1) { has[i + l + it] },
                    IntArray(r - l + 3) { not[o + l - 1 + it] },
                )
        }
    }

    /** What no other picture could show without the bar is painted like the rows around it. */
    fun sweep(s: Stitch.Shot) {
        // Behind the handle is the rail, so the rail goes last.
        for (k in parts.sortedBy { k -> parts.count { over(it, k) } }) {
            var y = 0
            while (y < h) {
                val top = y
                while (y < h && (was(s, k, y) || has(s, k, y))) y++
                if (y - top > h / 80)
                    for (z in maxOf(0, top - ROUND) until minOf(h, y + ROUND)) if (
                        far(at(s, k.from - 2, z), k.behind[0]) <= NEAR
                    )
                        k.behind.forEachIndexed { i, c -> paint(s, k.from - 1 + i, z, c) }
                y++
            }
        }
    }

    private fun over(a: Part, b: Part): Boolean {
        val x = (a.from + a.to) / 2
        return x in b.from..b.to && far(a.behind[x - a.from + 1], b.colors[x - b.from]) <= NEAR
    }

    private fun has(s: Stitch.Shot, k: Part, y: Int) =
        (k.from..k.to).all { far(at(s, it, y), k.colors[it - k.from]) <= NEAR }

    /** Before some of it was painted over. */
    private fun was(s: Stitch.Shot, k: Part, y: Int) =
        (k.from..k.to).all { far(s.edge[y * wide + it], k.colors[it - k.from]) <= NEAR }

    private fun at(s: Stitch.Shot, x: Int, y: Int): Int {
        val i = s.at + (y * w + x0 + x) * 4
        return ((s.px[i].toInt() and 255) shl 16) or
            ((s.px[i + 1].toInt() and 255) shl 8) or
            (s.px[i + 2].toInt() and 255)
    }

    private fun paint(s: Stitch.Shot, x: Int, y: Int, c: Int) {
        val i = s.at + (y * w + x0 + x) * 4
        s.px[i] = (c shr 16).toByte()
        s.px[i + 1] = (c shr 8).toByte()
        s.px[i + 2] = c.toByte()
    }

    private fun far(a: Int, b: Int) =
        abs((a shr 16 and 255) - (b shr 16 and 255)) +
            abs((a shr 8 and 255) - (b shr 8 and 255)) +
            abs((a and 255) - (b and 255))

    private companion object {
        const val SAME = 12
        const val NEAR = 30
        const val ROUND = 6
    }
}
