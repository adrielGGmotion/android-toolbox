package io.github.adrielggmotion.toolbox

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout

// Pages of the Look and feel group.

private val seeds =
    listOf(
            0xFF6A00,
            0xE8453C,
            0xD81B72,
            0x8E3FD0,
            0x3F5BD9,
            0x0091C8,
            0x00897B,
            0x2E9E4A,
            0x9BAA00,
            0xF2B400,
            0x8D6040,
            0x607080,
        )
        .map { it or (0xFF shl 24) }

/** The colors apps get right now. */
fun Page.paletteStrip() {
    val ids =
        listOf(
            android.R.color.system_accent1_600,
            android.R.color.system_accent1_200,
            android.R.color.system_accent2_600,
            android.R.color.system_accent2_200,
            android.R.color.system_accent3_600,
            android.R.color.system_accent3_200,
            android.R.color.system_neutral1_800,
            android.R.color.system_neutral1_100,
        )
    val strip = a.row {
        background = round(Color.TRANSPARENT, 26)
        clipToOutline = true
    }
    card(18) {
        addView(a.text("Your colors right now", 15, 500, c.soft))
        wide(strip, 10)
    }
    live {
        strip.removeAllViews()
        for (id in ids) strip.addView(
            View(a).apply { setBackgroundColor(a.getColor(id)) },
            LinearLayout.LayoutParams(0, dp(64), 1f),
        )
    }
}

fun Page.colorPalette() {
    paletteStrip()
    named("Start from", View(a).apply { visibility = View.GONE })
    swatches(seeds, { cfg.int("seed", seeds[0]) }) { save("seed", it) }
    chips("Style", Plugs.paletteStyles, { cfg.str("style", "VIBRANT") }) { save("style", it) }
    head("Your own color")
    mixer("seed", seeds[0])
    if (android.os.Build.VERSION.SDK_INT >= 34)
        knob("Extra contrast", "contrast", 0, 100, 0, 50) {
            if (it == 0) "Normal" else if (it == 50) "Medium" else "High"
        }
    note(
        "Apps change at once, with no restart. If the strip above stays the same, your phone keeps its colors somewhere else." +
            if (isSamsung)
                " One UI does this when its own Color palette is on, so turn that on in Wallpaper and style first."
            else ""
    )
    button("Some apps have the wrong color?", R.drawable.ic_rule) { ToolActivity.open(a, "sets") }
    how(
        "Android keeps the chosen color and style in one hidden setting. Its theme service reads it and builds every shade.",
        "settings put secure theme_customization_overlay_packages {...}",
    )
}

fun Page.animationSpeed() {
    val ball = View(a).apply { background = round(c.main, 20) }
    val track = card(18) { addView(ball, LinearLayout.LayoutParams(dp(40), dp(40))) }
    var right = false
    fun go() {
        right = !right
        val room = (track.width - track.paddingLeft - track.paddingRight - ball.width).toFloat()
        // The view animator already follows Android's own scale, so take that out for a fair
        // preview.
        val now =
            android.animation.ValueAnimator.getDurationScale().takeIf { it > 0 }
                ?: return run { ball.translationX = if (right) room else 0f }
        ball
            .animate()
            .translationX(if (right) room else 0f)
            .setInterpolator(ease)
            .setDuration((350 * cfg.int("window", 50) / 100f / now).toLong())
            .start()
    }
    track.setOnClickListener { go() }
    chips(
        "All at once",
        listOf(0 to "None", 25 to "0.25x", 50 to "0.5x", 75 to "0.75x", 150 to "1.5x", 500 to "5x"),
        {
            val w = cfg.int("window", 50)
            if (w == cfg.int("transition", 50) && w == cfg.int("animator", 50)) w else -1
        },
    ) {
        cfg.set("transition", it)
        cfg.set("animator", it)
        save("window", it)
        go()
    }
    head("One by one")
    val f = { v: Int -> "${(v / 100f).trim()}x" }
    knob("Windows", "window", 0, 200, 50, 5, 100, f)
    knob("Between screens", "transition", 0, 200, 50, 5, 100, f)
    knob("Inside apps", "animator", 0, 200, 50, 5, 100, f)
    note(
        "Tap the card to see it move. Half speed feels like a faster phone. None can break apps that wait for an animation to end."
    )
    how(
        "The three scales from Developer options, with every step in between.",
        "settings put global window_animation_scale 0.5",
        "settings put global transition_animation_scale 0.5",
        "settings put global animator_duration_scale 0.5",
    )
}

fun Page.darkTheme() {
    note("Turning it off goes back to what you had, a schedule included.")
    how("One command to the service that decides day or night.", "cmd uimode night yes")
}

fun Page.forceDark() {
    note(
        "Close and open an app again to see it. Most turn out fine. A few get unreadable, and pictures can look odd.",
        R.drawable.ic_warning,
    )
    note(
        "Android forgets this when the phone restarts. Apps with a real dark theme are left alone."
    )
    how(
        "Android can darken a light app while drawing it. This is the developer switch for that.",
        "setprop debug.hwui.force_dark true",
    )
}

fun Page.statusBar() {
    fun hidden() = cfg.str("hidden", "").split(',').filter { it.isNotEmpty() }.toSet()
    val art =
        StatusArt(
            a,
            {
                listOf(
                    if ("clock" in hidden()) ""
                    else if (cfg.flag("seconds", false)) "09:41:26" else "09:41"
                )
            },
            {
                val gone = hidden()
                listOf(
                        "alarm_clock" to R.drawable.ic_schedule,
                        "bluetooth" to R.drawable.ic_bluetooth,
                        "volume" to R.drawable.ic_volume_off,
                        "wifi" to R.drawable.ic_wifi,
                        "mobile" to R.drawable.ic_signal_cellular_alt,
                        "battery" to R.drawable.ic_battery_full,
                    )
                    .filter { it.first !in gone }
                    .map { it.second }
            },
        )
    hero(art, 104)
    live { art.invalidate() }
    checks("Hide", Plugs.barIcons, { hidden() }) { save("hidden", it.joinToString(",")) }
    flag(
        "Seconds on the clock",
        "The screen redraws every second, so it uses a little more battery.",
        "seconds",
        false,
    )
    note(
        "This is part of Android itself." +
            if (isSamsung)
                " One UI follows it for some icons and ignores it for others, so watch the status bar while you tap."
            else ""
    )
    how(
        "A list of icons that the status bar should skip.",
        "settings put secure icon_blacklist rotate,volume",
        "settings put secure clock_seconds 1",
    )
}

fun Page.cleanBar() {
    val art =
        StatusArt(
            a,
            {
                listOf(cfg.str("clock", "1200").let { "${it.take(2)}:${it.drop(2)}" }) +
                    if (cfg.flag("notes", false)) listOf(R.drawable.ic_notifications)
                    else emptyList()
            },
            {
                val m = cfg.str("mobile", "none")
                listOfNotNull(
                    R.drawable.ic_wifi.takeIf { cfg.flag("wifi", true) },
                    when (m) {
                        "lte" -> "4G"
                        "5g" -> "5G"
                        else -> null
                    },
                    R.drawable.ic_signal_cellular_alt.takeIf { m != "hide" },
                    R.drawable.ic_bolt.takeIf { cfg.flag("bolt", false) },
                    "${cfg.int("battery", 100)}%",
                )
            },
        )
    hero(art, 104)
    live { art.invalidate() }
    chips(
        "Clock",
        listOf("0930" to "09:30", "1200" to "12:00", "1337" to "13:37", "2222" to "22:22"),
        { cfg.str("clock", "1200") },
    ) {
        save("clock", it)
    }
    knob("Battery", "battery", 5, 100, 100, 5)
    flag("Keep notification icons", null, "notes", false)
    flag("Charging bolt", null, "bolt", false)
    flag("Wi-Fi", null, "wifi", true)
    pick(
        "Mobile signal",
        "mobile",
        "none",
        listOf("none" to "Bars only", "lte" to "4G", "5g" to "5G", "hide" to "Hidden"),
    )
    note("Only the picture changes. The real clock, battery and signal keep working underneath.")
    how(
        "Android's demo mode, made for store screenshots.",
        "settings put global sysui_demo_allowed 1",
        "am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1200",
    )
}

fun Page.backGesture() {
    val phone =
        PhoneArt(a, c) { g, w, h, p ->
            article(g, w, h, p, c.cardHigh)
            p.color = c.main
            val unit = w * .10f
            g.drawRect(0f, 0f, unit * cfg.int("left", 50) / 100f, h, p)
            g.drawRect(w - unit * cfg.int("right", 50) / 100f, 0f, w, h, p)
        }
    hero(phone, 190)
    live { phone.invalidate() }
    knob("Left edge", "left", 0, 250, 50, 25, 100)
    knob("Right edge", "right", 0, 250, 50, 25, 100)
    note(
        "At 0% that side stops going back, which is nice for apps with side menus. Only matters if you use gestures and not buttons." +
            if (isSamsung) " One UI has its own sensitivity slider and may ignore this one." else ""
    )
    how(
        "Android multiplies its normal edge width by these two numbers.",
        "settings put secure back_gesture_inset_scale_left 0.5",
    )
}

fun Page.longPress() {
    val state = a.text("Hold here", 22, 700).apply { gravity = Gravity.CENTER }
    val pad =
        card(18) {
            minimumHeight = dp(130)
            gravity = Gravity.CENTER
            addView(state)
        }
    var at = 0L
    val hit = Runnable {
        state.text = "Got it, ${cfg.int("ms", 250)} ms"
        pad.thunk(true)
    }
    @Suppress("ClickableViewAccessibility")
    pad.setOnTouchListener { v, e ->
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                at = e.eventTime
                state.text = "Holding..."
                v.postDelayed(hit, cfg.int("ms", 250).toLong())
            }
            android.view.MotionEvent.ACTION_UP,
            android.view.MotionEvent.ACTION_CANCEL -> {
                v.removeCallbacks(hit)
                if (e.eventTime - at < cfg.int("ms", 250))
                    state.text = "Too short, ${e.eventTime - at} ms"
            }
        }
        true
    }
    slider("Hold for", 100, 1500, cfg.int("ms", 250), 25, { "$it ms" }) { v, done ->
        save("ms", v, done)
    }
    note(
        "Right now Android waits ${ViewConfiguration.getLongPressTimeout()} ms. Under 200 you may long press by accident."
    )
    how(
        "Settings has three choices for this. The number behind them can be anything.",
        "settings put secure long_press_timeout 250",
    )
}

fun Page.noBlur() {
    note(
        "Turns off the frosted look behind the notification shade and some windows. On a mid-range phone it can make opening them smoother." +
            if (isSamsung)
                " One UI also has \"Reduce transparency and blur\" in Accessibility, which covers Samsung's own parts."
            else ""
    )
    how(
        "The \"Allow window-level blurs\" switch from Developer options.",
        "settings put global disable_window_blurs 1",
    )
}

fun Page.noPopups() {
    note(
        "Notifications still arrive, make their sound and wait in the shade. They only stop dropping over the top of your screen. Calls may show as a normal notification too.",
        R.drawable.ic_warning,
    )
    how("One hidden setting.", "settings put global heads_up_notifications_enabled 0")
}
