package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

// More pages of the Tricks group.

/**
 * Tells every app that the phone is somewhere else. Android asks again and again, so it's repeated
 * while on.
 */
object FakePlace {
    val spots =
        listOf(
            "35.6595,139.7005" to "Tokyo",
            "48.8584,2.2945" to "Paris",
            "-22.9519,-43.2105" to "Rio",
            "40.7580,-73.9855" to "New York",
            "-54.8019,-68.3030" to "Ushuaia",
            "64.1466,-21.9426" to "Reykjavik",
            "-90,0" to "South Pole",
        )
    private val kinds = listOf("gps", "network", "fused")
    private var on = false
    private val again =
        object : Runnable {
            override fun run() {
                if (on) {
                    Work.io { if (on) tell() }
                    Work.main.postDelayed(this, 5000)
                }
            }
        }

    fun spot(c: Cfg): Pair<Double, Double>? =
        c.str("at", spots[0].first)
            .split(',')
            .mapNotNull { it.trim().toDoubleOrNull() }
            .takeIf { it.size == 2 && it[0] in -90.0..90.0 && it[1] in -180.0..180.0 }
            ?.let { it[0] to it[1] }

    fun set(want: Boolean): Res {
        if (!want) {
            if (on || Ledger.has("place")) {
                on = false
                Work.main.removeCallbacks(again)
                return Ledger.restoreTool("place")
            }
            return Res.OK
        }
        if (spot(Cfg("place")) == null)
            return Res.fail("Those aren't coordinates. Write them like 48.85, 2.29")
        val r =
            Ledger.run(
                "place",
                "place/mock",
                "Fake place",
                "cmd appops set com.android.shell android:mock_location allow; " +
                    kinds.joinToString("; ") {
                        "cmd location providers add-test-provider $it 2>/dev/null; cmd location providers set-test-provider-enabled $it true 2>/dev/null"
                    } +
                    "; true",
                listOf(
                    kinds.joinToString("; ") {
                        "cmd location providers remove-test-provider $it 2>/dev/null"
                    } + "; cmd appops set com.android.shell android:mock_location default"
                ),
                untilReboot = true,
            )
        if (!r.ok) return r
        val t = tell()
        if (!t.ok) {
            Ledger.restoreTool("place")
            return t
        }
        on = true
        Work.main.removeCallbacks(again)
        Work.main.postDelayed(again, 5000)
        return Res.OK
    }

    private fun tell(): Res {
        val c = Cfg("place")
        var (x, y) = spot(c) ?: return Res.fail("Those aren't coordinates.")
        if (c.flag("walk", false)) {
            // A slow circle, about 30 meters wide.
            val a = System.currentTimeMillis() / 60_000.0 * Math.PI
            x = (x + Math.cos(a) * .00014).coerceIn(-90.0, 90.0)
            y += Math.sin(a) * .00014
        }
        val at = "%.6f,%.6f".format(java.util.Locale.ROOT, x, y)
        val r =
            Shell.run(
                kinds.joinToString("; ") {
                    "cmd location providers set-test-provider-location $it --location $at --accuracy ${c.int("accuracy", 8)}" +
                        if (it == "gps") "" else " 2>/dev/null"
                }
            )
        return if (
            Regex("Exception|Error").containsMatchIn(r.text.lines().take(3).joinToString(" "))
        )
            Res.fail("Android refused: ${r.reason}")
        else Res.OK
    }
}

fun Page.fakePlace() {
    chips("Go to", FakePlace.spots, { cfg.str("at", FakePlace.spots[0].first) }) { save("at", it) }
    val f = a.field("Latitude, longitude", cfg.str("at", FakePlace.spots[0].first)) {}
    add(f, 14)
    live { if (!f.isFocused) f.setText(cfg.str("at", FakePlace.spots[0].first)) }
    button("Go there") {
        val v = f.text.toString()
        if (FakePlace.spot(Cfg("place_test").also { it.set("at", v) }) == null)
            a.say("Write it like 48.85, 2.29")
        else {
            save("at", v.trim())
            a.say("Saved")
        }
    }
    flag("Walk in a small circle", null, "walk", false)
    knob("Accuracy", "accuracy", 3, 100, 8, 1) { "$it m" }
    note(
        "Location has to be on in the phone. Apps can see that the place is made up if they ask, and some games and banks do.",
        R.drawable.ic_warning,
    )
    how(
        "Android has test providers for app developers. This fills them in for you.",
        "cmd location providers add-test-provider gps",
        "cmd location providers set-test-provider-location gps --location 48.8584,2.2945",
    )
}

fun Page.timeZone() {
    val zones =
        listOf(
            "America/Sao_Paulo" to "São Paulo",
            "America/New_York" to "New York",
            "Europe/London" to "London",
            "Europe/Paris" to "Paris",
            "Africa/Cairo" to "Cairo",
            "Asia/Tokyo" to "Tokyo",
            "Australia/Sydney" to "Sydney",
            "UTC" to "UTC",
        )
    chips("Live in", zones, { cfg.str("zone", "Asia/Tokyo") }) { save("zone", it) }
    val f =
        a.field(
            "Another one, like Asia/Kolkata",
            cfg.str("zone", "").takeIf { z -> zones.none { it.first == z } } ?: "",
        ) {}
    add(f, 14)
    button("Use this one") {
        val z = f.text.toString().trim()
        if (z in java.util.TimeZone.getAvailableIDs()) save("zone", z)
        else a.say("Android doesn't know that one. It's Continent/City, in English.")
    }
    val clock =
        a.text("", 40, 800, c.main).apply {
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
        }
    card(18) { addView(clock, LinearLayout.LayoutParams(FILL, WRAP)) }
    live {
        clock.text =
            java.text
                .SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
                .apply { timeZone = java.util.TimeZone.getTimeZone(cfg.str("zone", "Asia/Tokyo")) }
                .format(java.util.Date())
    }
    note(
        "Moves every clock on the phone. Alarms ring in the new zone, so turn it off before you sleep.",
        R.drawable.ic_warning,
    )
    how(
        "It turns off the automatic zone and sets another.",
        "settings put global auto_time_zone 0",
        "cmd alarm set-timezone Asia/Tokyo",
    )
}

fun Page.typeForMe() {
    val f = a.field("Text to type", cfg.str("text", "")) {}
    f.maxLines = 8
    with(a) { f.manyLines(8) }
    add(f, 18)
    pick("How", "how", "keys", listOf("keys" to "Key by key", "paste" to "Paste"))
    chips("Start after", listOf(3 to "3 s", 5 to "5 s", 10 to "10 s"), { cfg.int("wait", 5) }) {
        save("wait", it)
    }
    flag("Press Enter at the end", null, "enter", false)
    button("Type it", R.drawable.ic_keyboard, Screen.Style.MAIN) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        val s = f.text.toString()
        if (s.isEmpty()) return@button a.say("Write something first.")
        val keys = cfg.str("how", "keys") == "keys"
        if (keys && s.any { it.code !in 32..126 && it != '\n' })
            return@button a.say(
                "Key by key only knows plain English letters. Use Paste for the rest."
            )
        if (!keys)
            a.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("Android Toolbox", s))
        a.say("Tap the box where it should go. ${cfg.int("wait", 5)} seconds.")
        val enter = cfg.flag("enter", false)
        Work.slow {
            Thread.sleep(cfg.int("wait", 5) * 1000L)
            val r =
                Shell.run(
                    (if (keys) TypeKeys.commands(s) else "input keyevent 279") +
                        if (enter) "; input keyevent 66" else "",
                    60_000,
                )
            if (r.refused) Bus.say("Android refused: ${r.reason}")
        }
    }
    note(
        "For boxes that block pasting, or TV and console apps on this phone. The text isn't saved."
    )
    how("It presses keys, like a keyboard on a cable.", "input text hello")
}

object TypeKeys {
    /** `input text` has its own ideas about spaces and percent signs. */
    fun commands(s: String): String =
        s.split('\n').joinToString("; input keyevent 66; ") { line ->
            line.chunked(80).joinToString("; ") { part ->
                "input text " + q(part.replace("%s", "%%ss").replace(" ", "%s"))
            }
        }
}

/** Taps one spot again and again. A target shows where, and a pill starts and stops it. */
@SuppressLint("StaticFieldLeak", "ClickableViewAccessibility")
object Tapper {
    private var target: View? = null
    private var pill: TextView? = null
    @Volatile private var going = false
    private var count = 0

    fun set(on: Boolean): Res {
        if (on && !Sys.canDraw) return Res.fail("Allow drawing over apps in Access first.")
        if (on && target != null) {
            onUi { paint() }
            return Res.OK
        }
        going = false
        onUi {
            listOfNotNull(target, pill).forEach { Windows.wm.removeView(it) }
            target = null
            pill = null
            if (on) show()
        }
        return Res.OK
    }

    private fun lp(w: Int, h: Int, x: Int, y: Int) =
        Windows.params(w, h).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

    private fun drag(v: View, p: WindowManager.LayoutParams, tap: () -> Unit, moved: () -> Unit) {
        var dx = 0f
        var dy = 0f
        var far = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = p.x - e.rawX
                    dy = p.y - e.rawY
                    far = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val nx = (e.rawX + dx).toInt()
                    val ny = (e.rawY + dy).toInt()
                    if (Math.abs(nx - p.x) + Math.abs(ny - p.y) > dp(6)) far = true
                    if (far) {
                        p.x = nx
                        p.y = ny
                        Windows.wm.updateViewLayout(v, p)
                    }
                }
                MotionEvent.ACTION_UP -> if (far) moved() else tap()
            }
            true
        }
    }

    private fun show() {
        val c = Cfg("tapper")
        val s = ScreenLook.size()
        val size = dp(64)
        val t =
            object : View(app) {
                private val p =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = dpf(3)
                    }

                override fun onDraw(g: Canvas) {
                    val m = width / 2f
                    p.color = Color.argb(200, 0, 0, 0)
                    p.strokeWidth = dpf(6)
                    g.drawCircle(m, m, m - dpf(6), p)
                    p.color = if (going) Color.rgb(255, 90, 70) else Color.WHITE
                    p.strokeWidth = dpf(3)
                    g.drawCircle(m, m, m - dpf(6), p)
                    g.drawLine(m - dpf(8), m, m + dpf(8), m, p)
                    g.drawLine(m, m - dpf(8), m, m + dpf(8), p)
                }
            }
        val tp = lp(size, size, c.int("x", s.x / 2 - size / 2), c.int("y", s.y / 2 - size / 2))
        drag(
            t,
            tp,
            {},
            {
                c.set("x", tp.x)
                c.set("y", tp.y)
            },
        )
        Windows.wm.addView(t, tp)
        target = t
        val b =
            TextView(app).apply {
                typeface = Fonts.of(700)
                textSize = 16f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(10), dp(18), dp(10))
                background = round(Color.argb(225, 25, 25, 28), 99)
            }
        val bp = lp(-2, -2, c.int("px", dp(16)), c.int("py", dp(90)))
        drag(
            b,
            bp,
            { if (going) stop() else go() },
            {
                c.set("px", bp.x)
                c.set("py", bp.y)
            },
        )
        Windows.wm.addView(b, bp)
        pill = b
        paint()
    }

    private fun paint() {
        pill?.text = if (going) "Stop, $count" else "Tap here to start"
        target?.invalidate()
    }

    private fun touchable(on: Boolean) = target?.let { v ->
        val p = v.layoutParams as WindowManager.LayoutParams
        // While it works, its own taps have to fall through the target.
        p.flags =
            if (on) p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        p.alpha = if (on) 1f else .7f
        Windows.wm.updateViewLayout(v, p)
    }

    private fun stop() {
        going = false
        touchable(true)
        paint()
    }

    private fun go() {
        if (!Shell.ready) return Bus.say(Shell.needText())
        val c = Cfg("tapper")
        going = true
        count = 0
        touchable(false)
        paint()
        val place = IntArray(2).also { target?.getLocationOnScreen(it) }
        val x = place[0] + dp(32)
        val y = place[1] + dp(32)
        val every = c.int("every", 500)
        val limit = c.int("times", 0)
        Thread {
            while (going) {
                val from = android.os.SystemClock.uptimeMillis()
                val many = if (every >= 400) 1 else 4
                val one =
                    if (c.int("hold", 0) > 0) "input swipe $x $y $x $y ${c.int("hold", 0)}"
                    else "input tap $x $y"
                val r = Shell.run(List(many) { one }.joinToString("; "))
                if (r.refused) {
                    Bus.say("Android refused: ${r.reason}")
                    break
                }
                count += many
                Work.ui { paint() }
                if (limit in 1..count) break
                val rest = every * many - (android.os.SystemClock.uptimeMillis() - from)
                if (rest > 0) Thread.sleep(rest)
            }
            Work.ui { if (target != null) stop() else going = false }
        }
            .start()
    }
}

fun Page.autoTapper() {
    slider(
        "Tap every",
        100,
        5000,
        cfg.int("every", 500),
        100,
        { if (it < 1000) "$it ms" else "${(it / 1000f).trim()} s" },
    ) { v, _ ->
        save("every", v)
    }
    knob("Hold each tap", "hold", 0, 2000, 0, 100) { if (it == 0) "Short tap" else "$it ms" }
    chips(
        "Stop after",
        listOf(0 to "Never", 10 to "10", 50 to "50", 100 to "100", 1000 to "1000"),
        { cfg.int("times", 0) },
    ) {
        save("times", it)
    }
    note(
        "Turn it on, drag the target where you want the taps, then use the black pill to start and stop."
    )
    note("Online games can ban you for this.", R.drawable.ic_warning)
    how("Shizuku presses the screen for you.", "input tap 540 1200")
}

fun Page.logs() {
    val out =
        a.text("", 12, 400).mono().apply {
            textSize = 12f
            setTextIsSelectable(true)
        }
    var app1: String? = null
    var going = true
    var query = ""
    closing += { going = false }
    val state = words("", 14)
    val box = a.column {
        background = round(c.card, 20)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(out)
    }
    val levels = mapOf("all" to "*:V", "warn" to "*:W", "error" to "*:E")
    fun load() {
        if (!going) return
        if (waits(state, box)) return
        val kind = cfg.str("kind", "warn")
        val uid = app1?.let { p ->
            try {
                a.packageManager.getApplicationInfo(p, 0).uid
            } catch (_: Exception) {
                null
            }
        }
        val cmd =
            "logcat -d -v time" +
                (if (kind == "crash") " -b crash" else "") +
                (uid?.let { " --uid=$it" } ?: "") +
                " " +
                (levels[kind] ?: "*:V") +
                (if (query.isEmpty()) "" else " | grep -iF ${q(query)}") +
                " | tail -n 160"
        Work.load({ Shell.run(cmd).out }) { t ->
            if (!going) return@load
            val body = t.lines().filter { !it.startsWith("---------") }.joinToString("\n").trim()
            if (!out.hasSelection())
                out.text = body.ifEmpty {
                    if (kind == "crash") "No crashes. Nice." else "Nothing here yet."
                }
            state.text = (app1?.let { Apps.label(it) } ?: "Every app") + ", newest at the bottom"
            out.postDelayed({ load() }, 2500)
        }
    }
    pick(
        "Show",
        "kind",
        "warn",
        listOf(
            "all" to "Everything",
            "warn" to "Warnings",
            "error" to "Errors",
            "crash" to "Crashes",
        ),
    )
    val f = a.field("Only lines with") { query = it.trim() }
    f.addTextChangedListener(
        object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun afterTextChanged(s: android.text.Editable) {
                query = s.toString().trim()
            }
        }
    )
    add(f, 14)
    buttons(
        "Pick an app" to { pickApps("Whose log?", false) { app1 = it.firstOrNull() } },
        "Every app" to { app1 = null },
        "Copy" to { copyText(out.text.toString()) },
        "Share" to
            {
                a.open(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, out.text.toString()),
                        null,
                    )
                )
            },
    )
    add(box, 14)
    load()
    note("Logs can hold names and addresses. Read them before you share.", R.drawable.ic_warning)
}

fun Page.phoneFacts() {
    fun prop(k: String) =
        try {
            Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
                .invoke(null, k) as String
        } catch (_: Exception) {
            ""
        }
    val one = card(18) { addView(a.text("Phone", 17, 700)) }
    fact(one, "Model", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}")
    fact(one, "Code name", Build.DEVICE)
    fact(
        one,
        "Chip",
        (if (Build.VERSION.SDK_INT >= 31) listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
            else emptyList())
            .filter { it != Build.UNKNOWN }
            .joinToString(" ")
            .ifEmpty { Build.HARDWARE },
    )
    fact(one, "Processor type", Build.SUPPORTED_ABIS.joinToString(", "))
    val mi =
        android.app.ActivityManager.MemoryInfo().also {
            a.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it)
        }
    fact(one, "Memory", "%.1f GB".format(mi.totalMem / 1e9))
    val st = android.os.StatFs(Environment.getDataDirectory().path)
    fact(
        one,
        "Storage free",
        "%.0f of %.0f GB".format(st.availableBytes / 1e9, st.totalBytes / 1e9),
    )
    fact(
        one,
        "Turned on",
        java.text.DateFormat.getDateTimeInstance(
                java.text.DateFormat.SHORT,
                java.text.DateFormat.SHORT,
            )
            .format(System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()),
    )
    val two = card { addView(a.text("System", 17, 700)) }
    fact(two, "Android", "${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})")
    if (isSamsung)
        prop("ro.build.version.oneui").toIntOrNull()?.let {
            fact(two, "One UI", "${it / 10000}.${it / 100 % 100}")
        }
    fact(two, "Security patch", Build.VERSION.SECURITY_PATCH)
    fact(two, "Build", Build.DISPLAY)
    fact(two, "Kernel", System.getProperty("os.version").orEmpty().substringBefore('-'))
    prop("ro.boot.verifiedbootstate")
        .takeIf { it.isNotEmpty() }
        ?.let {
            fact(
                two,
                "Boot check",
                mapOf(
                    "green" to "Original software",
                    "yellow" to "Custom key",
                    "orange" to "Unlocked",
                    "red" to "Failed",
                )[it] ?: it,
            )
        }
    fact(
        two,
        "Two system slots",
        if (prop("ro.boot.slot_suffix").isEmpty()) "No"
        else "Yes, on ${prop("ro.boot.slot_suffix").removePrefix("_").uppercase()}",
    )
    val three = card { addView(a.text("Screen", 17, 700)) }
    val s = SizeInfo.real()
    val d = ScreenLook.screen
    fact(three, "Pixels", "${s.x} x ${s.y}")
    fact(
        three,
        "Speeds",
        d.supportedModes.map { Math.round(it.refreshRate) }.distinct().sorted().joinToString(", ") +
            " Hz",
    )
    @Suppress("DEPRECATION")
    fact(
        three,
        "HDR",
        d.hdrCapabilities
            ?.supportedHdrTypes
            ?.map {
                mapOf(1 to "Dolby Vision", 2 to "HDR10", 3 to "HLG", 4 to "HDR10+")[it] ?: "$it"
            }
            ?.joinToString(", ")
            ?.ifEmpty { null } ?: "No",
    )
    fact(three, "Wide colors", if (d.isWideColorGamut) "Yes" else "No")
    val four = card { addView(a.text("Graphics and video", 17, 700)) }
    if (Shell.ready)
        Work.load({
            Shell.run("dumpsys SurfaceFlinger | grep -m1 'GLES:'")
                .out
                .substringAfter("GLES:")
                .trim()
        }) { g ->
            if (g.isNotEmpty())
                g.split(", ").let { fact(four, "Graphics chip", it.getOrNull(1) ?: g) }
        }
    try {
        val drm = android.media.MediaDrm(java.util.UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L))
        fact(
            four,
            "Widevine",
            drm.getPropertyString("securityLevel").let {
                if (it == "L1") "L1, films in full quality" else "$it, films in low quality"
            },
        )
        drm.close()
    } catch (_: Exception) {
        fact(four, "Widevine", "None")
    }
    button("Copy all of it", R.drawable.ic_content_copy) {
        val text = StringBuilder()
        for (k in listOf(one, two, three, four)) for (i in 1 until k.childCount) (k.getChildAt(i)
                as? LinearLayout)
            ?.let {
                text.append(
                    "${(it.getChildAt(0) as TextView).text}: ${(it.getChildAt(1) as TextView).text}\n"
                )
            }
        copyText(text.toString())
    }
    note("No serial numbers here, so it's safe to paste into a bug report.")
}

fun Page.codecs() {
    val names =
        listOf(
            "video/av01" to "AV1",
            "video/x-vnd.on2.vp9" to "VP9",
            "video/hevc" to "H.265",
            "video/avc" to "H.264",
            "video/dolby-vision" to "Dolby Vision",
            "video/x-vnd.on2.vp8" to "VP8",
            "video/vvc" to "H.266",
            "video/apv" to "APV",
            "audio/opus" to "Opus",
            "audio/mp4a-latm" to "AAC",
            "audio/flac" to "FLAC",
            "audio/ac3" to "Dolby Digital",
            "audio/eac3" to "Dolby Digital Plus",
            "audio/ac4" to "Dolby AC-4",
        )
    val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isAlias }
    fun best(mime: String, enc: Boolean): MediaCodecInfo? =
        all.filter { it.isEncoder == enc && it.supportedTypes.any { t -> t.equals(mime, true) } }
            .minByOrNull { if (it.isHardwareAccelerated) 0 else 1 }
    for ((title, kind) in listOf("Video" to "video/", "Sound" to "audio/")) {
        val box = card(if (kind == "video/") 18 else 14) { addView(a.text(title, 17, 700)) }
        for ((mime, name) in names.filter { it.first.startsWith(kind) }) {
            val play = best(mime, false)
            val rec = best(mime, true)
            fun word(i: MediaCodecInfo?) =
                if (i == null) "no"
                else if (kind == "audio/") "yes"
                else if (i.isHardwareAccelerated) "by the chip" else "by the processor"
            val top = play?.let { i ->
                try {
                    i.getCapabilitiesForType(mime).videoCapabilities?.let { v ->
                        maxOf(v.supportedWidths.upper, v.supportedHeights.upper)
                    }
                } catch (_: Exception) {
                    null
                }
            }
            box.wide(
                a.row {
                    minimumHeight = dp(48)
                    addView(
                        a.column {
                            addView(a.text(name, 16, 600))
                            addView(
                                a.text(
                                    "Plays: ${word(play)}" +
                                        (if (top != null) ", up to ${top}px" else "") +
                                        ". Records: ${word(rec)}",
                                    14,
                                    400,
                                    c.soft,
                                )
                            )
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f),
                    )
                    addView(
                        a.icon(
                            if (play == null) R.drawable.ic_close else R.drawable.ic_check,
                            if (play == null) c.soft else c.main,
                        )
                    )
                },
                4,
            )
        }
    }
    note(
        "\"By the chip\" is smooth and cool. \"By the processor\" works too, but eats battery. If AV1 is by the processor, video apps are better off with VP9."
    )
}

/** A line that moves from right to left. */
class GraphView(c: Context, private val colors: IntArray) : View(c) {
    private val rows = ArrayDeque<FloatArray>()
    private val p =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpf(2.5f)
            strokeJoin = Paint.Join.ROUND
        }
    private val path = android.graphics.Path()

    fun push(v: FloatArray) {
        rows.addLast(v)
        while (rows.size > 120) rows.removeFirst()
        invalidate()
    }

    override fun onDraw(g: Canvas) {
        if (rows.size < 2) return
        val n = minOf(colors.size, rows.last().size)
        val lo = rows.minOf { r -> (0 until n).minOf { r[it] } }
        val hi =
            rows
                .maxOf { r -> (0 until n).maxOf { r[it] } }
                .let { if (it - lo < .001f) lo + 1 else it }
        for (k in 0 until n) {
            path.rewind()
            rows.forEachIndexed { i, r ->
                val x = width * (i + 120f - rows.size) / 119f
                val y = height * (.94f - .88f * (r[k] - lo) / (hi - lo))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            p.color = colors[k]
            g.drawPath(path, p)
        }
    }
}

fun Page.sensors() {
    val sm = a.getSystemService(SensorManager::class.java)
    val all = sm.getSensorList(Sensor.TYPE_ALL).distinctBy { it.type to it.name }
    if (all.isEmpty()) return note("This phone reports no sensors.")
    val name = a.text("Pick a sensor below", 17, 700)
    val value =
        a.text("", 15, 500, c.soft).apply {
            fontFeatureSettings = "tnum"
            minLines = 2
        }
    val graph = GraphView(a, intArrayOf(c.main, c.warn, Color.rgb(90, 170, 90)))
    card(18) {
        addView(name)
        addView(value)
        wide(graph, 8)
        graph.layoutParams = graph.layoutParams.apply { height = dp(120) }
    }
    var ear: SensorEventListener? = null
    fun stop() {
        ear?.let { sm.unregisterListener(it) }
        ear = null
    }
    closing += { stop() }
    fun listen(s: Sensor) {
        stop()
        name.text = s.name
        value.text = "Waiting. Move the phone a little."
        ear =
            object : SensorEventListener {
                    private var last = 0L

                    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

                    override fun onSensorChanged(e: SensorEvent) {
                        if (e.timestamp - last < 45_000_000) return
                        last = e.timestamp
                        value.text =
                            e.values.take(4).joinToString("   ") { "%.2f".format(it) } +
                                "\nUses ${s.power} mA, made by ${s.vendor}"
                        graph.push(e.values.copyOf(minOf(3, e.values.size)))
                    }
                }
                .also { sm.registerListener(it, s, SensorManager.SENSOR_DELAY_UI) }
    }
    val kinds =
        mapOf(
            1 to "Movement",
            2 to "Magnet",
            4 to "Turning",
            5 to "Light",
            6 to "Air pressure",
            8 to "Nearness",
            9 to "Gravity",
            10 to "Movement without gravity",
            11 to "Rotation",
            13 to "Air temperature",
            12 to "Humidity",
            18 to "Step",
            19 to "Step counter",
        )
    links(
        all.filter { it.type in kinds }
            .distinctBy { it.type }
            .map { s -> Triple(kinds.getValue(s.type), null) { listen(s) } }
    )
    val rest = all.filter { it.type !in kinds }
    if (rest.isNotEmpty()) {
        head("Others")
        links(rest.take(30).map { s -> Triple(s.name, null) { listen(s) } })
    }
}

fun Page.bubbleLevel() {
    button("Open the level", R.drawable.ic_straighten, Screen.Style.MAIN, 20) { lab("level") }
    note(
        "Lay the phone flat for tables, or stand it on its side for pictures and shelves. Tap to set the zero, for phones that wobble on their camera bump."
    )
}

fun Page.metalFinder() {
    val sm = a.getSystemService(SensorManager::class.java)
    val s = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    if (s == null) {
        note("This phone has no compass, and this tool listens to it.", R.drawable.ic_warning)
        return
    }
    val big =
        a.text("0", 84, 800, c.main).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            fontFeatureSettings = "tnum"
        }
    val say = a.text("", 16, 500, c.soft).apply { gravity = Gravity.CENTER }
    val graph = GraphView(a, intArrayOf(c.main))
    card(18) {
        addView(big, LinearLayout.LayoutParams(FILL, WRAP))
        addView(say, LinearLayout.LayoutParams(FILL, WRAP))
        wide(graph, 10)
        graph.layoutParams = graph.layoutParams.apply { height = dp(110) }
    }
    val tone = Tone().apply { level = 0f }
    val ear =
        object : SensorEventListener {
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}

            override fun onSensorChanged(e: SensorEvent) {
                val v =
                    Math.sqrt(
                            (e.values[0] * e.values[0] +
                                    e.values[1] * e.values[1] +
                                    e.values[2] * e.values[2])
                                .toDouble()
                        )
                        .toFloat()
                big.text = "${v.toInt()}"
                say.text =
                    "microtesla. " +
                        if (v < 65) "Just the Earth"
                        else if (v < 120) "Something is close" else "Metal or a magnet right here"
                graph.push(floatArrayOf(v))
                tone.hz = 200 + v * 6
                tone.level = if (cfg.flag("beep", false) && v > 70) .2f else 0f
            }
        }
    sm.registerListener(ear, s, SensorManager.SENSOR_DELAY_UI)
    closing += {
        sm.unregisterListener(ear)
        tone.stop()
    }
    toggle("Sing when it finds something", null, { cfg.flag("beep", false) }) {
        cfg.set("beep", it)
        if (it) tone.start() else tone.stop()
    }
    if (cfg.flag("beep", false)) tone.start()
    note(
        "Finds screws and pipes with iron within a few centimeters. It can't see copper, gold or aluminum."
    )
}

fun Page.pinnedNote() {
    val f = a.field("Milk, 6 eggs, light bulbs", cfg.str("text", "")) {}
    with(a) {
        f.manyLines(
            10,
            android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
        )
    }
    add(f, 18)
    button("Pin it", R.drawable.ic_keep, Screen.Style.MAIN) {
        val s = f.text.toString().trim()
        if (s.isEmpty()) return@button a.say("Write something first.")
        cfg.set("text", s)
        val n = cfg.int("next", 100)
        cfg.set("next", n + 1)
        Notes.show(n, s.lines().first(), s.lines().drop(1).joinToString("\n"), stay = true)
        a.say("It's in your notifications")
    }
    button("Unpin all", R.drawable.ic_close, top = 10) {
        for (n in 100 until cfg.int("next", 100)) Notes.hide(n)
        cfg.set("next", 100)
    }
    if (
        Build.VERSION.SDK_INT >= 33 &&
            a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
    )
        button("Allow notifications", top = 10) {
            a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 3)
        }
    note(
        "Stays in the notification shade until you unpin it. On new Android versions you can also swipe it away."
    )
}

fun Page.restartMenu() {
    fun go(name: String, icon: Int, body: String, cmd: String) =
        button(name, icon) {
            val m = tool.need.missing()
            if (m != null) return@button ToolActions.needSheet(a, tool, m)
            a.confirm("$name?", body, "Yes", true) {
                io {
                    Bus.report(
                        Shell.run(cmd).let {
                            if (it.refused) Res.fail("Android refused: ${it.reason}") else Res.OK
                        }
                    )
                }
            }
        }
    go(
        "Restart",
        R.drawable.ic_restart_alt,
        "The phone turns off and on again.",
        "svc power reboot",
    )
    go(
        "Recovery",
        R.drawable.ic_build,
        "It restarts into the repair menu. Don't pick anything with \"wipe\" there. \"Reboot system now\" brings you back.",
        "svc power reboot recovery",
    )
    go(
        if (isSamsung) "Download mode" else "Bootloader",
        R.drawable.ic_download,
        "For installing system software from a computer. To leave, hold volume down and power for about 7 seconds.",
        "svc power reboot " + if (isSamsung) "download" else "bootloader",
    )
    go("Turn off", R.drawable.ic_power_settings_new, "The phone turns off.", "svc power shutdown")
    val home1 =
        a.packageManager
            .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            ?.activityInfo
            ?.packageName
    if (home1 != null)
        go(
            "Only the home screen",
            R.drawable.ic_home,
            "Closes the launcher and opens it fresh. Good when it lags.",
            "am force-stop ${q(home1)}",
        )
    note(
        "Shizuku stops when the phone restarts, so you'll have to start it again.",
        R.drawable.ic_warning,
    )
}

/** Switches of One UI. Each one only shows up when the phone has it, so nothing here is a guess. */
class SamsungSwitch(val table: String, val key: String, val name: String, val hint: String)

private val oneUi =
    listOf(
        SamsungSwitch(
            Sys.GLOBAL,
            "navigation_bar_gesture_hint",
            "Gesture line",
            "The little line at the bottom of the screen",
        ),
        SamsungSwitch(
            Sys.SYSTEM,
            "adaptive_fast_charging",
            "Fast charging",
            "Off is slower and cooler, good for the night",
        ),
        SamsungSwitch(
            Sys.SYSTEM,
            "super_fast_charging",
            "Super fast charging",
            "Off is slower and cooler",
        ),
        SamsungSwitch(
            Sys.SYSTEM,
            "wireless_fast_charging",
            "Fast wireless charging",
            "Off also quiets the pad's fan",
        ),
        SamsungSwitch(
            Sys.SYSTEM,
            "charging_info_always",
            "Charging info",
            "Shows the charge while the screen sleeps",
        ),
        SamsungSwitch(
            Sys.GLOBAL,
            "sem_enhanced_cpu_responsiveness",
            "Enhanced processing",
            "Faster and hungrier, for everything but games",
        ),
        SamsungSwitch(
            Sys.SYSTEM,
            "double_tab_to_wake_up",
            "Double tap to wake",
            "Tap the dark screen twice",
        ),
        SamsungSwitch(
            Sys.SYSTEM,
            "double_tap_to_sleep",
            "Double tap to sleep",
            "Tap an empty spot of the home screen twice",
        ),
        SamsungSwitch(
            Sys.SYSTEM,
            "lift_to_wake",
            "Lift to wake",
            "The screen turns on when you pick it up",
        ),
        SamsungSwitch(
            Sys.SYSTEM,
            "intelligent_sleep_mode",
            "Keep on while viewing",
            "The screen stays on while you look at it",
        ),
        SamsungSwitch(
            Sys.SYSTEM,
            "surface_palm_swipe",
            "Palm swipe",
            "Swipe with your hand for a screenshot",
        ),
        SamsungSwitch(
            Sys.SYSTEM,
            "csc_pref_camera_forced_shuttersound_key",
            "Camera shutter sound",
            "Off makes the camera silent on some phones",
        ),
        SamsungSwitch(Sys.SYSTEM, "aod_mode", "Always on display", "The clock on the dark screen"),
        SamsungSwitch(Sys.SYSTEM, "blue_light_filter", "Eye comfort", "Samsung's own warm screen"),
        SamsungSwitch(
            Sys.SYSTEM,
            "screen_off_memo",
            "Screen off memo",
            "Write on the dark screen with the pen",
        ),
        SamsungSwitch(Sys.SECURE, "edge_enable", "Edge panels", "The handle on the side"),
        SamsungSwitch(Sys.GLOBAL, "low_heat_mode", "Protect from heat", "Slows down sooner"),
        SamsungSwitch(Sys.SYSTEM, "remove_animations", "Fewer animations", "One UI's own switch"),
        SamsungSwitch(
            Sys.GLOBAL,
            "mobile_data_always_on",
            "Mobile data stays awake",
            "Off saves some battery on Wi-Fi",
        ),
        SamsungSwitch(
            Sys.GLOBAL,
            "adaptive_battery_management_enabled",
            "Adaptive battery",
            "Android learns which apps to hold back",
        ),
        SamsungSwitch(
            Sys.GLOBAL,
            "app_standby_enabled",
            "App standby",
            "Apps you don't open get less time",
        ),
        SamsungSwitch(
            Sys.SECURE,
            "assist_touch_gesture_enabled",
            "Assistant gesture",
            "Swipe from a corner for the assistant",
        ),
        SamsungSwitch(
            Sys.SECURE,
            "camera_gesture_enabled",
            "Power twice for the camera",
            "Off leaves the power button alone",
        ),
        SamsungSwitch(
            Sys.SECURE,
            "lock_screen_show_notifications",
            "Notifications on the lock screen",
            "Off keeps them private",
        ),
        SamsungSwitch(
            Sys.SECURE,
            "high_text_contrast_enabled",
            "High contrast text",
            "A dark or light edge around all text",
        ),
        SamsungSwitch(
            Sys.SECURE,
            "clipboard_show_access_notifications",
            "Clipboard warnings",
            "Tells you when an app reads what you copied",
        ),
    )

fun Page.hiddenSwitches() {
    val box = Stack(a, c)
    val state = a.text("Asking the phone...", 15, 400, c.soft)
    add(state, 18)
    add(box, 10)
    if (waits(state)) return
    Work.load({
        listOf(Sys.SYSTEM, Sys.SECURE, Sys.GLOBAL).associateWith { t ->
            Shell.run("settings list $t")
                .out
                .lines()
                .filter { '=' in it }
                .associate { it.substringBefore('=') to it.substringAfter('=') }
        }
    }) { all ->
        // Only plain on and off values. Anything else isn't a simple switch on this phone.
        val here = oneUi.filter { all.getValue(it.table)[it.key] in setOf("0", "1") }
        state.text =
            if (here.isEmpty()) "This phone has none of the ones I know."
            else "This phone has ${here.size} of the ones I know."
        for (s in here) {
            var now = all.getValue(s.table)[s.key] == "1"
            val sw =
                SwitchView(a, c, s.name) { on ->
                    now = on
                    io {
                        val r = Ledger.put("hidden", s.name, s.table, s.key, if (on) "1" else "0")
                        if (!r.ok) {
                            Bus.report(r)
                        }
                        Bus.changed()
                    }
                }
            sw.set(now)
            box.line(
                a.row {
                    minimumHeight = dp(64)
                    addView(
                        a.column {
                            addView(a.text(s.name, 17, 600))
                            addView(a.text(s.hint, 14, 400, c.soft))
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(14) },
                    )
                    addView(sw)
                    setOnClickListener { sw.performClick() }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            )
        }
    }
    note(
        "A few only wake up after you lock and unlock, or restart. Unplug everything puts them all back."
    )
    note("Missing one? Flip it in Settings and use What changed? to find its name.")
}

fun Page.overlays() {
    val state = a.text("Asking the phone...", 15, 400, c.soft)
    val list = Stack(a, c)
    var all: List<Triple<String, String, Boolean>> = emptyList()
    var query = ""
    fun show() {
        list.removeAllViews()
        val hits = all.filter {
            query.isEmpty() || query in it.second.lowercase() || query in it.first.lowercase()
        }
        state.text = "${hits.size} overlays" + if (hits.size > 60) ", first 60 shown" else ""
        for ((target, name, on) in hits.take(60)) list.line(
            a.row {
                minimumHeight = dp(64)
                addView(
                    a.column {
                        addView(
                            a.text(
                                name.substringAfterLast('.').replaceFirstChar { it.uppercase() },
                                16,
                                600,
                            )
                        )
                        addView(a.text(name, 13, 400, c.soft))
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(12) },
                )
                addView(
                    SwitchView(a, c, name) { v ->
                            io {
                                fun cmd(x: Boolean) =
                                    "cmd overlay ${if (x) "enable" else "disable"} --user 0 ${q(name)}"
                                val e = Ledger.all().firstOrNull { it.id == "overlay/$name" }
                                val r =
                                    if (e != null) Ledger.restore(e)
                                    else
                                        Ledger.run(
                                            "overlays",
                                            "overlay/$name",
                                            name.substringAfterLast('.'),
                                            cmd(v),
                                            listOf(cmd(!v)),
                                        )
                                if (!r.ok) Bus.report(r)
                                Bus.changed()
                            }
                        }
                        .apply { set(on) }
                )
            }
        )
    }
    val f = a.field("Search") {}
    f.addTextChangedListener(
        object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun afterTextChanged(s: android.text.Editable) {
                query = s.toString().trim().lowercase()
                show()
            }
        }
    )
    note(
        "These change how Android looks from the inside. Flip one at a time. If the screen turns strange, Unplug everything brings it back.",
        R.drawable.ic_warning,
    )
    add(f, 14)
    add(state, 14)
    add(list, 10)
    if (waits(state)) return
    Work.load({
        var target = ""
        Shell.run("cmd overlay list --user 0").out.lines().mapNotNull { l ->
            val t = l.trim()
            if (t.isEmpty()) null
            else if (!t.startsWith("[") && !t.startsWith("---")) {
                target = t
                null
            } else if (t.startsWith("[x]") || t.startsWith("[ ]"))
                Triple(target, t.drop(3).trim(), t[1] == 'x')
            else null
        }
    }) {
        all = it
        show()
    }
    how(
        "Overlays are small packages that swap colors, sizes and shapes inside other apps. Look for \"cutout\" to play with fake camera holes.",
        "cmd overlay list",
        "cmd overlay enable --user 0 com.example.overlay",
    )
}

/** Darkens everything but one band, so the eyes stay on the line. */
@SuppressLint("StaticFieldLeak", "ClickableViewAccessibility")
object Guide {
    private val views = ArrayList<View>()

    fun set(on: Boolean): Res {
        if (on && !Sys.canDraw) return Res.fail("Allow drawing over apps in Access first.")
        onUi {
            views.forEach { Windows.wm.removeView(it) }
            views.clear()
            if (on) show()
        }
        return Res.OK
    }

    private fun show() {
        val c = Cfg("guide")
        val s = ScreenLook.size()
        val h = dp(c.int("height", 90))
        var y = c.int("y", s.y / 3).coerceIn(0, s.y - h)
        val shade = Color.argb(minOf(c.int("dark", 60) / 100f, Windows.maxSeeThrough()), 0f, 0f, 0f)
        fun strip(top: Int, height: Int) =
            Windows.params(-1, maxOf(1, height)).apply {
                gravity = Gravity.TOP
                this.y = top
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
        val above = View(app).apply { setBackgroundColor(shade) }
        val below = View(app).apply { setBackgroundColor(shade) }
        val pa = strip(0, y)
        val pb = strip(y + h, s.y - y - h)
        val grip =
            View(app).apply {
                background = round(Color.argb(230, 255, 190, 90), 99)
                contentDescription = "Move the reading line"
            }
        val pg =
            Windows.params(dp(28), dp(56)).apply {
                gravity = Gravity.TOP or Gravity.END
                this.y = y + h / 2 - dp(28)
            }
        var from = 0f
        var was = 0
        grip.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    from = e.rawY
                    was = y
                }
                MotionEvent.ACTION_MOVE -> {
                    y = (was + (e.rawY - from).toInt()).coerceIn(0, s.y - h)
                    pa.height = maxOf(1, y)
                    pb.y = y + h
                    pb.height = maxOf(1, s.y - y - h)
                    pg.y = y + h / 2 - dp(28)
                    Windows.wm.updateViewLayout(above, pa)
                    Windows.wm.updateViewLayout(below, pb)
                    Windows.wm.updateViewLayout(grip, pg)
                }
                MotionEvent.ACTION_UP -> c.set("y", y)
            }
            true
        }
        for ((v, p) in listOf(above to pa, below to pb, grip to pg)) {
            Windows.wm.addView(v, p)
            views += v
        }
    }
}

fun Page.readingLine() {
    val phone =
        PhoneArt(a, c) { g, w, h, p ->
            article(g, w, h, p, c.soft, 13)
            val band = h * cfg.int("height", 90) / 780f
            p.color = fade(Color.BLACK, cfg.int("dark", 60) / 100f)
            g.drawRect(0f, 0f, w, h * .42f - band / 2, p)
            g.drawRect(0f, h * .42f + band / 2, w, h, p)
        }
    hero(phone, 190)
    live { phone.invalidate() }
    knob("Height", "height", 40, 260, 90, 10) { "$it dp" }
    knob("How dark the rest gets", "dark", 20, 80, 60, 5)
    note(
        "Drag the orange grip to move it. Touches still reach the app below. Good for long articles, and for eyes that jump between lines."
    )
}

/** Everything the app remembers, as one file. */
object Backup {
    /** What is on right now, and what was learned about this one phone, stays here. */
    private fun mine(k: String) =
        k in
            setOf(
                "held",
                "held_boot",
                "rules_live",
                "mode_before",
                "mode",
                "unsure",
                "outlet_off",
                "outlet_wait",
                "trouble",
                "filter_check",
                "filter_hidden",
                "filter_area",
                "filter_copy",
                "filter_display",
                "filter_root",
            ) || k.startsWith("slot_")

    fun make(): String {
        val o = JSONObject().put("app", "Android Toolbox").put("version", BuildInfo.CODE)
        val h = JSONObject()
        for ((k, v) in home.all) if (!mine(k))
            h.put(k, if (v is Set<*>) JSONObject().put("set", JSONArray(v)) else v)
        val t = JSONObject()
        for (id in Toolbox.tools.map { it.id }) Cfg(id)
            .snapshot()
            .filterKeys { it !in setOf("text", "last", "before", "on") }
            .takeIf { it.isNotEmpty() }
            ?.let { t.put(id, JSONObject(it)) }
        return o.put("home", h).put("tools", t).toString(1)
    }

    fun load(s: String): Res {
        val o =
            try {
                JSONObject(s)
            } catch (_: org.json.JSONException) {
                return Res.fail("That isn't an Android Toolbox file.")
            }
        if (o.optString("app") != "Android Toolbox")
            return Res.fail("That isn't an Android Toolbox file.")
        val e = home.edit()
        val h = o.optJSONObject("home") ?: JSONObject()
        for (k in h.keys()) if (!mine(k))
            when (val v = h.get(k)) {
                is JSONObject ->
                    v.optJSONArray("set")?.let { a ->
                        e.putStringSet(k, List(a.length()) { a.getString(it) }.toSet())
                    }
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                is String -> e.putString(k, v)
            }
        e.commit()
        val t = o.optJSONObject("tools") ?: JSONObject()
        var n = 0
        for (id in t.keys()) if (Toolbox.of(id) != null && !(id in Held.firm && Held.isOn(id))) {
            n++
            val c = t.optJSONObject(id) ?: JSONObject()
            Cfg(id).load(c.keys().asSequence().associateWith { c.getString(it) })
        }
        return Res(true, "Loaded the options of $n ${if (n == 1) "tool" else "tools"}")
    }
}

fun Page.saveSetup() {
    button("Save to a file", R.drawable.ic_save, Screen.Style.MAIN, 18) {
        val name =
            "Android Toolbox ${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())}.json"
        Work.load({
            val cr = a.contentResolver
            val uri =
                cr.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, "application/json")
                        put(
                            MediaStore.Downloads.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/Android Toolbox",
                        )
                    },
                ) ?: return@load Res.fail("Couldn't make a file in Downloads.")
            cr.openOutputStream(uri)!!.use { it.write(Backup.make().toByteArray()) }
            Res(true, "Saved in Downloads, Android Toolbox")
        }) {
            Bus.report(it)
        }
    }
    button("Load a file", R.drawable.ic_folder, top = 10) {
        a.onResult = { r, d ->
            val u = d?.data
            if (r == android.app.Activity.RESULT_OK && u != null)
                Work.load({
                    a.contentResolver.openInputStream(u)!!.use {
                        Backup.load(String(it.readBytes()))
                    }
                }) {
                    Bus.report(it)
                    Bus.changed()
                }
        }
        @Suppress("DEPRECATION")
        try {
            a.startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*"),
                2,
            )
        } catch (_: Exception) {
            a.say("No file picker here.")
        }
    }
    note(
        "Options, stars, modes and rules. Things you typed, like commands and notes, stay out. Loading doesn't turn anything on."
    )
}

fun Page.colorPicker() {
    button("Pick a color in 3 seconds", R.drawable.ic_colorize, Screen.Style.MAIN, 18) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        a.say("Go to the color you want")
        Work.slow {
            Thread.sleep(3000)
            Bus.report(Eyedropper.grab())
        }
    }
    val row = a.column()
    add(row, 16)
    live {
        row.removeAllViews()
        for (h in cfg.str("seen", "").split(',').filter { it.isNotEmpty() }.chunked(2)) row.wide(
            a.row {
                for ((n, x) in h.withIndex()) {
                    val color = Color.parseColor(x)
                    val fg = if (Color.luminance(color) > .4f) Color.BLACK else Color.WHITE
                    addView(
                        a.text(x, 17, 700, fg).apply {
                            background = pressable(round(color, 20), fg, 20)
                            gravity = Gravity.CENTER
                            minHeight = dp(64)
                            setOnClickListener { copyText(x) }
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                            if (n == 1) marginStart = dp(10)
                        },
                    )
                }
                if (h.size == 1)
                    addView(
                        View(a),
                        LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(10) },
                    )
            },
            10,
        )
    }
    note(
        "It freezes the screen, and a magnifier shows every pixel. Tap one here to copy it. As a tile it works over any app."
    )
}

object Eyedropper {
    val file
        get() = java.io.File(app.externalCacheDir, "eye.png")

    /** Takes a picture of the screen and opens it with the magnifier. */
    fun grab(): Res {
        if (!Shell.ready) return Res.fail(Shell.needText())
        file.parentFile?.mkdirs()
        file.delete()
        val tmp = "/data/local/tmp/toolbox_eye.png"
        val r =
            Shell.run(
                "cmd statusbar collapse; sleep 0.5; screencap -p $tmp && cp $tmp ${q(file.path)}; rm -f $tmp"
            )
        if (!file.exists()) return Res.fail("Couldn't take the picture: ${r.reason}")
        // A background app may not open a screen, but the shell may.
        val o =
            Shell.run(
                "am start -n ${app.packageName}/${LabActivity::class.java.name} --es ${LabActivity.TEST} eye"
            )
        return if (o.refused)
            Work.ui {
                    app.startActivity(
                        Intent(app, LabActivity::class.java)
                            .putExtra(LabActivity.TEST, "eye")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                .let { Res.OK }
        else Res.OK
    }
}
