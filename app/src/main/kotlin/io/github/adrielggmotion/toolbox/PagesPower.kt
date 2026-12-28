package io.github.adrielggmotion.toolbox

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.widget.LinearLayout

// More pages of the Power group.

/**
 * Says so when the battery reaches a level. Android calls it on each percent, so it never has to
 * look.
 */
object ChargeBell {
    private var ear: BroadcastReceiver? = null
    private var told = ""

    fun set(on: Boolean) {
        ear?.let { app.unregisterReceiver(it) }
        ear = null
        told = ""
        if (!on) return
        ear =
            object : BroadcastReceiver() {
                    override fun onReceive(c: Context, i: Intent) = look(i)
                }
                .also { app.registerReceiver(it, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
    }

    /** What to say about these numbers, or null. */
    fun word(c: Cfg, level: Int, plugged: Boolean, heat: Float): Pair<String, String>? =
        when {
            c.int("heat", 0) > 0 && heat >= c.int("heat", 0) ->
                "heat" to "The battery is at $heat °C. Give it some air."
            plugged && level >= c.int("full", 80) ->
                "full" to "Battery at $level%. You can unplug it now."
            !plugged && c.int("low", 0) > 0 && level <= c.int("low", 0) ->
                "low" to "Battery at $level%. Time to charge."
            else -> null
        }

    private fun look(i: Intent) {
        val w =
            word(
                Cfg("bell"),
                i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0),
                i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
                Battery.temp(i),
            )
        if (w == null) {
            told = ""
            return
        }
        if (w.first == told) return
        told = w.first
        Notes.show(7, "Charge bell", w.second, loud = true)
    }
}

/** Notifications of the app that aren't the "plugged in" one. */
object Notes {
    fun show(id: Int, title: String, text: String, loud: Boolean = false, stay: Boolean = false) {
        val nm = app.getSystemService(NotificationManager::class.java)
        val channel = if (loud) "bell" else "notes"
        nm.createNotificationChannel(
            NotificationChannel(
                channel,
                if (loud) "Alerts you set" else "Pinned notes",
                if (loud) NotificationManager.IMPORTANCE_HIGH
                else NotificationManager.IMPORTANCE_LOW,
            )
        )
        nm.notify(
            id,
            Notification.Builder(app, channel)
                .setSmallIcon(if (loud) R.drawable.ic_battery_full else R.drawable.ic_keep)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setOngoing(stay)
                .setAutoCancel(!stay)
                .setOnlyAlertOnce(!loud)
                .setShowWhen(!stay)
                .build(),
        )
    }

    fun hide(id: Int) = app.getSystemService(NotificationManager::class.java).cancel(id)
}

fun Page.chargeBell() {
    val big =
        a.text("", 72, 800, c.main).apply {
            gravity = android.view.Gravity.CENTER
            includeFontPadding = false
            fontFeatureSettings = "tnum"
        }
    card(18) { addView(big, LinearLayout.LayoutParams(FILL, WRAP)) }
    live { big.text = "${cfg.int("full", 80)}%" }
    knob("Ring when charged to", "full", 50, 100, 80, 5)
    knob("Ring when it falls to", "low", 0, 50, 0, 5) { if (it == 0) "Never" else "$it%" }
    knob("Ring when it gets hot", "heat", 0, 50, 0, 1) { if (it < 30) "Never" else "$it °C" }
    note(
        "Batteries live longer when they stay between 20% and 80%. This only tells you, it can't stop the charging."
    )
    if (isSamsung) note("Samsung can stop at 80% by itself: Settings, Battery, Battery protection.")
}

class Eater(val uid: Int, val mah: Float)

/** Who used the battery since the last full charge, from Android's own bookkeeping. */
fun eaters(out: String): Pair<List<Eater>, Map<String, Float>> {
    val apps = ArrayList<Eater>()
    val parts = LinkedHashMap<String, Float>()
    for (l in out.lines()) {
        val f = l.split(',')
        if (f.size < 6 || f[3] != "pwi") continue
        val mah = f[5].toFloatOrNull() ?: continue
        if (f[4] == "uid") apps += Eater(f[1].toIntOrNull() ?: continue, mah)
        else if (f[1] == "0") parts[f[4]] = mah
    }
    return apps.sortedByDescending { it.mah } to parts
}

fun Page.batteryEaters() {
    val sum = a.text("Adding it up...", 15, 500, c.soft)
    val list = a.column()
    val box =
        card(18) {
            addView(sum)
            wide(list, 6)
        }
    val hard = card {}
    hard.visibility = android.view.View.GONE
    if (!waits(box))
        Work.load({
            eaters(Shell.run("dumpsys batterystats --checkin --charged | grep ',pwi,'", 60_000).out)
        }) { (apps, parts) ->
            val shown = apps.filter { it.mah >= .05f }.take(16)
            val top = shown.firstOrNull()?.mah ?: 1f
            sum.text =
                if (shown.isEmpty())
                    "Nothing worth showing yet. Android starts counting again after each full charge."
                else "Since the last full charge"
            for (e in shown) {
                val who = Apps.owner(e.uid)
                val pkg = who?.first
                val line =
                    "%.1f mAh".format(e.mah) +
                        if (who?.second == true) ", in another profile" else ""
                if (pkg != null)
                    list.addView(
                        appRow(pkg, line) {
                            a.open(
                                Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.parse("package:$pkg"),
                                )
                            )
                        }
                    )
                else list.addView(partRow(e.uid, line))
                list.barUnder(BarView(a, e.mah / top, c.main, c.cardHigh))
            }
            val names =
                mapOf(
                    "scrn" to "Screen",
                    "cell" to "Mobile signal",
                    "wifi" to "Wi-Fi",
                    "blue" to "Bluetooth",
                    "camera" to "Camera",
                    "cpu" to "Processor",
                    "audio" to "Sound",
                    "video" to "Video",
                    "flashlight" to "Flashlight",
                    "gnss" to "GPS",
                    "ambi" to "Always on display",
                )
            val seen =
                names
                    .filter { (parts[it.key] ?: 0f) >= .1f }
                    .entries
                    .sortedByDescending { parts[it.key] }
            if (seen.isNotEmpty()) {
                hard.visibility = android.view.View.VISIBLE
                hard.addView(a.text("By part", 17, 700))
                seen.forEach { fact(hard, it.value, "%.1f mAh".format(parts[it.key])) }
            }
        }
    note(
        "Tap an app for its Android page. Background limits is the tool for the ones that shouldn't be here."
    )
    how(
        "Android's battery bookkeeping, with real numbers and not only percentages.",
        "dumpsys batterystats --charged",
    )
}

/** Name of the app and what it holds, from the list of wake locks. */
fun locks(out: String): List<Pair<Int, String>> =
    Regex("(PARTIAL|SCREEN_\\w+|FULL)_?WAKE_LOCK\\s+'([^']*)'.*?uid=(\\d+)")
        .findAll(out)
        .map { it.groupValues[3].toInt() to it.groupValues[2] }
        .toList()

fun Page.whoIsAwake() {
    val list = a.column()
    val later = a.column()
    val now =
        card(18) {
            addView(a.text("Keeping the phone awake now", 17, 700))
            wide(list, 4)
        }
    val soon = card {
        addView(a.text("Wants to wake it later", 17, 700))
        wide(later, 4)
    }
    fun load() {
        if (waits(now, soon)) return
        Work.load({
            val l =
                locks(Shell.run("dumpsys power | grep -E 'WAKE_LOCK +.'").out).filter {
                    it.second != "toolbox:awake"
                }
            // Each line is one alarm that is allowed to wake the phone.
            val w =
                Shell.run("dumpsys alarm | grep -oE '(RTC|ELAPSED)_WAKEUP #[0-9]+: Alarm\\{[^}]*' ")
                    .out
                    .lines()
                    .filter { it.isNotBlank() }
                    .map { it.trim().substringAfterLast(' ') }
                    .groupingBy { it }
                    .eachCount()
            l to w.entries.sortedByDescending { it.value }.take(14)
        }) { (l, w) ->
            list.removeAllViews()
            later.removeAllViews()
            if (l.isEmpty())
                list.addView(
                    a.text("Nobody. It can sleep as soon as the screen is off.", 15, 400, c.soft)
                )
            for ((uid, tag) in l) {
                val who = Apps.owner(uid)
                if (who != null)
                    list.addView(
                        appRow(who.first, if (who.second) "In another profile. $tag" else tag)
                    )
                else list.addView(partRow(uid, tag))
            }
            if (w.isEmpty()) later.addView(a.text("No alarms planned.", 15, 400, c.soft))
            for ((p, n) in w) {
                val line = "$n ${if (n == 1) "alarm" else "alarms"} planned"
                if (p != "android" && Apps.installed(p)) later.addView(appRow(p, line))
                else later.addView(partRow(1000, line))
            }
        }
    }
    load()
    button("Look again", R.drawable.ic_refresh) { load() }
    note("Music and calls have to keep it awake. A game you closed doesn't.")
    how("The lists that Android's power and alarm services keep.", "dumpsys power", "dumpsys alarm")
}

private class CoreView(c: Context, val main: Int, val rest: Int, val ink: Int) :
    android.view.View(c) {
    var now: List<Pair<Float, String>> = emptyList()
        set(v) {
            field = v
            invalidate()
        }

    private val p =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = Fonts.of(600)
        }

    override fun onDraw(g: android.graphics.Canvas) {
        if (now.isEmpty()) return
        val w = width / now.size.toFloat()
        val h = height - dpf(24)
        p.textSize = minOf(dpf(13), w * .34f)
        for ((i, v) in now.withIndex()) {
            val x = i * w + w * .14f
            val r = w * .2f
            p.color = rest
            g.drawRoundRect(x, 0f, x + w * .72f, h, r, r, p)
            p.color = main
            g.drawRoundRect(x, h - maxOf(r * 2, h * v.first), x + w * .72f, h, r, r, p)
            p.color = ink
            g.drawText(v.second, i * w + w / 2, height - dpf(5), p)
        }
    }
}

/** Heat readings, like "AP 38.2", from Android's thermal service. */
fun heats(out: String): List<Pair<String, Float>> =
    out.substringAfter("Current temperatures from HAL", out)
        .substringBefore("Current cooling")
        .let { Regex("mValue=(-?[\\d.]+)[^}]*?mName=([^,}]+)").findAll(it) }
        .map { it.groupValues[2].trim() to (it.groupValues[1].toFloatOrNull() ?: 0f) }
        .filter { it.second > 0 && it.second < 130 }
        .distinctBy { it.first }
        .toList()

fun Page.processor() {
    val view = CoreView(a, c.main, c.cardHigh, c.soft)
    view.now = List(8) { 0f to "" }
    hero(view, 150)
    val say = words("", 14)
    val heat = card {}
    heat.addView(a.text("Reading...", 15, 400, c.soft))
    var open = true
    closing += { open = false }
    var round = 0
    val most = HashMap<Int, Float>()
    fun load() {
        if (!open) return
        if (waits(say, heat)) return
        val also = round++ % 3 == 0
        Work.load({
            val o =
                Shell.run(
                        "for c in /sys/devices/system/cpu/cpu[0-9]*; do echo \"\$c \$(cat \$c/cpufreq/scaling_cur_freq 2>/dev/null) \$(cat \$c/cpufreq/cpuinfo_max_freq 2>/dev/null)\"; done" +
                            if (also) "; echo HEAT; dumpsys thermalservice" else ""
                    )
                    .out
            val cores =
                o.substringBefore("HEAT")
                    .lines()
                    .mapNotNull { l ->
                        l.split(' ').let { f ->
                            if (f.size < 3 || f[1].isEmpty()) null
                            else
                                Triple(
                                    f[0].substringAfterLast("cpu").toInt(),
                                    f[1].toFloatOrNull() ?: return@mapNotNull null,
                                    f[2].toFloatOrNull() ?: 0f,
                                )
                        }
                    }
                    .sortedBy { it.first }
            cores to if (also) heats(o.substringAfter("HEAT", "")) else null
        }) { (cores, h) ->
            if (!open) return@load
            say.text =
                if (cores.isEmpty()) "This phone doesn't share the speed of its processor."
                else
                    "${cores.size} cores, in GHz. The fastest one is at ${"%.1f".format(cores.maxOf { it.second } / 1e6f)} now."
            view.now = cores.map { (n, now, max) ->
                val top = maxOf(max, most[n] ?: 0f, now)
                most[n] = top
                now / top to "%.1f".format(now / 1e6f)
            }
            if (cores.isEmpty()) view.now = List(8) { 0f to "" }
            if (h != null) {
                heat.removeAllViews()
                heat.addView(a.text("Heat", 17, 700))
                if (h.isEmpty())
                    heat.addView(a.text("This phone doesn't share it.", 15, 400, c.soft))
                h.forEach { fact(heat, it.first, "%.1f °C".format(it.second)) }
            }
            view.postDelayed({ load() }, 1000)
        }
    }
    load()
    button("Wake all cores for 5 seconds", R.drawable.ic_bolt) {
        val end = System.nanoTime() + 5_000_000_000
        repeat(Runtime.getRuntime().availableProcessors()) {
            Thread {
                var x = 1.0
                while (System.nanoTime() < end) x = Math.sqrt(x + 1.0)
                if (x < 0) print(x)
            }
                .start()
        }
    }
    note(
        "Small cores do the boring work and save battery. Big ones wake up when you touch something. AP or CPU is the chip, SKIN is what your hand feels."
    )
}

fun Page.fullSpeed() {
    note(
        "Holds the processor at one steady speed that it can keep for hours. Good for comparing two phones or two settings, not for daily use."
    )
    note(
        "The phone may get slower than its short bursts, warmer, and use more battery.",
        R.drawable.ic_warning,
    )
    how(
        "Android has this mode for app developers. Phone makers don't have to support it, and then the switch says so.",
        "cmd power set-fixed-performance-mode-enabled true",
    )
}

fun Page.benchmark() {
    val list = card(18) {}
    fun show() {
        list.removeAllViews()
        val o = cfg.str("last", "")
        if (o.isEmpty())
            return list.addView(
                a.text(
                    "Measures the processor, the memory and the storage in about 15 seconds.",
                    15,
                    400,
                    c.soft,
                )
            )
        val was =
            cfg.str("before", "").split(';').associate {
                it.substringBefore('=') to it.substringAfter('=', "")
            }
        for (p in o.split(';')) {
            val k = p.substringBefore('=')
            val v = p.substringAfter('=')
            val old = was[k]?.toFloatOrNull()
            val diff = old?.let { ((v.toFloat() / it - 1) * 100).toInt() }
            fact(
                list,
                k,
                "$v" +
                    if (diff == null || diff == 0) ""
                    else if (diff > 0) "  +$diff%" else "  $diff%",
            )
        }
    }
    show()
    var running = false
    button("Measure", R.drawable.ic_speed, Screen.Style.MAIN) {
        if (running) return@button
        running = true
        list.removeAllViews()
        list.addView(a.text("Working hard...", 17, 600))
        Work.load({ Bench.run() }) { r ->
            running = false
            cfg.set("before", cfg.str("last", ""))
            cfg.set("last", r)
            show()
        }
    }
    note(
        "Higher is better. The little percentages compare with the time before, so you can test what a change really does. A warm phone is a slower phone."
    )
}

object Bench {
    private fun work(ns: Long): Long {
        val end = System.nanoTime() + ns
        var rounds = 0L
        var h = 1469598103934665603L
        val f = DoubleArray(256) { it * .5 }
        while (System.nanoTime() < end) {
            for (i in 0 until 4096) {
                h = (h xor i.toLong()) * 1099511628211L
                f[i and 255] = f[(h and 255).toInt()] * .999 + .5
            }
            rounds++
        }
        return if (f[3].isNaN()) 0 else rounds
    }

    fun run(): String {
        val cores = Runtime.getRuntime().availableProcessors()
        work(300_000_000)
        val one = work(2_000_000_000) / 100
        val sum = java.util.concurrent.atomic.AtomicLong()
        List(cores) { Thread { sum.addAndGet(work(2_000_000_000)) }.apply { start() } }
            .forEach { it.join() }
        val a = ByteArray(32 shl 20)
        val b = ByteArray(32 shl 20)
        var t = System.nanoTime()
        repeat(12) { System.arraycopy(a, 0, b, 0, a.size) }
        val ram = 12 * 32 / 1024.0 / ((System.nanoTime() - t) / 1e9)
        val file = java.io.File(app.cacheDir, "bench")
        java.util.Random(1).nextBytes(a)
        t = System.nanoTime()
        java.io.FileOutputStream(file).use { o ->
            repeat(4) { o.write(a) }
            o.fd.sync()
        }
        val write = 128 / ((System.nanoTime() - t) / 1e9)
        file.delete()
        return "One core=$one;All $cores cores=${sum.get() / 100};Memory, GB/s=${"%.1f".format(java.util.Locale.ROOT, ram)};Storage, MB/s=${write.toInt()}"
    }
}
