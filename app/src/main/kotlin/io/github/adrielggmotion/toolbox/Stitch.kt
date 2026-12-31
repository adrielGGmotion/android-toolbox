package io.github.adrielggmotion.toolbox

import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.abs

/**
 * Writes a PNG one row at a time, so a very long picture never has to fit in memory. The height is
 * filled in at the end.
 */
class PngWriter(private val out: FileOutputStream, private val w: Int) {
    var rows = 0
        private set

    private val wide = w * 3
    private var line = ByteArray(wide)
    private var above = ByteArray(wide)
    private val packed = ByteArray(wide + 1)
    private val deflater = Deflater(3)
    private val part = ByteArray(1 shl 16)

    init {
        out.channel.truncate(0)
        out.write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
        head()
    }

    /** A row of red, green, blue and see-through bytes. The last one is left out. */
    fun rgba(px: ByteArray, from: Int) {
        var i = from
        var o = 0
        while (o < wide) {
            line[o] = px[i]
            line[o + 1] = px[i + 1]
            line[o + 2] = px[i + 2]
            o += 3
            i += 4
        }
        put()
    }

    fun argb(px: IntArray, from: Int) {
        var o = 0
        for (i in from until from + w) {
            val c = px[i]
            line[o++] = (c shr 16).toByte()
            line[o++] = (c shr 8).toByte()
            line[o++] = c.toByte()
        }
        put()
    }

    private fun put() {
        packed[0] = 2 // Each byte is kept as the step from the one above it.
        for (i in 0 until wide) packed[i + 1] = (line[i] - above[i]).toByte()
        val spare = above
        above = line
        line = spare
        rows++
        deflater.setInput(packed)
        while (!deflater.needsInput()) flush()
    }

    private fun flush() {
        val n = deflater.deflate(part)
        if (n > 0) chunk("IDAT", part, n)
    }

    fun finish() {
        deflater.finish()
        while (!deflater.finished()) flush()
        deflater.end()
        chunk("IEND", part, 0)
        out.channel.position(8)
        head()
        out.channel.position(out.channel.size())
        out.flush()
    }

    private fun head() {
        val b = ByteBuffer.allocate(13).putInt(w).putInt(rows).put(byteArrayOf(8, 2, 0, 0, 0))
        chunk("IHDR", b.array(), 13)
    }

    private fun chunk(name: String, data: ByteArray, n: Int) {
        val b = ByteBuffer.allocate(n + 12).putInt(n).put(name.toByteArray()).put(data, 0, n)
        val sum = CRC32().apply { update(b.array(), 4, n + 4) }
        b.putInt(sum.value.toInt())
        out.write(b.array())
    }
}

/**
 * Joins pictures of a page that was scrolled in between. It finds how far the page moved by looking
 * for rows that are the same in both pictures, and leaves out bars that stand still.
 *
 * Only two pictures are held at a time. Finished rows go to [row] right away.
 */
class Stitch(
    private val w: Int,
    private val h: Int,
    private val row: (picture: ByteArray, at: Int) -> Unit,
) {
    /** One picture, 4 bytes a pixel after [at], with what the comparing needs. */
    class Shot(val px: ByteArray, var at: Int, h: Int) {
        val sums = LongArray(h)
        val flat = BooleanArray(h)
    }

    enum class Step {
        MOVED,
        SAME,
        LOST,
    }

    private var last: Shot? = null

    /** The first row of [last] that isn't in the picture yet. */
    private var from = 0

    /** How far the page went the last time. */
    var moved = 0
        private set

    fun begin(s: Shot) {
        read(s)
        last = s
        from = 0
    }

    /** True when there is nothing to see, like in an app that doesn't allow screenshots. */
    fun blank(s: Shot) = (h / 12 until h * 11 / 12).all { s.flat[it] }

    /** The rows that are on the screen, but wait for the next picture before they are joined. */
    fun waiting(row: (picture: ByteArray, at: Int) -> Unit) {
        val a = last ?: return
        for (y in from until h) row(a.px, a.at + y * w * 4)
    }

    /**
     * When it says MOVED, [s] is the newest picture now, and the one before it is free again. [far]
     * is how far the finger went, or 0 when nobody knows.
     */
    fun add(s: Shot, far: Int = 0): Step {
        val a = last!!
        read(s)
        val shift = shift(a, s, far)
        if (shift <= 0) return if (shift == 0) Step.SAME else Step.LOST
        moved = shift
        val seam = seam(a, s, shift)
        for (y in from until seam) row(a.px, a.at + y * w * 4)
        from = maxOf(seam, from) - shift
        last = s
        return Step.MOVED
    }

    fun end() {
        val a = last ?: return
        for (y in from until h) row(a.px, a.at + y * w * 4)
        last = null
    }

    /** One number for each row. The right edge stays out of it, because of the scroll bar. */
    private fun read(s: Shot) {
        val x0 = w / 25
        val x1 = w * 23 / 25
        for (y in 0 until h) {
            var i = s.at + (y * w + x0) * 4
            var sum = 1469598103934665603L
            val first = px(s, i)
            var same = true
            for (x in x0 until x1 step 2) {
                val v = px(s, i)
                if (v != first) same = false
                sum = (sum xor v.toLong()) * 1099511628211L
                i += 8
            }
            s.sums[y] = sum
            s.flat[y] = same
        }
    }

    private fun px(s: Shot, i: Int) =
        (s.px[i].toInt() and 255) or
            ((s.px[i + 1].toInt() and 255) shl 8) or
            ((s.px[i + 2].toInt() and 255) shl 16)

    /** Rows the page moved up, 0 when it stands still, -1 when it can't be told. */
    private fun shift(a: Shot, b: Shot, far: Int): Int {
        // Rows that are there once say where they went. Ones that repeat could mean anything.
        val where = HashMap<Long, Int>()
        for (y in 0 until h) if (!a.flat[y]) where.merge(a.sums[y], y) { _, _ -> -1 }
        val votes = IntArray(h)
        var still = 0
        var seen = 0
        for (y in 0 until h) {
            if (b.flat[y]) continue
            seen++
            val was = where[b.sums[y]] ?: continue
            if (was == y) still++ else if (was > y) votes[was - y]++
        }
        // Lists look alike everywhere, so a few equal rows prove nothing. All of what both
        // pictures show has to agree.
        val good =
            votes.indices
                .filter { votes[it] >= 6 }
                .sortedByDescending { votes[it] }
                .take(6)
                .maxByOrNull { agree(a, b, it, where) }
        if (good != null && agree(a, b, good, where) > .3f) return good
        if (seen == 0 || still > seen * .6f) return 0
        if (far > 0) {
            // The page follows the finger, so near that place a smaller match is proof enough.
            val near = maxOf(1, far - h / 16)..minOf(h - 1, far + h / 40)
            val best = near.maxByOrNull { votes[it] }
            if (best != null && votes[best] >= 6 && agree(a, b, best, where) > .12f) return best
            val soft = rough(a, b)
            return if (soft in near) soft else -1
        }
        return rough(a, b)
    }

    /**
     * The part of the rows both show that is the same, once the page has moved by [shift]. Only
     * rows that are there once count.
     */
    private fun agree(a: Shot, b: Shot, shift: Int, where: Map<Long, Int>): Float {
        var head = 0
        while (head < h * 2 / 5 && a.sums[head] == b.sums[head]) head++
        var foot = h
        while (foot > h * 3 / 5 && a.sums[foot - 1] == b.sums[foot - 1]) foot--
        var all = 0
        var same = 0
        for (y in head until foot - shift) {
            if (where[a.sums[y + shift]] != y + shift) continue
            all++
            if (a.sums[y + shift] == b.sums[y]) same++
        }
        return if (all < h / 60) 0f else same / all.toFloat()
    }

    /** Some screens draw the same line a little differently each time. Brightness still tells. */
    private fun rough(a: Shot, b: Shot): Int {
        val la = light(a)
        val lb = light(b)
        val top = h / 5
        val end = h * 4 / 5
        fun off(s: Int): Float {
            var sum = 0L
            var n = 0
            for (y in top until end - s step 3) {
                if (a.flat[y + s] && b.flat[y]) continue
                for (c in 0 until PARTS) sum +=
                    abs(la[(y + s) * PARTS + c] - lb[y * PARTS + c])
                n += PARTS
            }
            return if (n < h / 20 * PARTS / 3) 255f else sum.toFloat() / n
        }
        val all = FloatArray(end - top - h / 6) { off(it) }
        val best = all.indices.minBy { all[it] }
        val usual = all.sorted()[all.size / 2]
        return if (all[best] < 2.5f && all[best] < usual * .4f) best else -1
    }

    private fun light(s: Shot): IntArray {
        val out = IntArray(h * PARTS)
        val part = w * 22 / 25 / PARTS
        for (y in 0 until h) for (c in 0 until PARTS) {
            var sum = 0
            var i = s.at + (y * w + w / 25 + c * part) * 4
            for (x in 0 until part step 4) {
                sum += (s.px[i + 1].toInt() and 255)
                i += 16
            }
            out[y * PARTS + c] = sum / ((part + 3) / 4)
        }
        return out
    }

    /**
     * Where the older picture stops and the newer one goes on. That's the end of the longest piece
     * that is the same in both, so a button that floats over the page or a bar that hides is taken
     * from neither.
     */
    private fun seam(a: Shot, b: Shot, shift: Int): Int {
        var head = 0
        while (head < h * 2 / 5 && a.sums[head] == b.sums[head]) head++
        val low = maxOf(shift + head, from)
        var best = -1
        var length = 0
        var start = low
        var misses = 0
        var y = low
        while (y < h) {
            if (a.sums[y] == b.sums[y - shift]) misses = 0
            else if (++misses > 2) {
                if (y - misses - start >= length) {
                    length = y - misses - start
                    best = y - misses
                }
                start = y + 1
                misses = 0
            }
            y++
        }
        if (h - start > length) best = h
        // Nothing is exactly the same, so cut in the middle of what both show.
        if (best < 0 || length == 0 && best != h) best = (low + h * 4 / 5) / 2
        return best.coerceIn(low.coerceAtMost(h), h)
    }

    private companion object {
        const val PARTS = 16
    }
}
