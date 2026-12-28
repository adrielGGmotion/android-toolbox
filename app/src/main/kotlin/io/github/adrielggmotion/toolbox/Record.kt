package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowInsets
import android.widget.LinearLayout
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** Android's own screen recorder for developers. No sound, but any quality you like. */
object Recorder {
    @Volatile
    var since = 0L
        private set

    /** Seconds until it starts, while it counts down. */
    @Volatile
    var wait = 0
        private set

    @Volatile private var busy = false
    @Volatile private var give = false
    val on
        get() = busy

    private const val DIR = "/sdcard/Movies/Android Toolbox"

    /** New Android versions can record for longer than 3 minutes. */
    val long: Boolean by lazy {
        Shell.run("screenrecord --help 2>&1").text.contains("remove the time limit")
    }

    fun toggle(): Res {
        if (!Shell.ready) return Res.fail(Shell.needText())
        if (busy) {
            give = true
            if (since != 0L) Shell.run("pkill -INT -x screenrecord || pkill -2 screenrecord")
            return Res(true, null)
        }
        busy = true
        give = false
        Bus.changed()
        Thread {
            try {
                go()
            } catch (e: Exception) {
                android.util.Log.w(TAG, "recorder", e)
                Bus.say("The recording stopped by surprise")
            } finally {
                busy = false
                since = 0
                wait = 0
                Bus.changed()
            }
        }
            .start()
        return Res.OK
    }

    private fun go() {
        val c = Cfg("record")
        val pill = if (c.flag("pill", true) && Sys.canDraw) RecordPill() else null
        pill?.show()
        val wait1 = if (c.flag("wait", true)) c.int("delay", 3) else 0
        for (n in wait1 downTo 1) {
            wait = n
            pill?.redraw()
            Bus.redraw()
            Thread.sleep(1000)
            if (give) {
                pill?.close(0)
                return
            }
        }
        wait = 0
        val s = ScreenLook.size()
        val k = c.int("size", 100) / 100f
        fun fit(v: Int, step: Int) = (v * k / step).toInt() * step
        val name =
            "Toolbox ${java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.ROOT).format(java.util.Date())}.mp4"
        val secs = c.int("seconds", 60).let { if (it > 180 && !long) 180 else it }
        val raw = File(app.getExternalFilesDir(null), "raw.mp4").apply { delete() }
        val touches = c.flag("touches", false)
        val was = if (touches) Sys.get(Sys.SYSTEM, "show_touches") ?: "0" else "0"
        val tidy = c.flag("tidy", false) && Plugs.of("demo")?.isOn() == false
        if (tidy) Plugs.of("demo")!!.turn(true)
        // The pill can't be in the clip. If this phone can't leave it out, it hides instead.
        if (pill != null && !pill.unseen) pill.close(0)
        since = System.currentTimeMillis()
        pill?.redraw()
        Bus.changed()
        // Its own time limit goes through "timeout" when it's longer, so a clip always ends, even
        // if this app is gone.
        fun film(step: Int): Out {
            val cmd =
                "screenrecord --size ${fit(s.x, step)}x${fit(s.y, step)} --bit-rate ${c.int("mbit", 12)}000000 "
            return Shell.run(
                "mkdir -p ${q(raw.parent!!)}; " +
                    (if (touches) "settings put system show_touches 1; " else "") +
                    (if (secs <= 180) "$cmd --time-limit $secs"
                    else "timeout -s INT $secs $cmd --time-limit 0") +
                    " ${q(raw.path)}; X=\$?; " +
                    (if (touches) "settings put system show_touches $was; " else "") +
                    "exit \$X",
                (secs + 30) * 1000,
            )
        }
        // The exact size first. Some chips only take steps of 16.
        var step = 2
        var r = film(step)
        if (raw.length() == 0L && !give) {
            step = 16
            since = System.currentTimeMillis()
            r = film(step)
        }
        val cut = cuts(c, s.x, s.y, fit(s.x, step), fit(s.y, step))
        since = 0
        if (tidy) Plugs.of("demo")!!.turn(false)
        if (raw.length() == 0L) {
            pill?.close(0)
            return Bus.report(Res.fail("This phone couldn't record: ${r.reason}"))
        }
        // The recorder's file belongs to the shell. A copy in a file made here belongs to this app,
        // so it may change it.
        val mine = File(raw.parent, "clip.mp4").apply { delete() }
        if (cut.any { it > 0 }) {
            mine.createNewFile()
            Shell.run("cat ${q(raw.path)} > ${q(mine.path)}", 120_000)
        }
        val cutOk =
            cut.all { it == 0 } ||
                try {
                    Trim.crop(mine, cut)
                    true
                } catch (e: Exception) {
                    android.util.Log.w(TAG, "crop", e)
                    Trouble.note("record", "crop: $e")
                    false
                }
        val to = "$DIR/$name"
        val m =
            Shell.run(
                "mkdir -p ${q(DIR)}; mv ${q((if (cutOk && mine.length() > 0) mine else raw).path)} ${q(to)} && rm -f ${q(raw.path)} ${q(mine.path)}",
                120_000,
            )
        if (m.refused) {
            pill?.close(0)
            return Bus.report(Res.fail("Couldn't save the clip: ${m.reason}"))
        }
        android.media.MediaScannerConnection.scanFile(app, arrayOf(to), null) { _, uri ->
            last = uri?.toString()
        }
        Bus.report(
            Res(
                true,
                if (cutOk) "Saved in Movies, Android Toolbox"
                else "Saved, but this phone's clips can't be cut, so the bars are in it",
            )
        )
        pill?.close(4000)
    }

    @Volatile
    var last: String? = null
        private set

    fun open() = Work.slow {
        last?.let {
            Shell.run(
                "am start -a android.intent.action.VIEW -d ${q(it)} -t video/mp4 --grant-read-uri-permission"
            )
        }
    }

    /** How much to take off: left, top, right, bottom, in pixels of the clip. */
    private fun cuts(c: Cfg, sw: Int, sh: Int, w: Int, h: Int): IntArray {
        val i = Windows.wm.maximumWindowMetrics.windowInsets
        val top = c.flag("notop", false)
        val nav = c.flag("nonav", false)
        val a = i.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
        val b = i.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        fun x(v: Int) = (v * w + sw - 1) / sw
        fun y(v: Int) = (v * h + sh - 1) / sh
        return intArrayOf(
            if (nav) x(b.left) else 0,
            if (top) y(a.top) else 0,
            if (nav) x(b.right) else 0,
            if (nav) y(b.bottom) else 0,
        )
    }
}

/**
 * Takes the edges off a clip without encoding it again. H.264 can say how much of each frame to
 * show, and that is written once, in the clip's index. So only the index changes: a new one goes to
 * the end of the file.
 */
object Trim {
    fun crop(f: File, cut: IntArray) =
        RandomAccessFile(f, "rw").use { r ->
            var at = 0L
            var moov = -1L
            while (at + 8 <= r.length()) {
                r.seek(at)
                var size = r.readInt().toLong() and 0xFFFFFFFFL
                val type = name(ByteArray(4).also { r.readFully(it) }, 0)
                if (size == 1L) size = r.readLong() else if (size == 0L) size = r.length() - at
                if (type == "moov") moov = at
                if (size < 8) break
                at += size
            }
            require(moov >= 0) { "no index" }
            r.seek(moov)
            val old =
                ByteArray(r.readInt()).also {
                    r.seek(moov)
                    r.readFully(it)
                }
            var first = -1L
            val new = remake(old, 0, old.size, cut) { first = it }
            if (first > 0) hush(r, first)
            r.seek(r.length())
            r.write(new)
            // Last, so a stop halfway leaves the clip as it was.
            r.seek(moov + 4)
            r.write("free".toByteArray())
        }

    private fun name(b: ByteArray, at: Int) = String(b, at, 4, Charsets.ISO_8859_1)

    private fun int(b: ByteArray, at: Int) = ByteBuffer.wrap(b).getInt(at)

    private fun bytes(v: Int) = ByteBuffer.allocate(4).putInt(v).array()

    /** Copies one box, with everything inside it, and changes what has to change on the way. */
    private fun remake(
        b: ByteArray,
        at: Int,
        end: Int,
        cut: IntArray,
        start: (Long) -> Unit,
    ): ByteArray {
        val type = name(b, at + 4)
        val out = java.io.ByteArrayOutputStream()
        fun inside(from: Int) {
            var i = from
            while (i + 8 <= end) {
                val n = int(b, i)
                require(n >= 8 && i + n <= end) { "broken box" }
                out.write(remake(b, i, i + n, cut, start))
                i += n
            }
        }
        when (type) {
            "moov",
            "mdia",
            "minf",
            "stbl" -> inside(at + 8)
            "trak" -> if (video(b, at, end)) inside(at + 8) else out.write(b, at + 8, end - at - 8)
            "stsd" -> {
                out.write(b, at + 8, 8)
                inside(at + 16)
            }
            "avc1" -> {
                val fix = b.copyOfRange(at + 8, at + 86)
                val s = ByteBuffer.wrap(fix)
                s.putShort(24, (s.getShort(24) - even(cut[0]) - even(cut[2])).toShort())
                s.putShort(26, (s.getShort(26) - even(cut[1]) - even(cut[3])).toShort())
                out.write(fix)
                inside(at + 86)
            }
            "avcC" -> {
                out.write(b, at + 8, 6)
                var i = at + 14
                repeat(b[at + 13].toInt() and 31) {
                    val n = (b[i].toInt() and 255 shl 8) or (b[i + 1].toInt() and 255)
                    val s = sps(b.copyOfRange(i + 2, i + 2 + n), cut)
                    out.write(s.size shr 8)
                    out.write(s.size)
                    out.write(s)
                    i += 2 + n
                }
                out.write(b, i, end - i)
            }
            "tkhd" -> {
                val c = b.copyOfRange(at + 8, end)
                val s = ByteBuffer.wrap(c)
                s.putInt(c.size - 8, s.getInt(c.size - 8) - (even(cut[0]) + even(cut[2]) shl 16))
                s.putInt(c.size - 4, s.getInt(c.size - 4) - (even(cut[1]) + even(cut[3]) shl 16))
                out.write(c)
            }
            "stco" -> {
                if (int(b, at + 12) > 0) start(int(b, at + 16).toLong() and 0xFFFFFFFFL)
                out.write(b, at + 8, end - at - 8)
            }
            "co64" -> {
                if (int(b, at + 12) > 0) start(ByteBuffer.wrap(b).getLong(at + 16))
                out.write(b, at + 8, end - at - 8)
            }
            else -> out.write(b, at + 8, end - at - 8)
        }
        return bytes(out.size() + 8) + b.copyOfRange(at + 4, at + 8) + out.toByteArray()
    }

    private fun video(b: ByteArray, at: Int, end: Int) =
        String(b, at, end - at, Charsets.ISO_8859_1).contains("avc1")

    /**
     * Some encoders repeat the header inside the clip, and the old one would bring the edges back.
     * As filler, nobody reads it.
     */
    private fun hush(r: RandomAccessFile, first: Long) {
        var at = first
        var all = false
        var seen = 0
        while (at + 5 < r.length()) {
            r.seek(at)
            val n = r.readInt()
            val k = r.readByte().toInt()
            if (n < 1 || at + 4 + n > r.length() || k and 128 != 0) return
            if (k and 31 == 7) {
                all = true
                r.seek(at + 4)
                r.writeByte(k and 224 or 12)
            }
            if (!all && ++seen > 6) return // None in the first frames, so there are none later.
            at += 4 + n
        }
    }

    private fun even(v: Int) = (v + 1) / 2 * 2

    private class Bits(val b: ByteArray) {
        var at = 0

        fun bit(): Int = (b[at shr 3].toInt() shr (7 - (at and 7)) and 1).also { at++ }

        fun bits(n: Int): Int {
            var v = 0
            repeat(n) { v = v shl 1 or bit() }
            return v
        }

        fun ue(): Int {
            var z = 0
            while (bit() == 0) {
                z++
                require(z < 32)
            }
            return (1 shl z) - 1 + bits(z)
        }

        fun se(): Int = ue().let { if (it % 2 == 1) (it + 1) / 2 else -it / 2 }
    }

    /** The clip's header with a bigger "don't show this" border. */
    fun sps(nal: ByteArray, cut: IntArray): ByteArray {
        // Take out the 03 that keeps start codes from appearing by chance.
        val raw = java.io.ByteArrayOutputStream()
        var z = 0
        for (x in nal) {
            if (z >= 2 && x.toInt() == 3) {
                z = 0
                continue
            }
            raw.write(x.toInt())
            z = if (x.toInt() == 0) z + 1 else 0
        }
        val b = Bits(raw.toByteArray())
        b.bits(8)
        val profile = b.bits(8)
        b.bits(16)
        b.ue()
        var chroma = 1
        if (profile in setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)) {
            chroma = b.ue()
            if (chroma == 3) b.bit()
            b.ue()
            b.ue()
            b.bit()
            if (b.bit() == 1)
                repeat(if (chroma != 3) 8 else 12) { i ->
                    if (b.bit() == 1) {
                        var last = 8
                        var next = 8
                        repeat(if (i < 6) 16 else 64) {
                            if (next != 0) next = (last + b.se() + 256) % 256
                            if (next != 0) last = next
                        }
                    }
                }
        }
        require(chroma == 1) { "chroma $chroma" }
        b.ue()
        when (b.ue()) {
            0 -> b.ue()
            1 -> {
                b.bit()
                b.se()
                b.se()
                repeat(b.ue()) { b.se() }
            }
        }
        b.ue()
        b.bit()
        b.ue()
        b.ue()
        val whole = b.bit()
        if (whole == 0) b.bit()
        b.bit()
        val head = b.at
        val had = IntArray(4)
        if (b.bit() == 1) {
            had[0] = b.ue()
            had[2] = b.ue()
            had[1] = b.ue()
            had[3] = b.ue()
        }
        val tail = b.at
        val unit = 2 * (2 - whole)
        val out = ArrayList<Int>()
        b.at = 0
        repeat(head) { out += b.bit() }
        out += 1
        fun ue(v: Int) {
            val n = 31 - Integer.numberOfLeadingZeros(v + 1)
            repeat(n) { out += 0 }
            for (i in n downTo 0) out += (v + 1) shr i and 1
        }
        ue(had[0] + (cut[0] + 1) / 2)
        ue(had[2] + (cut[2] + 1) / 2)
        ue(had[1] + (cut[1] + unit - 1) / unit)
        ue(had[3] + (cut[3] + unit - 1) / unit)
        // The rest up to its last set bit, which marks the end.
        var end = b.b.size * 8 - 1
        while ((b.b[end shr 3].toInt() shr (7 - (end and 7)) and 1) == 0) end--
        b.at = tail
        while (b.at <= end) out += b.bit()
        while (out.size % 8 != 0) out += 0
        val res = java.io.ByteArrayOutputStream()
        z = 0
        for (i in out.indices step 8) {
            var v = 0
            for (n in 0..7) v = v shl 1 or out[i + n]
            if (z >= 2 && v <= 3) {
                res.write(3)
                z = 0
            }
            res.write(v)
            z = if (v == 0) z + 1 else 0
        }
        return res.toByteArray()
    }
}

/** A small control over other apps that screenshots and recordings don't see. */
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class RecordPill {
    @Volatile
    var unseen = false
        private set

    private var view: SurfaceView? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wide = dp(136)
    private val high = dp(48)
    private var saved = false
    private val tick =
        object : Runnable {
            override fun run() {
                redraw()
                view?.postDelayed(this, 500)
            }
        }

    fun show() {
        val up = java.util.concurrent.CountDownLatch(1)
        onUi {
            val c = Cfg("record")
            val v = SurfaceView(app)
            v.setZOrderOnTop(true)
            v.holder.setFormat(PixelFormat.TRANSLUCENT)
            v.contentDescription = "Recording. Tap to stop."
            val lp =
                Windows.params(wide, high).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = c.int("x", dp(16))
                    y = c.int("y", dp(56))
                }
            v.holder.addCallback(
                object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) = Work.slow {
                        unseen = v.surfaceControl.let { it.isValid && Shell.ghost(it) }
                        up.countDown()
                        Work.ui {
                            if (view != null) {
                                redraw()
                                view?.removeCallbacks(tick)
                                view?.post(tick)
                            }
                        }
                    }

                    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}

                    override fun surfaceDestroyed(h: SurfaceHolder) {}
                }
            )
            var dx = 0f
            var dy = 0f
            var sx = 0f
            var sy = 0f
            var moved = false
            v.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dx = lp.x - e.rawX
                        dy = lp.y - e.rawY
                        sx = e.rawX
                        sy = e.rawY
                        moved = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (Math.hypot((e.rawX - sx).toDouble(), (e.rawY - sy).toDouble()) > dp(8))
                            moved = true
                        if (moved) {
                            lp.x = (e.rawX + dx).toInt()
                            lp.y = (e.rawY + dy).toInt()
                            Windows.wm.updateViewLayout(v, lp)
                        }
                    }
                    MotionEvent.ACTION_UP ->
                        if (moved) {
                            c.set("x", lp.x)
                            c.set("y", lp.y)
                        } else if (saved) {
                            Recorder.open()
                            close(0)
                        } else Work.io { Recorder.toggle() }
                }
                true
            }
            Windows.wm.addView(v, lp)
            view = v
        }
        up.await(3, java.util.concurrent.TimeUnit.SECONDS)
    }

    fun redraw() = Work.ui {
        val v = view ?: return@ui
        val g =
            try {
                v.holder.lockHardwareCanvas()
            } catch (_: Exception) {
                null
            } ?: return@ui
        try {
            paint(g)
        } finally {
            v.holder.unlockCanvasAndPost(g)
        }
    }

    private fun paint(g: Canvas) {
        g.drawColor(0, PorterDuff.Mode.CLEAR)
        val h = high.toFloat()
        val w = wide.toFloat()
        p.color = Color.rgb(22, 22, 26)
        g.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
        p.typeface = Fonts.of(700)
        p.textSize = dpf(18)
        p.fontFeatureSettings = "tnum"
        val live = Recorder.since != 0L
        val secs = if (live) (System.currentTimeMillis() - Recorder.since) / 1000 else 0
        val text =
            if (saved) "Saved"
            else if (Recorder.wait > 0) "In ${Recorder.wait}"
            else if (live) "%d:%02d".format(secs / 60, secs % 60) else "Saving"
        p.color =
            if (saved) Color.rgb(120, 230, 150)
            else if (live && secs % 2 == 0L) Color.rgb(255, 70, 70) else Color.rgb(140, 60, 60)
        g.drawCircle(dpf(24), h / 2, dpf(7), p)
        p.color = Color.WHITE
        g.drawText(text, dpf(40), h / 2 + dpf(6.5f), p)
        p.color = Color.argb(60, 255, 255, 255)
        g.drawCircle(w - h / 2, h / 2, dpf(16), p)
        p.color = Color.WHITE
        val x = w - h / 2
        val r = dpf(6)
        if (saved) {
            val a =
                android.graphics.Path().apply {
                    moveTo(x - r * .7f, h / 2 - r)
                    lineTo(x + r, h / 2)
                    lineTo(x - r * .7f, h / 2 + r)
                    close()
                }
            g.drawPath(a, p)
        } else g.drawRoundRect(x - r, h / 2 - r, x + r, h / 2 + r, dpf(2), dpf(2), p)
    }

    /** After [ms] more, when there is something left to tap. */
    fun close(ms: Long): Unit = Work.ui {
        val v = view ?: return@ui
        if (ms > 0) {
            saved = true
            redraw()
            v.postDelayed({ close(0) }, ms)
            return@ui
        }
        view = null
        v.removeCallbacks(tick)
        try {
            Windows.wm.removeView(v)
        } catch (_: RuntimeException) {}
    }
}

fun Page.screenRecorder() {
    val phone =
        PhoneArt(a, c) { g, w, h, p ->
            article(g, w, h, p, c.soft, 9)
            val top = h * .055f
            val nav = h * .05f
            p.color = fade(c.ink, .75f)
            g.drawRoundRect(w * .07f, top * .35f, w * .2f, top * .7f, 9f, 9f, p)
            g.drawRoundRect(w * .8f, top * .35f, w * .93f, top * .7f, 9f, 9f, p)
            g.drawRoundRect(w * .35f, h - nav * .6f, w * .65f, h - nav * .4f, 9f, 9f, p)
            val y0 = if (cfg.flag("notop", false)) top else 0f
            val y1 = h - if (cfg.flag("nonav", false)) nav else 0f
            p.color = fade(c.bg, .8f)
            if (y0 > 0) g.drawRect(0f, 0f, w, y0, p)
            if (y1 < h) g.drawRect(0f, y1, w, h, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = w * .035f
            p.color = Color.rgb(235, 64, 64)
            g.drawRect(
                p.strokeWidth / 2,
                y0 + p.strokeWidth / 2,
                w - p.strokeWidth / 2,
                y1 - p.strokeWidth / 2,
                p,
            )
            p.style = Paint.Style.FILL
        }
    hero(phone, 200)
    live { phone.invalidate() }
    val time =
        a.text("", 48, 800, c.main).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            fontFeatureSettings = "tnum"
        }
    val tick =
        object : Runnable {
            override fun run() {
                val s =
                    if (Recorder.since != 0L) (System.currentTimeMillis() - Recorder.since) / 1000
                    else 0
                time.text =
                    if (Recorder.wait > 0) "In ${Recorder.wait}"
                    else "%d:%02d".format(s / 60, s % 60)
                time.postDelayed(this, 500)
            }
        }
    card(18) { addView(time, LinearLayout.LayoutParams(FILL, WRAP)) }
    tick.run()
    closing += { time.removeCallbacks(tick) }
    val b =
        button("Record", R.drawable.ic_videocam, Screen.Style.MAIN) {
            val m = tool.need.missing()
            if (m != null) return@button ToolActions.needSheet(a, tool, m)
            io { Bus.report(Recorder.toggle()) }
        }
    live { b.text = if (Recorder.on) "Stop" else "Record" }
    flag("Cut the status bar away", null, "notop", false)
    flag("Cut the navigation bar away", null, "nonav", false)
    flag(
        "Tidy status bar",
        "Full battery and no notifications, like Clean status bar.",
        "tidy",
        false,
    )
    flag("Floating control", "Shows the time and stops it. It isn't in the clip.", "pill", true)
    flag("Show touches", null, "touches", false)
    flag("Count down first", null, "wait", true)
    chips(
        "Longest",
        listOf(15 to "15 s", 60 to "1 min", 180 to "3 min", 600 to "10 min", 3600 to "1 h"),
        { cfg.int("seconds", 60) },
    ) {
        save("seconds", it)
    }
    knob("Quality", "mbit", 2, 60, 12, 2) { "$it Mbit" }
    chips("Size", listOf(100 to "Full", 75 to "75%", 50 to "Half"), { cfg.int("size", 100) }) {
        save("size", it)
    }
    if (!Sys.canDraw) note("The floating control needs \"Draw over apps\" in Access.")
    val old = words("", 14).apply { visibility = android.view.View.GONE }
    if (Shell.ready)
        Work.load({ Recorder.long }) {
            if (!it) {
                old.text = "This Android version stops at 3 minutes."
                old.visibility = android.view.View.VISIBLE
            }
        }
    note("There's no sound. Clips land in Movies, Android Toolbox.")
    how(
        "Android's recorder for developers. Cutting the bars away changes only the header of the clip, so it takes a moment and loses no quality.",
        "screenrecord --bit-rate 12000000 /sdcard/Movies/clip.mp4",
    )
}
