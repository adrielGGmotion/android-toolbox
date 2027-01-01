package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The newest screenshot the phone took. */
class NewShot(val path: String, val time: Long, val file: ParcelFileDescriptor)

/**
 * What the screenshot tool needs the shell for. Runs inside Shizuku. It only ever looks in the
 * folders where phones keep screenshots.
 */
object ShotShell {
    // Android doesn't tell the shell where the storage is, but it's here on every phone.
    private val folders =
        listOf("DCIM/Screenshots", "Pictures/Screenshots").map { File("/storage/emulated/0", it) }

    private val stamp = Regex("\\d{8}[-_]\\d{6}")

    /** The names say when they were taken, so a folder with thousands of them is still quick. */
    fun newest(after: Long): NewShot? {
        val f =
            folders
                .mapNotNull { dir ->
                    dir.list()
                        ?.filter { !it.startsWith(".") && stamp.containsMatchIn(it) }
                        ?.maxByOrNull { stamp.find(it)!!.value.replace('-', '_') }
                        ?.let { File(dir, it) }
                }
                .maxByOrNull { it.lastModified() } ?: return null
        // Files count in whole seconds.
        if (f.lastModified() < after - 1500 || f.length() == 0L) return null
        return NewShot(
            f.path,
            f.lastModified(),
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY),
        )
    }

    fun delete(path: String): Boolean {
        val f = File(path).canonicalFile
        if (folders.none { f.parentFile == it.canonicalFile } || !f.isFile) return false
        return f.delete()
    }

    /** The screenshot keeps its name and its place. If it can't be written, the old one stays. */
    fun replace(path: String, from: ParcelFileDescriptor): Boolean {
        val f = File(path).canonicalFile
        if (folders.none { f.parentFile == it.canonicalFile } || !f.isFile) return false
        val time = f.lastModified()
        val old = f.readBytes()
        val new = java.io.FileInputStream(from.fileDescriptor).readBytes()
        if (new.isEmpty()) return false
        return try {
            f.writeBytes(new)
            // The gallery sorts by it.
            f.setLastModified(time)
            true
        } catch (_: java.io.IOException) {
            f.writeBytes(old)
            false
        }
    }

    const val READY = 0
    const val END = 1

    @Volatile private var stopped = false
    private val presses = java.util.concurrent.Semaphore(0)

    fun stop() {
        stopped = true
        presses.release()
    }

    /** Goes down one step more. Pressing faster than the page moves doesn't add up. */
    fun more() {
        if (presses.availablePermits() == 0) presses.release()
    }

    /**
     * Goes down the page that is open, one step each time [more] is called, and joins what it sees
     * into one long PNG. It never goes up. [tell] gets every new part as a small picture. The
     * answer is empty when the person stopped or the page ended, else it says why it stopped.
     * Without a single step it throws.
     */
    fun scroll(to: ParcelFileDescriptor, most: Int, tell: IBinder?, bare: Boolean): String {
        stopped = false
        presses.drainPermits()
        presses.release() // The press that started it.
        val eye = Eye()
        val w = eye.w
        val h = eye.h
        FileOutputStream(to.fileDescriptor).use { out ->
            val png = PngWriter(out, w)
            val small = Small(w)
            val bars = if (bare) BarShell.spots().filter { it.width() == w } else emptyList()
            val top = bars.filter { it.top == 0 }.maxOfOrNull { it.bottom } ?: 0
            val bottom = bars.filter { it.bottom == h }.maxOfOrNull { it.height() } ?: 0
            val trim =
                RowTrim(w, top, bottom) { px, at ->
                    png.rgba(px, at)
                    small.row(px, at)
                }
            val stitch = Stitch(w, h, trim::add)
            var spare = Stitch.Shot(eye.space(), 0, h)
            var now = Stitch.Shot(eye.first, eye.start, h)
            stitch.begin(now)
            if (stitch.blank(now)) throw Refused("This app doesn't let its screen be captured.")
            var steps = 0
            var why = ""
            var end = false
            var left = 0 // What the page still owes the finger from the last time.

            /** Looks at the page after it moved by about [far]. */
            fun look(far: Int, guess: (Stitch) -> Boolean): Stitch.Step {
                spare.at = eye.look(spare.px)
                var step = stitch.add(spare, far, false)
                if (step == Stitch.Step.UNSURE && guess(stitch)) step = stitch.add(spare, far)
                if (step == Stitch.Step.MOVED) {
                    steps++
                    val free = now
                    now = spare
                    spare = free
                }
                return step
            }
            while (!stopped) {
                // Nobody pressed anything for a while, so they have what they wanted.
                if (!presses.tryAcquire(90, java.util.concurrent.TimeUnit.SECONDS) || stopped) break
                if (end) break
                val before = steps
                // A busy app may have moved after all.
                if (left > 0) look(left) { true }
                left = 0
                // The finger stays down between the two halves, so the page can't slide away.
                val half = (h * HALF).toInt()
                val x = w * .5f
                Hand.down(x, h * .74f)
                var y = h * .74f
                var step = Stitch.Step.SAME
                var behind = 0 // How far the finger went without the page.
                try {
                    for (part in 0..1) {
                        Hand.drag(x, y, y - half)
                        y -= half
                        behind += half
                        Thread.sleep(70)
                        step = look(behind) { false }
                        if (step == Stitch.Step.MOVED) behind -= stitch.moved
                    }
                } finally {
                    Hand.up(x, y)
                }
                // The page didn't come along all the way. At its end it stretches, and a busy one
                // is late. Once it rests, it can be told.
                var still = 0
                for (wait in longArrayOf(250, 400, 600, 800, 1000)) {
                    if (behind < h / 20) break
                    Thread.sleep(wait)
                    step = look(behind) { it.rests || wait >= 600 }
                    if (step == Stitch.Step.MOVED) {
                        behind -= stitch.moved
                        still = 0
                    } else if (step == Stitch.Step.SAME && ++still == 2) break
                }
                when {
                    step == Stitch.Step.LOST -> {
                        end = true
                        why = "The page turned into another one, so it stopped there."
                    }
                    step == Stitch.Step.UNSURE ->
                        if (steps == before) {
                            end = true
                            why = "It couldn't tell how far the page went, so it stopped there."
                        } else left = behind
                    // It's only the end when the page didn't move at all. Else one more press
                    // tells.
                    still == 2 -> if (steps == before) end = true else left = behind
                    png.rows > h * (most - 1) -> {
                        end = true
                        why = "It's $most screens long, the most you allow."
                    }
                }
                if (end && steps == 0) break
                tell?.say(if (end) END else READY, small.take(), small.rest(stitch, trim, bottom))
            }
            if (steps == 0)
                throw Refused(
                    if (stopped) "Stopped before it could scroll."
                    else why.ifEmpty { "This page doesn't scroll." }
                )
            stitch.end()
            png.finish()
            return why
        }
    }

    private const val HALF = .21f

    private fun IBinder.say(state: Int, news: Small.Part, rest: Small.Part) {
        val p = Parcel.obtain()
        try {
            p.writeInt(state)
            for (s in listOf(news, rest)) {
                p.writeInt(s.w)
                p.writeInt(s.h)
                p.writeByteArray(s.px)
            }
            transact(1, p, null, IBinder.FLAG_ONEWAY)
        } catch (_: android.os.RemoteException) {
            stopped = true // The app is gone, so nobody waits for this anymore.
        } finally {
            p.recycle()
        }
    }

    /** Every so many pixels of what was joined, for the small picture in the bar. */
    private class Small(private val w: Int) {
        class Part(val w: Int, val h: Int, val px: ByteArray)

        private val every = maxOf(1, w / 150)
        private val wide = w / every
        private val out = java.io.ByteArrayOutputStream()
        private var n = 0

        fun row(px: ByteArray, at: Int) {
            if (n++ % every == 0) put(out, px, at)
        }

        private fun put(to: java.io.ByteArrayOutputStream, px: ByteArray, at: Int) {
            for (x in 0 until wide) {
                val i = at + x * every * 4
                val v =
                    (px[i].toInt() and 0xF8 shl 8) or
                        (px[i + 1].toInt() and 0xFC shl 3) or
                        (px[i + 2].toInt() and 0xFF shr 3)
                to.write(v)
                to.write(v shr 8)
            }
        }

        fun take() = Part(wide, out.size() / (wide * 2), out.toByteArray()).also { out.reset() }

        /** What is on the screen but not joined yet. */
        fun rest(s: Stitch, trim: RowTrim, bottom: Int): Part {
            val o = java.io.ByteArrayOutputStream()
            var i = 0
            val end = RowTrim(w, 0, bottom) { px, at -> if (i++ % every == 0) put(o, px, at) }
            trim.waiting(end::add)
            s.waiting(end::add)
            return Part(wide, o.size() / (wide * 2), o.toByteArray())
        }
    }

    /** Takes pictures of the screen into the same memory again and again. */
    private class Eye {
        var w = 0
            private set

        var h = 0
            private set

        /** The first look, which also tells how big the screen is. */
        val first: ByteArray
        val start: Int

        init {
            var px = ByteArray(0)
            var at = 0
            open { s, head ->
                px = space()
                at = fill(s, head, px)
            }
            first = px
            start = at
        }

        fun space() = ByteArray(w * h * 4 + 64)

        private fun open(read: (DataInputStream, ByteArray) -> Unit) {
            val p = ProcessBuilder("screencap").redirectError(File("/dev/null")).start()
            p.outputStream.close()
            val s = DataInputStream(p.inputStream)
            val start = ByteArray(12)
            try {
                s.readFully(start)
                val b = ByteBuffer.wrap(start).order(ByteOrder.LITTLE_ENDIAN)
                if (w == 0) {
                    w = b.getInt(0)
                    h = b.getInt(4)
                } else if (w != b.getInt(0) || h != b.getInt(4)) throw Refused("The screen turned.")
                if (w !in 1..16_384 || h !in 1..16_384) throw Refused("No picture of the screen.")
                read(s, start)
            } catch (e: java.io.EOFException) {
                throw Refused("No picture of the screen.")
            } finally {
                p.destroy()
            }
        }

        /** Where the pixels start in [px]. */
        fun look(px: ByteArray): Int {
            var at = 0
            open { s, start -> at = fill(s, start, px) }
            return at
        }

        private fun fill(s: DataInputStream, start: ByteArray, px: ByteArray): Int {
            start.copyInto(px)
            var size = start.size
            while (size < px.size) {
                val n = s.read(px, size, px.size - size)
                if (n < 0) break
                size += n
            }
            val at = size - w * h * 4
            if (at !in 12..64) throw Refused("No picture of the screen.")
            return at
        }
    }

    /** One finger that drags without throwing. */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
    private object Hand {
        private val send: ((InputEvent) -> Unit)? =
            listOf(
                    "android.hardware.input.InputManagerGlobal",
                    "android.hardware.input.InputManager",
                )
                .firstNotNullOfOrNull { name ->
                    try {
                        val c = Class.forName(name)
                        val one = c.getMethod("getInstance").invoke(null)
                        val m =
                            c.getMethod("injectInputEvent", InputEvent::class.java, Int::class.java)
                        val go = { e: InputEvent ->
                            m.invoke(one, e, 0)
                            Unit
                        }
                        go
                    } catch (_: ReflectiveOperationException) {
                        null
                    }
                }

        private var since = 0L

        private fun touch(what: Int, x: Float, y: Float) {
            val e = MotionEvent.obtain(since, SystemClock.uptimeMillis(), what, x, y, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            send?.invoke(e)
            e.recycle()
        }

        fun down(x: Float, y: Float) {
            since = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, x, y)
        }

        /** Starts quick and ends slow, like a real finger. */
        fun drag(x: Float, y0: Float, y1: Float) {
            if (send == null) {
                ProcessBuilder("input", "swipe", "$x", "$y0", "$x", "$y1", "900").start().waitFor()
                Thread.sleep(400)
                return
            }
            for (i in 1..STEPS) {
                Thread.sleep(8)
                val t = 1 - i / STEPS.toFloat()
                touch(MotionEvent.ACTION_MOVE, x, y0 + (y1 - y0) * (1 - t * t * t))
            }
        }

        /** Rests before it lifts, so the page doesn't go on by itself. */
        fun up(x: Float, y: Float) {
            repeat(4) {
                touch(MotionEvent.ACTION_MOVE, x, y)
                Thread.sleep(16)
            }
            touch(MotionEvent.ACTION_UP, x, y)
        }

        private const val STEPS = 26
    }
}
