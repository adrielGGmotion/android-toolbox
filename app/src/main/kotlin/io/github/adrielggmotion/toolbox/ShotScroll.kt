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

    @Volatile private var stopped = false

    fun stop() {
        stopped = true
    }

    /**
     * Scrolls the page that is open and joins what it sees into one long PNG. [tell] hears how many
     * screens it has so far. The answer is empty when it reached the end, else it says why it
     * stopped. Without a single step it throws.
     */
    fun scroll(to: ParcelFileDescriptor, most: Int, tell: IBinder?): String {
        stopped = false
        val eye = Eye()
        val w = eye.w
        val h = eye.h
        FileOutputStream(to.fileDescriptor).use { out ->
            val png = PngWriter(out, w)
            val stitch = Stitch(w, h) { px, at -> png.rgba(px, at) }
            var spare = Stitch.Shot(eye.space(), 0, h)
            var now = Stitch.Shot(eye.space(), 0, h)
            now.at = eye.look(now.px)
            stitch.begin(now)
            if (stitch.blank(now)) throw Refused("This app doesn't let its screen be captured.")
            var steps = 0
            var still = 0
            var lost = 0
            var why = ""
            // One finger length first. When a page moves less than that, the end is near.
            while (!stopped) {
                if (png.rows > h * (most - 1)) {
                    why = "It's $most screens long, the most you allow."
                    break
                }
                // When it went too far to compare, a bit back finds the place again.
                if (lost == 0) Hand.swipe(w * .5f, h * .74f, h * .3f)
                else Hand.swipe(w * .5f, h * .34f, h * .6f)
                Thread.sleep(160)
                var step = Stitch.Step.LOST
                for (wait in longArrayOf(0, 350, 700)) {
                    Thread.sleep(wait)
                    spare.at = eye.look(spare.px)
                    step = stitch.add(spare)
                    if (step == Stitch.Step.MOVED) break
                }
                if (step == Stitch.Step.MOVED) {
                    steps++
                    still = 0
                    lost = 0
                    val free = now
                    now = spare
                    spare = free
                    tell?.say(10 + png.rows * 10 / h)
                } else if (step == Stitch.Step.SAME) {
                    lost = 0
                    if (++still == 2 || steps == 0 && still == 1) break
                } else if (++lost == 4) {
                    why = "The page changed too much to go on."
                    break
                }
            }
            if (steps == 0)
                throw Refused(
                    if (why.isEmpty() && !stopped) "This page doesn't scroll."
                    else if (stopped) "Stopped before it could scroll." else why
                )
            stitch.end()
            png.finish()
            return why
        }
    }

    private fun IBinder.say(tenths: Int) {
        val p = Parcel.obtain()
        try {
            p.writeInt(tenths)
            transact(1, p, null, IBinder.FLAG_ONEWAY)
        } catch (_: android.os.RemoteException) {
            stopped = true // The app is gone, so nobody waits for this anymore.
        } finally {
            p.recycle()
        }
    }

    /** Takes pictures of the screen into the same memory again and again. */
    private class Eye {
        var w = 0
            private set

        var h = 0
            private set

        init {
            open { s, _ -> s.close() }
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
            open { s, start ->
                start.copyInto(px)
                var size = start.size
                while (size < px.size) {
                    val n = s.read(px, size, px.size - size)
                    if (n < 0) break
                    size += n
                }
                at = size - w * h * 4
                if (at !in 12..64) throw Refused("No picture of the screen.")
            }
            return at
        }
    }

    /** One finger that drags without throwing: it rests before it lifts, so the page stops too. */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
    private object Hand {
        private val send: ((InputEvent) -> Unit)? =
            listOf("android.hardware.input.InputManagerGlobal", "android.hardware.input.InputManager")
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

        fun swipe(x: Float, y0: Float, y1: Float) {
            val put = send
            if (put == null) {
                ProcessBuilder("input", "swipe", "$x", "$y0", "$x", "$y1", "1200").start().waitFor()
                Thread.sleep(500)
                return
            }
            val down = SystemClock.uptimeMillis()
            fun touch(what: Int, y: Float) {
                val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), what, x, y, 0)
                e.source = InputDevice.SOURCE_TOUCHSCREEN
                put(e)
                e.recycle()
            }
            touch(MotionEvent.ACTION_DOWN, y0)
            val steps = 26
            for (i in 1..steps) {
                Thread.sleep(12)
                val t = 1 - i / steps.toFloat()
                touch(MotionEvent.ACTION_MOVE, y0 + (y1 - y0) * (1 - t * t))
            }
            repeat(10) {
                Thread.sleep(18)
                touch(MotionEvent.ACTION_MOVE, y1)
            }
            touch(MotionEvent.ACTION_UP, y1)
        }
    }
}
