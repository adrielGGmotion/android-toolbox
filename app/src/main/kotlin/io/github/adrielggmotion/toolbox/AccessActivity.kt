package io.github.adrielggmotion.toolbox

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** Who made it, what the app may do, what it has changed, and a few options. */
class AccessActivity : Screen() {
    private lateinit var body: LinearLayout
    private val me by lazy { MeCards(this) } // One for as long as the page is open, so it keeps its turn.
    private lateinit var gates: android.view.View

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        body = column()
        root.addView(ScrollView(this).apply { addView(body); isVerticalScrollBarEnabled = false
            // Who comes here for a missing permission doesn't have to look for it.
            if (state == null && intent.hasExtra(GATES)) post { scrollTo(0, gates.top - insetTop - dp(16)) }
        }, FrameLayout.LayoutParams(FILL, FILL))
    }

    override fun onInsets() = body.setPadding(dp(20), insetTop + dp(8), dp(20), insetBottom + dp(40))

    private fun head(s: String) = text(s, 22, 700).apply { isAccessibilityHeading = true }.also { body.wide(it, 34) }

    override fun onChanged() {
        body.removeAllViews()
        body.addView(iconButton(R.drawable.ic_arrow_back, "Back", Color.TRANSPARENT) { finish() }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = -dp(10) }
        })
        body.wide(text("Settings", 34, 800).apply { letterSpacing = -.02f }, 14)
        body.wide(me, 14)

        gates = head("Access")
        body.wide(text("Each tool says what it needs. You choose what to give.", 17, 400, c.soft), 2)
        shizuku()
        val s = Shell.ready
        gate("Settings access", "Changes hidden settings with Shizuku off, even after a restart.", Sys.canWriteSecure,
            if (s) "Give" else null) { grant("pm grant $packageName ${Manifest.permission.WRITE_SECURE_SETTINGS}") }
        gate("Modify system settings", "Text size, screen timeout and other normal settings.", Sys.canWriteSystem, "Give") {
            open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        }
        gate("Draw over apps", "Force rotation, Palm guard, Little meter, and filters without Shizuku.", Sys.canDraw, "Give") { openOverlayAccess() }
        if (Build.VERSION.SDK_INT >= 33) gate(
            "Notifications", "One quiet notice while a filter is on, with a button to turn it off.",
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED, "Give"
        ) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
        if (s && !(Sys.canWriteSecure && Sys.canWriteSystem && Sys.canDraw)) body.wide(button("Give all of it through Shizuku", R.drawable.ic_bolt, Style.MAIN) {
            grant(
                "pm grant $packageName ${Manifest.permission.WRITE_SECURE_SETTINGS}; appops set $packageName WRITE_SETTINGS allow; " +
                    "appops set $packageName SYSTEM_ALERT_WINDOW allow; pm grant $packageName ${Manifest.permission.POST_NOTIFICATIONS}"
            )
        }, 16)

        wayOut()
        changes()

        head("Options")
        toggle("Pure black", "Real black in the dark theme.", home.getBoolean("black", false)) {
            home.edit().putBoolean("black", it).apply(); recreate()
        }
        toggle("Plug back in after a restart", "Filters and overlays return by themselves. Shizuku tools wait for Shizuku.", home.getBoolean("after_restart", false)) {
            home.edit().putBoolean("after_restart", it).apply(); BootReceiver.enable(it || AppLock.isOn())
        }

        head("About")
        body.wide(text("Android Toolbox ${BuildInfo.NAME}. No internet permission, no trackers, no ads.", 15, 400, c.soft), 8)
        body.wide(text("Font: Gabarito by Naipe Foundry (OFL). Icons: Material Symbols by Google (Apache 2.0). Shizuku API by RikkaW (MIT).", 15, 400, c.soft), 8)
    }

    private fun shizuku() {
        val s = Shell.state
        val (title, line, label, act) = when (s) {
            Shell.State.READY -> listOf("Shizuku is on", "Tools can do what adb can do, without a computer.", null, null)
            Shell.State.DENIED -> listOf("Shizuku is waiting for a yes", "It's running. Allow Android Toolbox to use it.", "Allow", { Shell.askPermission() })
            Shell.State.STOPPED -> listOf("Shizuku is off", "Open Shizuku and start it with wireless debugging. It stops when the phone restarts.", "Open Shizuku", { Shell.openManager() })
            Shell.State.MISSING -> listOf("Shizuku isn't installed", "It's a free, open source app that lends adb rights to other apps. Get it from shizuku.rikka.app, or from the store you use.", null, null)
        }
        val good = s == Shell.State.READY
        body.wide(column {
            background = round(if (good) c.on else c.third, 28)
            setPadding(dp(22), dp(18), dp(22), dp(18))
            val fg = if (good) c.onOn else c.onThird
            addView(row {
                addView(icon(if (good) R.drawable.ic_check else R.drawable.ic_terminal, fg))
                gap(12)
                addView(text(title as String, 20, 700, fg))
            })
            wide(text(line as String, 15, 400, fg), 6)
            @Suppress("UNCHECKED_CAST")
            if (label != null) addView(button(label as String, style = Style.MAIN) { (act as () -> Unit)() }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(14) })
        }, 20)
    }

    private fun gate(title: String, line: String, given: Boolean, label: String?, act: () -> Unit) = body.wide(row {
        background = round(c.card, 24)
        setPadding(dp(20), dp(14), dp(14), dp(14))
        minimumHeight = dp(72)
        addView(column {
            addView(text(title, 17, 600))
            addView(text(line, 14, 400, c.soft))
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(12) })
        if (given) addView(icon(R.drawable.ic_check, c.main).apply { contentDescription = "Given" }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) })
        else if (label != null) addView(button(label) { act() })
        else addView(text("Start Shizuku first", 14, 500, c.soft).apply { maxWidth = dp(90); gravity = android.view.Gravity.END })
    }, 10)

    private fun grant(cmd: String) = Work.io {
        val r = Shell.run(cmd)
        if (r.refused) Bus.say("Android refused: ${r.reason}") else Bus.say("Done")
        Bus.changed()
    }

    private fun wayOut() {
        head("The way out")
        body.wide(column {
            background = round(c.card, 28)
            setPadding(dp(22), dp(18), dp(22), dp(18))
            addView(text("Volume Up, Up, Down, Up", 19, 700))
            wide(text("Turns everything off, over any app.", 15, 400, c.soft), 2)
            val (icon, line) = when {
                Shell.ready && (Rescue.alive || Plugs.on().isEmpty()) -> R.drawable.ic_check to if (Rescue.alive) "Listening now" else "Ready. It listens while something is on."
                Shell.ready -> R.drawable.ic_info to "Starting"
                else -> R.drawable.ic_warning to "Without Shizuku it only works in this app, or while a filter or overlay is on and the volume isn't at its end."
            }
            wide(row { addView(icon(icon, c.main, 20)); gap(10); addView(text(line, 15, 500), LinearLayout.LayoutParams(0, WRAP, 1f)) }, 12)
            addView(button("Practice") { Rescue.show(this@AccessActivity) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(14) })
        }, 14)
    }

    /** The honest list: every setting this app has touched, with its old value. */
    private fun changes() {
        head("What I changed")
        val all = Ledger.all()
        if (all.isEmpty()) {
            body.wide(text("Nothing. When a tool changes a setting, the old value is kept here until you unplug it.", 15, 400, c.soft), 8)
            return
        }
        for (e in all.reversed()) body.wide(row {
            background = round(c.card, 20)
            setPadding(dp(20), dp(10), dp(8), dp(10))
            addView(column {
                addView(text(e.label, 16, 600))
                addView(text(
                    "${Toolbox.of(e.tool)?.name ?: "Filters"}. " + if (e.table == null) "Can be undone" else "It was ${e.before?.take(60) ?: "not set"}", 14, 400, c.soft
                ))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(iconButton(R.drawable.ic_undo, "Put back ${e.label}", Color.TRANSPARENT, c.main) { Work.io { Bus.report(Ledger.restore(e)); Bus.changed() } })
        }, 8)
        body.wide(button("Unplug everything", R.drawable.ic_power_off, Style.WARN) {
            Work.io { Bus.report(Plugs.unplugAll()); Bus.changed() }
        }, 14)
        body.wide(text("Do this before you uninstall the app. Android won't put these back for you.", 14, 400, c.soft), 8)
    }

    private fun toggle(title: String, line: String, on: Boolean, flip: (Boolean) -> Unit) = body.wide(row {
        val sw = SwitchView(this@AccessActivity, c, title, flip).apply { set(on) }
        minimumHeight = dp(56)
        addView(column {
            addView(text(title, 17, 600))
            addView(text(line, 14, 400, c.soft))
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(14) })
        addView(sw)
        setOnClickListener { sw.performClick() }
        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, 12)

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r[0] != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(p[0]))
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        onChanged()
    }

    companion object {
        private const val GATES = "gates"
        fun gates(c: android.content.Context) = Intent(c, AccessActivity::class.java).putExtra(GATES, true)
    }
}
