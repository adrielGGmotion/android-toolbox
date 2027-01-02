package io.github.adrielggmotion.toolbox

import android.media.AudioManager
import android.view.KeyEvent

/** Small things that a button can do: a volume pattern, the floating button, or a tile. */
class Act(val id: String, val name: String, val icon: Int, val run: () -> Res)

object Acts {
    private val audio
        get() = app.getSystemService(AudioManager::class.java)

    private fun key(code: Int): Res {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return Res.OK
    }

    private fun sh(cmd: String): Res =
        Shell.run(cmd).let {
            if (it.refused)
                Res.fail(if (Shell.ready) "Android refused: ${it.reason}" else Shell.needText())
            else Res.OK
        }

    val simple =
        listOf(
            Act("play", "Play or pause", R.drawable.ic_play_arrow) {
                key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            },
            Act("next", "Next song", R.drawable.ic_skip_next) { key(KeyEvent.KEYCODE_MEDIA_NEXT) },
            Act("mute", "Mute the media", R.drawable.ic_volume_off) {
                audio.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_TOGGLE_MUTE,
                    0,
                )
                Res.OK
            },
            Act("lock", "Lock the screen", R.drawable.ic_lock) { sh("input keyevent 223") },
            Act("shade", "Open notifications", R.drawable.ic_notifications) {
                sh("cmd statusbar expand-notifications")
            },
            Act("panel", "Open the quick sheet", R.drawable.ic_widgets) {
                sh("am start -f 0x10000000 -n ${app.packageName}/${ModesSheetActivity::class.java.name}")
            },
            Act("shot", "Clean screenshot", R.drawable.ic_screenshot_monitor) {
                CleanShot.run(false)
            },
            Act("record", "Record the screen", R.drawable.ic_videocam) { Recorder.toggle() },
            Act("kill", "Close the open app", R.drawable.ic_cancel_presentation) { Front.close() },
            Act("ime", "Next keyboard", R.drawable.ic_keyboard) { Keyboards.next() },
            Act("sweep", "Clear every cache", R.drawable.ic_cleaning_services) { Sweeper.run() },
            Act("outlet", "Outlet on or off", R.drawable.ic_socket) {
                if (Plugs.on().any { it.id !in stay }) Outlet.cut(emptyList())
                else Outlet.power().first
            },
        )
    /** What offers the button must not switch the button off, or it could never switch back. */
    private val stay = setOf("keys", "float") + Held.firm

    /**
     * A switch of the app, as an action. Risky ones would need the countdown, so they aren't here.
     */
    fun tools() =
        Toolbox.tools.filter {
            it.plug != null &&
                it.id !in Countdown.risky &&
                it.id !in stay &&
                it.plug?.warning == null
        }

    fun name(id: String) =
        simple.firstOrNull { it.id == id }?.name
            ?: Toolbox.of(id.removePrefix("tool:"))?.name
            ?: Modes.all().firstOrNull { "mode:${it.id}" == id }?.let { "${it.name} mode" }
            ?: "Nothing"

    /** On the io thread. */
    fun run(id: String): Res =
        when {
            id.startsWith("tool:") -> {
                val p = Plugs.of(id.drop(5))
                if (p == null) Res.fail("That tool is gone")
                else {
                    val on = !p.isOn()
                    val name = p.tool?.name
                    (p.tool?.need?.missing()?.takeIf { on }?.let { Res.fail(it) } ?: p.turn(on))
                        .let {
                            if (it.ok) {
                                Outlet.forget(p.id)
                                it.msg?.let { _ -> it }
                                    ?: Res(true, "$name is ${if (on) "on" else "off"}")
                            } else it
                        }
                }
            }
            id.startsWith("mode:") -> {
                Modes.all().firstOrNull { "mode:${it.id}" == id }?.let { Modes.flip(it) }
                Res.OK
            }
            else -> simple.firstOrNull { it.id == id }?.run?.invoke() ?: Res.OK
        }
}

/** One option that picks an action from a list. */
fun Page.act(label: String, key: String, def: String = "", arrows: String = "") {
    val t =
        a.text("", 15, 600, c.main).apply {
            gravity = android.view.Gravity.END
            maxLines = 2
        }
    option(
        a.row {
            if (arrows.isEmpty())
                addView(
                    a.text(label, 17, 600),
                    android.widget.LinearLayout.LayoutParams(0, WRAP, 1f),
                )
            else {
                for (k in arrows) {
                    addView(
                        a.icon(
                                if (k == 'U') R.drawable.ic_arrow_upward
                                else R.drawable.ic_arrow_downward,
                                c.onOn,
                                18,
                            )
                            .apply {
                                background = round(c.on, 14)
                                setPadding(dp(5), dp(5), dp(5), dp(5))
                            },
                        android.widget.LinearLayout.LayoutParams(dp(28), dp(28)),
                    )
                    gap(4)
                }
                contentDescription = label
            }
            gap(12)
            addView(t, android.widget.LinearLayout.LayoutParams(0, WRAP, 1f))
            gap(4)
            addView(a.icon(R.drawable.ic_chevron_right, c.soft, 22))
            minimumHeight = dp(56)
            foreground = pressable(null, c.ink, 6)
            role("android.widget.Button")
            setOnClickListener { pickAct(label) { save(key, it) } }
        },
        4,
        4,
    )
    live { t.text = cfg.str(key, def).let { if (it.isEmpty()) "Nothing" else Acts.name(it) } }
}

private fun Page.pickAct(title: String, done: (String) -> Unit) =
    a.sheet { close ->
            addView(a.text(title, 24, 800))
            fun line(name: String, icon: Int, id: String) =
                wide(
                    a.row {
                        addView(a.icon(icon, c.main, 22))
                        gap(14)
                        addView(
                            a.text(name, 16, 600),
                            android.widget.LinearLayout.LayoutParams(0, WRAP, 1f),
                        )
                        minimumHeight = dp(50)
                        background = pressable(null, c.ink, 16)
                        setPadding(dp(8), 0, dp(8), 0)
                        role("android.widget.Button")
                        setOnClickListener {
                            close()
                            done(id)
                        }
                    }
                )
            line("Nothing", R.drawable.ic_close, "")
            Acts.simple.forEach { line(it.name, it.icon, it.id) }
            wide(a.text("Modes", 15, 700, c.soft), 14)
            Modes.all().forEach { line("${it.name} mode", it.icon, "mode:${it.id}") }
            wide(a.text("Tools", 15, 700, c.soft), 14)
            val stars = Toolbox.stars()
            Acts.tools()
                .sortedBy { it.id !in stars }
                .forEach { line(it.name, it.icon, "tool:${it.id}") }
        }
        .let {}

/**
 * Patterns on the volume buttons that do something. The listener of the way out hears them, so
 * nothing more runs.
 */
object KeyTricks : Plug("keys") {
    /** Chosen so that normal volume changes don't look like one. */
    val patterns =
        listOf(
            "UD" to "Up, down",
            "DU" to "Down, up",
            "UUDD" to "Up, up, down, down",
            "DDUU" to "Down, down, up, up",
        )
    private val defaults =
        mapOf("UD" to "", "DU" to "tool:torch", "UUDD" to "play", "DDUU" to "shot")

    fun def(p: String) = defaults[p].orEmpty()

    private fun act(p: String) = cfg.str(p, def(p))

    override fun isOn() = cfg.flag("on", false)

    override fun status() =
        if (isOn())
            patterns
                .count { act(it.first).isNotEmpty() }
                .let { "$it ${if (it == 1) "pattern" else "patterns"}" }
        else "Off"

    override fun plug(): Res {
        if (!Shell.ready) return Res.fail(Shell.needText())
        if (patterns.all { act(it.first).isEmpty() })
            return Res.fail("Pick what at least one pattern does")
        cfg.set("on", true)
        return Res.OK
    }

    override fun unplug(): Res {
        cfg.set("on", false)
        return Res.OK
    }

    /** What the listener should tell the app about. */
    fun wanted(): List<String> =
        if (isOn()) patterns.map { it.first }.filter { act(it).isNotEmpty() } else emptyList()

    fun heard(p: String) {
        if (!isOn()) return
        val id =
            act(p).ifEmpty {
                return
            }
        Work.io {
            Acts.run(id).let { if (it.msg != null) Bus.say(it.msg) }
            Bus.changed()
        }
    }
}

fun Page.keyTricks() {
    for ((p, name) in KeyTricks.patterns) act(name, p, KeyTricks.def(p), p)
    note(
        "Press quickly, then wait a moment. The volume still moves with each press, and most patterns end where they began."
    )
    note("Up, up, down, up is taken. It turns everything off.", R.drawable.ic_power_off)
    how(
        "A small script waits for the volume buttons through Shizuku. It sleeps until you press one, so it uses no battery you could notice.",
        "getevent -lp",
    )
}
