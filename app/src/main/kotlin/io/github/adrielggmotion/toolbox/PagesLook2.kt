package io.github.adrielggmotion.toolbox

import android.content.Intent
import android.provider.Settings

// More pages of the Look and feel group, and a few for the screen that only flip settings.

fun Page.hdrOff() {
    note(
        "HDR videos and photos push the brightness up, even at night. With this on, they play like normal ones."
    )
    note("Close and open the app that shows them after you flip it.")
    how(
        "Android keeps a list of HDR kinds that you don't want.",
        "cmd display set-user-disabled-hdr-types 1 2 3 4",
    )
}

fun Page.exactBrightness() {
    val beach = BeachView(a)
    hero(beach)
    live {
        val k = .12f + .88f * Math.pow(cfg.int("level", 40) / 100.0, .7).toFloat()
        beach.matrix = floatArrayOf(k, 0f, 0f, 0f, k, 0f, 0f, 0f, k, 0f, 0f, 0f)
    }
    knob("Brightness", "level", 0, 100, 40, 1)
    chips(
        null,
        listOf(0 to "Lowest", 15 to "Bed", 40 to "Room", 75 to "Window", 100 to "Sun"),
        { cfg.int("level", 40) },
    ) {
        save("level", it)
    }
    note(
        "Holds one brightness and turns the automatic one off. Good inside a mode or a rule. Turning it off gives the automatic one back."
    )
    how(
        "Two settings.",
        "settings put system screen_brightness_mode 0",
        "settings put system screen_brightness 40",
    )
}

fun Page.easyReading() {
    flag("High contrast text", "A dark or light edge around every letter.", "contrast", true)
    if (android.os.Build.VERSION.SDK_INT >= 31) flag("Bold text", null, "bold", true)
    flag("Less movement", "Screens change without sliding around.", "calm", false)
    flag("More time", "Messages that disappear by themselves stay for 30 seconds.", "slow", false)
    if (android.os.Build.VERSION.SDK_INT >= 31) note("Not every app follows bold text.")
    how(
        "Accessibility settings, together in one switch.",
        "settings put secure high_text_contrast_enabled 1",
        "settings put secure font_weight_adjustment 300",
    )
}

fun Page.barParts() {
    val art =
        StatusArt(
            a,
            {
                listOf(if (cfg.flag("clock", true)) "" else "09:41") +
                    if (cfg.flag("notification-icons", false)) emptyList()
                    else listOf(R.drawable.ic_notifications, R.drawable.ic_movie)
            },
            {
                if (cfg.flag("system-icons", false)) emptyList()
                else
                    listOf(
                        R.drawable.ic_wifi,
                        R.drawable.ic_signal_cellular_alt,
                        R.drawable.ic_battery_full,
                    )
            },
        )
    hero(art, 104)
    live { art.invalidate() }
    for ((k, n) in Plugs.stripParts) flag(n, null, k, k == "clock")
    note("The switches here are what goes away. A restart brings everything back too.")
    note(
        "If you take away Home and Recent apps, come back here with the back gesture or from the app list.",
        R.drawable.ic_warning,
    )
    how(
        "Android can turn off parts of its own bars, for shops and kiosks.",
        "cmd statusbar send-disable-flag clock",
        "cmd statusbar send-disable-flag none",
    )
}

fun Page.screensaver() {
    button("Start it now", R.drawable.ic_play_arrow, Screen.Style.MAIN, 18) {
        shell("am start -n com.android.systemui/.Somnambulator", "Started")
    }
    button("Choose which one", R.drawable.ic_palette, top = 10) {
        a.open(Intent(Settings.ACTION_DREAM_SETTINGS))
    }
    note(
        "Clocks, photos or colors while the phone charges, instead of a dark screen. Any screensaver app you install shows up there."
    )
    how(
        "Android has had this since 2012, but phones hide it well.",
        "settings put secure screensaver_enabled 1",
    )
}
