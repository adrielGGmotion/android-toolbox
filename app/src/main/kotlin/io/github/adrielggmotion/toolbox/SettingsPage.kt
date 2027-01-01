package io.github.adrielggmotion.toolbox

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.text.LineBreaker
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout

/** Who made it, what the app may do, what it has changed, and a few options. */
class SettingsPage(private val a: Screen) {
    val body = a.column()
    private val c
        get() = a.c

    // One for as long as the page is open, so they keep their place.
    private val app by lazy { about() }
    private val me by lazy { maker(a) }

    private fun head(s: String) =
        a.text(s, 22, 700).apply { isAccessibilityHeading = true }.also { body.wide(it, 34) }

    fun update() {
        body.removeAllViews()
        body.wide(
            a.text("Settings", 34, 800).apply {
                letterSpacing = -.02f
                isAccessibilityHeading = true
            }
        )
        body.wide(app, 14)
        body.wide(me, 12)
        head("Access")
        access()
        head("The way out")
        wayOut()
        head("What I changed")
        changes()
        head("Options")
        options()
        head("License")
        body.wide(
            Cards(a)
                .line(
                    thanks(
                        R.drawable.ic_description,
                        "GNU GPL, version 3",
                        "Free to use, change and share, with no warranty. © 2026 Adriel.",
                        "gpl-3.0.txt",
                    )
                ),
            12,
        )
        head("Thanks to")
        credits()
    }

    /** What this is, and the pages about it. */
    private fun about(): Cards {
        fun tile(icon: Int, label: String, says: String, act: () -> Unit) =
            Piece(
                a.column {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(14), dp(8), dp(14))
                    minimumHeight = dp(92)
                    addView(a.icon(icon, c.onThird))
                    wide(a.text(label, 15, 600, c.onThird).apply { gravity = Gravity.CENTER }, 6)
                    contentDescription = says
                    role("android.widget.Button")
                    setOnClickListener { act() }
                },
                Colors.mix(c.third, c.bg, if (c.dark) .45f else .5f),
                c.onThird,
            )
        return Cards(a)
            .line(Piece(ToolsArt(a), c.third, c.onThird))
            .line(
                tile(
                    R.drawable.ic_info,
                    "App info",
                    "App info, opens Android's page for this app",
                ) {
                    a.open(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${a.packageName}"),
                        )
                    )
                },
                tile(
                    R.drawable.ic_code,
                    "GitHub repo",
                    "Source code on GitHub, opens in the browser",
                ) {
                    a.open(
                        Intent(Intent.ACTION_VIEW, Uri.parse(Links.SOURCE)),
                        "This phone has no browser to open it with.",
                    )
                },
                tile(
                    R.drawable.ic_content_copy,
                    "Version ${BuildInfo.NAME}",
                    "Version ${BuildInfo.NAME}, copies it with your phone's model",
                ) {
                    copyVersion()
                },
            )
    }

    /** What a bug report needs first. */
    private fun copyVersion() = Work.io {
        val s = "Android Toolbox ${BuildInfo.NAME} (${BuildInfo.CODE})\n${ColorSets.phone()}"
        Work.ui {
            a.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("Android Toolbox", s))
            if (Build.VERSION.SDK_INT < 33) a.say("Copied")
        }
    }

    fun access() {
        val s = Shell.state
        val ready = s == Shell.State.READY
        val (title, line) =
            when (s) {
                Shell.State.READY ->
                    "Shizuku is on" to "Tools can do what adb can do, without a computer."
                Shell.State.DENIED ->
                    "Shizuku is waiting for a yes" to
                        "It's running. Allow Android Toolbox to use it."
                Shell.State.STOPPED ->
                    "Shizuku is off" to
                        "Open it and start it with wireless debugging. It stops when the phone restarts."
                Shell.State.MISSING ->
                    "Shizuku isn't installed" to
                        "It's a free, open source app that lends adb rights to other apps."
            }
        val fg = if (ready) c.onOn else c.onThird
        val group =
            Cards(a)
                .line(
                    Piece(
                        a.row {
                            setPadding(dp(20), dp(20), dp(20), dp(20))
                            addView(
                                Badge(
                                    a,
                                    if (ready) R.drawable.ic_check else R.drawable.ic_adb,
                                    if (ready) c.main else c.onThird,
                                    if (ready) c.onMain else c.third,
                                    64,
                                )
                            )
                            gap(16)
                            addView(
                                a.column {
                                    addView(a.text(title, 21, 700, fg))
                                    wide(a.text(line, 15, 400, fg), 2)
                                },
                                LinearLayout.LayoutParams(0, WRAP, 1f),
                            )
                        },
                        if (ready) c.on else c.third,
                    )
                )
        when (s) {
            Shell.State.DENIED ->
                group.line(press("Allow", R.drawable.ic_check) { Shell.askPermission() })
            Shell.State.STOPPED ->
                group.line(
                    press("Open Shizuku", R.drawable.ic_arrow_forward) { Shell.openManager() }
                )
            Shell.State.MISSING ->
                group.line(
                    press("Get Shizuku", R.drawable.ic_download) {
                        a.open(
                            Intent(Intent.ACTION_VIEW, Uri.parse(Links.SHIZUKU)),
                            "This phone has no browser to open it with.",
                        )
                    }
                )
            else -> {}
        }
        group.line(
            gate(
                R.drawable.ic_tune,
                "Settings access",
                "Hidden settings, also with Shizuku off",
                Sys.canWriteSecure,
                if (ready) "Give" else null,
            ) {
                grant("pm grant ${a.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}")
            },
            gate(
                R.drawable.ic_text_fields,
                "Modify system settings",
                "Text size, timeout and the like",
                Sys.canWriteSystem,
                "Give",
            ) {
                a.open(
                    Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:${a.packageName}"),
                    )
                )
            },
        )
        val draw =
            gate(
                R.drawable.ic_layers,
                "Draw over apps",
                "Little meter, Palm guard and more",
                Sys.canDraw,
                "Give",
            ) {
                a.openOverlayAccess()
            }
        if (Build.VERSION.SDK_INT >= 33)
            group.line(
                draw,
                gate(
                    R.drawable.ic_notifications,
                    "Notifications",
                    "One quiet notice, only while needed",
                    a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED,
                    "Give",
                ) {
                    a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                },
            )
        else group.line(draw)
        if (ready && !(Sys.canWriteSecure && Sys.canWriteSystem && Sys.canDraw))
            group.line(
                press("Give all of it through Shizuku", R.drawable.ic_bolt) {
                    grant(
                        "pm grant ${a.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}; appops set ${a.packageName} WRITE_SETTINGS allow; " +
                            "appops set ${a.packageName} SYSTEM_ALERT_WINDOW allow; pm grant ${a.packageName} ${Manifest.permission.POST_NOTIFICATIONS}"
                    )
                }
            )
        body.wide(group, 12)
    }

    /** A tile that lights up once it's given. */
    private fun gate(
        icon: Int,
        title: String,
        line: String,
        given: Boolean,
        label: String?,
        act: () -> Unit,
    ): Piece {
        val fg = if (given) c.onOn else c.ink
        val v = a.column {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(
                a.row {
                    addView(
                        Badge(
                            a,
                            icon,
                            if (given) c.main else c.cardHigh,
                            if (given) c.onMain else c.soft,
                        )
                    )
                    addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
                    if (given) addView(a.icon(R.drawable.ic_check, fg))
                    else if (label != null)
                        addView(
                            a.text(label, 15, 700, c.onMain).apply {
                                background = round(c.main, 20)
                                setPadding(dp(16), dp(7), dp(16), dp(7))
                            }
                        )
                },
                LinearLayout.LayoutParams(FILL, dp(44)),
            )
            wide(a.text(title, 17, 700, fg), 12)
            wide(a.text(line, 14, 400, if (given) fg else c.soft), 2)
            if (!given && label == null) wide(a.text("Start Shizuku first", 14, 600, c.main), 4)
            contentDescription =
                "$title. $line. " +
                    if (given) "Given"
                    else if (label == null) "Start Shizuku first" else "Not given"
            if (!given && label != null) {
                role("android.widget.Button")
                setOnClickListener { act() }
            }
        }
        return Piece(v, if (given) c.on else c.card, if (!given && label != null) c.ink else null)
    }

    /** A card that is a button. */
    private fun press(
        label: String,
        icon: Int,
        color: Int = c.main,
        ink: Int = c.onMain,
        act: () -> Unit,
    ) =
        Piece(
            (a.button(label, icon) { act() } as IconText).apply {
                setTextColor(ink)
                tint(ink)
                textSize = 17f
                minimumHeight = dp(64)
            },
            color,
            ink,
        )

    private fun grant(cmd: String) = Work.io {
        val r = Shell.run(cmd)
        if (r.refused) Bus.say("Android refused: ${r.reason}") else Bus.say("Done")
        Bus.changed()
    }

    private fun wayOut() {
        val line =
            when {
                Shell.ready && Rescue.alive -> "Listening now, over any app."
                Shell.ready && Plugs.on().isEmpty() ->
                    "Works over any app. It listens while something is on."
                Shell.ready -> "Starting"
                else ->
                    "Without Shizuku it only works in this app, or while a filter or overlay is on and the volume isn't at its end."
            }
        body.wide(
            Cards(a)
                .line(
                    Piece(
                        a.column {
                            setPadding(dp(20), dp(22), dp(20), dp(20))
                            wide(PressArt(a))
                            wide(
                                a.text("Turns everything off", 19, 700, c.onSecond).apply {
                                    gravity = Gravity.CENTER
                                },
                                16,
                            )
                            wide(
                                a.text(line, 15, 400, c.onSecond).apply {
                                    gravity = Gravity.CENTER
                                },
                                2,
                            )
                        },
                        c.second,
                    )
                )
                .line(press("Practice", R.drawable.ic_touch_app) { Rescue.show(a) }),
            12,
        )
    }

    // What is unfolded in the list of changes. It stays that way when something is put back.
    private val open = HashSet<String>()
    private var every = false

    /**
     * The honest list: every setting this app has touched, with its old value. One line for each
     * tool, or it gets as long as the phone.
     */
    private fun changes() {
        val all = Ledger.all()
        if (all.isEmpty()) {
            body.wide(
                Cards(a)
                    .line(
                        Piece(
                            line(
                                R.drawable.ic_undo,
                                "Nothing",
                                "When a tool changes a setting, its old value is kept here.",
                            ),
                            c.card,
                        )
                    ),
                12,
            )
            return
        }
        val group = Cards(a)
        // The filters keep their notes under other names, and they belong together.
        val tools = all.reversed().groupBy { Toolbox.of(it.tool)?.id ?: FILTERS }.entries.toList()
        val shown = if (every || tools.size <= FEW + 1) tools else tools.take(FEW)
        for ((id, mine) in shown) {
            val tool = Toolbox.of(id)
            val icon = tool?.icon ?: R.drawable.ic_tune
            val name = tool?.name ?: "Filters"
            if (mine.size == 1) {
                val e = mine[0]
                group.line(
                    Piece(
                        line(
                            icon,
                            name,
                            if (e.label == name) was(e) else "${e.label}. ${was(e)}",
                            back(e),
                        ),
                        c.card,
                    )
                )
                continue
            }
            val on = id in open
            group.line(
                Piece(
                    line(
                            icon,
                            name,
                            "${mine.size} changes",
                            a.icon(
                                    if (on) R.drawable.ic_keyboard_arrow_up
                                    else R.drawable.ic_keyboard_arrow_down,
                                    c.soft,
                                )
                                .apply {
                                    layoutParams = LinearLayout.LayoutParams(dp(48), dp(24))
                                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                                },
                        )
                        .apply {
                            fold("$name, ${mine.size} changes", on) {
                                if (!open.remove(id)) open += id
                            }
                        },
                    c.card,
                    c.ink,
                )
            )
            if (!on) continue
            for (e in mine) group.line(
                Piece(
                    a.row {
                        setPadding(dp(74), dp(6), dp(10), dp(6))
                        minimumHeight = dp(60)
                        addView(
                            a.column {
                                addView(a.text(e.label, 16, 600))
                                addView(a.text(was(e), 14, 400, c.soft))
                            },
                            LinearLayout.LayoutParams(0, WRAP, 1f),
                        )
                        gap(10)
                        addView(back(e))
                    },
                    c.card,
                )
            )
            group.line(
                Piece(
                    a.row {
                        setPadding(dp(74), dp(4), dp(20), dp(4))
                        minimumHeight = dp(56)
                        addView(a.text("Put all ${mine.size} back", 16, 700, c.main))
                        role("android.widget.Button")
                        setOnClickListener {
                            Work.io {
                                mine
                                    .map { Ledger.restore(it) }
                                    .let { l ->
                                        Bus.report(
                                            l.firstOrNull { !it.ok } ?: Res(true, "Put back")
                                        )
                                    }
                                Bus.changed()
                            }
                        }
                    },
                    c.card,
                    c.ink,
                )
            )
        }
        if (shown.size < tools.size || every && tools.size > FEW + 1)
            group.line(
                Piece(
                    a.text(
                            if (every) "Show less" else "Show ${tools.size - shown.size} more",
                            16,
                            700,
                            c.main,
                        )
                        .apply {
                            gravity = Gravity.CENTER
                            minimumHeight = dp(56)
                            fold(text.toString(), every) { every = !every }
                        },
                    c.card,
                    c.ink,
                )
            )
        group.line(
            press("Unplug everything", R.drawable.ic_power_off, c.warnBox, c.onWarnBox) {
                Work.io {
                    Bus.report(Plugs.unplugAll())
                    Bus.changed()
                }
            }
        )
        body.wide(group, 12)
        body.wide(
            a.text(
                "Do this before you uninstall the app. Android won't put these back for you.",
                14,
                400,
                c.soft,
            ),
            10,
        )
    }

    private fun was(e: Ledger.Entry) =
        if (e.table == null) "Can be undone" else "It was ${e.before?.take(60) ?: "not set"}"

    private fun back(e: Ledger.Entry) =
        a.iconButton(R.drawable.ic_undo, "Put back ${e.label}", Color.TRANSPARENT, c.main) {
            Work.io {
                Bus.report(Ledger.restore(e))
                Bus.changed()
            }
        }

    /**
     * Opens and closes a part of the list. The page is built again, so the finger stays where it
     * was.
     */
    private fun View.fold(label: String, on: Boolean, flip: () -> Unit) {
        contentDescription = label
        role("android.widget.Button")
        if (Build.VERSION.SDK_INT >= 30) stateDescription = if (on) "Open" else "Closed"
        setOnClickListener {
            flip()
            update()
        }
    }

    private fun options() {
        body.wide(
            Cards(a)
                .line(
                    toggle(
                        R.drawable.ic_dark_mode,
                        "Pure black",
                        "The dark theme in black and white, with no colors",
                        home.getBoolean("black", false),
                    ) {
                        home.edit().putBoolean("black", it).apply()
                        a.recreate()
                    }
                )
                .line(
                    toggle(
                        R.drawable.ic_power,
                        "Plug back in after a restart",
                        "Filters and overlays return by themselves. Shizuku tools wait for Shizuku.",
                        home.getBoolean("after_restart", false),
                    ) {
                        home.edit().putBoolean("after_restart", it).apply()
                        BootReceiver.enable(it || AppLock.isOn())
                    }
                ),
            12,
        )
    }

    private fun credits() {
        body.wide(
            Cards(a)
                .line(
                    thanks(
                        R.drawable.ic_adb,
                        "Shizuku API",
                        "Adb rights for apps, by RikkaW. MIT.",
                        "shizuku-MIT.txt",
                    )
                )
                .line(
                    thanks(
                        R.drawable.ic_text_fields,
                        "Gabarito",
                        "The font, by Naipe Foundry. OFL.",
                        "gabarito-OFL.txt",
                    )
                )
                .line(
                    thanks(
                        R.drawable.ic_star,
                        "Material Symbols",
                        "The icons, by Google. Apache 2.0.",
                        "apache-2.0.txt",
                    )
                )
                .line(
                    thanks(
                        R.drawable.ic_github,
                        "Octicons",
                        "The GitHub icon, by GitHub. MIT.",
                        "octicons-MIT.txt",
                    )
                )
                .line(
                    thanks(
                        R.drawable.ic_mobile_code,
                        "Kotlin",
                        "The language, by JetBrains. Apache 2.0.",
                        "apache-2.0.txt",
                    )
                ),
            12,
        )
    }

    /** A piece of work, with its license one tap away. */
    private fun thanks(icon: Int, name: String, what: String, file: String) =
        Piece(
            line(icon, name, what, a.icon(R.drawable.ic_chevron_right, c.soft)).apply {
                role("android.widget.Button")
                setOnClickListener {
                    a.sheet {
                        addView(a.text(name, 24, 700))
                        wide(
                            a.text(
                                    a.assets.open("licenses/$file").bufferedReader().useLines {
                                        unwrap(it)
                                    },
                                    14,
                                    400,
                                    c.soft,
                                )
                                .apply {
                                    setTextIsSelectable(true)
                                    // The GPL is long, and careful line breaks take their time.
                                    breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
                                },
                            12,
                        )
                    }
                }
            },
            c.card,
            c.ink,
        )

    /** License files break their lines for a wide screen. This gives a phone whole paragraphs. */
    private fun unwrap(lines: Sequence<String>) = buildString {
        var going = false
        for (l in lines) {
            val t = l.trim()
            if (going && t.isNotEmpty()) append(' ') else if (isNotEmpty()) append('\n')
            append(t)
            going = t.length > 50 && t.any { it.isLetter() }
        }
    }

    private fun line(icon: Int, title: String, line: String, end: View? = null) = a.row {
        setPadding(dp(16), dp(12), dp(if (end == null) 20 else 10), dp(12))
        minimumHeight = dp(76)
        addView(Badge(a, icon, c.on, c.onOn))
        gap(14)
        addView(
            a.column {
                addView(a.text(title, 17, 600))
                addView(a.text(line, 14, 400, c.soft))
            },
            LinearLayout.LayoutParams(0, WRAP, 1f),
        )
        if (end != null) {
            gap(10)
            addView(end)
        }
    }

    private fun toggle(
        icon: Int,
        title: String,
        line: String,
        on: Boolean,
        flip: (Boolean) -> Unit,
    ): Piece {
        val sw = SwitchView(a, c, title, flip).apply { set(on) }
        return Piece(
            line(icon, title, line, sw).apply {
                setPadding(paddingLeft, paddingTop, dp(16), paddingBottom)
                setOnClickListener { sw.performClick() }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            c.card,
            c.ink,
        )
    }

    /** Android only asks a few times. After that, its own page is the way. */
    fun answered(p: Array<out String>, r: IntArray) {
        if (
            r.isNotEmpty() &&
                r[0] != PackageManager.PERMISSION_GRANTED &&
                !a.shouldShowRequestPermissionRationale(p[0])
        )
            a.open(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName)
            )
        a.onChanged()
    }

    companion object {
        private const val FILTERS = "-"
        private const val FEW = 4
    }
}
