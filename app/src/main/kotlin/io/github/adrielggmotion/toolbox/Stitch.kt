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

        /** The right edge as it was on the screen. In [px] the scroll bar gets painted over. */
        var edge = IntArray(0)
    }

    enum class Step {
        MOVED,
        SAME,
        UNSURE,
        LOST,
    }

    private var last: Shot? = null

    /** The first row of [last] that isn't in the picture yet. */
    private var from = 0

    /** How far the page went the last time. */
    var moved = 0
        private set

    private val x0 = w / 25
    private val x1 = w * 23 / 25
    private val bar = ScrollBar(w, h, x1)
    private val before = LongArray(h)

    /** The newest picture looks like the one before it, so nothing moves anymore. */
    var rests = false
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
     *
     * At its end a page stretches under the finger, and then nothing is quite where it was. So as
     * long as it may be stretched, only rows that are exactly the same count. With [guess], pieces
     * that look alike are enough.
     */
    fun add(s: Shot, far: Int = 0, guess: Boolean = true): Step {
        val a = last!!
        read(s)
        rests = (h / 8 until h * 7 / 8).count { s.sums[it] != before[it] } < h / 40
        s.sums.copyInto(before)
        val shift = shift(a, s, far, guess)
        if (shift == 0) return Step.SAME
        if (shift < 0) return if (guess && shift != BENT) Step.LOST else Step.UNSURE
        moved = shift
        bar.compare(a, s, shift)
        bar.sweep(a)
        val seam = seam(a, s, shift)
        for (y in from until seam) row(a.px, a.at + y * w * 4)
        from = maxOf(seam, from) - shift
        last = s
        return Step.MOVED
    }

    fun end() {
        val a = last ?: return
        bar.sweep(a)
        for (y in from until h) row(a.px, a.at + y * w * 4)
        last = null
    }

    /** One number for each row. The right edge stays out of it, because of the scroll bar. */
    private fun read(s: Shot) {
        bar.read(s)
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
    private fun shift(a: Shot, b: Shot, far: Int, guess: Boolean): Int {
        if (still(a, b)) return 0
        // Rows that are there once say where they went. Ones that repeat could mean anything.
        val where = HashMap<Long, Int>()
        for (y in 0 until h) if (!a.flat[y]) where.merge(a.sums[y], y) { _, _ -> -1 }
        val votes = IntArray(h)
        for (y in 0 until h) {
            if (b.flat[y]) continue
            val was = where[b.sums[y]] ?: continue
            if (was > y) votes[was - y]++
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
        return if (guess) pieces(a, b, far) else -1
    }

    /** Nearly every row that has something on it is where it was. */
    private fun still(a: Shot, b: Shot): Boolean {
        var all = 0
        var same = 0
        for (y in h / 8 until h * 7 / 8) {
            if (a.flat[y] && b.flat[y]) continue
            all++
            if (a.sums[y] == b.sums[y]) same++
        }
        return same >= all * .9f
    }

    /**
     * Where whole rows don't match, small pieces still do: a wallpaper that stands still behind a
     * chat, a video, or bubbles that change color on their way. Each piece says on its own how far
     * it went, and most of the ones that moved have to say the same. In a list, much of each row
     * looks like the row above it. Such a piece fits in more than one place, so it has no say.
     */
    private fun pieces(a: Shot, b: Shot, far: Int): Int {
        val la = light(a)
        val lb = light(b)
        val top = h / 10
        val end = h * 9 / 10
        val tall = maxOf(8, h / 90)
        // The page follows the finger, but not further than to its own end.
        val low = 1
        val high = if (far > 0) minOf(end - top - tall * 4, far + h / 40) else (end - top) * 3 / 4
        if (high <= low) return -1
        val votes = FloatArray(high + 2)
        val upper = IntArray(high + 2)
        val lower = IntArray(high + 2)
        val offs = IntArray(high + 2)
        var stay = 0
        var all = 0
        for (y in top until end - tall step tall) for (c in 0 until PARTS) {
            // How the light changes from line to line, so a tint over it doesn't matter.
            var much = 0
            for (i in 0 until tall) much += abs(step(lb, y + i, c))
            if (much < tall * 2) continue
            all++
            fun off(s: Int, most: Int): Int {
                var sum = 0
                var i = 0
                while (i < tall && sum <= most) {
                    sum += abs(step(la, y + i + s, c) - step(lb, y + i, c))
                    i++
                }
                return sum
            }
            // A page that was stretched a little comes back a little.
            if ((0..h / 60).any { off(-it, much / 4) <= much / 4 }) {
                stay++
                continue
            }
            var best = much * 2 / 5
            var at = -1
            val last = minOf(high, end - tall - y)
            val spare = much / 8
            for (s in low..last) {
                val o = off(s, best + spare)
                offs[s] = o
                if (o < best) {
                    best = o
                    at = s
                }
            }
            if (at < 0) continue
            if ((low..last).any { abs(it - at) > tall / 2 && offs[it] <= best + spare }) all--
            else {
                votes[at] += 1f
                (if (y < (top + end - at) / 2) upper else lower)[at]++
            }
        }
        if (all < 12) return -1
        // One pixel off is the same answer.
        fun near(s: Int) = votes[s] + votes[s - 1] + votes[s + 1]
        val best = (low..high).maxByOrNull { near(it) + votes[it] * .1f } ?: return -1
        val said = near(best)
        // A page that is stretched went further at its top than at its bottom.
        val about = maxOf(low, best - h / 30)..minOf(high, best + h / 30)
        val u = middle(upper, about)
        val l = middle(lower, about)
        if (u >= 0 && l >= 0 && abs(u - l) > 2) return BENT
        val second = (low..high).filter { abs(it - best) > 3 }.maxOfOrNull { near(it) } ?: 0f
        val share = said / maxOf(1, all - stay)
        if (far == 0) return if (said >= 8 && share > .3f) best else -1
        if (said >= 8 && (share > .1f && said > second * 1.6f || share > .04f && said > second * 6))
            return best
        return if (stay > 12 && stay > all * .25f) 0 else -1
    }

    /** The one with as many votes before it as after it. */
    private fun middle(votes: IntArray, r: IntRange): Int {
        val all = r.sumOf { votes[it] }
        if (all < 6) return -1
        var n = 0
        return r.first { s ->
            n += votes[s]
            n * 2 >= all
        }
    }

    private fun step(l: IntArray, y: Int, c: Int) = l[y * PARTS + c] - l[(y - 2) * PARTS + c]

    /**
     * The part of the rows both show that is the same, once the page has moved by [shift]. Only
     * rows that are there once count.
     */
    private fun agree(a: Shot, b: Shot, shift: Int, where: Map<Long, Int>): Float {
        val head = head(a, b)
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

    private fun light(s: Shot): IntArray {
        val out = IntArray(h * PARTS)
        val part = w * 22 / 25 / PARTS
        for (y in 0 until h) for (c in 0 until PARTS) {
            var sum = 0
            var i = s.at + (y * w + w / 25 + c * part) * 4
            for (x in 0 until part step 2) {
                sum += (s.px[i + 1].toInt() and 255)
                i += 8
            }
            out[y * PARTS + c] = sum * 2 / part
        }
        return out
    }

    /**
     * Where the older picture stops and the newer one goes on. That's the end of the longest piece
     * that is the same in both, so a button that floats over the page or a bar that hides is taken
     * from neither.
     */
    private fun seam(a: Shot, b: Shot, shift: Int): Int {
        val low = maxOf(shift + head(a, b), from)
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
        // Hardly a row is exactly the same, so cut where the two look most alike.
        if (best < 0 || length < h / 30) best = alike(a, b, shift, low)
        return best.coerceIn(low.coerceAtMost(h), h)
    }

    /** A bar at the top stands still while the page moves under it. */
    private fun head(a: Shot, b: Shot): Int {
        var head = 0
        while (head < h * 2 / 5 && a.sums[head] == b.sums[head]) head++
        return head
    }

    private fun alike(a: Shot, b: Shot, shift: Int, low: Int): Int {
        val la = light(a)
        val lb = light(b)
        val tall = h / 60
        val end = h * 9 / 10
        val off = LongArray(h + 1) // Added up, so any piece of it is one step.
        for (y in 0 until h) {
            var sum = 0
            if (y in low until end)
                for (c in 0 until PARTS) sum += abs(la[y * PARTS + c] - lb[(y - shift) * PARTS + c])
            off[y + 1] = off[y] + sum
        }
        val mid = (low + end) / 2
        // Of places that are as good as each other, the one in the middle.
        return (low + tall until end - tall).minByOrNull {
            off[it + tall] - off[it - tall] + abs(it - mid) * 2L * PARTS * tall / h
        } ?: mid
    }

    private companion object {
        const val PARTS = 24
        const val BENT = -2
    }
}
