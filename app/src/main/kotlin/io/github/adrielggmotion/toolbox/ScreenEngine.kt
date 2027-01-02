package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Display
import android.view.SurfaceControl
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.pow

/** Something a phone won't do. [said] is written for people, [message] is for the report. */
class Refused(val said: String, detail: String? = null) : Exception(detail ?: said)

/**
 * Changes the real colors of the whole screen. Runs as the shell user, inside Shizuku.
 *
 * Phones differ, so there are three ways, and [apply] tries them in the order the app asks for:
 *
 * - [Area]: Android lets the shell user be the "organizer" of a display area, and hands over the
 *   real surface that holds everything on screen, status bar included. The colors change on that
 *   surface.
 * - [Copy]: Android gives the shell user a live copy of the screen. The copy goes on top with
 *   changed colors.
 * - [Matrix]: with root only. The screen driver itself changes the colors.
 *
 * Area and Copy end with this process: the system drops the surfaces, so a crash can't leave the
 * phone in a strange state. All of it is hidden API, reached by reflection.
 */
@SuppressLint("PrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
class ScreenEngine {
    private val api = Api()
    private val area by lazy { Area() }
    private val copy by lazy { Copy() }
    private val matrix by lazy { Matrix() }
    private val dots = PictureLayer(LAYER, 2)
    private val sheet = PictureLayer(LAYER_SHEET, 1)
    private val light = PictureLayer(LAYER_LIGHT, 6)
    private val corners = Corners()
    /** The spot over the reader where nothing of ours may be: x, y and radius in pixels. */
    private var gap: FloatArray? = null
    private var last: Bundle? = null
    private var reading = false
    private var used: Way? = null
    private var bent = false
    /** The copy of the whole display doesn't work on this phone, so it's made from the area. */
    private var skipDisplay = false

    private fun way(id: String): Way? =
        when (id) {
            AREA -> area
            COPY -> copy
            ROOT -> matrix
            else -> null
        }

    /** What the app wants on screen. The answer says which way worked, and what the others said. */
    @Synchronized
    fun apply(s: Bundle): Bundle {
        last = s
        val color = s.getFloatArray(COLOR)
        val geometry = s.getFloatArray(GEOMETRY)
        val order = s.getStringArray(WAYS) ?: arrayOf(AREA, COPY)
        val sure = s.getStringArray(SURE).orEmpty()
        val answer = Bundle()
        val log = ArrayList<String>()
        skipDisplay = s.getBoolean(SKIP_DISPLAY)

        if (color == null) {
            used?.stop()
            used = null
        } else {
            // Nothing to compare when a filter is already on, so the way that is on just goes on.
            val clean = s.getBoolean(CLEAN_FILTERS)
            // Only the copy stays out of screenshots, so it gets its try when that is wanted. When
            // it isn't anymore, the area gets its turn again.
            fun before(a: String, b: String) = order.indexOf(a) in 0 until order.indexOf(b)
            val now = used?.takeIf { u ->
                u.id in order &&
                    !(clean && u.id == AREA && before(COPY, AREA)) &&
                    !(!clean && u.id == COPY && before(AREA, COPY)) &&
                    !(u === copy && skipDisplay && !copy.fromArea)
            }
            if (now != null && attempt(log, now.id) { now.color(color, clean) } == null) {
                answer.putString(WAY, now.id)
            } else {
                used?.stop()
                used = null
                unlend()
                val unseen = ArrayList<Way>()
                val tries = ArrayDeque(order.toList())
                while (tries.isNotEmpty()) {
                    val id = tries.removeFirst()
                    val w = way(id) ?: continue
                    val check = id !in sure && w.visibleInShots
                    // With the screen off every picture is the same, and that proves nothing.
                    val before = if (check && lit()) Shot.take() else null
                    val failed = attempt(log, id) { w.color(color, !check && clean) }
                    if (failed != null) {
                        w.stop()
                        answer.putString(SAID, failed)
                        answer.putString("verdict_$id", BAD)
                        continue
                    }
                    if (check) {
                        val verdict = judge(before, color)
                        log += "$id: looked at the screen, ${verdict.second}"
                        // A copy of the whole display that shows nothing. The one made from the
                        // area may still work.
                        if (verdict.first == BAD && id == COPY && copy.source == DISPLAY) {
                            w.stop()
                            skipDisplay = true
                            answer.putString("verdict_display", BAD)
                            tries.addFirst(COPY)
                            continue
                        }
                        answer.putString("verdict_$id", verdict.first)
                        if (verdict.first == BAD) {
                            w.stop()
                            answer.putString(SAID, "The colors didn't change")
                            unseen += w
                            continue
                        }
                        if (clean && id == COPY) {
                            w.color(color, true)
                            if (before != null && verdict.first == GOOD) {
                                Thread.sleep(250)
                                Shot.take()?.let {
                                    answer.putString(
                                        "verdict_hidden",
                                        if (
                                            before.distance(it) <
                                                before.shaded(color, true).distance(it)
                                        )
                                            "yes"
                                        else "no",
                                    )
                                }
                            }
                        }
                    }
                    used = w
                    answer.putString(WAY, id)
                    answer.remove(SAID)
                    break
                }
                // A picture can miss what eyes see. So when Android said yes and only the picture
                // says no, the filter stays on.
                val kept = unseen.firstOrNull { it === area } ?: unseen.firstOrNull()
                if (used == null && kept != null) {
                    if (attempt(log, kept.id) { kept.color(color, clean) } == null) {
                        used = kept
                        answer.putString(WAY, kept.id)
                        answer.remove(SAID)
                        log += "${kept.id}: kept on, the picture may be wrong"
                    }
                    // Nothing was learned about this phone, so nothing is remembered.
                    for (w in unseen) answer.putString("verdict_${w.id}", UNSURE)
                    answer.remove("verdict_display")
                }
            }
        }

        // Moving the picture must move touches with it, and only the real surface does that.
        if (geometry != null || bent) {
            val failed = attempt(log, "move") { area.move(geometry) }
            bent = geometry != null && failed == null
            if (geometry != null) answer.putString(MOVED, failed ?: "")
        }
        // The copy is taken from inside that surface, so it has to move along, or touches land
        // beside the picture.
        attempt(log, "move copy") { copy.move(if (bent) geometry else null) }

        gap = gapFor(s)
        val dotsFailed = attempt(log, "dots") { showDots(s) }
        val sheetFailed = attempt(log, "sheet") { showSheet(s) }
        if (!s.getString(SHEET).isNullOrEmpty()) answer.putString(SHEETED, sheetFailed ?: "")
        if (s.getInt(PATTERN, 0) != 0) answer.putString(DOTTED, dotsFailed ?: "")
        if (COPY in order) log += "copy from: ${copy.source}"
        makeRoom(s, log)
        answer.putStringArrayList(LOG, log)
        return answer
    }

    /**
     * The fingerprint reader starts or stops looking. It needs the screen's own light, so the
     * filter steps aside there.
     */
    @Synchronized
    fun reading(on: Boolean): String {
        reading = on
        val log = ArrayList<String>()
        last?.let { makeRoom(it, log) }
        return log.joinToString("; ")
    }

    /** Where the filter has to leave the real screen alone right now, if it does. */
    private fun gapFor(s: Bundle): FloatArray? {
        if (!reading || s.getString(SPOT) != HOLE || used === matrix) return null
        val at = s.getFloatArray(SPOT_AT) ?: SPOT_USUAL
        val d = screen()
        val (x, y) = d.place(at[0], at[1])
        return floatArrayOf(x, y, at[2] * d.wide)
    }

    private fun makeRoom(s: Bundle, log: MutableList<String>) {
        val busy = used != null || dots.there || sheet.there || bent
        var way = if (reading && busy) s.getString(SPOT).orEmpty() else ""
        // Root changes the glass itself, so there is nothing clear to show.
        if (way == HOLE && used === matrix) way = PAUSE
        val at = s.getFloatArray(SPOT_AT) ?: SPOT_USUAL
        gap = null
        if (way == HOLE) {
            gap = gapFor(s)
            // The reader's own picture isn't in every copy of the screen, so a copy on top would
            // hide it. That's why the spot is really empty: the colors move to copies around it,
            // and the screen under them goes back to normal.
            val failed =
                if (used == null) null
                else
                    attempt(log, "hole") {
                        lent = used === area
                        copy.color(
                            s.getFloatArray(COLOR)!!,
                            used === copy && s.getBoolean(CLEAN_FILTERS),
                        )
                        if (lent) area.rest(true)
                        log += "corners: ${corners.show()}"
                    }
            if (failed != null) {
                way = PAUSE
                gap = null
            }
        }
        if (way != HOLE || used == null) {
            attempt(log, "corners") { corners.hide() }
            attempt(log, "close") { if (used === copy) copy.close() }
            unlend()
        }
        // They are drawn again only when the spot came or went.
        attempt(log, "dots") { showDots(s) }
        attempt(log, "sheet") { showSheet(s) }
        attempt(log, "light") {
            if (way == LIGHT)
                screen().let { d ->
                    val (x, y) = d.place(at[0], at[1])
                    light.show("${at.toList()}/${d.turn}", d.w, d.h, s.getBoolean(CLEAN_FILTERS)) {
                        g ->
                        g.drawCircle(
                            x,
                            y,
                            at[2] * d.wide,
                            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE },
                        )
                    }
                }
            else light.hide()
        }
        attempt(log, "pause") {
            used?.rest(way == PAUSE || lent)
            dots.rest(way == PAUSE)
            sheet.rest(way == PAUSE)
        }
        // The light under the finger is part of the picture, so a moved picture would light up the
        // wrong place.
        if (bent)
            attempt(log, "straight") {
                val g = if (way.isEmpty()) s.getFloatArray(GEOMETRY) else null
                area.move(g)
                copy.move(g)
            }
        if (reading)
            log +=
                "finger: ${way.ifEmpty { "nothing to do" }}${if (lent) ", filter on a live copy" else ""}"
    }

    /** The live copy holds the filter for the area while the clear spot is there. */
    private var lent = false

    private fun unlend() {
        if (!lent) return
        lent = false
        if (used === copy) return
        // First the color, then the copy away, so the screen is never bright in between.
        if (used === area) area.rest(false)
        copy.stop()
    }

    /** The screen as it stands right now. */
    private class Glass(val w: Int, val h: Int, val turn: Int) {
        val wide = if (turn % 2 == 0) w else h
        private val high = if (turn % 2 == 0) h else w

        /** From a place on the upright phone to the same place on the turned one. */
        fun place(fx: Float, fy: Float): Pair<Float, Float> {
            val x = fx * wide
            val y = fy * high
            return when (turn) {
                1 -> y to wide - x
                2 -> wide - x to high - y
                3 -> high - y to x
                else -> x to y
            }
        }
    }

    private fun displayInfo(): Any {
        val g = Class.forName("android.hardware.display.DisplayManagerGlobal")
        return g.getMethod("getDisplayInfo", Int::class.java)
            .invoke(g.getMethod("getInstance").invoke(null), 0)!!
    }

    private fun lit() =
        try {
            displayInfo().let { it.javaClass.getField("state").getInt(it) } == Display.STATE_ON
        } catch (_: Exception) {
            true
        }

    private fun screen(): Glass {
        val i = displayInfo()
        fun n(f: String) = i.javaClass.getField(f).getInt(i)
        return Glass(n("logicalWidth"), n("logicalHeight"), n("rotation"))
    }

    /**
     * The copies leave a square, and no copy can be cut to the shape of its corners. So they are
     * filled with small pictures of what is there, which get their colors from the filter's own
     * layer. They are taken again a few times a second, for as long as the spot is there.
     */
    private inner class Corners {
        private var layer: SurfaceControl? = null
        private var on: SurfaceControl? = null
        private var seen: IntArray? = null
        private val hand by lazy { Handler(HandlerThread("corners").apply { start() }.looper) }
        private val again =
            object : Runnable {
                override fun run() {
                    synchronized(this@ScreenEngine) {
                        if (gap == null || copy.root == null) return
                        try {
                            if (lit()) fill()
                        } catch (_: Exception) {
                            return // The corners stay as they are.
                        }
                        next()
                    }
                }
            }

        private fun next(wait: Long = if (quick) calm else 900) {
            hand.removeCallbacks(again)
            hand.postDelayed(again, wait)
        }

        private var quick = true
        /** A screen that stands still is looked at less often. */
        private var calm = 120L

        /** What happened, for the report. Without pictures the spot is a square. */
        fun show(): String {
            // Else the next picture would hold this one.
            if (!api.skips) return "can't stay out of pictures"
            return try {
                seen = null
                fill()
                // The first one can still hold the filter that just left, so soon once more.
                next(50)
                if (quick) "quick" else "slow"
            } catch (e: Exception) {
                hide()
                ((e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e)
                    .toString()
                    .take(200)
            }
        }

        private fun fill() {
            val root = copy.root ?: return
            val g = gap ?: return
            val at = square(g)
            val now = look(at) ?: throw Refused("No picture of the screen")
            val px = IntArray(now.width * now.height)
            now.getPixels(px, 0, now.width, 0, 0, now.width, now.height)
            if (on === root && px.contentEquals(seen)) {
                calm = minOf(calm * 2, 480)
                return now.recycle()
            }
            calm = 120
            val p =
                Picture(at.width(), at.height()) { c ->
                    c.drawBitmap(now, null, Rect(0, 0, at.width(), at.height()), null)
                    c.drawCircle(
                        g[0] - at.left,
                        g[1] - at.top,
                        g[2],
                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            blendMode = android.graphics.BlendMode.CLEAR
                        },
                    )
                }
            now.recycle()
            try {
                val t = SurfaceControl.Transaction()
                val old = layer
                val to =
                    old.takeIf { on === root }
                        ?: SurfaceControl.Builder()
                            .setName(LAYER_HOLE)
                            .setBufferSize(at.width(), at.height())
                            .setFormat(PixelFormat.RGBA_8888)
                            .setParent(root)
                            .build()
                            .also {
                                t.setLayer(it, 9).setVisibility(it, true)
                                api.place(t, it, at.left, at.top)
                                api.skipShots(t, it, true)
                                api.trust(t, it)
                            }
                api.picture(t, to, p.buffer)
                if (old != null && old !== to) t.reparent(old, null)
                t.apply()
                if (old !== to) old?.release()
                layer = to
                on = root
                seen = px
            } finally {
                p.close()
            }
        }

        fun hide() {
            hand.removeCallbacks(again)
            layer?.let {
                SurfaceControl.Transaction().reparent(it, null).apply()
                it.release()
            }
            layer = null
            on = null
            seen = null
        }

        /** A picture of a small part of the screen, the quick way where the phone has it. */
        private fun look(at: Rect): Bitmap? {
            if (quick)
                try {
                    api.look(at)?.let {
                        return it
                    }
                } catch (_: Exception) {}
            quick = false
            return Shot.take()?.part(at)
        }
    }

    /** The square that the copies leave around the spot. */
    private fun square(g: FloatArray): Rect {
        val d = screen()
        val (x, y, r) = g
        return Rect(
            (x - r).toInt().coerceIn(0, d.w),
            (y - r).toInt().coerceIn(0, d.h),
            (x + r).toInt().coerceIn(0, d.w),
            (y + r).toInt().coerceIn(0, d.h),
        )
    }

    /** The four sides around the spot. Together they are the screen without it. */
    private fun around(g: FloatArray): List<Rect> {
        val d = screen()
        val q = square(g)
        return listOf(
                Rect(0, 0, d.w, q.top),
                Rect(0, q.bottom, d.w, d.h),
                Rect(0, q.top, q.left, q.bottom),
                Rect(q.right, q.top, d.w, q.bottom),
            )
            .filter { !it.isEmpty }
    }

    /** Null when it worked, else words for the person. The raw reason goes to the log. */
    private inline fun attempt(log: MutableList<String>, what: String, block: () -> Unit): String? =
        try {
            block()
            null
        } catch (e: Throwable) {
            val real = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            log += "$what: ${if (real is Refused) real.message else real.toString().take(300)}"
            (real as? Refused)?.said ?: "This phone doesn't have the part of Android it needs"
        }

    @Synchronized
    fun stop() {
        used?.stop()
        used = null
        try {
            corners.hide()
            unlend()
            light.hide()
            dots.hide()
            sheet.hide()
            area.stop()
        } catch (_: Throwable) {}
    }

    /** Tries every way with a red screen and looks at the result. For the Filter check page. */
    fun check(root: Boolean): String {
        stop()
        val out = StringBuilder()
        val red =
            FloatArray(12).also {
                it[0] = .2126f
                it[3] = .7152f
                it[6] = .0722f
            }
        for (id in listOf(AREA, COPY) + if (root) listOf(ROOT) else emptyList()) {
            val log = ArrayList<String>()
            val w = way(id)!!
            val before = Shot.take()
            val failed = attempt(log, id) { w.color(red, false) }
            val said =
                if (failed != null) "$BAD ${log.last()}"
                else if (!w.visibleInShots) {
                    Thread.sleep(900)
                    "$UNSURE accepted, but only eyes can see it"
                } else judge(before, red).let { "${it.first} ${it.second}" }
            if (failed == null && id == COPY) {
                // The same again, hidden from screenshots.
                attempt(log, id) { w.color(red, true) }
                Thread.sleep(250)
                val hidden = Shot.take()
                out.append("copy_glass=").append(glass()).append('\n')
                out.append("copy_hidden=")
                    .append(
                        if (before == null || hidden == null) "no picture"
                        else if (before.distance(hidden) < .03) "yes" else "no"
                    )
                    .append('\n')
            }
            if (id == COPY)
                out.append("copy_from=").append(copy.source.replace('\n', ' ')).append('\n')
            attempt(log, id) { w.stop() }
            Thread.sleep(200)
            out.append(id).append('=').append(said.replace('\n', ' ')).append('\n')
        }
        // Dots: first without hiding them, to see that they are really there.
        val log = ArrayList<String>()
        fun put(clean: Boolean) =
            attempt(log, "dots") {
                showDots(
                    Bundle().apply {
                        putInt(PATTERN, 2)
                        screen().let {
                            putInt(DOTS_W, it.w)
                            putInt(DOTS_H, it.h)
                        }
                        putBoolean(CLEAN_SHOTS, clean)
                    }
                )
            }
        val clear = Shot.take()
        val failed = put(false)
        if (failed != null) out.append("dots=$BAD ${log.last().replace('\n', ' ')}\n")
        else {
            Thread.sleep(300)
            val with = Shot.take()
            put(true)
            Thread.sleep(300)
            val clean = Shot.take()
            val lit = clear?.checker() ?: 0.0
            out.append("dots=")
                .append(
                    if (with == null) "$UNSURE no picture"
                    else if (with.checker() > lit + .2 || lit > .9) "$GOOD ${dots.where}"
                    else "$UNSURE not seen, ${dots.where}"
                )
                .append('\n')
            out.append("dots_hidden=")
                .append(
                    if (clean == null || with == null) "no picture"
                    else if (clean.checker() < lit + .1) "yes" else "no"
                )
                .append('\n')
        }
        attempt(log, "dots") { dots.hide() }
        out.append("areas=")
            .append(
                areaNames().filter { !it.startsWith("Leaf:") }.joinToString(" ").ifEmpty { "none" }
            )
            .append('\n')
        out.append("parts=")
            .append(api.missing().joinToString(", ").ifEmpty { "all there" })
            .append('\n')
        stop()
        return out.toString()
    }

    /**
     * What Android sends to the glass, for the report: how many layers, and how many of them it
     * paints itself, which it does for changed colors. No names, because they'd tell which apps are
     * open.
     */
    private fun glass(): String {
        val p = ProcessBuilder("dumpsys", "SurfaceFlinger").redirectErrorStream(true).start()
        p.outputStream.close()
        val mine =
            p.inputStream.bufferedReader().useLines { l ->
                l.dropWhile { "toInternalDisplay=true" !in it }
                    .drop(1)
                    .takeWhile { "layerFilter=" !in it }
                    .filter { "- Output Layer" in it || "forceClientComposition=" in it }
                    .map { if ("- Output" in it) "layer" else if ("=true" in it) "own" else "" }
                    .toList()
            }
        p.destroy()
        return "${mine.count { it == "own" }} of ${mine.count { it == "layer" }} layers changed"
    }

    /** Did the screen turn into what the filter should give? */
    private fun judge(before: Shot?, m: FloatArray): Pair<String, String> {
        if (before == null) return UNSURE to "couldn't take a picture"
        var last = UNSURE to "no picture"
        repeat(4) {
            Thread.sleep(180)
            val after = Shot.take() ?: return UNSURE to "couldn't take a picture"
            val same = before.distance(after)
            val wanted =
                minOf(
                    before.shaded(m, true).distance(after),
                    before.shaded(m, false).distance(after),
                )
            val change = before.distance(before.shaded(m, true))
            val numbers = "off by %.3f, unchanged would be %.3f".format(wanted, same)
            last =
                if (change < .02) UNSURE to "too little to see, $numbers"
                else if (wanted < same * .6 && wanted < .12) GOOD to numbers
                else if (same < change * .35) BAD to numbers
                else
                    UNSURE to
                        "the screen was moving, $numbers" // A video or an animation proves nothing.
            if (last.first == GOOD) return last
        }
        return last
    }

    private abstract inner class Way(val id: String, val visibleInShots: Boolean) {
        abstract fun color(m: FloatArray, hideFromShots: Boolean)

        abstract fun stop()

        /** Out of sight for a moment, and back. */
        fun rest(on: Boolean) {
            if (on != resting) {
                resting = on
                hidden(on)
            }
        }

        protected var resting = false

        protected abstract fun hidden(on: Boolean)
    }

    private inner class Area : Way(AREA, true) {
        private var organizer: Any? = null
        private var leashes: List<SurfaceControl> = emptyList()

        fun leash(): SurfaceControl {
            open()
            return leashes[0]
        }

        private fun open() {
            if (leashes.isNotEmpty()) return
            val names = areaNames()
            // Some phones lost the names of these numbers, but the numbers themselves are the same
            // everywhere.
            // An area is only taken when the phone lists it, so nothing else on the phone loses its
            // own.
            val wanted =
                listOf(
                        "WindowedMagnification" to api.feature("FEATURE_WINDOWED_MAGNIFICATION", 4),
                        "FullscreenMagnification" to
                            api.feature("FEATURE_FULLSCREEN_MAGNIFICATION", 5),
                    )
                    .filter { (n, _) -> names.any { it.startsWith("$n:") } }
            if (wanted.isEmpty())
                throw Refused(
                    "This phone has no screen area to recolor",
                    "no magnification area, has ${names.map { it.substringBefore(':') }.distinct()}",
                )
            val said = ArrayList<String>()
            for ((name, feature) in wanted) {
                val o =
                    api.organizer
                        .getConstructor(Executor::class.java)
                        .newInstance(Executor { it.run() })
                val found =
                    (api.organizer
                            .getMethod("registerOrganizer", Int::class.java)
                            .invoke(o, feature) as List<*>)
                        .filterNotNull()
                        .filter {
                            // Only the phone's own screen: DeX and cast screens keep their normal
                            // look.
                            val info = it.javaClass.getMethod("getDisplayAreaInfo").invoke(it)!!
                            info.javaClass.getField("displayId").getInt(info) == 0
                        }
                        .map { it.javaClass.getMethod("getLeash").invoke(it) as SurfaceControl }
                if (
                    found.isNotEmpty() &&
                        found.all { name in it.toString() || "name=" !in it.toString() }
                ) {
                    organizer = o
                    leashes = found
                    return
                }
                said += "$name $feature gave $found"
                close(o)
            }
            throw Refused("This phone keeps its screen area to itself", said.joinToString("; "))
        }

        private fun close(o: Any) {
            api.organizer.getMethod("unregisterOrganizer").invoke(o)
        }

        override fun color(m: FloatArray, hideFromShots: Boolean) {
            open()
            val t = SurfaceControl.Transaction()
            for (l in leashes) api.color(t, l, m)
            t.apply()
            now = m
            resting = false
        }

        private var now = IDENTITY

        override fun hidden(on: Boolean) {
            val t = SurfaceControl.Transaction()
            for (l in leashes) api.color(t, l, if (on) IDENTITY else now)
            t.apply()
        }

        fun move(g: FloatArray?) {
            if (g == null && leashes.isEmpty()) return
            open()
            val t = SurfaceControl.Transaction()
            for (l in leashes) api.move(t, l, g ?: floatArrayOf(1f, 1f, 0f, 0f))
            t.apply()
        }

        override fun stop() {
            if (leashes.isEmpty()) return
            val t = SurfaceControl.Transaction()
            for (l in leashes) {
                api.color(t, l, IDENTITY)
                if (!bent) api.move(t, l, floatArrayOf(1f, 1f, 0f, 0f))
            }
            t.apply()
            resting = false
            if (bent || dots.inside || sheet.inside || light.inside || copy.fromArea) return
            leashes = emptyList()
            organizer?.let(::close)
            organizer = null
        }
    }

    private inner class Copy : Way(COPY, true) {
        private var top: SurfaceControl? = null
        val root
            get() = top

        /** One copy of everything, or one for each side of the spot. */
        private var mirrors: List<SurfaceControl> = emptyList()
        private var shape = ""
        /** The copy was made from the area's surface, so that one has to stay. */
        var fromArea = false
            private set

        /** Where the copy came from, or why there is none. For the report. */
        var source = "not tried"
            private set

        /**
         * Asks the window manager, and if that says no, copies the surface that the area way
         * already has. Says if it was made from the area.
         */
        private fun fresh(): Pair<SurfaceControl, Boolean> {
            val first =
                try {
                    val wm =
                        Class.forName("android.view.WindowManagerGlobal")
                            .getMethod("getWindowManagerService")
                            .invoke(null)!!
                    val sc = SurfaceControl::class.java.getConstructor().newInstance()
                    val ok =
                        wm.javaClass
                            .getMethod("mirrorDisplay", Int::class.java, SurfaceControl::class.java)
                            .invoke(wm, 0, sc)
                    if (ok == true && sc.isValid && !skipDisplay) {
                        source = DISPLAY
                        return sc to false
                    }
                    if (skipDisplay) "the display copy showed nothing"
                    else "mirrorDisplay said $ok, valid ${sc.isValid}"
                } catch (e: Throwable) {
                    "mirrorDisplay: ${((e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e).toString().take(160)}"
                }
            source = first
            val sc =
                SurfaceControl::class
                    .java
                    .getMethod("mirrorSurface", SurfaceControl::class.java)
                    .invoke(null, area.leash()) as SurfaceControl?
            if (sc == null || !sc.isValid)
                throw Refused(
                    "Android gave no copy of the screen",
                    "$first; mirrorSurface gave $sc",
                )
            source = "area, because $first"
            return sc to true
        }

        private var now = IDENTITY
        private var hide = false

        override fun color(m: FloatArray, hideFromShots: Boolean) {
            val t = SurfaceControl.Transaction()
            val parts = gap?.let(::around)
            val old = if (shape != "$parts") top?.let { mirrors + it } else null
            if (top == null || old != null) {
                val root = SurfaceControl.Builder().setName(LAYER_COPY).build()
                val made = ArrayList<SurfaceControl>()
                try {
                    for (r in parts ?: listOf(null)) {
                        val (sc, area) = fresh()
                        fromArea = fromArea || area
                        made += sc
                        if (r == null) t.reparent(sc, root)
                        else {
                            val side =
                                SurfaceControl.Builder()
                                    .setName("$LAYER_COPY side")
                                    .setParent(root)
                                    .build()
                            api.cut(t, side, r)
                            t.setVisibility(side, true).reparent(sc, side)
                            made += side
                        }
                        t.setVisibility(sc, true)
                    }
                } catch (e: Throwable) {
                    for (x in made + root) {
                        SurfaceControl.Transaction().reparent(x, null).apply()
                        x.release()
                    }
                    throw e
                }
                api.stack(t, root)
                t.setLayer(root, TOP).setVisibility(root, true)
                api.trust(t, root)
                old?.let { t.reparent(it.last(), null) }
                top = root
                mirrors = made
                shape = "$parts"
                moved = false
            }
            api.color(t, top!!, m)
            api.skipShots(t, top!!, hideFromShots)
            now = m
            hide = hideFromShots
            if (resting) {
                t.setVisibility(top!!, true)
                resting = false
            }
            t.apply()
            old?.forEach { it.release() }
        }

        /** One piece again. */
        fun close() {
            if (top != null && gap == null && shape != "null") color(now, hide)
        }

        override fun hidden(on: Boolean) {
            top?.let { SurfaceControl.Transaction().setVisibility(it, !on).apply() }
        }

        private var moved = false

        fun move(g: FloatArray?) {
            // Around the spot the screen is always straight.
            val m = mirrors.singleOrNull() ?: return
            if (g == null && !moved) return
            val t = SurfaceControl.Transaction()
            api.move(t, m, g ?: floatArrayOf(1f, 1f, 0f, 0f))
            t.apply()
            moved = g != null
        }

        override fun stop() {
            resting = false
            moved = false
            val free = fromArea
            fromArea = false
            val t = SurfaceControl.Transaction()
            for (m in mirrors) t.reparent(m, null)
            top?.let { t.reparent(it, null) }
            t.apply()
            mirrors.forEach { it.release() }
            top?.release()
            mirrors = emptyList()
            shape = ""
            top = null
            if (free && used !== area) area.stop()
        }
    }

    private inner class Matrix : Way(ROOT, false) {
        private var on = false

        override fun color(m: FloatArray, hideFromShots: Boolean) {
            val f =
                floatArrayOf(
                    m[0],
                    m[1],
                    m[2],
                    0f,
                    m[3],
                    m[4],
                    m[5],
                    0f,
                    m[6],
                    m[7],
                    m[8],
                    0f,
                    m[9],
                    m[10],
                    m[11],
                    1f,
                )
            now = "i32 1 " + f.joinToString(" ") { "f %.5f".format(java.util.Locale.ROOT, it) }
            send(now)
            on = true
            resting = false
        }

        private var now = ""

        override fun hidden(on: Boolean) = send(if (on) "i32 0" else now)

        override fun stop() {
            if (on) {
                send("i32 0")
                on = false
                resting = false
            }
        }

        private fun send(args: String) {
            val call = "service call SurfaceFlinger 1015 $args"
            val p =
                ProcessBuilder(
                        if (android.os.Process.myUid() == 0) listOf("sh", "-c", call)
                        else listOf("su", "-c", call)
                    )
                    .redirectErrorStream(true)
            val text =
                try {
                    p.start().run {
                        outputStream.close()
                        inputStream.bufferedReader().readText().also { waitFor() }
                    }
                } catch (e: java.io.IOException) {
                    throw Refused("There is no root here", e.message)
                }
            if ("Parcel(" !in text || "Error" in text || "not permitted" in text)
                throw Refused("Root said no", text.trim().take(200))
        }
    }

    /** A still picture above everything. It's no window, and Android trusts it, so touches pass. */
    private inner class PictureLayer(private val name: String, private val z: Int) {
        private var layer: SurfaceControl? = null
        private var key = ""
        var inside = false
            private set

        val there
            get() = layer != null

        private var resting = false

        fun rest(on: Boolean) {
            if (on != resting) {
                resting = on
                layer?.let { SurfaceControl.Transaction().setVisibility(it, !on).apply() }
            }
        }

        val where
            get() = if (inside) "in the area" else "own layer"

        /**
         * [now] names the picture, so the same one isn't drawn twice. Empty takes the layer away.
         */
        fun show(
            now: String,
            w: Int,
            h: Int,
            clean: Boolean,
            draw: (Canvas) -> Unit,
        ) {
            if (now.isEmpty()) return hide()
            layer?.let { l ->
                if (now != key) return@let
                val t = SurfaceControl.Transaction()
                api.skipShots(t, l, clean)
                t.apply()
                return
            }
            val picture = Picture(w, h, draw)
            // The screen keeps its own hold on it. Ours would only double what it costs.
            try {
                put(picture.buffer, now, w, h, clean)
            } finally {
                picture.close()
            }
        }

        private fun put(
            picture: HardwareBuffer,
            now: String,
            w: Int,
            h: Int,
            clean: Boolean,
        ) {
            val old = layer
            var problem: Throwable? = null
            for (within in listOf(false, true)) {
                try {
                    val b =
                        SurfaceControl.Builder()
                            .setName(name)
                            .setBufferSize(w, h)
                            .setFormat(PixelFormat.RGBA_8888)
                    if (within) b.setParent(area.leash())
                    val fresh = b.build()
                    val t = SurfaceControl.Transaction()
                    api.picture(t, fresh, picture)
                    if (!within) api.stack(t, fresh)
                    t.setLayer(fresh, if (within) Int.MAX_VALUE - 9 + z else TOP + z)
                        .setVisibility(fresh, true)
                    api.skipShots(t, fresh, clean)
                    api.trust(t, fresh)
                    old?.let { t.reparent(it, null) }
                    t.apply()
                    if (!touchesPass()) {
                        SurfaceControl.Transaction().reparent(fresh, null).apply()
                        fresh.release()
                        throw Refused("Touches would stop working under it")
                    }
                    old?.release()
                    layer = fresh
                    key = now
                    inside = within
                    resting = false
                    return
                } catch (e: Throwable) {
                    problem = problem ?: e
                }
            }
            throw problem!!
        }

        fun hide() {
            layer?.let {
                SurfaceControl.Transaction().reparent(it, null).apply()
                it.release()
            }
            layer = null
            key = ""
            inside = false
            resting = false
        }

        /** Android drops touches under a layer it doesn't trust. Ask it, instead of hoping. */
        private fun touchesPass(): Boolean {
            repeat(6) {
                Thread.sleep(120)
                val p = ProcessBuilder("dumpsys", "input").redirectErrorStream(true).start()
                p.outputStream.close()
                // Line by line: the whole report is long, and only six lines of it matter.
                val found =
                    p.inputStream.bufferedReader().useLines { l ->
                        l.dropWhile { name !in it }.take(6).joinToString(" ")
                    }
                p.destroy()
                if (found.isNotEmpty())
                    return found
                        .substringAfter(name)
                        .substringBefore(" name=")
                        .contains("TRUSTED_OVERLAY")
            }
            return true // Not in the list at all, so it can't be in the way.
        }
    }

    /** A drawing in memory that the screen can show as it is. */
    private class Picture(w: Int, h: Int, draw: (Canvas) -> Unit) : AutoCloseable {
        private val g = Class.forName("android.graphics.GraphicBuffer")
        private val gb: Any
        val buffer: HardwareBuffer

        init {
            val usage = 0x33 or 0x100 or 0x800 // CPU read and write, GPU texture, hardware composer
            gb =
                g.getMethod(
                        "create",
                        Int::class.java,
                        Int::class.java,
                        Int::class.java,
                        Int::class.java,
                    )
                    .invoke(null, w, h, PixelFormat.RGBA_8888, usage)
                    ?: throw Refused("No memory for the picture")
            val canvas = g.getMethod("lockCanvas").invoke(gb) as Canvas
            canvas.drawColor(Color.TRANSPARENT, android.graphics.BlendMode.SRC)
            draw(canvas)
            g.getMethod("unlockCanvasAndPost", Canvas::class.java).invoke(gb, canvas)
            buffer =
                HardwareBuffer::class.java.getMethod("createFromGraphicBuffer", g).invoke(null, gb)
                    as HardwareBuffer
        }

        override fun close() {
            buffer.close()
            try {
                g.getMethod("destroy").invoke(gb)
            } catch (_: Exception) {
                /* Then it goes with the next clean up. */
            }
        }
    }

    private fun showDots(s: Bundle) {
        val pattern = s.getInt(PATTERN, 0)
        val w = s.getInt(DOTS_W)
        val h = s.getInt(DOTS_H)
        val phase = s.getInt(PHASE)
        val block = s.getInt(BLOCK, 1)
        dots.show(
            if (pattern == 0) "" else "$pattern/$w/$h/$phase/$block/${gap?.toList()}",
            w,
            h,
            s.getBoolean(CLEAN_SHOTS),
        ) {
            it.drawPaint(Dots.paint(pattern, phase, block))
            clearGap(it)
        }
    }

    private fun showSheet(s: Bundle) {
        val spec = s.getString(SHEET).orEmpty()
        val w = s.getInt(SHEET_W)
        val h = s.getInt(SHEET_H)
        sheet.show(
            if (spec.isEmpty()) "" else "$spec/$w/$h/${gap?.toList()}",
            w,
            h,
            s.getBoolean(SHEET_CLEAN),
        ) {
            Sheets.draw(it, w, h, spec, s.getFloat(SHEET_DENSITY, 2f))
            clearGap(it)
        }
    }

    private fun clearGap(g: Canvas) {
        val (x, y, r) = gap ?: return
        g.drawCircle(
            x,
            y,
            r,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { blendMode = android.graphics.BlendMode.CLEAR },
        )
    }

    /** Every hidden part in one place. A part that is missing only breaks what really needs it. */
    private class Api {
        private val tx = SurfaceControl.Transaction::class.java
        private val sc = SurfaceControl::class.java
        private val f = Float::class.java
        private val setColor by lazy {
            tx.getMethod("setColorTransform", sc, FloatArray::class.java, FloatArray::class.java)
        }
        private val setMatrix by lazy { tx.getMethod("setMatrix", sc, f, f, f, f) }
        private val setPosition by lazy { tx.getMethod("setPosition", sc, f, f) }
        val organizer: Class<*> by lazy { Class.forName("android.window.DisplayAreaOrganizer") }

        /** The number of a display area, by its name where the phone still has it. */
        fun feature(name: String, usual: Int): Int =
            try {
                organizer.getField(name).getInt(null)
            } catch (_: NoSuchFieldException) {
                usual
            }

        fun color(t: SurfaceControl.Transaction, s: SurfaceControl, m: FloatArray) {
            setColor.invoke(t, s, m.copyOfRange(0, 9), m.copyOfRange(9, 12))
        }

        fun move(t: SurfaceControl.Transaction, s: SurfaceControl, g: FloatArray) {
            setMatrix.invoke(t, s, g[0], 0f, 0f, g[1])
            setPosition.invoke(t, s, g[2], g[3])
        }

        fun place(t: SurfaceControl.Transaction, s: SurfaceControl, x: Int, y: Int) {
            setPosition.invoke(t, s, x.toFloat(), y.toFloat())
        }

        /** Puts a layer of our own on the phone's screen, beside everything the system draws. */
        fun stack(t: SurfaceControl.Transaction, s: SurfaceControl) {
            tx.getMethod("setLayerStack", sc, Int::class.java).invoke(t, s, 0)
        }

        /** Only what is inside [r] shows. */
        fun cut(t: SurfaceControl.Transaction, s: SurfaceControl, r: Rect) {
            try {
                t.setCrop(s, r)
            } catch (_: NoSuchMethodError) {
                tx.getMethod("setWindowCrop", sc, Rect::class.java).invoke(t, s, r)
            }
        }

        fun trust(t: SurfaceControl.Transaction, s: SurfaceControl) {
            try {
                tx.getMethod("setTrustedOverlay", sc, Boolean::class.java).invoke(t, s, true)
            } catch (_: NoSuchMethodException) {
                // Android 11 has neither, and there every layer lets touches through.
                if (Build.VERSION.SDK_INT >= 31)
                    tx.getMethod("setTrustedOverlay", sc, Int::class.java).invoke(t, s, 2)
            }
        }

        fun skipShots(t: SurfaceControl.Transaction, s: SurfaceControl, on: Boolean) {
            try {
                tx.getMethod("setSkipScreenshot", sc, Boolean::class.java).invoke(t, s, on)
            } catch (_: NoSuchMethodException) {}
        }

        val skips by lazy { tx.methods.any { it.name == "setSkipScreenshot" } }

        /**
         * A picture of a part of the screen, straight from the window manager. The names around it
         * change between versions, so they are read from the method itself.
         */
        fun look(at: Rect): Bitmap? {
            val wm =
                Class.forName("android.view.WindowManagerGlobal")
                    .getMethod("getWindowManagerService")
                    .invoke(null)!!
            val take = wm.javaClass.methods.first { it.name == "captureDisplay" }
            val args = take.parameterTypes[1]
            val builder = Class.forName("${args.name}\$Builder")
            val b = builder.getConstructor().newInstance()
            builder.getMethod("setSourceCrop", Rect::class.java).invoke(b, at)
            val ear = args.declaringClass!!.getMethod("createSyncCaptureListener").invoke(null)!!
            take.invoke(wm, 0, builder.getMethod("build").invoke(b), ear)
            val got =
                ear.javaClass.getMethod("getBuffer").apply { isAccessible = true }.invoke(ear)
                    ?: return null
            val hard = got.javaClass.getMethod("asBitmap").invoke(got) as Bitmap? ?: return null
            return hard.copy(Bitmap.Config.ARGB_8888, false).also {
                hard.recycle()
                (got.javaClass.getMethod("getHardwareBuffer").invoke(got) as HardwareBuffer).close()
            }
        }

        fun picture(t: SurfaceControl.Transaction, s: SurfaceControl, b: HardwareBuffer) {
            try {
                t.setBuffer(s, b)
            } catch (_: NoSuchMethodError) {
                tx.getMethod("setBuffer", sc, HardwareBuffer::class.java).invoke(t, s, b)
            }
        }

        fun missing(): List<String> {
            val out = ArrayList<String>()
            fun need(what: String, look: () -> Any?) {
                try {
                    look()
                } catch (e: Throwable) {
                    out += "$what missing"
                }
            }
            need("setColorTransform") { setColor }
            need("setMatrix") { setMatrix }
            need("setPosition") { setPosition }
            need("setLayerStack") { tx.getMethod("setLayerStack", sc, Int::class.java) }
            need("setTrustedOverlay") { tx.methods.first { it.name == "setTrustedOverlay" } }
            need("setSkipScreenshot") { tx.getMethod("setSkipScreenshot", sc, Boolean::class.java) }
            need("DisplayAreaOrganizer") { organizer }
            need("registerOrganizer") { organizer.getMethod("registerOrganizer", Int::class.java) }
            need("name of area 4") { organizer.getField("FEATURE_WINDOWED_MAGNIFICATION") }
            need("name of area 5") { organizer.getField("FEATURE_FULLSCREEN_MAGNIFICATION") }
            need("mirrorDisplay") {
                Class.forName("android.view.IWindowManager").methods.first {
                    it.name == "mirrorDisplay"
                }
            }
            need("GraphicBuffer") { Class.forName("android.graphics.GraphicBuffer") }
            return out
        }
    }

    /** A picture of the screen, only kept in memory and only as long as it takes to compare two. */
    private class Shot(
        private val w: Int,
        private val h: Int,
        private val px: ByteBuffer,
        private val at: Int,
    ) {
        /** 40 by 80 spots, as red, green and blue from 0 to 1. */
        private val spots: FloatArray by lazy {
            FloatArray(40 * 80 * 3).also { o ->
                var n = 0
                for (y in 0 until 80) for (x in 0 until 40) {
                    val i = at + ((h * (y * 2 + 1) / 160) * w + w * (x * 2 + 1) / 80) * 4
                    for (c in 0..2) o[n++] = (px.get(i + c).toInt() and 255) / 255f
                }
            }
        }
        private var fixed: FloatArray? = null

        fun part(r: Rect): Bitmap {
            val o = IntArray(r.width() * r.height())
            var n = 0
            for (y in r.top until r.bottom) for (x in r.left until r.right) {
                val i = at + (y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)) * 4
                fun c(k: Int) = px.get(i + k).toInt() and 255
                o[n++] = Color.rgb(c(0), c(1), c(2))
            }
            return Bitmap.createBitmap(o, r.width(), r.height(), Bitmap.Config.ARGB_8888)
        }

        private val colors
            get() = fixed ?: spots

        fun distance(b: Shot): Double {
            var sum = 0.0
            for (i in colors.indices) sum += abs(colors[i] - b.colors[i])
            return sum / colors.size
        }

        /** This picture with a filter over it, worked out by hand. */
        fun shaded(m: FloatArray, linear: Boolean): Shot {
            val o = FloatArray(spots.size)
            for (i in spots.indices step 3) for (row in 0..2) {
                fun v(c: Int) = if (linear) spots[i + c].pow(2.2f) else spots[i + c]
                val r =
                    (m[row] * v(0) + m[3 + row] * v(1) + m[6 + row] * v(2) + m[9 + row]).coerceIn(
                        0f,
                        1f,
                    )
                o[i + row] = if (linear) r.pow(1 / 2.2f) else r
            }
            return Shot(w, h, px, at).also { it.fixed = o }
        }

        /**
         * How many of the spots follow the half pattern: black here, and not black right beside it
         * or already dark.
         */
        fun checker(): Double {
            var hit = 0
            var all = 0
            for (y in 0 until 60) for (x in 0 until 30) {
                val px0 = (w * (x * 2 + 1) / 60) / 2 * 2
                val py0 = (h * (y * 2 + 1) / 120) / 2 * 2
                if (px0 + 1 >= w) continue
                val a = light(px0, py0)
                val b = light(px0 + 1, py0)
                if (maxOf(a, b) < 40) continue
                all++
                if (minOf(a, b) < 12) hit++
            }
            return if (all == 0) 1.0 else hit.toDouble() / all
        }

        private fun light(x: Int, y: Int): Int {
            val i = at + (y * w + x) * 4
            return maxOf(
                px.get(i).toInt() and 255,
                px.get(i + 1).toInt() and 255,
                px.get(i + 2).toInt() and 255,
            )
        }

        companion object {
            fun take(): Shot? =
                try {
                    val p =
                        ProcessBuilder("screencap")
                            .redirectError(ProcessBuilder.Redirect.to(java.io.File("/dev/null")))
                            .start()
                    p.outputStream.close()
                    // The size comes first, so the picture is read once into the right space
                    // instead of growing there.
                    val start = ByteArray(12)
                    val s = java.io.DataInputStream(p.inputStream)
                    s.readFully(start)
                    val w = ByteBuffer.wrap(start).order(ByteOrder.LITTLE_ENDIAN).getInt(0)
                    val h = ByteBuffer.wrap(start).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
                    if (w !in 1..16_384 || h !in 1..16_384) {
                        p.destroy()
                        throw java.io.IOException("no picture")
                    }
                    val all = start.copyOf(w * h * 4 + 80)
                    var size = start.size
                    while (size < all.size) {
                        val n = s.read(all, size, all.size - size)
                        if (n < 0) break
                        size += n
                    }
                    p.waitFor()
                    val b = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN)
                    val head = size - w * h * 4
                    if (w > 0 && h > 0 && head in 12..64 && b.getInt(8) in 1..2) Shot(w, h, b, head)
                    else null
                } catch (_: Exception) {
                    null
                }
        }
    }

    companion object {
        const val AREA = "area"
        const val COPY = "copy"
        const val ROOT = "root"
        const val GOOD = "good"
        const val BAD = "bad"
        const val UNSURE = "unsure"

        private const val LAYER = "Toolbox dots"
        private const val LAYER_SHEET = "Toolbox sheet"
        private const val LAYER_LIGHT = "Toolbox light"
        private const val LAYER_HOLE = "Toolbox clear spot"
        private const val LAYER_COPY = "Toolbox filter"
        private const val TOP = 2_000_000_000
        private val SPOT_USUAL = floatArrayOf(.5f, .9f, .12f)

        // What the app asks for
        const val COLOR = "color" // 9 numbers by column, then what to add to red, green and blue
        const val GEOMETRY = "geometry" // scale x, scale y, x, y
        const val PATTERN = "pattern"
        const val PHASE = "phase"
        const val DOTS_W = "dots_w"
        const val DOTS_H = "dots_h"
        const val BLOCK = "block"
        const val CLEAN_SHOTS = "clean"
        const val SHEET = "sheet" // what Sheets.draw understands
        const val SHEET_W = "sheet_w"
        const val SHEET_H = "sheet_h"
        const val SHEET_DENSITY = "sheet_density"
        const val SHEET_CLEAN = "sheet_clean"
        const val CLEAN_FILTERS = "clean_filters"
        const val SKIP_DISPLAY = "skip_display"
        private const val DISPLAY = "display"
        const val SPOT = "spot" // what happens over the fingerprint reader
        const val SPOT_AT =
            "spot_at" // x and y as a part of the upright screen, radius as a part of its width
        const val HOLE = "hole"
        const val LIGHT = "light"
        const val PAUSE = "pause"
        const val WAYS = "ways"
        const val SURE = "sure"

        // What comes back
        const val WAY = "way"
        const val SAID = "said"
        const val MOVED = "moved" // empty when it worked
        const val DOTTED = "dotted" // empty when it worked
        const val SHEETED = "sheeted" // empty when it worked
        const val LOG = "log"

        val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f)

        /** Names of the parts Android splits the screen into, like WindowedMagnification:0:31. */
        fun areaNames(): List<String> {
            val dump =
                ProcessBuilder("sh", "-c", "dumpsys activity containers; dumpsys window containers")
                    .start()
                    .run {
                        outputStream.close()
                        inputStream.bufferedReader().readText()
                    }
            return Regex("[A-Z][A-Za-z]+:\\d+:\\d+")
                .findAll(dump)
                .map { it.value }
                .distinct()
                .toList()
        }
    }
}

/** The pixel patterns. Black pixels are off pixels on an OLED screen. */
object Dots {
    class Pattern(
        val id: Int,
        val name: String,
        val off: Int,
        val cells: (x: Int, y: Int) -> Boolean,
    )

    val all =
        listOf(
            Pattern(1, "Quarter", 25) { x, y -> x % 2 == 0 && y % 2 == 0 },
            Pattern(2, "Half", 50) { x, y -> (x + y) % 2 == 0 },
            Pattern(3, "Rows", 50) { _, y -> y % 2 == 0 },
            Pattern(4, "Heavy", 75) { x, y -> !(x % 2 == 0 && y % 2 == 0) },
            Pattern(5, "Columns", 50) { x, _ -> x % 2 == 0 },
            Pattern(6, "Diagonal", 25) { x, y -> (x + y) % 4 == 0 },
            Pattern(7, "Wide diagonal", 50) { x, y -> (x + y) % 4 < 2 },
            Pattern(8, "Bricks", 50) { x, y -> (x / 2 + y / 2) % 2 == 0 },
            Pattern(9, "Rare", 12) { x, y -> x % 4 == 0 && y % 4 == 0 || x % 4 == 2 && y % 4 == 2 },
        )

    fun of(id: Int) = all.firstOrNull { it.id == id } ?: all[1]

    /** [phase] 0..3 moves the pattern by one pixel, so the same pixels don't do all the work. */
    fun paint(id: Int, phase: Int, zoom: Int = 1, color: Int = Color.BLACK): Paint {
        val p = of(id)
        val b = Bitmap.createBitmap(4 * zoom, 4 * zoom, Bitmap.Config.ARGB_8888)
        for (y in 0 until 4 * zoom) for (x in 0 until 4 * zoom) if (
            p.cells(x / zoom + (phase and 1), y / zoom + (phase shr 1 and 1))
        )
            b.setPixel(x, y, color)
        return Paint().apply {
            isFilterBitmap = false
            shader = BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
}
