package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.media.ExifInterface
import android.os.Parcel
import java.io.File
import kotlin.math.abs

/**
 * Where the status bar and the navigation bar are, and how the open apps look without them.
 *
 * Android can draw an app alone, which it does for the list of recent apps. So what is behind the
 * bars can go where the bars were, and nothing of the app has to be cut off.
 */
class Bars(val spots: List<Rect>, private val apps: List<Pair<Rect, HardwareBuffer>>) {
    fun write(p: Parcel) {
        p.writeTypedList(spots)
        p.writeInt(apps.size)
        for ((at, b) in apps) {
            at.writeToParcel(p, 0)
            b.writeToParcel(p, 0)
        }
    }

    /** The apps as they'd look on a screen of this size. Null when Android didn't draw them. */
    private fun alone(w: Int, h: Int): Bitmap? {
        if (apps.isEmpty()) return null
        val all = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val g = Canvas(all)
        for ((at, b) in apps.reversed()) {
            val one =
                Bitmap.wrapHardwareBuffer(b, ColorSpace.get(ColorSpace.Named.SRGB))
                    ?.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            g.drawBitmap(one, null, at, Paint(Paint.FILTER_BITMAP_FLAG))
            one.recycle()
        }
        return all
    }

    /** [from] without the bars, written to [to]. False when there was nothing to leave out. */
    fun clean(from: File, to: File): Boolean {
        if (spots.isEmpty()) return false
        val o = BitmapFactory.Options().apply { inMutable = true }
        val shot = BitmapFactory.decodeFile(from.path, o) ?: return false
        val w = shot.width
        val h = shot.height
        if (spots.any { it.right > w || it.bottom > h }) return false
        val alone = alone(w, h)
        // A video or a game went on since then, and then the two don't belong together.
        val same =
            alone != null &&
                alike(shot, alone, Rect(0, 0, w, h)) { x, y -> spots.any { it.contains(x, y) } }
        val rest = Rect(0, 0, w, h)
        for (s in spots) {
            if (same && fits(shot, alone!!, s)) Canvas(shot).drawBitmap(alone, s, s, null)
            else cut(rest, s)
        }
        alone?.recycle()
        if (rest.width() < w / 2 || rest.height() < h / 2) return false
        val out =
            if (rest.width() == w && rest.height() == h) shot
            else Bitmap.createBitmap(shot, rest.left, rest.top, rest.width(), rest.height())
        val kind = Shots.kind(from.name)
        to.outputStream().use {
            @Suppress("DEPRECATION")
            out.compress(
                when (kind) {
                    "image/png" -> Bitmap.CompressFormat.PNG
                    "image/webp" -> Bitmap.CompressFormat.WEBP
                    else -> Bitmap.CompressFormat.JPEG
                },
                97,
                it,
            )
        }
        out.recycle()
        if (kind == "image/jpeg") dates(from, to)
        return true
    }

    /** What's behind the bar has to go on from what's beside it, or it would look like a patch. */
    private fun fits(shot: Bitmap, alone: Bitmap, s: Rect): Boolean {
        val beside = beside(s, shot.width, shot.height)
        if (!alike(shot, alone, beside) { _, _ -> false }) return false
        val first = alone.getPixel(s.centerX(), s.centerY())
        var flat = true
        for (y in s.top until s.bottom step 4) for (x in s.left until s.right step 4) {
            val c = alone.getPixel(x, y)
            if (Color.alpha(c) < 255) return false
            if (far(c, first) > 9) flat = false
        }
        if (!flat) return true
        // An older app paints an empty strip there. If it has its own color, it still looks like a
        // bar.
        var n = 0
        var on = 0
        for (y in beside.top until beside.bottom) for (x in beside.left until beside.right step 8) {
            n++
            if (far(alone.getPixel(x, y), first) <= 9) on++
        }
        return on * 2 > n
    }

    /** A thin line right next to the bar, on the side of the app. */
    private fun beside(s: Rect, w: Int, h: Int): Rect {
        val n = 3
        return when {
            s.width() >= s.height() && s.top == 0 ->
                Rect(s.left, s.bottom, s.right, minOf(h, s.bottom + n))
            s.width() >= s.height() -> Rect(s.left, maxOf(0, s.top - n), s.right, s.top)
            s.left == 0 -> Rect(s.right, s.top, minOf(w, s.right + n), s.bottom)
            else -> Rect(maxOf(0, s.left - n), s.top, s.left, s.bottom)
        }
    }

    private fun cut(rest: Rect, s: Rect) {
        if (s.width() >= s.height()) {
            if (s.top <= rest.top) rest.top = maxOf(rest.top, s.bottom)
            else rest.bottom = minOf(rest.bottom, s.top)
        } else if (s.left <= rest.left) rest.left = maxOf(rest.left, s.right)
        else rest.right = minOf(rest.right, s.left)
    }

    /** Nine of ten places look the same. A bubble or a popup may be in the way of the others. */
    private fun alike(a: Bitmap, b: Bitmap, r: Rect, skip: (Int, Int) -> Boolean): Boolean {
        var n = 0
        var same = 0
        val dy = maxOf(1, r.height() / 120)
        val dx = maxOf(1, r.width() / 60)
        for (y in r.top until r.bottom step dy) for (x in r.left until r.right step dx) {
            if (skip(x, y)) continue
            n++
            if (far(a.getPixel(x, y), b.getPixel(x, y)) <= 30) same++
        }
        return n > 0 && same * 10 >= n * 9
    }

    private fun far(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) +
            abs(Color.green(a) - Color.green(b)) +
            abs(Color.blue(a) - Color.blue(b))

    /** The gallery sorts by these. */
    private fun dates(from: File, to: File) =
        try {
            val old = ExifInterface(from.path)
            val new = ExifInterface(to.path)
            for (t in
                listOf(
                    ExifInterface.TAG_DATETIME,
                    ExifInterface.TAG_DATETIME_ORIGINAL,
                    ExifInterface.TAG_OFFSET_TIME,
                    ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
                    ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
                    ExifInterface.TAG_SOFTWARE,
                )) old.getAttribute(t)?.let { new.setAttribute(t, it) }
            new.saveAttributes()
        } catch (_: java.io.IOException) {}

    companion object {
        fun read(p: Parcel): Bars {
            val spots = p.createTypedArrayList(Rect.CREATOR).orEmpty()
            return Bars(
                spots,
                List(p.readInt()) {
                    Rect.CREATOR.createFromParcel(p) to HardwareBuffer.CREATOR.createFromParcel(p)
                },
            )
        }
    }
}

/** Looks behind the bars. Runs inside Shizuku, because only the shell may. */
@SuppressLint("PrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
object BarShell {
    private val line =
        Regex(
            "^\\s*InsetsSource .*type=(?:statusBars|navigationBars|ITYPE_STATUS_BAR|ITYPE_NAVIGATION_BAR) " +
                "frame=\\[(-?\\d+),(-?\\d+)]\\[(-?\\d+),(-?\\d+)].*visible=true"
        )

    /**
     * The bars that show right now. In a video or a game there are none. The notification panel and
     * the lock screen belong to the system as a whole, so they stay as they are.
     */
    fun spots(): List<Rect> {
        val p = ProcessBuilder("dumpsys", "window", "displays").redirectErrorStream(true).start()
        p.outputStream.close()
        val all = p.inputStream.bufferedReader().readLines()
        p.destroy()
        // The phone's own screen comes first. There may be others after it.
        val first = all.indexOfFirst { "mDisplayId=0" in it }.coerceAtLeast(0)
        val next =
            (first + 1 until all.size).firstOrNull { all[it].contains(Regex("mDisplayId=[1-9]")) }
        val mine = all.subList(first, next ?: all.size)
        if (mine.any { "mCurrentFocus=" in it && "NotificationShade" in it }) return emptyList()
        return mine
            .mapNotNull { s -> line.find(s)?.groupValues?.drop(1)?.map { it.toInt() } }
            .map { (x0, y0, x1, y1) -> Rect(x0, y0, x1, y1) }
            .filter { !it.isEmpty && it.left >= 0 && it.top >= 0 }
            .distinct()
    }

    fun look(): Bars {
        // First the apps: they may move on any moment, the bars don't.
        val apps =
            try {
                apps()
            } catch (e: Exception) {
                android.util.Log.w(
                    "AndroidToolbox",
                    "can't draw the app alone, so the bars are cut off",
                    e,
                )
                emptyList()
            }
        return Bars(spots(), apps)
    }

    private fun apps(): List<Pair<Rect, HardwareBuffer>> {
        val atm =
            Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        val all = atm.javaClass.methods
        val list = all.first { it.name == "getTasks" }
        val tasks =
            list.invoke(
                atm,
                *Array<Any>(list.parameterTypes.size) {
                    if (list.parameterTypes[it] == Boolean::class.java) false
                    else if (it == 0) 6 else 0
                },
            ) as List<*>
        val take = all.first { it.name == "takeTaskSnapshot" }
        return tasks
            .filterNotNull()
            .filter {
                it.javaClass.getField("isVisible").getBoolean(it) &&
                    it.javaClass.getField("displayId").getInt(it) == 0
            }
            .take(3)
            .mapNotNull { t ->
                val id = t.javaClass.getField("taskId").getInt(t)
                val s =
                    (if (take.parameterTypes.size == 1) take.invoke(atm, id)
                    else take.invoke(atm, id, false)) ?: return@mapNotNull null
                val conf = t.javaClass.getField("configuration").get(t)!!
                val window = conf.javaClass.getField("windowConfiguration").get(conf)!!
                val at = window.javaClass.getMethod("getBounds").invoke(window) as Rect
                at to (s.javaClass.getMethod("getHardwareBuffer").invoke(s) as HardwareBuffer)
            }
    }
}

/** Leaves the first [top] and the last [bottom] rows of a picture out while it's being written. */
class RowTrim(
    private val w: Int,
    private val top: Int,
    private val bottom: Int,
    private val row: (ByteArray, Int) -> Unit,
) {
    private var n = 0
    private val held = ArrayDeque<ByteArray>()

    fun add(px: ByteArray, at: Int) {
        if (n++ < top) return
        if (bottom == 0) return row(px, at)
        val r =
            if (held.size == bottom) held.removeFirst().also { row(it, 0) } else ByteArray(w * 4)
        px.copyInto(r, 0, at, at + w * 4)
        held += r
    }

    /** The rows that wait, because they could be the last ones. */
    fun waiting(each: (ByteArray, Int) -> Unit) = held.forEach { each(it, 0) }
}
