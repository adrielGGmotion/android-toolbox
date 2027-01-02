package io.github.adrielggmotion.toolbox

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.LinearLayout

/**
 * The last times something was refused, kept on the phone for the report. Tool names and reasons
 * only.
 */
object Trouble {
    private const val KEY = "trouble"

    @Synchronized
    fun note(tool: String, why: String) {
        val line = "$tool: ${why.replace('\n', ' ').take(200)}"
        val all = all()
        if (all.lastOrNull() != line)
            home.edit().putString(KEY, (all + line).takeLast(20).joinToString("\n")).apply()
    }

    fun all(): List<String> = home.getString(KEY, null)?.lines().orEmpty()
}

/**
 * Facts about this phone that decide which tools can work. Nothing about the person: no apps,
 * accounts, numbers or names.
 */
object Report {
    /** Settings that only some phones have. The report says which ones are there. */
    private val known =
        listOf(
            Sys.SECURE to "refresh_rate_mode",
            Sys.SYSTEM to "peak_refresh_rate",
            Sys.SYSTEM to "min_refresh_rate",
            Sys.SECURE to "reduce_bright_colors_activated",
            Sys.SECURE to "accessibility_display_inversion_enabled",
            Sys.SECURE to "accessibility_display_daltonizer_enabled",
            Sys.SECURE to "night_display_activated",
            Sys.SYSTEM to "blue_light_filter",
            Sys.SYSTEM to "blue_light_filter_opacity",
            Sys.SYSTEM to "blue_light_filter_adaptive_mode",
            Sys.SYSTEM to "screen_mode_setting",
            Sys.SYSTEM to "high_contrast",
            Sys.SECURE to "color_lens_switch",
            Sys.SECURE to "color_lens_type",
            Sys.SYSTEM to "aod_mode",
            Sys.SYSTEM to "vivid_screen_mode",
            Sys.GLOBAL to "sem_enhanced_cpu_responsiveness",
            Sys.GLOBAL to "low_power",
            Sys.SECURE to "icon_blacklist",
            Sys.SECURE to "back_gesture_inset_scale_left",
            Sys.SECURE to "theme_customization_overlay_packages",
            Sys.SECURE to "font_weight_adjustment",
        )

    /** Runs off the main thread. */
    fun make(check: String?): String = buildString {
        fun prop(n: String) =
            Shell.run("getprop $n").takeIf { it.ok }?.out?.trim()?.ifEmpty { null } ?: "?"
        val ready = Shell.ready
        line("Android Toolbox ${BuildInfo.NAME} (${BuildInfo.CODE})")
        line(
            "Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), patch ${Build.VERSION.SECURITY_PATCH}"
        )
        if (ready) {
            if (isSamsung) line("One UI: ${prop("ro.build.version.oneui")}")
            line("Chip: ${prop("ro.soc.model")}")
        }
        line("Shizuku: ${Shell.state.name.lowercase()}${if (ready) ", user ${Shell.uid}" else ""}")
        line(
            "Access: secure ${yes(Sys.canWriteSecure)}, system ${yes(Sys.canWriteSystem)}, draw ${yes(Sys.canDraw)}"
        )
        val m =
            ScreenLook.screen.supportedModes
                .map { "${it.physicalWidth}x${it.physicalHeight}@${Math.round(it.refreshRate)}" }
                .distinct()
        line("Screen: ${m.joinToString(" ")}")
        line("")
        line(
            "Out of screenshots: wanted ${ScreenLook.clean}, copy ${ScreenLook.verdict("hidden") ?: "not checked"}, display copy ${ScreenLook.verdict("display") ?: "fine so far"}, seen by eye ${ScreenLook.eyes ?: "not asked"}"
        )
        line(
            "Filters now: " +
                ScreenLook.how.entries
                    .joinToString(", ") { "${it.key} ${it.value.name.lowercase()}" }
                    .ifEmpty { "none on" }
        )
        line(
            "Way: ${ScreenLook.pick}, area ${ScreenLook.verdict(ScreenEngine.AREA) ?: "not tried"}, copy ${ScreenLook.verdict(ScreenEngine.COPY) ?: "not tried"}"
        )
        ScreenLook.log.forEach { line("- $it") }
        Finger.facts().forEach { line(it) }
        if (check != null) {
            line("")
            line("Check")
            append(check.trim())
            line("")
        }
        line("")
        line(
            "Settings here: " +
                known
                    .mapNotNull { (t, k) -> Sys.get(t, k)?.let { "$k=${it.take(12)}" } }
                    .joinToString(", ")
        )
        val bad = Trouble.all()
        if (bad.isNotEmpty()) {
            line("")
            line("Refused lately")
            bad.forEach { line("- $it") }
        }
    }

    private fun StringBuilder.line(s: String) {
        append(s).append('\n')
    }

    private fun yes(b: Boolean) = if (b) "yes" else "no"
}

/** Which way each filter works on this phone, with a report to copy. */
fun Page.filterCheck() {
    note(
        "Phones differ in what they let an app do. This page tries every way to change the screen and shows which ones work here."
    )
    val state = card(18) {}
    var found: Map<String, String> = home.getString("filter_check", null)?.let(::parse).orEmpty()
    var raw = home.getString("filter_check", null)
    var busy = false

    fun mark(v: String?): Pair<Int, Int> =
        when (v?.substringBefore(' ')) {
            ScreenEngine.GOOD,
            "yes" -> R.drawable.ic_check to c.main
            ScreenEngine.BAD,
            "no" -> R.drawable.ic_close to c.warn
            null -> R.drawable.ic_more_vert to c.soft
            else -> R.drawable.ic_visibility to c.soft
        }

    fun row(title: String, line: String, v: String?) {
        val (icon, color) = mark(v)
        state.wide(
            a.row {
                addView(
                    a.column {
                        addView(a.text(title, 16, 600))
                        addView(a.text(line, 14, 400, c.soft))
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(12) },
                )
                addView(
                    a.icon(icon, color, 24).apply {
                        contentDescription =
                            when (icon) {
                                R.drawable.ic_check -> "Works"
                                R.drawable.ic_close -> "Doesn't work"
                                R.drawable.ic_visibility -> "Not sure"
                                else -> "Not checked"
                            }
                    }
                )
                minimumHeight = dp(56)
            },
            6,
        )
    }

    fun show() {
        state.removeAllViews()
        row("On the screen itself", "Exact colors, the status bar too", found["area"])
        row(
            "On a live copy",
            "Exact colors, a bit more work for the phone",
            if (ScreenLook.eyes == "no") "${ScreenEngine.UNSURE} not seen" else found["copy"],
        )
        if (found["root"] != null || Shell.uid == 0)
            row("In the screen driver", "Best of all, needs root", found["root"])
        row("Pixel dots", "As a layer above everything", found["dots"])
        row("Dots stay out of screenshots", "Only you see them", found["dots_hidden"])
        row(
            "Window on top",
            "Works without Shizuku, but less exact",
            if (Sys.canDraw) "yes" else null,
        )
    }
    live { show() }

    fun check(root: Boolean) {
        if (busy) return
        if (!Shell.ready) return ToolActions.needSheet(a, tool, Shell.needText())
        busy = true
        a.say("Checking. The screen turns red for a moment.")
        io {
            val r = Shell.checkScreen(root)
            if (r != null) {
                home.edit().putString("filter_check", r).apply()
                raw = r
                found = parse(r)
                for (w in listOf(ScreenEngine.AREA, ScreenEngine.COPY)) found[w]
                    ?.substringBefore(' ')
                    ?.let { if (it != ScreenEngine.UNSURE) ScreenLook.verdict(w, it) }
            }
            // The check took the filters down, so put back what was on.
            Held.resume()
            busy = false
            Bus.say(if (r == null) "Shizuku didn't answer. Try again." else "Done")
            Bus.changed()
        }
    }

    button("Check this phone", R.drawable.ic_play_arrow, Screen.Style.MAIN) { check(false) }
    button("Copy the report", R.drawable.ic_content_copy, top = 10) {
        Work.load({ Report.make(raw) }) { text ->
            a.sheet { close ->
                addView(a.text("Report", 24, 700))
                wide(
                    a.text(
                        "This is all of it. It's about the phone, not about you.",
                        15,
                        400,
                        c.soft,
                    ),
                    4,
                )
                wide(
                    a.text(text, 12, 400).apply {
                        mono()
                        setTextIsSelectable(true)
                        background = round(c.card, 18)
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        maxLines = 16
                        movementMethod = android.text.method.ScrollingMovementMethod()
                    },
                    14,
                )
                wide(
                    a.button("Copy", R.drawable.ic_content_copy, Screen.Style.MAIN) {
                        a.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Android Toolbox", text))
                        close()
                        a.say("Copied")
                    },
                    14,
                )
            }
        }
    }

    chips(
        "Way to use",
        listOf(
            "auto" to "Best one",
            "area" to "Screen itself",
            "copy" to "Live copy",
            "root" to "Root",
            "setting" to "Android's own",
            "window" to "Window",
        ),
        { ScreenLook.pick },
    ) { p ->
        ScreenLook.pick = p
        io {
            Held.resume()
            Bus.changed()
        }
    }
    cleanFilters()
    button("Check root too", R.drawable.ic_key, Screen.Style.PLAIN, 10) { check(true) }
    note(
        "If a tool acts up, copy the report and add it to an issue on GitHub. Nothing personal is in it."
    )
}

fun Page.cleanFilters() {
    if (!ScreenLook.mayHide) return
    toggle(
        "Keep filters out of screenshots",
        "Uses a live copy of the screen, which costs a little battery. Not every phone shows it, so you look first.",
        { ScreenLook.hides },
    ) {
        if (it) Look.ask(a)
        else {
            ScreenLook.clean = false
            io {
                Held.resume()
                Bus.changed()
            }
        }
    }
}

/**
 * Asks if the hidden copy can be seen. There are two ways to make it, and the first may be the only
 * one that fails. Without an answer the filter goes back to the screen itself, where it's sure to
 * show.
 */
object Look {
    private const val SECONDS = 12
    private const val TRY = "red"

    fun ask(a: Screen) {
        if (ScreenLook.trial != null) return
        if (!Shell.ready) return a.say(Shell.needText())
        val pick = ScreenLook.pick
        val clean = ScreenLook.clean
        // Without a filter there's nothing to look at.
        val lent = Held.all().none { it in ScreenLook.colors }

        fun end(seen: String?) = Work.io {
            ScreenLook.trial = null
            ScreenLook.eyes = seen ?: "no"
            if (seen == null) {
                ScreenLook.pick = pick
                ScreenLook.clean = clean
            }
            if (lent) Held.turn(TRY, false)
            Held.resume()
            Bus.changed()
            Bus.say(
                if (seen == null) "This phone can't hide it. The filter is back where you see it."
                else "It stays out of screenshots now"
            )
        }

        fun step(copy: String) {
            Work.io {
                ScreenLook.trial = copy
                ScreenLook.pick = "auto"
                ScreenLook.clean = true
                if (lent && copy == ScreenLook.DISPLAY) Held.turn(TRY, true) else Held.resume()
                val there = ScreenLook.how.values.any { it == ScreenLook.How.COPY }
                Work.ui {
                    fun next() = if (copy == ScreenLook.DISPLAY) step(ScreenLook.FROM_AREA) else end(null)
                    if (!there) next()
                    else if (a.isFinishing || a.isDestroyed) end(null)
                    else question(a, copy) { if (it) end(copy) else next() }
                }
            }
        }
        step(ScreenLook.DISPLAY)
    }

    private fun question(a: Screen, copy: String, done: (Boolean) -> Unit) {
        var open = true
        var left = SECONDS
        lateinit var number: android.widget.TextView
        val d =
            a.sheet { close ->
                fun say(yes: Boolean) {
                    if (!open) return
                    open = false
                    close()
                    done(yes)
                }
                addView(
                    a.text(
                        if (copy == ScreenLook.DISPLAY) "Do you see the filter?"
                        else "And now, do you see it?",
                        24,
                        700,
                    )
                )
                number = a.text("", 16, 400, a.c.soft)
                wide(number, 8)
                wide(
                    a.row {
                        addView(
                            a.button("No", R.drawable.ic_close) { say(false) },
                            LinearLayout.LayoutParams(0, WRAP, 1f),
                        )
                        addView(
                            a.button("I see it", R.drawable.ic_check, Screen.Style.MAIN) {
                                say(true)
                            },
                            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(10) },
                        )
                    },
                    20,
                )
            }
        val tick =
            object : Runnable {
                override fun run() {
                    if (!open) return
                    number.text = "If the colors look normal, it's no. Goes back in $left."
                    if (left-- > 0) number.postDelayed(this, 1000) else d.dismiss()
                }
            }
        // The sheet's own dark veil would look like a filter.
        d.window?.setDimAmount(0f)
        d.setOnDismissListener {
            if (open) {
                open = false
                done(false)
            }
        }
        tick.run()
    }
}

private fun parse(s: String) =
    s.lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
