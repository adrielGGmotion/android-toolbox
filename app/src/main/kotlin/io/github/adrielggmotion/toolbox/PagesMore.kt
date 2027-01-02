package io.github.adrielggmotion.toolbox

import android.content.Intent
import android.graphics.Color
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.view.Gravity
import android.view.MotionEvent
import android.widget.LinearLayout
import android.widget.TextView

// Pages of the Power, Network, and Sound and light groups.

fun Page.batteryFacts() {
    val big =
        a.text("", 64, 800, c.main).apply {
            includeFontPadding = false
            letterSpacing = -.03f
            fontFeatureSettings = "tnum"
        }
    val state = a.text("", 16, 500, c.soft)
    val wave = WaveView(a, c.main)
    val seen = ArrayDeque<Float>()
    card(18) {
        addView(
            a.row {
                addView(
                    a.column {
                        addView(big)
                        addView(state)
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f),
                )
                addView(wave, LinearLayout.LayoutParams(dp(120), dp(64)))
            }
        )
    }
    val now = card {}
    val deep = card {}
    deep.addView(a.text("Reading more through Shizuku...", 15, 400, c.soft))
    if (!Shell.ready) {
        deep.removeAllViews()
        deep.addView(
            a.text(
                "Start Shizuku to also see what the battery chip knows about its own health.",
                15,
                400,
                c.soft,
            )
        )
    }

    val bm = a.getSystemService(BatteryManager::class.java)
    val tick =
        object : Runnable {
            override fun run() {
                val i = Battery.intent() ?: return
                val ma = Battery.current()
                val volt = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000f
                val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                big.text = "$level%"
                state.text =
                    when (i.getIntExtra(BatteryManager.EXTRA_STATUS, 0)) {
                        BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
                        BatteryManager.BATTERY_STATUS_FULL -> "Full"
                        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Plugged in, not charging"
                        else -> "Running on battery"
                    }
                seen.addLast(Math.abs(ma ?: 0).toFloat())
                while (seen.size > 24) seen.removeFirst()
                val top = maxOf(1f, seen.max())
                wave.levels =
                    FloatArray(24) { n -> seen.getOrNull(n - (24 - seen.size))?.div(top) ?: 0f }
                now.removeAllViews()
                fact(now, "Current", ma?.let { "$it mA" } ?: "Not reported")
                if (volt > 0) fact(now, "Voltage", "%.2f V".format(volt))
                if (ma != null && volt > 0)
                    fact(now, "Power", "%.1f W".format(Math.abs(ma) * volt / 1000))
                fact(
                    now,
                    "Heat",
                    if (i.getIntExtra("temperature", 0) == 0) "Not reported"
                    else "${Battery.temp(i)} °C",
                )
                val left = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                if (left > 0 && level > 0) {
                    val mah = if (left > 100_000) left / 1000 else left
                    fact(now, "Charge left", "$mah mAh")
                    fact(now, "Full charge, guessed", "${mah * 100 / level} mAh")
                }
                i.getIntExtra("android.os.extra.CYCLE_COUNT", -1)
                    .takeIf { it > 0 }
                    ?.let { fact(now, "Charge cycles", "$it") }
                fact(
                    now,
                    "Health, says Android",
                    when (i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
                        BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Too hot"
                        BatteryManager.BATTERY_HEALTH_COLD -> "Too cold"
                        BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
                        else -> "Not reported"
                    },
                )
                big.postDelayed(this, 2000)
            }
        }
    tick.run()
    closing += { big.removeCallbacks(tick) }
    if (Shell.ready)
        Work.load({ Shell.run("dumpsys battery").out }) { d ->
            deep.removeAllViews()
            fun find(k: String) =
                Regex("(?i)$k\\s*[:=]\\s*\\[?(-?\\d+)").find(d)?.groupValues?.get(1)?.toIntOrNull()
            var any = false
            find("mSavedBatteryAsoc")
                ?.takeIf { it > 0 }
                ?.let {
                    any = true
                    fact(deep, "Health, says the chip", "$it%")
                }
            find("mSavedBatteryBsoh")
                ?.takeIf { it > 0 }
                ?.let {
                    any = true
                    fact(deep, "Second health number", "$it%")
                }
            find("mSavedBatteryUsage")
                ?.takeIf { it > 0 }
                ?.let {
                    any = true
                    fact(deep, "Full charges in its life", "${it / 100}")
                }
            // Some phones answer 900 here. No battery lives through 90 degrees, so only believable
            // numbers are shown.
            find("mSavedBatteryMaxTemp")
                ?.takeIf { it in 1..650 }
                ?.let {
                    any = true
                    fact(deep, "Hottest it ever got", "${it / 10f} °C")
                }
            find("mSavedBatteryMaxCurrent")
                ?.takeIf { it > 0 }
                ?.let {
                    any = true
                    fact(deep, "Strongest charge ever", "$it mA")
                }
            if (!any)
                deep.addView(
                    a.text(
                        "This phone keeps no health numbers that Shizuku can read. Samsung phones usually do.",
                        15,
                        400,
                        c.soft,
                    )
                )
        }
    note(
        "Current below zero means the battery is emptying. The guess for a full charge is only good between 20% and 80%."
    )
}

fun Page.littleMeter() {
    val preview =
        a.text("", 14, 600, Color.WHITE).apply {
            background = round(Color.argb(220, 20, 20, 20), 99)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            fontFeatureSettings = "tnum"
        }
    add(
        a.row {
            gravity = Gravity.CENTER
            addView(preview)
        },
        20,
    )
    live {
        preview.text = Meter.read()
        preview.textSize = cfg.int("size", 13).toFloat()
        preview.setTextColor(Meter.inks[cfg.str("ink", "white")] ?: Color.WHITE)
    }
    for ((k, n) in Meter.parts) flag(n, null, k, k in setOf("hz", "net", "temp"))
    pick(
        "Color",
        "ink",
        "white",
        listOf("white" to "White", "green" to "Green", "amber" to "Amber", "pink" to "Pink"),
    )
    knob("Background", "back", 0, 100, 75, 5)
    pick("Refresh", "every", "1", listOf("1" to "1 s", "2" to "2 s", "5" to "5 s"))
    knob("Size", "size", 10, 24, 13) { "$it" }
    note("Drag it anywhere. It stops counting while the screen is off.")
}

fun Page.deepSleep() {
    note(
        "Flip the switch and the screen turns off. Android skips the usual hour of waiting and goes straight to its deepest sleep. It ends when you turn the screen on again."
    )
    note(
        "Until then, messages from most apps wait. Alarms and calls still work.",
        R.drawable.ic_warning,
    )
    how(
        "The deepest step of Doze, on demand.",
        "cmd deviceidle force-idle deep",
        "cmd deviceidle unforce",
    )
}

fun Page.batterySaver() {
    note("Handy as a tile, or inside a mode.")
    how("One command.", "cmd power set-mode 1")
}

fun Page.fakeBattery() {
    val big =
        a.text("", 72, 800, c.main).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            fontFeatureSettings = "tnum"
        }
    card(18) { addView(big, LinearLayout.LayoutParams(FILL, WRAP)) }
    live { big.text = "${cfg.int("level", 69)}%" }
    knob("Level", "level", 1, 100, 69) { "$it%" }
    if (cfg.flag("unplug", false)) {
        cfg.set("unplug", false)
        cfg.set("charger", "none")
    } // How 1.1 kept it.
    pick(
        "Charger",
        "charger",
        "real",
        listOf(
            "real" to "The real one",
            "none" to "Unplugged",
            "cable" to "Cable",
            "pad" to "Wireless pad",
        ),
    )
    knob("Heat", "heat", 0, 80, 0, 1) { if (it == 0) "The real one" else "$it °C" }
    note(
        "Android really believes this number. You won't get the low battery warning, and the phone can turn off with no notice. Turn it off when the joke is over.",
        R.drawable.ic_warning,
    )
    how(
        "A test switch for developers. Android forgets it when the phone restarts.",
        "dumpsys battery set level 69",
        "dumpsys battery reset",
    )
}

fun Page.privateDns() {
    chips(
        "Server",
        Plugs.dns,
        { cfg.str("host", "dns.adguard-dns.com").takeIf { h -> Plugs.dns.any { it.first == h } } },
    ) {
        save("host", it ?: "")
    }
    val f =
        a.field(
            "Another server, like dns.example.com",
            cfg.str("host", "").takeIf { h -> h.isNotEmpty() && Plugs.dns.none { it.first == h } }
                ?: "",
        ) {
            use(it)
        }
    add(f, 14)
    button("Use this server") { use(f.text.toString()) }
    val info =
        mapOf(
            "" to "Android picks an encrypted server by itself when your network has one.",
            "dns.adguard-dns.com" to "AdGuard blocks ads and trackers in most apps.",
            "base.dns.mullvad.net" to
                "Mullvad blocks ads, trackers and malware, and keeps no logs.",
            "dns.quad9.net" to "Quad9 is a nonprofit that blocks harmful sites, but not ads.",
            "one.one.one.one" to "Cloudflare is quick and blocks nothing.",
            "off" to "No encryption. Your network sees every name you look up.",
        )
    val line = words("", 16)
    live { line.text = info[cfg.str("host", "dns.adguard-dns.com")] ?: "Your own server." }
    note(
        "If the internet stops working with a wrong address, turn the switch off. With a VPN on, the VPN's own DNS usually wins."
    )
    how(
        "The same setting as Private DNS in Settings, as a switch you can put in a tile or a mode.",
        "settings put global private_dns_mode hostname",
        "settings put global private_dns_specifier dns.adguard-dns.com",
    )
}

private fun Page.use(host: String) {
    val h = host.trim().removePrefix("https://").removeSuffix("/")
    if (Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+").matches(h)) save("host", h)
    else a.say("That doesn't look like a server name.")
}

fun Page.internetCheck() {
    chips("Ask", Plugs.checks, { cfg.str("who", "graphene") }) { save("who", it) }
    note(
        "Each time you join a network, the phone calls one small page to see if the internet works. Normally that's Google. GrapheneOS runs the same page and is a privacy project."
    )
    note(
        "With \"No check\", hotel and airport Wi-Fi won't show you their login page.",
        R.drawable.ic_warning,
    )
    how(
        "Android lets you change the address it asks." +
            if (isSamsung) " One UI may still use its own in some cases." else "",
        "settings put global captive_portal_https_url https://connectivitycheck.grapheneos.network/generate_204",
    )
}

private class Radio(
    val name: String,
    val icon: Int,
    val on: () -> Boolean,
    val cmd: (Boolean) -> String,
)

fun Page.radioDesk() {
    // On Android 11 these two only listen to the older command.
    val old = Build.VERSION.SDK_INT < 31
    fun g(k: String) = android.provider.Settings.Global.getInt(a.contentResolver, k, 0) != 0
    val radios =
        listOf(
            Radio("Wi-Fi", R.drawable.ic_wifi, { g("wifi_on") }) {
                "cmd wifi set-wifi-enabled ${if (it) "enabled" else "disabled"} || svc wifi ${if (it) "enable" else "disable"}"
            },
            Radio("Mobile data", R.drawable.ic_lte_mobiledata, { g("mobile_data") }) {
                "svc data ${if (it) "enable" else "disable"}"
                    .let { svc -> if (old) svc else "cmd phone ${svc.drop(4)} || $svc" }
            },
            Radio(
                "Bluetooth",
                R.drawable.ic_bluetooth,
                {
                    a.getSystemService(android.bluetooth.BluetoothManager::class.java)
                        ?.adapter
                        ?.isEnabled ?: false
                },
            ) {
                "${if (old) "svc bluetooth" else "cmd bluetooth_manager"} ${if (it) "enable" else "disable"}"
            },
            Radio(
                "NFC",
                R.drawable.ic_nfc,
                {
                    try {
                        android.nfc.NfcAdapter.getDefaultAdapter(a)?.isEnabled ?: false
                    } catch (_: SecurityException) {
                        false
                    }
                },
            ) {
                "svc nfc ${if (it) "enable" else "disable"}"
            },
            Radio("Airplane mode", R.drawable.ic_flight, { g("airplane_mode_on") }) {
                "cmd connectivity airplane-mode ${if (it) "enable" else "disable"}"
            },
            Radio(
                "Location",
                R.drawable.ic_location_on,
                {
                    a.getSystemService(android.location.LocationManager::class.java)
                        .isLocationEnabled
                },
            ) {
                "cmd location set-location-enabled $it"
            },
        )
    val has = { r: Radio ->
        when (r.name) {
            "NFC" -> android.nfc.NfcAdapter.getDefaultAdapter(a) != null
            "Bluetooth" ->
                a.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter != null
            else -> true
        }
    }
    radios.filter(has).chunked(2).forEachIndexed { i, two ->
        val line = a.row {}
        two.forEachIndexed { n, r ->
            val s = SocketIcon(a, c, r.icon)
            val t = a.text(r.name, 16, 600)
            val box = a.column {
                background = round(c.card, 26)
                foreground = pressable(null, c.ink, 26)
                setPadding(dp(16), dp(16), dp(16), dp(14))
                addView(s, LinearLayout.LayoutParams(dp(56), dp(44)))
                wide(t, 12)
                role("android.widget.Switch", true)
                contentDescription = r.name
                setOnClickListener { v ->
                    val m = tool.need.missing()
                    if (m != null) return@setOnClickListener ToolActions.needSheet(a, tool, m)
                    val to = !r.on()
                    v.thunk(to)
                    s.set(to)
                    io {
                        val o = Shell.run(r.cmd(to))
                        if (o.refused) Bus.say("${r.name}: ${o.reason}")
                        for (ms in longArrayOf(700, 2000)) {
                            Thread.sleep(ms)
                            Bus.changed()
                            if (r.on() == to) return@io
                        }
                        Bus.say("${r.name} didn't change. The phone may not allow it.")
                    }
                }
            }
            live {
                val on = r.on()
                s.set(on)
                box.isSelected = on
                (box.background as android.graphics.drawable.GradientDrawable).setColor(
                    if (on) c.on else c.card
                )
            }
            line.addView(
                box,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (n == 1) marginStart = dp(10) },
            )
        }
        if (two.size == 1)
            line.addView(
                android.view.View(a),
                LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(10) },
            )
        add(line, if (i == 0) 18 else 10)
    }
    note(
        "Quick settings often only disconnects and leaves the radio on. These turn it off for real."
    )
}

fun Page.gentleAirplane() {
    for ((k, n) in Plugs.planeRadios) flag("Keep $n", null, k, k != "nfc")
    note("Turn this on once. From then on, airplane mode only cuts what you didn't keep.")
    how(
        "Android has a list of radios that airplane mode turns off. This takes some out of it.",
        "settings put global airplane_mode_radios cell,nfc",
    )
}

fun Page.dataSaver() {
    note(
        "Apps in the background stop using mobile data. Wi-Fi isn't touched. You can let single apps through in Android's own Data saver page."
    )
    how("One command.", "cmd netpolicy set restrict-background true")
}

fun Page.wirelessDebugging() {
    note(
        "Shizuku needs this to start without a computer. Flip it here, then open Shizuku. It only works on Wi-Fi, and Android turns it off when the phone restarts."
    )
    button("Open Shizuku", R.drawable.ic_terminal) {
        if (!Shell.openManager()) a.say("Shizuku isn't installed.")
    }
    note(
        "While it's on, a computer that you paired before can control the phone on the same Wi-Fi. Turn it off on networks you don't trust.",
        R.drawable.ic_warning,
    )
    how(
        "One setting, that Android hides behind Developer options.",
        "settings put global adb_wifi_enabled 1",
    )
}

fun Page.volumeDesk() {
    val am = a.getSystemService(AudioManager::class.java)
    val streams =
        listOf(
            AudioManager.STREAM_MUSIC to "Media",
            AudioManager.STREAM_RING to "Ringtone",
            AudioManager.STREAM_NOTIFICATION to "Notifications",
            AudioManager.STREAM_ALARM to "Alarms",
            AudioManager.STREAM_VOICE_CALL to "Calls",
            AudioManager.STREAM_SYSTEM to "Touch and system",
        )
    val sliders = streams.map { (s, n) ->
        val max = am.getStreamMaxVolume(s)
        val min = am.getStreamMinVolume(s)
        s to
            slider(n, min, max, am.getStreamVolume(s), 1, { "$it of $max" }) { v, _ ->
                // No flags, so Android's own volume popup stays away.
                try {
                    am.setStreamVolume(s, v, 0)
                } catch (_: SecurityException) {
                    a.say("Do not disturb is in the way.")
                }
            }
    }
    live {
        for ((s, v) in sliders) if (v.value != am.getStreamVolume(s)) v.set(am.getStreamVolume(s))
    }
    note("Changes here never show the volume popup, so they're safe while recording the screen.")
}

fun Page.ears() {
    flag("Mono", "Both sides play everything.", "mono", true)
    knob("Balance", "balance", -100, 100, 0, 10) {
        if (it == 0) "Middle" else if (it < 0) "${-it}% left" else "$it% right"
    }
    note("Set to Middle and Mono if you only wear one earbud.")
    how(
        "Two of Android's accessibility settings, without the walk through the menus.",
        "settings put system master_mono 1",
        "settings put system master_balance 0.0",
    )
}

fun Page.noise() {
    val wave = WaveView(a, c.main)
    hero(wave, 130)
    fun draw() =
        Work.load({ WaveView.of(Noise.make(cfg.str("kind", "brown"), 2), 40) }) { wave.levels = it }
    draw()
    chips("Color", Noise.kinds.map { it.first to it.second }, { cfg.str("kind", "brown") }) {
        save("kind", it)
        draw()
    }
    knob("Volume", "volume", 5, 100, 60, 5)
    pick(
        "Stop after",
        "minutes",
        "60",
        listOf("15" to "15 min", "30" to "30 min", "60" to "1 h", "240" to "4 h", "0" to "Never"),
    )
    note(
        "White is a radio with no station. Pink is softer. Brown is deep, like the inside of a plane. The others are made from those three."
    )
    how(
        "Ten seconds are made on your phone and looped, so nothing is downloaded and the processor can rest."
    )
}

/** The camera light. Blink and SOS run only while the tool is on. */
object TorchLight {
    private val cm by lazy { app.getSystemService(CameraManager::class.java) }
    private var runner: HandlerThread? = null
    private var on = false

    val camera: String? by lazy {
        try {
            cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) ==
                    true
            }
        } catch (_: Exception) {
            null
        }
    }

    val steps: Int
        get() =
            if (Build.VERSION.SDK_INT < 33) 1
            else
                camera?.let {
                    cm.getCameraCharacteristics(it)
                        .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL)
                } ?: 1

    private val stop = Runnable {
        Work.io {
            Held.turn("torch", false)
            Bus.changed()
        }
    }

    fun set(want: Boolean): Res {
        Work.main.removeCallbacks(stop)
        Cfg("torch").int("minutes", 0).let {
            if (want && it > 0) Work.main.postDelayed(stop, it * 60_000L)
        }
        runner?.quitSafely()
        runner?.join(300)
        runner = null
        if (!want) {
            if (on) light(false)
            return Res.OK
        }
        if (camera == null) return Res.fail("This phone has no light that apps can use.")
        val c = Cfg("torch")
        val mode = c.str("mode", "steady")
        if (mode == "steady") return light(true)
        val beat = c.int("beat", 300).toLong()
        // SOS in Morse: short is one step, long is three, on the even places.
        val plan =
            if (mode == "sos")
                longArrayOf(1, 1, 1, 1, 1, 3, 3, 1, 3, 1, 3, 3, 1, 1, 1, 1, 1, 7).map { it * 200 }
            else listOf(beat, beat)
        runner = HandlerThread("torch").apply { start() }
        val h = Handler(runner!!.looper)
        var i = 0
        h.post(
            object : Runnable {
                override fun run() {
                    light(i % 2 == 0)
                    h.postDelayed(this, plan[i])
                    i = (i + 1) % plan.size
                }
            }
        )
        return Res.OK
    }

    /** For Morse, one flash at a time. */
    fun flash(v: Boolean) {
        if (camera != null) light(v)
    }

    private fun light(v: Boolean): Res =
        try {
            val id = camera!!
            if (v && Build.VERSION.SDK_INT >= 33 && steps > 1)
                cm.turnOnTorchWithStrengthLevel(
                    id,
                    Cfg("torch").int("level", steps).coerceIn(1, steps),
                )
            else cm.setTorchMode(id, v)
            on = v
            Res.OK
        } catch (e: Exception) {
            Res.fail("The camera is busy, so the light can't turn on.")
        }
}

fun Page.flashlight() {
    val steps = TorchLight.steps
    if (TorchLight.camera == null)
        note("This phone has no light that apps can use.", R.drawable.ic_warning)
    if (steps > 1) knob("Brightness", "level", 1, steps, steps) { "$it of $steps" }
    chips(
        "Way",
        listOf("steady" to "Steady", "blink" to "Blink", "sos" to "SOS"),
        { cfg.str("mode", "steady") },
    ) {
        if (it == "blink" && !cfg.flag("warned", false))
            a.confirm(
                "Flashing light",
                "Fast flashing can make some people ill. Keep it slow around others.",
                "Use blink",
            ) {
                cfg.set("warned", true)
                save("mode", it)
            }
        else save("mode", it!!)
    }
    slider("Blink speed", 100, 1500, cfg.int("beat", 300), 50, { "$it ms" }) { v, _ ->
        save("beat", v)
    }
    chips(
        "Turn off after",
        listOf(0 to "Never", 1 to "1 min", 5 to "5 min", 15 to "15 min"),
        { cfg.int("minutes", 0) },
    ) {
        save("minutes", it)
    }
    if (steps <= 1 && TorchLight.camera != null)
        note("Your phone doesn't let apps change the brightness of the light.")
}

fun Page.screenLamp() {
    val colors =
        listOf(
            Color.rgb(255, 214, 170),
            Color.WHITE,
            Color.rgb(255, 150, 70),
            Color.RED,
            Color.rgb(255, 120, 190),
            Color.rgb(120, 190, 255),
            Color.rgb(130, 255, 170),
        )
    val v = android.view.View(a)
    hero(v, 170)
    live { v.background = round(cfg.int("color", colors[0]), 28) }
    swatches(colors, { cfg.int("color", colors[0]) }) { save("color", it) }
    mixer("color", colors[0])
    button("Turn on", R.drawable.ic_lightbulb, Screen.Style.MAIN, 20) {
        a.startActivity(Intent(a, LabActivity::class.java).putExtra(LabActivity.TEST, "lamp"))
    }
    note("Slide up and down on the lamp to change how bright it is.")
}

fun Page.buzz() {
    val vib = a.vibrator()
    val taps = ArrayList<Long>()
    var last = 0L
    val label = a.text("Tap a rhythm here", 22, 700).apply { gravity = Gravity.CENTER }
    fun play(timings: LongArray, loop: Boolean) {
        val power = cfg.int("power", 80) * 255 / 100
        val amps = IntArray(timings.size) { if (it % 2 == 1) maxOf(1, power) else 0 }
        vib.cancel()
        vib.vibrate(VibrationEffect.createWaveform(timings, amps, if (loop) 0 else -1))
    }
    val pad =
        card(18) {
            minimumHeight = dp(180)
            gravity = Gravity.CENTER
            addView(label)
        }
    @Suppress("ClickableViewAccessibility")
    pad.setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.parent.requestDisallowInterceptTouchEvent(true)
                if (last == 0L || e.eventTime - last > 3000 && taps.size > 1) {
                    taps.clear()
                    taps += 0L
                } else taps += e.eventTime - last
                last = e.eventTime
                vib.vibrate(
                    VibrationEffect.createOneShot(5000, maxOf(1, cfg.int("power", 80) * 255 / 100))
                )
                (v.background as android.graphics.drawable.GradientDrawable).setColor(c.on)
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                taps += e.eventTime - last
                last = e.eventTime
                vib.cancel()
                (v.background as android.graphics.drawable.GradientDrawable).setColor(c.card)
                label.text = "${taps.size / 2} ${if (taps.size == 2) "tap" else "taps"}"
            }
        }
        true
    }
    buttons(
        "Play it back" to
            {
                if (taps.size > 1) play(taps.toLongArray(), false) else a.say("Tap a rhythm first.")
            },
        "Loop" to
            {
                if (taps.size > 1)
                    play(
                        (taps + listOf(400L))
                            .let { l -> if (l.size % 2 == 0) l else l + 1L }
                            .toLongArray(),
                        true,
                    )
                else a.say("Tap a rhythm first.")
            },
        "Stop" to { vib.cancel() },
    )
    knob("Strength", "power", 10, 100, 80, 5)
    head("Ready made")
    val ready =
        listOf(
            "Heartbeat" to longArrayOf(0, 90, 130, 140, 640, 1),
            "Cat" to longArrayOf(0, 28, 12, 28, 12, 28, 12, 28, 12, 28, 40, 1),
            "Train" to longArrayOf(0, 60, 90, 60, 420, 60, 90, 60, 420, 1),
            "Massage" to longArrayOf(0, 1400, 250, 1),
            "Woodpecker" to longArrayOf(0, 25, 45, 25, 45, 25, 45, 25, 45, 25, 900, 1),
            "Waltz" to longArrayOf(0, 160, 240, 50, 350, 50, 350, 1),
            "Breathing" to longArrayOf(0, 60, 60, 80, 40, 120, 20, 400, 3200, 1),
            "SOS" to
                longArrayOf(
                    0,
                    100,
                    100,
                    100,
                    100,
                    100,
                    300,
                    300,
                    100,
                    300,
                    100,
                    300,
                    300,
                    100,
                    100,
                    100,
                    100,
                    100,
                    900,
                    1,
                ),
        )
    buttons(*ready.map { (n, t) -> n to { play(t, true) } }.toTypedArray())
    closing += { vib.cancel() }
    if (!vib.hasVibrator()) note("This phone can't vibrate.", R.drawable.ic_warning)
    note("It stops when you leave this page.")
}

internal fun TextView.mono() = apply {
    typeface = android.graphics.Typeface.MONOSPACE
    textSize = 14f
}
