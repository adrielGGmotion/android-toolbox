package io.github.adrielggmotion.toolbox

import android.content.pm.ActivityInfo
import android.graphics.Color

/** A tool with an on and off. Everything here runs on the io thread, except [isOn] and [status]. */
abstract class Plug(val id: String) {
    val cfg by lazy { Cfg(id) }
    val tool: Tool?
        get() = Toolbox.of(id)

    protected abstract fun plug(): Res

    protected abstract fun unplug(): Res

    abstract fun isOn(): Boolean

    /** Short state for the tile, like "90 Hz". */
    open fun status(): String = if (isOn()) "On" else "Off"

    /**
     * True when the phone can follow a finger on a slider. The others change once, when the finger
     * lifts: one new color makes Android build its whole theme again, and it does so for each step.
     */
    open val follows: Boolean
        get() = false

    /** Text to confirm before turning on, or null. */
    open val warning: String?
        get() = null

    fun turn(on: Boolean): Res =
        (if (on) plug() else unplug()).also {
            if (!it.ok) Trouble.note(id, it.msg ?: "no reason")
            Bus.changed()
        }

    /** Call after an option changed. Does nothing while the tool is off. */
    fun retune(): Res = if (isOn()) plug().also { Bus.changed() } else Res.OK
}

/** Lives only while the app holds it. */
class HeldPlug(id: String, private val state: (Cfg) -> String = { "On" }) : Plug(id) {
    override val follows
        get() = true

    override fun plug() = if (isOn()) Held.refresh(id) else Held.turn(id, true)

    override fun unplug() = Held.turn(id, false)

    override fun isOn() = Held.isOn(id)

    override fun status() = if (isOn()) state(cfg) else "Off"
}

/** Changes phone settings and stays on by itself. The [Ledger] knows the way back. */
class SettingPlug(
    id: String,
    private val state: (Cfg) -> String = { "On" },
    private val warn: String? = null,
    override val follows: Boolean = false,
    private val set: SettingPlug.(Cfg) -> Res,
) : Plug(id) {
    override val warning
        get() = warn

    override fun plug(): Res {
        val r = set(cfg)
        return if (r.ok && !isOn()) Res(true, "It's already like that. Pick another value.") else r
    }

    override fun unplug() = Ledger.restoreTool(id)

    override fun isOn() = Ledger.has(id)

    override fun status() = if (isOn()) state(cfg) else "Off"

    /** Puts one setting back when an option no longer needs it. */
    fun drop(table: String, key: String): Res =
        Ledger.all()
            .firstOrNull { it.id == "$table/$key" && it.tool == id }
            ?.let { Ledger.restore(it) } ?: Res.OK

    fun put(label: String, table: String, key: String, value: String?) =
        Ledger.put(id, label, table, key, value)

    fun run(
        key: String,
        label: String,
        cmd: String,
        vararg undo: String,
        untilReboot: Boolean = false,
    ) = Ledger.run(id, "$id/$key", label, cmd, undo.toList(), untilReboot)
}

/** Day or night, in the words of `cmd uimode night`. */
object Night {
    fun now() =
        when (app.getSystemService(android.app.UiModeManager::class.java).nightMode) {
            2 -> "yes"
            0 -> "auto"
            3 -> "custom_schedule"
            else -> "no"
        }
}

object Plugs {
    val rotations =
        listOf(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to "Portrait",
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE to "Landscape",
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT to "Upside down",
            ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR to "Follow the sensor",
        )
    val visions =
        listOf(0 to "Black and white", 12 to "Red weak", 11 to "Green weak", 13 to "Blue weak")
    val stripParts =
        listOf(
            "clock" to "Clock",
            "system-icons" to "Icons on the right",
            "notification-icons" to "Notification icons",
            "statusbar-expansion" to "Pulling the shade down",
            "notification-peek" to "Popups",
            "home" to "Home button or gesture",
            "recents" to "Recent apps",
            "search" to "Assistant and search",
        )
    val dns =
        listOf(
            "" to "Automatic",
            "dns.adguard-dns.com" to "AdGuard",
            "base.dns.mullvad.net" to "Mullvad",
            "dns.quad9.net" to "Quad9",
            "one.one.one.one" to "Cloudflare",
            "off" to "Off",
        )
    val checks = listOf("graphene" to "GrapheneOS", "google" to "Google", "none" to "No check")
    val paletteStyles =
        listOf(
            "TONAL_SPOT" to "Calm",
            "VIBRANT" to "Vibrant",
            "EXPRESSIVE" to "Expressive",
            "SPRITZ" to "Dusty",
            "RAINBOW" to "Rainbow",
            "FRUIT_SALAD" to "Fruit salad",
            "MONOCHROMATIC" to "Mono",
        )
    val barIcons =
        listOf(
            "alarm_clock" to "Alarm",
            "bluetooth" to "Bluetooth",
            "wifi" to "Wi-Fi",
            "mobile" to "Mobile signal",
            "vpn" to "VPN",
            "nfc" to "NFC",
            "volume" to "Sound mode",
            "zen" to "Do not disturb",
            "location" to "Location",
            "battery" to "Battery",
            "clock" to "Clock",
            "rotate" to "Rotation lock",
            "hotspot" to "Hotspot",
            "data_saver" to "Data saver",
            "airplane" to "Airplane",
            "cast" to "Cast",
            "headset" to "Headset",
        )

    /** What the refresh rate tool should ask for: lowest and highest allowed rate. */
    fun rates(c: Cfg): Pair<Int, Int> {
        val hz = c.int("hz", 60)
        return when (c.str("way", "cap")) {
            "lock" -> hz to hz
            "range" -> minOf(c.int("low", 60), hz) to hz
            else -> 0 to hz
        }
    }

    private val all: Map<String, Plug> =
        listOf(
                // Screen
                HeldPlug("red") { "${it.int("level", 40)}% light" },
                HeldPlug("tint") { "${it.int("strength", 80)}%" },
                HeldPlug("dots") { "${Dots.of(it.int("pattern", 2)).off}% of pixels off" },
                HeldPlug("dim") { "${it.int("level", 50)}% darker" },
                HeldPlug("color") { "${it.int("level", 100)}% color" },
                HeldPlug("smart"),
                HeldPlug("mix") { c ->
                    if (
                        c.snapshot()
                            .filterKeys { it != "order" }
                            .values
                            .all { it == "0" || it == "100" } && c.str("order", "rgb") == "rgb"
                    )
                        "Nothing mixed yet"
                    else "Your mix"
                },
                HeldPlug("mono") { c ->
                    when (c.str("grays", "all")) {
                        "few" -> "Few grays"
                        "none" -> "No grays"
                        else -> "On"
                    } + if (c.flag("flip", false)) ", swapped" else ""
                },
                HeldPlug("looks") { Looks.of(it.str("look", "ink")).name },
                HeldPlug("texture") { c ->
                    Sheets.textures.first { it.first == c.str("kind", "paper") }.second
                },
                HeldPlug("cover") { c ->
                    "Hides ${listOf("top", "bottom", "left", "right").filter { c.int(it, if (it == "bottom") 30 else 0) > 0 }.joinToString(" and ").ifEmpty { "nothing" }}"
                },
                HeldPlug("grid") { c ->
                    Sheets.grids.first { it.first == c.str("kind", "thirds") }.second
                },
                HeldPlug("cross") { c ->
                    Sheets.crosses.first { it.first == c.str("kind", "gap") }.second
                },
                HeldPlug("guide"),
                HeldPlug(Shots.ID),
                SettingPlug("hdr") { _ ->
                    val was =
                        Regex("\\[([\\d, ]*)]")
                            .find(Shell.run("cmd display get-user-disabled-hdr-types").out)
                            ?.groupValues
                            ?.get(1)
                            ?.replace(",", "")
                            .orEmpty()
                    run(
                        "types",
                        "HDR",
                        "cmd display set-user-disabled-hdr-types 1 2 3 4",
                        "cmd display set-user-disabled-hdr-types $was",
                    )
                },
                SettingPlug("light", { c -> "${c.int("level", 40)}%" }, follows = true) { c ->
                    put("Automatic brightness", Sys.SYSTEM, "screen_brightness_mode", "0").then {
                        put(
                            "Brightness",
                            Sys.SYSTEM,
                            "screen_brightness",
                            (1 + 254 * Math.pow(c.int("level", 40) / 100.0, 2.2))
                                .toInt()
                                .toString(),
                        )
                    }
                },
                SettingPlug("easy") { c ->
                    Ledger.restoreTool("easy")
                    var r = Res.OK
                    if (c.flag("contrast", true))
                        r = r.then {
                            put("High contrast text", Sys.SECURE, "high_text_contrast_enabled", "1")
                        }
                    if (c.flag("bold", true))
                        r = r.then { put("Bold text", Sys.SECURE, "font_weight_adjustment", "300") }
                    if (c.flag("calm", false))
                        r =
                            r.then {
                                    put(
                                        "Animator length",
                                        Sys.GLOBAL,
                                        "animator_duration_scale",
                                        "0",
                                    )
                                }
                                .then {
                                    put(
                                        "Transitions",
                                        Sys.GLOBAL,
                                        "transition_animation_scale",
                                        "0",
                                    )
                                }
                    if (c.flag("slow", false))
                        r =
                            r.then {
                                    put(
                                        "Time to act",
                                        Sys.SECURE,
                                        "accessibility_interactive_ui_timeout_ms",
                                        "30000",
                                    )
                                }
                                .then {
                                    put(
                                        "Time to read",
                                        Sys.SECURE,
                                        "accessibility_non_interactive_ui_timeout_ms",
                                        "30000",
                                    )
                                }
                    if (Ledger.has("easy")) r else Res.fail("Pick at least one below.")
                },
                HeldPlug("shrink") {
                    if (it.flag("mirror", false)) "Mirrored" else "${it.int("size", 75)}% size"
                },
                SettingPlug(
                    "vision",
                    { c -> visions.first { it.first == c.int("mode", 0) }.second },
                ) { c ->
                    put(
                            "Color correction type",
                            Sys.SECURE,
                            "accessibility_display_daltonizer",
                            c.int("mode", 0).toString(),
                        )
                        .then {
                            put(
                                "Color correction",
                                Sys.SECURE,
                                "accessibility_display_daltonizer_enabled",
                                "1",
                            )
                        }
                },
                SettingPlug(
                    "hz",
                    { c ->
                        rates(c).let { (min, max) ->
                            if (min == 0) "Up to $max Hz"
                            else if (min < max) "$min to $max Hz" else "Always $max Hz"
                        }
                    },
                ) { c ->
                    val (min, max) = rates(c)
                    var r =
                        put("Highest refresh rate", Sys.SYSTEM, "peak_refresh_rate", "$max.0")
                            .then {
                                put("Lowest refresh rate", Sys.SYSTEM, "min_refresh_rate", "$min.0")
                            }
                    if (isSamsung) {
                        // One UI reads its own switch: 0 is standard, 1 adaptive, 2 always high.
                        val mode = if (max <= 60) "0" else if (min > 60) "2" else "1"
                        r = r.then {
                            put("Motion smoothness", Sys.SECURE, "refresh_rate_mode", mode)
                        }
                    }
                    r
                },
                SettingPlug("size", { c -> "${c.int("percent", 100)}%" }) { c ->
                    val s = SizeInfo.real()
                    val k = c.int("percent", 100) / 100f
                    val w = (s.x * k / 2).toInt() * 2
                    val h = (s.y * k / 2).toInt() * 2
                    val d = (SizeInfo.realDensity() * k).toInt()
                    Ledger.restoreTool("density")
                    run("wm", "Resolution", "wm size ${w}x$h && wm density $d", *SizeInfo.wayBack())
                },
                SettingPlug("density", { c -> "${c.int("dpi", SizeInfo.realDensity())} dpi" }) { c
                    ->
                    Ledger.restoreTool("size")
                    run(
                        "wm",
                        "Display size",
                        "wm density ${c.int("dpi", SizeInfo.realDensity())}",
                        SizeInfo.wayBack()[1],
                    )
                },
                SettingPlug("font", { c -> "${c.int("scale", 100)}%" }) { c ->
                    put(
                            "Font size",
                            Sys.SYSTEM,
                            "font_scale",
                            (c.int("scale", 100) / 100f).toString(),
                        )
                        .then {
                            if (c.int("weight", 0) == 0) drop(Sys.SECURE, "font_weight_adjustment")
                            else
                                put(
                                    "Bold text",
                                    Sys.SECURE,
                                    "font_weight_adjustment",
                                    c.int("weight", 0).toString(),
                                )
                        }
                },
                SettingPlug("timeout", { c -> Texts.duration(c.int("seconds", 1800)) }) { c ->
                    val s = c.int("seconds", 1800)
                    put(
                        "Screen timeout",
                        Sys.SYSTEM,
                        "screen_off_timeout",
                        if (s <= 0) Int.MAX_VALUE.toString() else (s * 1000L).toString(),
                    )
                },
                HeldPlug("breaks") { ((Breaks.left + 59_999) / 60_000).let { "Next in $it min" } },
                HeldPlug("neck") { c -> "After ${c.int("after", 10)} min" },
                HeldPlug("awake") {
                    if (it.int("minutes", 30) == 0) "Until you stop it"
                    else "${Awake.minutesLeft} min left"
                },
                HeldPlug("rotate") { c ->
                    rotations.firstOrNull { it.first == c.int("way", rotations[1].first) }?.second
                        ?: "On"
                },
                HeldPlug("shield") { "${it.int("width", 10)} dp sides" },

                // Look
                SettingPlug("anim", { c -> "${(c.int("window", 50) / 100f).trim()}x" }) { c ->
                    fun v(k: String) = (c.int(k, 50) / 100f).toString()
                    put("Window animations", Sys.GLOBAL, "window_animation_scale", v("window"))
                        .then {
                            put(
                                "Transitions",
                                Sys.GLOBAL,
                                "transition_animation_scale",
                                v("transition"),
                            )
                        }
                        .then {
                            put(
                                "Animator length",
                                Sys.GLOBAL,
                                "animator_duration_scale",
                                v("animator"),
                            )
                        }
                },
                SettingPlug(
                    BlackWhite.ID,
                    { c ->
                        when (c.str("way", "theme")) {
                            "black" -> "Black"
                            "white" -> "White"
                            else -> "Black and white"
                        }
                    },
                ) { c ->
                    BlackWhite.apply(this, c.str("way", "theme"))
                },
                SettingPlug(
                    "palette",
                    { c -> paletteStyles.first { it.first == c.str("style", "VIBRANT") }.second },
                ) { c ->
                    // They share a setting. Its real old value is with the one that came first.
                    if (Ledger.has(BlackWhite.ID))
                        Ledger.restoreTool(BlackWhite.ID).let { if (!it.ok) return@SettingPlug it }
                    val hex = "%06X".format(c.int("seed", Color.rgb(255, 106, 0)) and 0xFFFFFF)
                    val look =
                        "{\"android.theme.customization.system_palette\":\"$hex\",\"android.theme.customization.accent_color\":\"$hex\"," +
                            "\"android.theme.customization.color_source\":\"preset\",\"android.theme.customization.theme_style\":\"${c.str("style", "VIBRANT")}\"," +
                            "\"_applied_timestamp\":"
                    val key = "theme_customization_overlay_packages"
                    // The same colors again would only make Android build them twice.
                    val same = isOn() && Sys.get(Sys.SECURE, key)?.startsWith(look) == true
                    (if (same) Res.OK
                        else
                            put(
                                "Color palette",
                                Sys.SECURE,
                                key,
                                "$look${System.currentTimeMillis()}}",
                            ))
                        .then {
                            if (c.int("contrast", 0) == 0) drop(Sys.SECURE, "contrast_level")
                            else
                                put(
                                    "Contrast",
                                    Sys.SECURE,
                                    "contrast_level",
                                    (c.int("contrast", 0) / 100f).toString(),
                                )
                        }
                },
                SettingPlug("dark") { _ ->
                    run(
                        "night",
                        "Dark theme",
                        "cmd uimode night yes",
                        "cmd uimode night ${Night.now()}",
                    )
                },
                SettingPlug("forcedark") { _ ->
                    run(
                        "prop",
                        "Dark for every app",
                        "setprop debug.hwui.force_dark true",
                        "setprop debug.hwui.force_dark false",
                        untilReboot = true,
                    )
                },
                SettingPlug(
                    "bar",
                    { c ->
                        c.str("hidden", "")
                            .split(',')
                            .count { it.isNotEmpty() }
                            .let { if (it == 0) "Clock with seconds" else "$it hidden" }
                    },
                ) { c ->
                    if (c.str("hidden", "").isEmpty() && !c.flag("seconds", false))
                        return@SettingPlug Res.fail("Pick an icon to hide first")
                    put("Hidden status icons", Sys.SECURE, "icon_blacklist", c.str("hidden", ""))
                        .then {
                            if (c.flag("seconds", false))
                                put("Clock seconds", Sys.SECURE, "clock_seconds", "1")
                            else drop(Sys.SECURE, "clock_seconds")
                        }
                },
                SettingPlug(
                    "demo",
                    { c ->
                        c.str("clock", "1200").let { "${it.take(2)}:${it.drop(2)}, full battery" }
                    },
                ) { c ->
                    fun b(cmd: String) =
                        "am broadcast -a com.android.systemui.demo -e command $cmd >/dev/null"
                    put("Demo mode allowed", Sys.GLOBAL, "sysui_demo_allowed", "1").then {
                        run(
                            "demo",
                            "Clean status bar",
                            listOf(
                                    b("enter"),
                                    b("clock -e hhmm ${c.str("clock", "1200")}"),
                                    b(
                                        "battery -e level ${c.int("battery", 100)} -e plugged ${c.flag("bolt", false)} -e powersave false"
                                    ),
                                    b(
                                        "network -e wifi ${if (c.flag("wifi", true)) "show" else "hide"} -e level 4 -e fully true"
                                    ),
                                    b(
                                        if (c.str("mobile", "none") == "hide")
                                            "network -e mobile hide"
                                        else
                                            "network -e mobile show -e datatype ${c.str("mobile", "none")} -e level 4 -e fully true"
                                    ),
                                    b("notifications -e visible ${c.flag("notes", false)}"),
                                )
                                .joinToString("; "),
                            b("exit"),
                            untilReboot = true,
                        )
                    }
                },
                SettingPlug(
                    "back",
                    { c -> "Left ${c.int("left", 50)}%, right ${c.int("right", 50)}%" },
                ) { c ->
                    put(
                            "Left back edge",
                            Sys.SECURE,
                            "back_gesture_inset_scale_left",
                            (c.int("left", 50) / 100f).toString(),
                        )
                        .then {
                            put(
                                "Right back edge",
                                Sys.SECURE,
                                "back_gesture_inset_scale_right",
                                (c.int("right", 50) / 100f).toString(),
                            )
                        }
                },
                SettingPlug("blur") { put("Window blur", Sys.GLOBAL, "disable_window_blurs", "1") },
                SettingPlug(
                    "strip",
                    { c -> "${stripParts.count { c.flag(it.first, it.first == "clock") }} hidden" },
                ) { c ->
                    val on =
                        stripParts.filter { c.flag(it.first, it.first == "clock") }.map { it.first }
                    if (on.isEmpty()) Res.fail("Pick at least one below.")
                    else
                        run(
                            "flags",
                            "Status bar parts",
                            "cmd statusbar send-disable-flag ${on.joinToString(" ")}",
                            "cmd statusbar send-disable-flag none",
                            untilReboot = true,
                        )
                },
                SettingPlug("clicks") { c ->
                    Ledger.restoreTool("clicks")
                    var r = Res.OK
                    for ((k, v) in clickKeys) if (!c.flag(k, false))
                        put(v.first, v.second, k, "0").let { if (!it.ok) r = it }
                    if (Ledger.has("clicks") || !r.ok) r
                    else Res(true, "They were all silent already")
                },
                SettingPlug("dream", { "While charging" }) { _ ->
                    put("Screensaver", Sys.SECURE, "screensaver_enabled", "1")
                        .then {
                            put(
                                "Screensaver while charging",
                                Sys.SECURE,
                                "screensaver_activate_on_sleep",
                                "1",
                            )
                        }
                        .then {
                            put(
                                "Screensaver on a dock",
                                Sys.SECURE,
                                "screensaver_activate_on_dock",
                                "1",
                            )
                        }
                },
                SettingPlug("peek") {
                    put("Popup notifications", Sys.GLOBAL, "heads_up_notifications_enabled", "0")
                },
                SettingPlug("touch", { c -> "${c.int("ms", 250)} ms" }) { c ->
                    put(
                        "Long press time",
                        Sys.SECURE,
                        "long_press_timeout",
                        c.int("ms", 250).toString(),
                    )
                },

                // Apps
                FreezePlug,
                SettingPlug("windows") { _ ->
                    put("Floating windows", Sys.GLOBAL, "enable_freeform_support", "1").then {
                        put("Resize every app", Sys.GLOBAL, "force_resizable_activities", "1")
                    }
                },
                SettingPlug("notelog") {
                    put("Notification history", Sys.SECURE, "notification_history_enabled", "1")
                },

                // Power
                HeldPlug("bell") { "At ${it.int("full", 80)}%" },
                SettingPlug("perf") { _ ->
                    run(
                        "fixed",
                        "Steady speed",
                        "cmd power set-fixed-performance-mode-enabled true",
                        "cmd power set-fixed-performance-mode-enabled false",
                        untilReboot = true,
                    )
                },
                SettingPlug("fakebat", { c -> "${c.int("level", 69)}%" }) { c ->
                    run(
                        "battery",
                        "Battery reading",
                        "dumpsys battery reset; dumpsys battery set level ${c.int("level", 69)}" +
                            when (
                                if (c.flag("unplug", false)) "none" else c.str("charger", "real")
                            ) {
                                "none" -> "; dumpsys battery unplug"
                                "cable" ->
                                    "; dumpsys battery set ac 1; dumpsys battery set status 2"
                                "pad" ->
                                    "; dumpsys battery set ac 0; dumpsys battery set usb 0; dumpsys battery set wireless 1; dumpsys battery set status 2"
                                else -> ""
                            } +
                            (if (c.int("heat", 0) > 0)
                                "; dumpsys battery set temp ${c.int("heat", 0) * 10}"
                            else ""),
                        "dumpsys battery reset",
                        untilReboot = true,
                    )
                },
                HeldPlug("doze"),
                SettingPlug("saver") { _ ->
                    val r =
                        run("mode", "Battery saver", "cmd power set-mode 1", "cmd power set-mode 0")
                    Thread.sleep(400)
                    if (
                        !r.ok ||
                            app.getSystemService(android.os.PowerManager::class.java)
                                .isPowerSaveMode
                    )
                        r
                    else {
                        Ledger.restoreTool("saver")
                        Res.fail("Android keeps battery saver off while the phone is charging")
                    }
                },
                HeldPlug("meter"),

                // Network
                FirePlug,
                KeyTricks,
                AppLock,
                HeldPlug("float") { "On every app" },
                HeldPlug("sleep") { "${SleepTimer.left} min left" },
                SettingPlug("scan") { c ->
                    Ledger.restoreTool("scan")
                    var r = Res.OK
                    for ((k, name, key) in
                        listOf(
                            Triple("wifi", "Wi-Fi scanning", "wifi_scan_always_enabled"),
                            Triple("ble", "Bluetooth scanning", "ble_scan_always_enabled"),
                            Triple("wake", "Wi-Fi turns on by itself", "wifi_wakeup_enabled"),
                            Triple(
                                "tell",
                                "Open network messages",
                                "wifi_networks_available_notification_on",
                            ),
                        )) if (c.flag(k, true))
                        put(name, Sys.GLOBAL, key, "0").let { if (!it.ok) r = it }
                    if (Ledger.has("scan") || !r.ok) r
                    else Res(true, "All of them were off already")
                },
                SettingPlug("dns", { c -> dnsName(c) }) { c ->
                    val host = c.str("host", "dns.adguard-dns.com")
                    when (host) {
                        "" -> put("Private DNS", Sys.GLOBAL, "private_dns_mode", "opportunistic")
                        "off" -> put("Private DNS", Sys.GLOBAL, "private_dns_mode", "off")
                        else ->
                            put("Private DNS server", Sys.GLOBAL, "private_dns_specifier", host)
                                .then {
                                    put("Private DNS", Sys.GLOBAL, "private_dns_mode", "hostname")
                                }
                    }
                },
                SettingPlug(
                    "check",
                    { c -> checks.first { it.first == c.str("who", "graphene") }.second },
                ) { c ->
                    val who = c.str("who", "graphene")
                    val base =
                        if (who == "graphene") "connectivitycheck.grapheneos.network"
                        else "connectivitycheck.gstatic.com"
                    val f = if (who == "graphene") "grapheneos.online" else "www.google.com"
                    put(
                            "Internet check",
                            Sys.GLOBAL,
                            "captive_portal_mode",
                            if (who == "none") "0" else "1",
                        )
                        .then {
                            if (who == "none") Res.OK
                            else
                                put(
                                        "Check address",
                                        Sys.GLOBAL,
                                        "captive_portal_https_url",
                                        "https://$base/generate_204",
                                    )
                                    .then {
                                        put(
                                            "Check address, plain",
                                            Sys.GLOBAL,
                                            "captive_portal_http_url",
                                            "http://$base/generate_204",
                                        )
                                    }
                                    .then {
                                        put(
                                            "Check address, spare",
                                            Sys.GLOBAL,
                                            "captive_portal_fallback_url",
                                            "http://$f/gen_204",
                                        )
                                    }
                        }
                },
                SettingPlug(
                    "plane",
                    { c ->
                        "Keeps " +
                            planeKept(c).joinToString(" and ") { it.second }.ifEmpty { "nothing" }
                    },
                ) { c ->
                    val now =
                        Sys.get(Sys.GLOBAL, "airplane_mode_radios")
                            ?: "cell,bluetooth,uwb,wifi,wimax"
                    val keep = planeKept(c).map { it.first }
                    put(
                        "What airplane mode turns off",
                        Sys.GLOBAL,
                        "airplane_mode_radios",
                        (now.split(',') + "bluetooth" + "wifi" + "nfc")
                            .distinct()
                            .filter { it !in keep && it.isNotEmpty() }
                            .joinToString(","),
                    )
                },
                SettingPlug("wifiadb") {
                    put("Wireless debugging", Sys.GLOBAL, "adb_wifi_enabled", "1").then {
                        Thread.sleep(700) // Android takes it back when there's no Wi-Fi.
                        if (Sys.get(Sys.GLOBAL, "adb_wifi_enabled") == "1") Res.OK
                        else {
                            Ledger.forgetTool("wifiadb")
                            Res.fail("Connect to Wi-Fi first")
                        }
                    }
                },
                SettingPlug("data") { _ ->
                    run(
                        "save",
                        "Data saver",
                        "cmd netpolicy set restrict-background true",
                        "cmd netpolicy set restrict-background false",
                    )
                },

                // Sound and light
                SettingPlug(
                    "ears",
                    { c -> if (c.flag("mono", true)) "Mono" else "Balance ${c.int("balance", 0)}" },
                ) { c ->
                    put(
                            "Mono sound",
                            Sys.SYSTEM,
                            "master_mono",
                            if (c.flag("mono", true)) "1" else "0",
                        )
                        .then {
                            put(
                                "Left and right balance",
                                Sys.SYSTEM,
                                "master_balance",
                                (c.int("balance", 0) / 100f).toString(),
                            )
                        }
                },
                HeldPlug("noise") { c ->
                    Noise.kinds.first { it.first == c.str("kind", "brown") }.second
                },
                HeldPlug("torch") { c ->
                    when (c.str("mode", "steady")) {
                        "blink" -> "Blinking"
                        "sos" -> "SOS"
                        else -> "On"
                    }
                },
                HeldPlug("metro") { "${it.int("bpm", 100)} beats per minute" },
                HeldPlug("eq"),
                SettingPlug(
                    "quiet",
                    { c ->
                        mapOf(
                            "priority" to "Important only",
                            "alarms" to "Alarms only",
                            "none" to "Nothing at all",
                        )[c.str("level", "priority")] ?: "On"
                    },
                ) { c ->
                    val was =
                        when (Sys.get(Sys.GLOBAL, "zen_mode")) {
                            "1" -> "priority"
                            "2" -> "none"
                            "3" -> "alarms"
                            else -> "off"
                        }
                    run(
                        "dnd",
                        "Do not disturb",
                        "cmd notification set_dnd ${c.str("level", "priority")}",
                        "cmd notification set_dnd $was",
                    )
                },

                // Tricks
                HeldPlug("rules") {
                    Rules.all()
                        .count { r -> r.on }
                        .let { n -> "$n ${if (n == 1) "rule" else "rules"}" }
                },
                HeldPlug("place") { c ->
                    FakePlace.spots
                        .firstOrNull { it.first == c.str("at", FakePlace.spots[0].first) }
                        ?.second ?: "Your place"
                },
                HeldPlug("tapper") { c -> "Every ${c.int("every", 500)} ms" },
                SettingPlug(
                    "zone",
                    { c -> c.str("zone", "Asia/Tokyo").substringAfterLast('/').replace('_', ' ') },
                ) { c ->
                    val was = java.util.TimeZone.getDefault().id
                    put("Automatic time zone", Sys.GLOBAL, "auto_time_zone", "0").then {
                        run(
                            "zone",
                            "Time zone",
                            "cmd alarm set-timezone ${q(c.str("zone", "Asia/Tokyo"))}",
                            "cmd alarm set-timezone ${q(was)}",
                        )
                    }
                },
                SettingPlug(
                    "dev",
                    { c -> "${DevSwitch.all.count { s -> c.flag(s.id, false) }} on" },
                ) { c ->
                    DevSwitch.apply(this, c)
                },
            )
            .associateBy { it.id }

    fun of(id: String): Plug? = all[id]

    fun list(): Collection<Plug> = all.values

    fun on(): List<Plug> = all.values.filter { it.isOn() }

    /** What hangs in the strip, with or without power. */
    fun plugged(): List<Plug> =
        Outlet.off().let { off -> all.values.filter { it.id in off || it.isOn() } }

    fun dnsName(c: Cfg): String {
        val host = c.str("host", "dns.adguard-dns.com")
        return dns.firstOrNull { it.first == host }?.second ?: host
    }

    val planeRadios = listOf("wifi" to "Wi-Fi", "bluetooth" to "Bluetooth", "nfc" to "NFC")

    fun planeKept(c: Cfg) = planeRadios.filter { c.flag(it.first, it.first != "nfc") }

    /** Everything off and every setting back to what it was. */
    fun unplugAll(): Res {
        Outlet.clear()
        Held.clear()
        var bad: Res? = null
        for (e in Ledger.all().reversed()) Ledger.restore(e).let { if (!it.ok) bad = it }
        Modes.active = null
        return bad
            ?: Res(
                true,
                if (AppLock.isOn()) "Everything is unplugged, except App lock"
                else "Everything is unplugged",
            )
    }
}

/** Real screen size and density, no matter what was changed. */
object SizeInfo {
    fun real(): android.graphics.Point {
        val m = ScreenLook.screen.supportedModes.maxBy { it.physicalWidth * it.physicalHeight }
        val portrait =
            minOf(m.physicalWidth, m.physicalHeight) to maxOf(m.physicalWidth, m.physicalHeight)
        return android.graphics.Point(portrait.first, portrait.second)
    }

    /**
     * The commands that bring back the size and density of right now. Screen zoom in Settings is an
     * override too.
     */
    fun wayBack(): Array<String> {
        val now = Shell.run("wm size; wm density").text
        fun find(what: String, value: String) =
            Regex("Override $what: ($value)").find(now)?.groupValues?.get(1) ?: "reset"
        return arrayOf(
            "wm size " + find("size", "\\d+x\\d+"),
            "wm density " + find("density", "\\d+"),
        )
    }

    fun realDensity(): Int = android.util.DisplayMetrics.DENSITY_DEVICE_STABLE
}

object Texts {
    fun duration(s: Int) =
        when {
            s <= 0 -> "Never"
            s < 60 -> "$s sec"
            s < 3600 -> "${s / 60} min"
            else -> "${(s / 3600f).trim()} h"
        }
}

/** Small developer switches that Android hides in a long list, or doesn't show at all. */
class DevSwitch(
    val id: String,
    val name: String,
    val hint: String,
    val set: SettingPlug.() -> Res,
) {
    companion object {
        private const val POKE =
            "service call activity 1599295570 >/dev/null" // Tells running apps to read the props
        // again.

        val all =
            listOf(
                DevSwitch("taps", "Show touches", "A dot where your finger is") {
                    put("Show touches", Sys.SYSTEM, "show_touches", "1")
                },
                DevSwitch("pointer", "Touch trails", "Lines and numbers for every touch") {
                    put("Touch trails", Sys.SYSTEM, "pointer_location", "1")
                },
                DevSwitch(
                    "plugged",
                    "Stay awake on charger",
                    "The screen never sleeps while charging",
                ) {
                    put("Stay awake on charger", Sys.GLOBAL, "stay_on_while_plugged_in", "7")
                },
                DevSwitch("layout", "Show layout bounds", "Outlines of everything apps draw") {
                    run(
                        "layout",
                        "Layout bounds",
                        "setprop debug.layout true; $POKE",
                        "setprop debug.layout false; $POKE",
                        untilReboot = true,
                    )
                },
                DevSwitch(
                    "gpu",
                    "GPU bars",
                    "Live drawing time of each frame. Restart the app you want to see",
                ) {
                    run(
                        "gpu",
                        "GPU bars",
                        "setprop debug.hwui.profile visual_bars; $POKE",
                        "setprop debug.hwui.profile false; $POKE",
                        untilReboot = true,
                    )
                },
                DevSwitch(
                    "finish",
                    "Close screens at once",
                    "Destroys every screen you leave. For testing apps",
                ) {
                    put("Close screens at once", Sys.GLOBAL, "always_finish_activities", "1")
                },
            )

        fun apply(p: SettingPlug, c: Cfg): Res {
            var r = Res.OK
            val on = all.filter { c.flag(it.id, false) }
            if (on.isEmpty()) return Res.fail("Pick at least one switch below.")
            Ledger.restoreTool(p.id)
            for (s in on) s.set(p).let { if (!it.ok) r = it }
            return r
        }
    }
}
