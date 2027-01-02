package io.github.adrielggmotion.toolbox

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Color
import android.graphics.Point
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.sin

// Pages of the Screen group.

fun Page.redLamp() {
    val beach = BeachView(a)
    hero(beach)
    live { beach.matrix = ScreenLook.preview("red") }
    knob("Light left", "level", 10, 100, 40, 5)
    chips(null, listOf(15 to "Stars", 40 to "Bed", 80 to "Room"), { cfg.int("level", 40) }) {
        save("level", it)
    }
    note(
        "Eyes need about 30 minutes to get used to the dark, and one white screen undoes it. Dim red light barely does."
    )
    how(
        "With Shizuku, the app asks Android for the surface that holds the whole screen and sends every color through red only, status bar included. " +
            "If the phone keeps that surface to itself, it asks for a live copy of the screen and recolors that. " +
            "Nothing covers the screen, so touches work as always. If the app stops, Android removes it by itself. " +
            "Without Shizuku, a see-through red window goes on top. That's weaker, because it can't take the blue and green away completely.",
        "DisplayAreaOrganizer.registerOrganizer(4)",
        "IWindowManager.mirrorDisplay(0, copy)",
        "SurfaceControl.Transaction.setColorTransform(...)",
    )
}

fun Page.pixelDots() {
    val beach = BeachView(a)
    hero(beach)
    live { beach.dots = cfg.int("pattern", 2) }
    gallery(
        "Pattern",
        Dots.all.map {
            Triple(it.id, "${it.name}\n${it.off}%", BeachView(a, dpf(13)).apply { dots = it.id })
        },
        52,
        { cfg.int("pattern", 2) },
    ) {
        save("pattern", it)
    }
    chips(
        "Dot size",
        listOf(1 to "1 pixel", 2 to "2 pixels", 3 to "3 pixels"),
        { cfg.int("block", 1) },
    ) {
        save("block", it)
    }
    flag(
        "Move the dots",
        "Shifts them by one pixel each time the screen turns on, so all pixels age the same.",
        "shift",
        true,
    )
    flag(
        "Clean screenshots",
        "Leaves the dots out of screenshots. Only with Shizuku.",
        "clean",
        true,
    )
    button("Take a clean screenshot", R.drawable.ic_screenshot_monitor) {
        ToolActivity.open(a, "shot")
    }
    note(
        "The picture above is zoomed in. For real, each dot is a single pixel. On an OLED screen, a black pixel is off and uses no power. On an LCD this only makes things darker."
    )
    how(
        "With Shizuku, a layer with a black pixel pattern sits above everything, and Android doesn't count it as a window, so it never blocks a touch. " +
            "Without Shizuku it's a normal overlay. Android stops touches under overlays that are too solid, so the app lifts that limit while the dots are on and puts it back after."
    )
}

fun Page.cleanShot() {
    chips(
        "Wait",
        listOf(1 to "1 s", 3 to "3 s", 5 to "5 s", 10 to "10 s"),
        { cfg.int("wait", 3) },
    ) {
        save("wait", it)
    }
    flag("Leave out filters too", "Off means only the dots go away.", "filters", true)
    button("Take one", R.drawable.ic_screenshot_monitor, Screen.Style.MAIN) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        a.say("Screenshot in ${cfg.int("wait", 3)} seconds")
        Work.slow { CleanShot.run(true).let { if (!it.ok) Bus.report(it) } }
    }
    note(
        "Dots and filters should already stay out of screenshots. If your phone still shows them, use this. It turns them off, takes the picture and turns them back on."
    )
    note("Works best as a tile: open quick settings anywhere and tap it.", R.drawable.ic_widgets)
    how(
        "It presses the phone's own screenshot button, so the picture lands where all your screenshots go.",
        "input keyevent 120",
    )
}

/** A screenshot of what the apps show, without what this app puts on top. */
object CleanShot {
    fun run(wait: Boolean): Res {
        if (!Shell.ready) return Res.fail(Shell.needText())
        val c = Cfg("shot")
        if (wait) Thread.sleep(c.int("wait", 3) * 1000L)
        else {
            Shell.run("cmd statusbar collapse")
            Thread.sleep(700)
        }
        return ScreenLook.without(
            if (c.flag("filters", true)) ScreenLook.ids - "shrink" else setOf("dots")
        ) {
            Thread.sleep(250)
            val r = Shell.run("input keyevent 120")
            Thread.sleep(1200)
            if (r.refused) Res.fail("Android refused: ${r.reason}") else Res.OK
        }
    }
}

fun Page.refreshRate() {
    hero(RaceView(a, c) { measured?.text = "$it Hz" }, 150)
    val modes =
        ScreenLook.screen.supportedModes.map { Math.round(it.refreshRate) }.distinct().sorted()
    val row = card(16) {}
    row.addView(
        a.row {
            addView(a.text("Measured now", 16, 500, c.soft), LinearLayout.LayoutParams(0, WRAP, 1f))
            measured = a.text("...", 26, 800, c.main).apply { fontFeatureSettings = "tnum" }
            addView(measured)
        }
    )
    closing += { measured = null }
    if (modes.size < 2)
        note(
            "This screen only reports ${modes.firstOrNull() ?: 60} Hz, so there is nothing to choose between.",
            R.drawable.ic_warning,
        )
    val options = (modes + if (modes.size < 2) emptyList() else listOf(60)).distinct().sorted()
    chips("Speed", options.map { it to "$it Hz" }, { cfg.int("hz", 60) }) { save("hz", it) }
    chips(
        "How strict",
        listOf("cap" to "Up to this", "lock" to "Always this", "range" to "Not below"),
        { cfg.str("way", "cap") },
    ) {
        save("way", it)
    }
    if (modes.size > 1)
        chips(
            "Never below",
            modes.dropLast(1).map { it to "$it Hz" },
            { if (cfg.str("way", "cap") == "range") cfg.int("low", 60) else -1 },
        ) {
            cfg.set("way", "range")
            save("low", it)
        }
    note(
        "\"Up to\" lets the phone go lower when nothing moves, which saves battery. \"Always\" is the smoothest and uses the most."
    )
    if (isSamsung)
        note(
            "On Samsung this also flips Motion smoothness, because One UI listens to its own switch. If the number above doesn't change, One UI said no."
        )
    val keys =
        "settings put system peak_refresh_rate 60.0\nsettings put system min_refresh_rate 0.0" +
            if (isSamsung) "\nsettings put secure refresh_rate_mode 0" else ""
    how("It writes the lowest and highest rate Android may pick.", keys)
}

private var measured: android.widget.TextView? = null

fun Page.extraDim() {
    val beach = BeachView(a)
    hero(beach)
    live { beach.matrix = ScreenLook.preview("dim") }
    knob("Darker by", "level", 5, 90, 50, 5)
    note(
        "It adds to your normal brightness. Together with Red lamp it never goes fully black, so you can always find your way back."
    )
    how(
        "Every color is multiplied down before it reaches the screen. Without Shizuku, a see-through black window does the same job, except on the status bar."
    )
}

private val lenses =
    listOf(
        Triple("Candle", Color.rgb(255, 170, 84), false),
        Triple("Rose", Color.rgb(255, 176, 190), false),
        Triple("Ice", Color.rgb(150, 205, 255), false),
        Triple("Amber screen", Color.rgb(255, 176, 0), true),
        Triple("Green screen", Color.rgb(80, 255, 110), true),
        Triple("Old photo", Color.rgb(255, 222, 178), true),
    )

fun Page.colorLens() {
    val beach = BeachView(a)
    hero(beach)
    val def = lenses[0].second
    live { beach.matrix = ScreenLook.preview("tint") }
    chips(
        "Lens",
        lenses.map { it to it.first },
        {
            lenses.firstOrNull {
                it.second == cfg.int("color", def) && it.third == cfg.flag("ink", false)
            }
        },
    ) {
        if (it != null) {
            cfg.set("ink", it.third)
            if (it.third) cfg.set("strength", 100)
            save("color", it.second)
        }
    }
    knob("Strength", "strength", 10, 100, 80, 5)
    head("Your own color")
    mixer("color", def)
    flag(
        "One ink",
        "Draws everything in shades of this one color, like an old monitor.",
        "ink",
        false,
    )
    note("Red lamp wins if both are on.")
    how("The same engine as Red lamp, with your color in place of red.")
}

fun Page.colorStrength() {
    val beach = BeachView(a)
    hero(beach)
    live { beach.matrix = ScreenLook.preview("color") }
    knob("Color", "level", 0, 200, 100, 5, 100)
    chips(
        null,
        listOf(0 to "Gray", 60 to "Soft", 100 to "Normal", 130 to "Vivid", 180 to "Too much"),
        { cfg.int("level", 100) },
    ) {
        save("level", it)
    }
    how(
        "Mixes each color with its own gray, or pushes it away from gray. It's the same math photo editors use for saturation."
    )
}

fun Page.smartInvert() {
    val beach = BeachView(a)
    hero(beach)
    live { beach.matrix = ScreenLook.preview("smart") }
    pick("Kind", "kind", "smart", listOf("smart" to "Colors stay", "all" to "Full negative"))
    val push =
        slider("How dark light gray gets", 100, 140, cfg.int("push", 125), 5) { v, _ ->
            save("push", v)
        }
    live {
        (push.parent as android.view.View).visibility =
            if (cfg.str("kind", "smart") == "smart") android.view.View.VISIBLE
            else android.view.View.GONE
    }
    note(
        "White pages turn dark while a blue sky stays blue. Photos still look odd, because their light is flipped too."
    )
    how(
        "Android's own invert flips the color as well. This flips only the light: new color = 1 + color - 2 x brightness."
    )
}

/**
 * What Android's color correction does to a picture, worked out from how each eye mixes colors up.
 */
private fun vision(mode: Int): FloatArray {
    if (mode == 0)
        return floatArrayOf(
            .2126f,
            .2126f,
            .2126f,
            .7152f,
            .7152f,
            .7152f,
            .0722f,
            .0722f,
            .0722f,
            0f,
            0f,
            0f,
        )
    val sees =
        when (mode) {
            11 -> floatArrayOf(.152f, 1.053f, -.205f, .115f, .786f, .099f, -.004f, -.048f, 1.052f)
            12 -> floatArrayOf(.367f, .861f, -.228f, .280f, .673f, .047f, -.012f, .043f, .969f)
            else -> floatArrayOf(1.256f, -.077f, -.179f, -.078f, .931f, .148f, .005f, .691f, .304f)
        }
    val move =
        if (mode == 13) floatArrayOf(1f, 0f, .7f, 0f, 1f, .7f, 0f, 0f, 0f)
        else floatArrayOf(0f, 0f, 0f, .7f, 1f, 0f, .7f, 0f, 1f)
    val out = FloatArray(12)
    for (row in 0..2) for (col in 0..2) {
        var v = if (row == col) 1f else 0f
        for (k in 0..2) v += move[row * 3 + k] * ((if (k == col) 1f else 0f) - sees[k * 3 + col])
        out[col * 3 + row] = v
    }
    return out
}

fun Page.colorVision() {
    val beach = BeachView(a)
    hero(beach)
    live { beach.matrix = vision(cfg.int("mode", 0)) }
    chips("Mode", Plugs.visions.map { it.first to it.second }, { cfg.int("mode", 0) }) {
        save("mode", it)
    }
    note(
        "Black and white makes the phone a lot more boring, which is the point for some people. The other three push apart the colors that are hard to tell from each other."
    )
    note(
        "The screen does this work itself, so it costs no battery and doesn't need the app running."
    )
    how(
        "These are Android's own color correction modes.",
        "settings put secure accessibility_display_daltonizer 0",
        "settings put secure accessibility_display_daltonizer_enabled 1",
    )
}

fun Page.shrink() {
    val beach = BeachView(a, 0f)
    val phone =
        PhoneArt(a, c) { g, w, h, p ->
            p.color = Color.BLACK
            g.drawRect(0f, 0f, w, h, p)
            val z = cfg.int("size", 75) / 100f
            beach.layout(0, 0, w.toInt(), h.toInt())
            g.translate(
                w * (1 - z) * cfg.int("x", 50) / 100f,
                h * (1 - z) * cfg.int("y", 100) / 100f,
            )
            g.scale(z, z)
            if (cfg.flag("mirror", false)) g.scale(-1f, 1f, w / 2, h / 2)
            beach.draw(g)
        }
    hero(phone, 230)
    live { phone.invalidate() }
    knob("Size", "size", 45, 100, 75, 5)
    knob("Left to right", "x", 0, 100, 50, 5)
    knob("Top to bottom", "y", 0, 100, 100, 5)
    flag(
        "Mirror",
        "Flips left and right. Lay the phone under the windshield at night and read it in the glass.",
        "mirror",
        false,
    )
    tryButton()
    note(
        "Good for one hand, or to keep the picture off a cracked part of the screen. Touches follow the picture."
    )
    how(
        "The app moves and scales the surface that holds the whole screen. Android stops it by itself if the app stops."
    )
}

/** For tools that go through the countdown: apply the options with a button, not while dragging. */
private fun Page.tryButton() {
    val b =
        button("Try it", R.drawable.ic_play_arrow, Screen.Style.MAIN) {
            val m = tool.need.missing()
            if (m != null) ToolActions.needSheet(a, tool, m) else Countdown.start(a, tool.plug!!)
        }
    live { b.text = if (tool.plug!!.isOn()) "Use these settings" else "Try it" }
    words(
        "You get ${Countdown.SECONDS} seconds to say if you can still read the screen. If you don't answer, it goes back."
    )
}

fun Page.resolution() {
    val s = SizeInfo.real()
    val out =
        a.text("", 28, 800, c.main).apply {
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
        }
    val hands = SixSeven(a, out)
    card(18) { addView(hands, LinearLayout.LayoutParams(FILL, WRAP)) }
    closing += { hands.stop() }
    fun size(p: Int) = Point((s.x * p / 100f / 2).toInt() * 2, (s.y * p / 100f / 2).toInt() * 2)
    live { size(cfg.int("percent", 75)).let { out.text = "${it.x} x ${it.y}" } }
    chips(
        "Pixels",
        listOf(100 to "Full", 85 to "85%", 75 to "75%", 67 to "67%", 50 to "Half"),
        { cfg.int("percent", 75) },
    ) {
        save("percent", it)
        if (it == 67) hands.play() else hands.stop()
    }
    if (cfg.str("percent", "").isEmpty()) cfg.set("percent", 75)
    tryButton()
    note(
        "Games and heavy screens get lighter for the graphics chip. Text gets a little softer. Some apps restart, and a few banking apps complain about a changed screen size.",
        R.drawable.ic_warning,
    )
    how(
        "It tells Android to draw at a smaller size and lets the screen stretch it. The density follows, so things keep their size.",
        "wm size ${size(75).x}x${size(75).y}",
        "wm size reset",
    )
}

fun Page.displaySize() {
    val real = SizeInfo.realDensity()
    if (cfg.str("dpi", "").isEmpty()) cfg.set("dpi", real * 85 / 100)
    val s = SizeInfo.real()
    val out = a.text("", 16, 500, c.soft)
    val knob =
        slider("Density", real * 6 / 10, real * 15 / 10, cfg.int("dpi", real), 5, { "$it dpi" }) {
            v,
            _ ->
            save("dpi", v)
        }
    add(out, 2)
    live { if (knob.value != cfg.int("dpi", real)) knob.set(cfg.int("dpi", real)) }
    live {
        val w = s.x * 160 / cfg.int("dpi", real)
        out.text =
            "The screen will act ${w} dp wide." +
                if (w >= 600) " Apps will use their tablet look." else ""
    }
    chips(
        null,
        listOf(70 to "Tiny", 85 to "Small", 100 to "Normal", 120 to "Big"),
        { listOf(70, 85, 100, 120).firstOrNull { real * it / 100 == cfg.int("dpi", real) } ?: 0 },
    ) {
        save("dpi", real * it / 100)
    }
    tryButton()
    note("Your phone's own density is $real. A lower number fits more on the screen.")
    how(
        "The same thing as Display size in Settings, without the limits.",
        "wm density ${real * 85 / 100}",
        "wm density reset",
    )
}

fun Page.textSize() {
    val sample = a.text("The jangada comes back at five.", 18, 400)
    card(18) { addView(sample) }
    live {
        sample.textSize = 18f * cfg.int("scale", 100) / 100f / app.resources.configuration.fontScale
        sample.typeface =
            android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT,
                (400 + cfg.int("weight", 0)).coerceIn(100, 1000),
                false,
            )
    }
    slider("Size", 50, 250, cfg.int("scale", 100), 5) { v, done ->
        save("scale", v, done)
    }
    val weight = Build.VERSION.SDK_INT >= 31
    if (weight)
        slider("Weight", 0, 300, cfg.int("weight", 0), 50, { if (it == 0) "Normal" else "+$it" }) {
            v,
            done ->
            save("weight", v, done)
        }
    note(
        "Settings stops around 200%." +
            if (weight)
                " Weight makes all text thicker, and only shows with fonts that have more than one weight."
            else ""
    )
    how(
        "Two of Android's own settings.",
        "settings put system font_scale 1.15",
        "settings put secure font_weight_adjustment 100",
    )
}

fun Page.screenTimeout() {
    val times = listOf(15, 60, 300, 900, 1800, 3600, 7200, 0)
    chips("Turn off after", times.map { it to Texts.duration(it) }, { cfg.int("seconds", 1800) }) {
        save("seconds", it)
    }
    note(
        "\"Never\" is hard on an OLED screen if the same picture stays for hours. Keep awake is kinder, because it ends by itself."
    )
    how(
        "Settings only lets you pick from a short list. The value itself can be anything.",
        "settings put system screen_off_timeout 1800000",
    )
}

fun Page.keepAwake() {
    chips(
        "For",
        listOf(
            5 to "5 min",
            15 to "15 min",
            30 to "30 min",
            60 to "1 h",
            180 to "3 h",
            0 to "Until I stop it",
        ),
        { cfg.int("minutes", 30) },
    ) {
        save("minutes", it)
    }
    flag("Let it dim", "Stays on, but darker.", "dim", false)
    flag("Only while charging", "Turns itself off when you unplug.", "plug", false)
    val weak = a.column {
        background = round(c.card, 24)
        setPadding(dp(20), dp(18), dp(20), dp(20))
        addView(a.text("Screen still turns off?", 17, 700))
        wide(
            a.text(
                "Some phones don't listen to an app in the background. With this access it also sets a longer screen timeout, and puts yours back after.",
                15,
                400,
                c.soft,
            ),
            4,
        )
        wide(
            a.button("Allow changing the timeout", R.drawable.ic_settings) { a.openWriteAccess() },
            14,
        )
    }
    add(weak, 16)
    var strong = Awake.strong
    live {
        weak.visibility = if (Awake.strong) View.GONE else View.VISIBLE
        // Just back from Android's settings with the access: use it at once.
        if (Awake.strong && !strong) io { Held.refresh("awake") }
        strong = Awake.strong
    }
    note("Works well as a tile: one tap for the recipe, one tap when dinner is ready.")
    how(
        "The app holds a screen wake lock. Where it may, it also keeps a window of one dot on the screen, the same way video players do it, and sets a longer screen timeout until it is off again."
    )
}

fun Page.forceRotation() {
    val phone = PhoneArt(a, c) { g, w, h, p -> article(g, w, h, p, c.main, 9) }
    hero(phone, 190)
    live {
        phone.turnTo(
            when (cfg.int("way", Plugs.rotations[1].first)) {
                Plugs.rotations[0].first -> 0f
                Plugs.rotations[2].first -> 180f
                Plugs.rotations[3].first -> 20f
                else -> 90f
            }
        )
    }
    chips(
        "Way",
        Plugs.rotations.map { it.first to it.second },
        { cfg.int("way", Plugs.rotations[1].first) },
    ) {
        save("way", it)
    }
    note(
        "Some apps draw badly when they're turned against their will. Large screens on new Android versions may ignore it."
    )
    how(
        "An invisible window with no size asks for the orientation. Android listens to the top window, so the app below has to follow."
    )
}

fun Page.palmGuard() {
    val phone =
        PhoneArt(a, c) { g, w, h, p ->
            article(g, w, h, p, c.cardHigh)
            val side = w * cfg.int("width", 10) / 390f * 1.6f
            p.color = fade(Color.rgb(255, 140, 40), if (cfg.flag("show", true)) .85f else .30f)
            g.drawRect(0f, 0f, side, h, p)
            g.drawRect(w - side, 0f, w, h, p)
        }
    hero(phone, 190)
    live { phone.invalidate() }
    knob("Width of each side", "width", 4, 40, 10, 2) { "$it dp" }
    flag("Show the strips", "A soft orange line, so you know where they are.", "show", true)
    button("Wipe the screen for 30 seconds", R.drawable.ic_cleaning_services) {
        a.startActivity(Intent(a, LabActivity::class.java).putExtra(LabActivity.TEST, "wipe"))
    }
    note(
        "The strips catch touches, so the app under them never sees your palm. Keep them thin, or the back gesture gets harder."
    )
}

fun Page.screenLab() {
    fun test(name: String, hint: String, icon: Int, id: String) =
        add(
            a.row {
                background = pressable(round(c.card, 24), c.ink, 24)
                setPadding(dp(18), dp(14), dp(18), dp(14))
                minimumHeight = dp(72)
                addView(SocketIcon(a, c, icon), LinearLayout.LayoutParams(dp(56), dp(44)))
                gap(16)
                addView(
                    a.column {
                        addView(a.text(name, 17, 600))
                        addView(a.text(hint, 14, 400, c.soft))
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f),
                )
                role("android.widget.Button")
                setOnClickListener {
                    val go = {
                        a.startActivity(
                            Intent(a, LabActivity::class.java).putExtra(LabActivity.TEST, id)
                        )
                    }
                    if (id == "fix")
                        a.confirm(
                            "Fast flashing colors",
                            "This flashes many times a second. Don't use it if flashing lights can make you or someone near you ill.",
                            "Start",
                        ) {
                            go()
                        }
                    else go()
                }
            },
            10,
        )
    test("Dead pixels", "Full colors. Tap for the next one", R.drawable.ic_monitor, "pixels")
    test(
        "Burn-in",
        "Flat grays show old shadows. Look for the keyboard",
        R.drawable.ic_visibility,
        "burn",
    )
    test("Color steps", "Smooth ramps. Stripes mean fewer colors", R.drawable.ic_tonality, "bands")
    test("Touch", "Paint every square, with all your fingers", R.drawable.ic_touch_app, "touch")
    test(
        "Wake a stuck pixel",
        "A small flashing square you can drag onto it",
        R.drawable.ic_bolt,
        "fix",
    )
    test(
        "Wipe",
        "Ignores touches for 30 seconds while you clean",
        R.drawable.ic_cleaning_services,
        "wipe",
    )
}

/**
 * Two thirds of the pixels is 67%. Someone had to do it. Only a picture: the resolution itself
 * doesn't know about this.
 */
private class SixSeven(a: Screen, private val under: TextView) : FrameLayout(a) {
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        (parent as? android.view.ViewGroup)?.let {
            it.clipChildren = false
            it.clipToPadding = false
        } // They swing over the edge a bit.
    }

    private val six = a.text("6", 46, 800, a.c.main)
    private val seven = a.text("7", 46, 800, a.c.main)
    private var run: ValueAnimator? = null
    private val rest = Runnable { stop() }

    init {
        clipChildren = false
        addView(under, LayoutParams(FILL, WRAP, Gravity.CENTER))
        for ((v, side) in listOf(six to -1, seven to 1)) {
            v.includeFontPadding = false
            v.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            v.alpha = 0f
            addView(v, LayoutParams(WRAP, WRAP, Gravity.CENTER))
            v.translationX = dpf(34) * side
        }
    }

    fun play() {
        stop()
        under.alpha = 0f
        six.alpha = 1f
        seven.alpha = 1f
        if (!motionAllowed()) {
            buzz()
            postDelayed(rest, 1200)
            return
        }
        var up = false
        run =
            ValueAnimator.ofFloat(0f, 4f).apply {
                duration = 2400
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val t = it.animatedValue as Float
                    val fade = minOf(1f, (4f - t) * 3)
                    val swing = sin(t * 2 * PI).toFloat() * dpf(15) * minOf(1f, t * 4) * fade
                    six.translationY = -swing
                    seven.translationY = swing
                    six.alpha = fade
                    seven.alpha = fade
                    under.alpha = 1 - fade
                    if (up != swing > 0 && fade == 1f) {
                        up = swing > 0
                        buzz()
                    }
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) = stop()
                    }
                )
                start()
            }
    }

    fun stop() {
        removeCallbacks(rest)
        run?.let {
            run = null
            it.removeAllListeners()
            it.cancel()
        }
        under.alpha = 1f
        for (v in listOf(six, seven)) {
            v.alpha = 0f
            v.translationY = 0f
        }
    }

    /** Goes through the view, so it stays quiet for people who turned touch vibration off. */
    private fun buzz() = performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
}
