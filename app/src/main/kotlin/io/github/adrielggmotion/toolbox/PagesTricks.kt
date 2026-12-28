package io.github.adrielggmotion.toolbox

import android.content.ClipData
import android.content.ClipboardManager
import android.view.View
import android.widget.LinearLayout
import java.io.File
import org.json.JSONObject

// Pages of the Tricks group.

private val tables = listOf(Sys.SYSTEM to "System", Sys.SECURE to "Secure", Sys.GLOBAL to "Global")

private fun readTable(t: String): Map<String, String> =
    Shell.run("settings list $t")
        .out
        .lines()
        .filter { '=' in it }
        .associate { it.substringBefore('=') to it.substringAfter('=') }

private fun Page.copy(s: String) {
    a.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText("Android Toolbox", s))
    if (android.os.Build.VERSION.SDK_INT < 33) a.say("Copied")
}

fun Page.rawSettings() {
    note(
        "Change one thing at a time. Old values stay in Settings, so you can go back.",
        R.drawable.ic_warning,
    )
    var table = Sys.SYSTEM
    var all: Map<String, String> = emptyMap()
    var query = ""
    val list = a.column()
    val count = a.text("", 14, 500, c.soft)
    fun show() {
        val hits =
            all.entries
                .filter { query in it.key.lowercase() || query in it.value.lowercase() }
                .sortedBy { it.key }
        count.text =
            when {
                !Shell.ready -> ""
                all.isEmpty() -> "Reading..."
                hits.size > 60 -> "${hits.size} settings, first 60 shown. Search to narrow it down."
                else -> "${hits.size} ${if (hits.size == 1) "setting" else "settings"}"
            }
        list.removeAllViews()
        for ((k, v) in hits.take(60)) list.wide(
            a.column {
                background = pressable(round(c.card, 16), c.ink, 16)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                minimumHeight = dp(52)
                addView(a.text(k, 15, 600))
                addView(
                    a.text(v.ifEmpty { "(empty)" }, 14, 400, c.soft).apply {
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                )
                setOnClickListener {
                    edit(table, k, v) {
                        all = all + (k to it)
                        show()
                    }
                }
            },
            8,
        )
    }
    fun load() {
        all = emptyMap()
        show()
        if (Shell.ready)
            Work.load({ readTable(table) }) {
                all = it
                show()
            }
    }
    chips(null, tables, { table }) {
        table = it
        load()
    }
    val f = a.field("Search names and values") {}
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
    add(f, 14)
    add(count, 12)
    add(list, 4)
    load()
}

private fun Page.edit(table: String, key: String, value: String, saved: (String) -> Unit) =
    a.sheet { close ->
            addView(a.text(key, 20, 700).apply { setTextIsSelectable(true) })
            addView(a.text("In $table", 14, 400, c.soft))
            val f = a.field("Value", value) {}
            wide(f, 14)
            wide(
                a.button("Save", R.drawable.ic_check, Screen.Style.MAIN) {
                    val v = f.text.toString()
                    close()
                    io {
                        val r = Ledger.put("raw", key, table, key, v)
                        Bus.report(if (r.ok) Res(true, "Saved") else r)
                        if (r.ok) Work.ui { saved(v) }
                        Bus.changed()
                    }
                },
                14,
            )
            wide(
                a.button("Copy as a command", R.drawable.ic_content_copy) {
                    copy("settings put $table $key ${q(value)}")
                    close()
                },
                10,
            )
        }
        .let {}

private val shots
    get() = File(app.filesDir, "snapshot.json")

fun Page.whatChanged() {
    val state = a.text("", 16, 500, c.soft)
    card(18) { addView(state) }
    val list = a.column()
    fun age(): String? =
        if (!shots.exists()) null
        else
            ((System.currentTimeMillis() - shots.lastModified()) / 60_000).let {
                if (it < 1) "just now" else if (it < 60) "$it min ago" else "${it / 60} h ago"
            }
    live {
        state.text =
            age()?.let {
                "Snapshot taken $it. Now change something in Settings, come back and compare."
            } ?: "First, take a snapshot of every setting."
    }
    button("Take a snapshot", R.drawable.ic_photo_camera, Screen.Style.MAIN) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        list.removeAllViews()
        Work.load({
            val o = JSONObject()
            for ((t, _) in tables) o.put(t, JSONObject(readTable(t)))
            shots.writeText(o.toString())
        }) {
            update()
            a.say("Got it")
        }
    }
    button("Compare with now", R.drawable.ic_compare_arrows, top = 10) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        if (!shots.exists()) return@button a.say("Take a snapshot first.")
        Work.load({
            val o = JSONObject(shots.readText())
            tables.flatMap { (t, _) ->
                val was =
                    o.getJSONObject(t).let { j ->
                        j.keys().asSequence().associateWith { j.getString(it) }
                    }
                val now = readTable(t)
                (was.keys + now.keys)
                    .filter { was[it] != now[it] }
                    .map { listOf(t, it, was[it], now[it]) }
            }
        }) { diff ->
            list.removeAllViews()
            list.addView(
                a.text(
                    if (diff.isEmpty())
                        "Nothing changed. Some switches in Settings keep their value somewhere else."
                    else "${diff.size} changed",
                    17,
                    700,
                )
            )
            for ((t, k, was, now) in diff) list.wide(
                a.column {
                    background = round(c.card, 20)
                    setPadding(dp(18), dp(12), dp(18), dp(12))
                    addView(a.text(k!!, 16, 600).apply { setTextIsSelectable(true) })
                    addView(
                        a.text("${was ?: "not set"}  →  ${now ?: "removed"}", 15, 400, c.soft)
                            .apply {
                                maxLines = 6
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            }
                    )
                    addView(
                        a.button("Copy the command", R.drawable.ic_content_copy) {
                            copy(
                                if (now == null) "settings delete $t $k"
                                else "settings put $t $k ${q(now)}"
                            )
                        },
                        LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) },
                    )
                },
                10,
            )
        }
    }
    add(list, 22)
    note(
        "This is how people find hidden settings. Take a snapshot, flip one switch in Settings, compare, and you have its real name."
    )
}

fun Page.commandLine() {
    val f = a.field("Type a command", cfg.str("last", "")) {}.mono() as android.widget.EditText
    f.maxLines = 8
    f.inputType = f.inputType or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
    f.mono()
    add(f, 18)
    val out =
        a.text("", 13, 400).mono().apply {
            setTextIsSelectable(true)
            textSize = 13f
        }
    val box = a.column {
        background = round(c.card, 20)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        addView(out)
        visibility = View.GONE
    }
    fun go(cmd: String) {
        cfg.set("last", cmd)
        box.visibility = View.VISIBLE
        out.text = "Running..."
        Work.load({ Shell.run(cmd, 60_000) }) { r ->
            val t = r.text
            out.text =
                (if (t.isEmpty()) "Done, no output"
                else if (t.length > 20_000) t.take(20_000) + "\n... cut here" else t) +
                    if (r.code != 0) "\n\nExit code ${r.code}" else ""
        }
    }
    button("Run", R.drawable.ic_play_arrow, Screen.Style.MAIN) {
        val cmd = f.text.toString().trim().removePrefix("adb shell ")
        if (cmd.isEmpty()) return@button
        f.clearFocus()
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(f.windowToken, 0)
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        val scary =
            Regex(
                    "\\brm\\b|pm (uninstall|clear|disable)|reboot|wipe|format|recovery|settings delete|locksettings|device_policy"
                )
                .containsMatchIn(cmd)
        if (scary)
            a.confirm(
                "Sure about this one?",
                "This command can delete things or lock you out, and Android Toolbox can't undo it.\n\n$cmd",
                "Run it",
                true,
            ) {
                go(cmd)
            }
        else go(cmd)
    }
    add(box, 14)
    head("Try one")
    val tries =
        listOf(
            "getprop ro.product.model",
            "dumpsys battery",
            "wm size; wm density",
            "pm list packages -d",
            "cmd overlay list",
            "dumpsys display | grep -m5 mActive",
            "ls /sdcard",
            "uptime",
        )
    links(
        tries.map { t ->
            Triple<String, Int?, () -> Unit>(t, null) {
                f.setText(t)
                f.setSelection(t.length)
                (f.parent as? View)?.let { v ->
                    v.requestRectangleOnScreen(android.graphics.Rect(0, 0, v.width, v.height))
                }
                Unit
            }
        },
        true,
    )
    note(
        "It runs as the shell user, the same as adb on a computer. You don't need to write \"adb shell\" first."
    )
}

fun Page.phoneButtons() {
    flag("Wait 3 seconds", "Time to go to another screen first.", "wait", false)
    fun press(name: String, icon: Int, cmd: String) = Triple(name, icon, cmd)
    val groups =
        listOf(
            "Phone" to
                listOf(
                    press("Lock", R.drawable.ic_lock, "input keyevent 223"),
                    press("Screenshot", R.drawable.ic_screenshot_monitor, "input keyevent 120"),
                    press(
                        "Power menu",
                        R.drawable.ic_power_settings_new,
                        "input keyevent --longpress 26",
                    ),
                    press("Recent apps", R.drawable.ic_layers, "input keyevent 187"),
                    press("Home", R.drawable.ic_home, "input keyevent 3"),
                    press(
                        "Notifications",
                        R.drawable.ic_notifications,
                        "cmd statusbar expand-notifications",
                    ),
                    press("Quick settings", R.drawable.ic_widgets, "cmd statusbar expand-settings"),
                    press("Assistant", R.drawable.ic_mood, "input keyevent 219"),
                ),
            "Media" to
                listOf(
                    press("Play or pause", R.drawable.ic_play_arrow, "input keyevent 85"),
                    press("Next", R.drawable.ic_arrow_forward, "input keyevent 87"),
                    press("Previous", R.drawable.ic_arrow_back, "input keyevent 88"),
                    press("Louder", R.drawable.ic_volume_up, "input keyevent 24"),
                    press("Quieter", R.drawable.ic_keyboard_arrow_down, "input keyevent 25"),
                    press("Mute", R.drawable.ic_do_not_disturb_on, "input keyevent 164"),
                ),
            "Light" to
                listOf(
                    press("Brighter", R.drawable.ic_arrow_upward, "input keyevent 221"),
                    press("Darker", R.drawable.ic_arrow_downward, "input keyevent 220"),
                ),
        )
    for ((title, keys) in groups) {
        head(title)
        tiles(
            keys.map { (name, icon, cmd) ->
                Triple(
                    name,
                    icon,
                    fun() {
                        val m = tool.need.missing()
                        if (m != null) return ToolActions.needSheet(a, tool, m)
                        val wait = cfg.flag("wait", false)
                        if (wait) a.say("$name in 3 seconds")
                        Work.slow {
                            if (wait) Thread.sleep(3000)
                            Shell.run(cmd).let {
                                if (it.refused) Bus.say("Android refused: ${it.reason}")
                            }
                        }
                    },
                )
            }
        )
    }
    note("For a phone with a broken button, or to press one from across the app.")
}

fun Page.devSwitches() {
    for (s in DevSwitch.all) toggle(s.name, s.hint, { cfg.flag(s.id, false) }) { on ->
        cfg.set(s.id, on)
        val p = tool.plug!!
        val m = tool.need.missing()
        if (on && m != null) {
            cfg.set(s.id, false)
            update()
            return@toggle ToolActions.needSheet(a, tool, m)
        }
        io {
            // Picking a switch turns the tool on, and dropping the last one turns it off.
            val any = DevSwitch.all.any { cfg.flag(it.id, false) }
            Bus.report(p.turn(any))
            Bus.changed()
        }
    }
}
