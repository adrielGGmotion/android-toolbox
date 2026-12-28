package io.github.adrielggmotion.toolbox

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.SystemClock
import android.widget.LinearLayout
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject

/**
 * "While this is true, keep that tool on." When it stops being true, everything goes back. [kind]
 * is what to watch, [with] its detail (app names, hours, a battery level), [act] a tool or "mode:"
 * and a mode.
 */
class Rule(
    val id: String,
    val kind: String,
    val with: String,
    val act: String,
    val options: Map<String, String>,
    val on: Boolean = true,
) {
    fun json(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("kind", kind)
            .put("with", with)
            .put("act", act)
            .put("options", JSONObject(options))
            .put("on", on)

    fun whenText(): String =
        when (kind) {
            "app" -> "In " + apps()
            "long" -> "After ${minutes()} min in " + apps()
            "time" ->
                with.split('-').let { "From ${clock(it[0].toInt())} to ${clock(it[1].toInt())}" }
            "low" -> "Battery at $with% or less"
            else -> Rules.kinds.first { it.first == kind }.second
        }

    /**
     * Both kinds about apps keep the names first. The one about time adds the minutes after a bar.
     */
    fun pkgs() = with.substringBefore('|').split(',')

    fun minutes() = with.substringAfter('|', "15").toIntOrNull() ?: 15

    private fun apps() =
        pkgs().let { l ->
            l.take(2).joinToString(" or ") { Apps.label(it) } +
                if (l.size > 2) " and ${l.size - 2} more" else ""
        }

    fun actText(): String =
        if (act.startsWith("mode:"))
            Modes.all().firstOrNull { "mode:${it.id}" == act }?.let { "${it.name} mode" }
                ?: "A mode that's gone"
        else Toolbox.of(act)?.name ?: "A tool that's gone"

    companion object {
        fun of(o: JSONObject) =
            Rule(
                o.getString("id"),
                o.getString("kind"),
                o.getString("with"),
                o.getString("act"),
                o.getJSONObject("options").let { j ->
                    j.keys().asSequence().associateWith { j.getString(it) }
                },
                o.optBoolean("on", true),
            )

        fun clock(min: Int): String =
            android.text.format.DateFormat.getTimeFormat(app)
                .format(
                    Calendar.getInstance()
                        .apply {
                            set(Calendar.HOUR_OF_DAY, min / 60)
                            set(Calendar.MINUTE, min % 60)
                        }
                        .time
                )
    }
}

/**
 * Runs only while the Rules tool is on. Everything here waits for Android to call, and nothing
 * polls.
 */
object Rules {
    val kinds =
        listOf(
            "app" to "In an app",
            "long" to "Too long in an app",
            "time" to "At a time",
            "plug" to "While charging",
            "unplug" to "On battery",
            "low" to "Low battery",
            "wifi" to "On Wi-Fi",
            "nowifi" to "Away from Wi-Fi",
            "ears" to "With headphones",
            "off" to "Screen off",
        )
    private const val KEY = "rules"
    private const val LIVE = "rules_live"
    private var front = ""
    private var wifi = false
    private var ears = false
    private var started = false

    fun all(): List<Rule> = runCatching {
        JSONArray(home.getString(KEY, "[]")).let { a ->
            List(a.length()) { Rule.of(a.getJSONObject(it)) }
        }
    }
        .getOrDefault(emptyList())

    private fun store(l: List<Rule>) =
        home.edit().putString(KEY, JSONArray(l.map { it.json() }).toString()).commit()

    fun add(r: Rule) {
        store(all() + r)
        changed()
    }

    fun remove(r: Rule) {
        leave(r.id)
        store(all().filter { it.id != r.id })
        changed()
    }

    fun flip(r: Rule, on: Boolean) {
        if (!on) leave(r.id)
        store(
            all().map {
                if (it.id == r.id) Rule(it.id, it.kind, it.with, it.act, it.options, on) else it
            }
        )
        changed()
    }

    private fun changed() {
        if (started) {
            listen()
            check()
        }
        Bus.changed()
    }

    /** Rules that are true right now, with what was there before each. */
    private fun live(): JSONObject = JSONObject(home.getString(LIVE, "{}")!!)

    fun isLive(id: String) = started && live().has(id)

    // Turning on and off, on the io thread

    fun set(on: Boolean): Res {
        if (!on) {
            if (started) deafen()
            started = false
            live().keys().asSequence().toList().forEach { leave(it) }
            return Res.OK
        }
        if (started) {
            listen()
            check()
            return Res.OK
        }
        started = true
        listen()
        check()
        return Res.OK
    }

    private fun sees(r: Rule): Boolean =
        when (r.kind) {
            "app" -> front in r.pkgs()
            "long" -> front in r.pkgs() && stay(front) >= r.minutes() * 60_000L
            "time" ->
                r.with
                    .split('-')
                    .map { it.toInt() }
                    .let { (from, to) ->
                        val now =
                            Calendar.getInstance().let {
                                it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE)
                            }
                        if (from <= to) now in from until to else now >= from || now < to
                    }
            "plug" -> plugged()
            "unplug" -> !plugged()
            "low" -> !plugged() && level() <= r.with.toInt()
            "wifi" -> wifi
            "nowifi" -> !wifi
            "ears" -> ears
            "off" -> !app.getSystemService(android.os.PowerManager::class.java).isInteractive
            else -> false
        }

    // How long someone has been in an app. Up to a minute away doesn't count as leaving.
    private val began = HashMap<String, Long>()
    private val left = HashMap<String, Long>()
    private val later = Runnable { Work.io { check() } }

    private fun stay(p: String) = began[p]?.let { SystemClock.elapsedRealtime() - it } ?: 0L

    private fun arrive(p: String) {
        val now = SystemClock.elapsedRealtime()
        if (front != p && front.isNotEmpty()) left[front] = now
        if (began[p] == null || now - (left[p] ?: now) > 60_000) began[p] = now
        left.remove(p)
        front = p
        planLong()
    }

    /** One look at the moment when the time in this app is up. */
    private fun planLong() {
        Work.main.removeCallbacks(later)
        val due =
            all()
                .filter { it.on && it.kind == "long" && front in it.pkgs() }
                .map { it.minutes() * 60_000L - stay(front) }
                .filter { it > 0 }
                .minOrNull() ?: return
        Work.main.postDelayed(later, due + 300)
    }

    private fun plugged() =
        (Battery.intent()?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    private fun level() = Battery.intent()?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100

    fun check() {
        if (!started) return
        val l = live()
        var moved = false
        // Leave first, so a rule that begins finds things as they should be.
        val (yes, no) = all().filter { it.on }.partition { sees(it) }
        for (r in no) if (l.has(r.id)) {
            leave(r.id)
            moved = true
        }
        for (r in yes) if (!l.has(r.id)) {
            enter(r)
            moved = true
        }
        planTime()
        if (moved) Bus.changed()
    }

    private fun enter(r: Rule) {
        val tools =
            if (r.act.startsWith("mode:"))
                Modes.all().firstOrNull { "mode:${it.id}" == r.act }?.tools ?: return
            else mapOf(r.act to r.options)
        val before = JSONObject()
        for ((id, options) in tools) {
            val p = Plugs.of(id) ?: continue
            before.put(
                id,
                JSONObject().put("on", p.isOn()).put("cfg", JSONObject(p.cfg.snapshot())),
            )
            p.cfg.load(options)
        }
        // Written down before anything changes, so it can always go back.
        home.edit().putString(LIVE, live().put(r.id, before).toString()).commit()
        for (id in tools.keys) Plugs.of(id)?.let { p ->
            (if (p.isOn()) p.retune() else p.turn(true)).let {
                if (!it.ok) Trouble.note("rules", "${r.whenText()}: ${it.msg}")
            }
        }
    }

    private fun leave(id: String) {
        val l = live()
        val before = l.optJSONObject(id) ?: return
        for (t in before.keys()) {
            val p = Plugs.of(t) ?: continue
            val o = before.getJSONObject(t)
            p.cfg.prefs.edit().clear().apply()
            p.cfg.load(
                o.getJSONObject("cfg").let { j ->
                    j.keys().asSequence().associateWith { j.getString(it) }
                }
            )
            if (o.getBoolean("on")) p.retune() else p.turn(false)
        }
        l.remove(id)
        home.edit().putString(LIVE, l.toString()).commit()
    }

    // Listening. Each ear is only open when a rule needs it.

    private var power: BroadcastReceiver? = null
    private var net: ConnectivityManager.NetworkCallback? = null
    private var sound: AudioDeviceCallback? = null

    private fun listen() {
        val want = all().filter { it.on }.map { it.kind }.toSet()
        val needPower = want.any { it in setOf("plug", "unplug", "low", "off", "long") }
        if (needPower && power == null)
            power =
                object : BroadcastReceiver() {
                        override fun onReceive(c: Context, i: Intent) = Work.io {
                            if (front.isNotEmpty())
                                when (i.action) {
                                    Intent.ACTION_SCREEN_OFF ->
                                        left[front] = SystemClock.elapsedRealtime()
                                    Intent.ACTION_SCREEN_ON -> arrive(front)
                                }
                            check()
                        }
                    }
                    .also {
                        app.registerReceiver(
                            it,
                            IntentFilter(Intent.ACTION_POWER_CONNECTED).apply {
                                addAction(Intent.ACTION_POWER_DISCONNECTED)
                                addAction(Intent.ACTION_SCREEN_ON)
                                addAction(Intent.ACTION_SCREEN_OFF)
                                addAction(Intent.ACTION_BATTERY_CHANGED)
                            },
                        )
                    }
        val cm = app.getSystemService(ConnectivityManager::class.java)
        if (("wifi" in want || "nowifi" in want) && net == null) {
            wifi =
                cm.activeNetwork
                    ?.let { cm.getNetworkCapabilities(it) }
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ?: false
            net =
                object : ConnectivityManager.NetworkCallback() {
                        private val up = HashSet<Network>()

                        override fun onAvailable(n: Network) {
                            up += n
                            tell()
                        }

                        override fun onLost(n: Network) {
                            up -= n
                            tell()
                        }

                        private fun tell() {
                            val now = up.isNotEmpty()
                            Work.io {
                                wifi = now
                                check()
                            }
                        }
                    }
                    .also {
                        cm.registerNetworkCallback(
                            NetworkRequest.Builder()
                                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                                .build(),
                            it,
                        )
                    }
        }
        val am = app.getSystemService(AudioManager::class.java)
        if ("ears" in want && sound == null) {
            fun any() = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in worn }
            ears = any()
            sound =
                object : AudioDeviceCallback() {
                        override fun onAudioDevicesAdded(d: Array<out AudioDeviceInfo>?) = tell()

                        override fun onAudioDevicesRemoved(d: Array<out AudioDeviceInfo>?) = tell()

                        private fun tell() {
                            val now = any()
                            Work.io {
                                if (now != ears) {
                                    ears = now
                                    check()
                                }
                            }
                        }
                    }
                    .also { am.registerAudioDeviceCallback(it, Work.main) }
        }
        if ("app" in want || "long" in want)
            FrontApp.listen("rules") { now ->
                Work.io {
                    arrive(now)
                    check()
                }
            }
        else FrontApp.drop("rules")
    }

    private val worn =
        setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )

    private fun deafen() {
        power?.let { app.unregisterReceiver(it) }
        power = null
        net?.let {
            app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it)
        }
        net = null
        sound?.let {
            app.getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(it)
        }
        sound = null
        FrontApp.drop("rules")
        front = ""
        began.clear()
        left.clear()
        Work.main.removeCallbacks(later)
        app.getSystemService(AlarmManager::class.java).cancel(alarm())
    }

    private fun alarm() =
        PendingIntent.getBroadcast(
            app,
            9,
            Intent(app, RuleAlarm::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** One alarm, for the next moment that any time rule starts or ends. */
    private fun planTime() {
        val marks =
            all()
                .filter { it.on && it.kind == "time" }
                .flatMap { r -> r.with.split('-').map { it.toInt() } }
        val am = app.getSystemService(AlarmManager::class.java)
        if (marks.isEmpty()) return am.cancel(alarm())
        val now = Calendar.getInstance()
        val next = marks.minOf { m ->
            Calendar.getInstance()
                .apply {
                    set(Calendar.HOUR_OF_DAY, m / 60)
                    set(Calendar.MINUTE, m % 60)
                    set(Calendar.SECOND, 1)
                    set(Calendar.MILLISECOND, 0)
                }
                .also { if (!it.after(now)) it.add(Calendar.DAY_OF_YEAR, 1) }
                .timeInMillis
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm())
    }
}

class RuleAlarm : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Work.io { Rules.check() }
}

fun Page.rules() {
    val list = a.column()
    add(list, 18)
    live {
        list.removeAllViews()
        val all = Rules.all()
        if (all.isEmpty())
            list.addView(
                a.text(
                    "Tools can turn on and off by themselves. Like 120 Hz only in one game, or Red lamp from 11 at night.",
                    17,
                    400,
                    c.soft,
                )
            )
        for (r in all) list.wide(
            a.row {
                val now = Rules.isLive(r.id)
                background = round(if (now) c.on else c.card, 24)
                setPadding(dp(18), dp(12), dp(8), dp(12))
                val fg = if (now) c.onOn else c.ink
                addView(
                    a.column {
                        addView(a.text(r.whenText(), 14, 500, if (now) c.onOn else c.soft))
                        addView(a.text(r.actText(), 18, 700, fg))
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f),
                )
                addView(
                    SwitchView(a, c, "${r.whenText()}, ${r.actText()}") { on ->
                            io { Rules.flip(r, on) }
                        }
                        .apply { set(r.on) }
                )
                addView(
                    a.iconButton(R.drawable.ic_delete, "Remove", Color0, fade(fg, .7f)) {
                        io { Rules.remove(r) }
                    }
                )
            },
            10,
        )
    }
    button("New rule", R.drawable.ic_add, Screen.Style.MAIN) { newRule() }
    note(
        "A rule brings the tool with the options it has right now. So set up the tool first, then make the rule."
    )
    note("Rules about apps need Shizuku. Times can come a few minutes late while the phone sleeps.")
    how(
        "Android tells the app when something changes, so nothing checks in the background. For apps, Shizuku listens to the same signal that the recent apps screen uses."
    )
}

private const val Color0 = android.graphics.Color.TRANSPARENT

private fun Page.newRule() {
    var kind = "app"
    var from = 23 * 60
    var to = 6 * 60
    var low = 20
    var long = 15
    var pkgs: List<String> = emptyList()
    var act = ""
    lateinit var close: () -> Unit
    a.sheet { c0 ->
        close = c0
        val box = this
        fun draw() {
            while (box.childCount > 1) box.removeViewAt(1)
            box.addView(a.text("When", 24, 700))
            box.wide(
                Grid(a).apply {
                    Rules.kinds.forEach { (k, n) ->
                        addView(
                            Chip(a, c, n) {
                                    kind = k
                                    draw()
                                }
                                .apply { isSelected = kind == k }
                        )
                    }
                },
                10,
            )
            when (kind) {
                "app",
                "long" ->
                    box.wide(
                        a.button(
                            if (pkgs.isEmpty()) "Pick apps"
                            else pkgs.joinToString(", ") { Apps.label(it) },
                            R.drawable.ic_apps,
                        ) {
                            pickApps("In which apps?", true, pkgs) {
                                pkgs = it
                                draw()
                            }
                        },
                        12,
                    )
                else -> {}
            }
            when (kind) {
                "long" ->
                    box.wide(
                        Grid(a).apply {
                            listOf(5, 10, 15, 20, 30, 45, 60).forEach { v ->
                                addView(
                                    Chip(a, c, "$v min") {
                                            long = v
                                            draw()
                                        }
                                        .apply { isSelected = long == v }
                                )
                            }
                        },
                        12,
                    )
                "time" ->
                    box.wide(
                        a.row {
                            fun ask(now: Int, got: (Int) -> Unit) =
                                android.app
                                    .TimePickerDialog(
                                        a,
                                        { _, h, m ->
                                            got(h * 60 + m)
                                            draw()
                                        },
                                        now / 60,
                                        now % 60,
                                        android.text.format.DateFormat.is24HourFormat(a),
                                    )
                                    .show()
                            addView(
                                a.button("From ${Rule.clock(from)}") { ask(from) { from = it } },
                                LinearLayout.LayoutParams(0, WRAP, 1f),
                            )
                            addView(
                                a.button("To ${Rule.clock(to)}") { ask(to) { to = it } },
                                LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                                    marginStart = dp(10)
                                },
                            )
                        },
                        12,
                    )
                "low" ->
                    box.wide(
                        Grid(a).apply {
                            listOf(10, 15, 20, 30, 50).forEach { v ->
                                addView(
                                    Chip(a, c, "$v%") {
                                            low = v
                                            draw()
                                        }
                                        .apply { isSelected = low == v }
                                )
                            }
                        },
                        12,
                    )
            }
            box.wide(a.text("Turn on", 24, 700), 24)
            val on = Plugs.on().map { it.id }
            val tools =
                (on +
                        Toolbox.stars() +
                        listOf(
                            "hz",
                            "red",
                            "dim",
                            "looks",
                            "mono",
                            "dots",
                            "awake",
                            "rotate",
                            "color",
                            "timeout",
                            "saver",
                            "quiet",
                            "peek",
                            "meter",
                            "fire",
                            "freeze",
                        ))
                    .distinct()
                    .filter {
                        it !in Countdown.risky &&
                            it !in Held.firm &&
                            it != "rules" &&
                            Toolbox.of(it)?.plug != null
                    }
            box.wide(
                Grid(a).apply {
                    Modes.all().forEach { m ->
                        addView(
                            Chip(a, c, "${m.name} mode") {
                                    act = "mode:${m.id}"
                                    draw()
                                }
                                .apply { isSelected = act == "mode:${m.id}" }
                        )
                    }
                    tools.forEach { t ->
                        addView(
                            Chip(a, c, Toolbox.of(t)!!.name) {
                                    act = t
                                    draw()
                                }
                                .apply { isSelected = act == t }
                        )
                    }
                },
                10,
            )
            box.wide(a.text("Star a tool to see it here.", 14, 400, c.soft), 8)
            box.wide(
                a.button("Save rule", R.drawable.ic_check, Screen.Style.MAIN) {
                    val with =
                        when (kind) {
                            "app" -> pkgs.joinToString(",")
                            "long" -> pkgs.joinToString(",") + "|$long"
                            "time" -> "$from-$to"
                            "low" -> "$low"
                            else -> ""
                        }
                    if ((kind == "app" || kind == "long") && pkgs.isEmpty())
                        return@button a.say("Pick at least one app.")
                    if (kind == "time" && from == to)
                        return@button a.say("Those two times are the same.")
                    if (act.isEmpty()) return@button a.say("Pick what to turn on.")
                    val r =
                        Rule(
                            "r${System.currentTimeMillis()}",
                            kind,
                            with,
                            act,
                            Plugs.of(act)?.cfg?.snapshot() ?: emptyMap(),
                        )
                    close()
                    io {
                        Rules.add(r)
                        if (!tool.plug!!.isOn()) Bus.report(tool.plug!!.turn(true))
                    }
                },
                22,
            )
        }
        draw()
    }
}
