package io.github.adrielggmotion.toolbox

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

// More pages of the Screen group: color looks and things drawn above the screen.

fun Page.colorMixer() {
    val beach = BeachView(a)
    hero(beach)
    live { beach.matrix = ScreenLook.preview("mix") }
    knob("Warmth", "warm", -100, 100, 0, 5) {
        if (it == 0) "Neutral" else if (it > 0) "$it% warm" else "${-it}% cold"
    }
    knob("Contrast", "contrast", 50, 180, 100, 5, 100)
    knob("Shadows", "lift", -40, 60, 0, 5) {
        if (it == 0) "Normal" else if (it > 0) "$it% lifted" else "${-it}% deeper"
    }
    knob("Turn the color wheel", "hue", 0, 350, 0, 10) { "$it°" }.track = {
        Color.HSVToColor(floatArrayOf(it * 359, .75f, 1f))
    }
    head("Red, green and blue")
    knob("Red", "r", 0, 130, 100, 5, 100)
    knob("Green", "g", 0, 130, 100, 5, 100)
    knob("Blue", "b", 0, 130, 100, 5, 100)
    pick(
        "Swap them",
        "order",
        "rgb",
        listOf(
            "rgb" to "No",
            "bgr" to "Red and blue",
            "grb" to "Red and green",
            "rbg" to "Green and blue",
            "gbr" to "Rotate",
        ),
    )
    button("Start over", R.drawable.ic_restart_alt) {
        cfg.prefs.edit().clear().apply()
        tool.plug!!.let { p -> io { p.retune() } }
        update()
    }
    note(
        "Less blue at night, or less green if your screen looks a bit sick. It mixes with the other filters."
    )
    how("All sliders become one table of 12 numbers. The screen multiplies every color by it.")
}

fun Page.pureMono() {
    val beach = BeachView(a)
    hero(beach)
    live { beach.matrix = ScreenLook.preview("mono") }
    knob("How much turns black", "black", 0, 40, 20, 5) { if (it == 0) "Nothing more" else "$it%" }
    pick("Grays", "grays", "all", listOf("all" to "All", "few" to "Few", "none" to "None"))
    flag("Swap light and dark", "White pages turn black too.", "flip", false)
    note(
        "On an AMOLED screen only real black rests. White and gray still use power, so dark apps save the most, and Swap helps with white pages."
    )
    note(
        "With None, gray text can disappear. Turn it off from the tile or the notification if you can't find a button.",
        R.drawable.ic_warning,
    )
    how(
        "Every pixel becomes gray first. Then the darkest grays move down to zero, and white stays where it was. It happens on the screen itself, so it works in every app.",
        "SurfaceControl.Transaction.setColorTransform(...)",
    )
}

fun Page.colorLooks() {
    val beach = BeachView(a)
    hero(beach)
    live { beach.matrix = ScreenLook.preview("looks") }
    gallery(
        null,
        Looks.all.map { look ->
            Triple(
                look.id,
                look.name,
                BeachView(a, dpf(13)).apply {
                    matrix = look.m
                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                },
            )
        },
        62,
        { cfg.str("look", "ink") },
    ) {
        save("look", it)
    } // Drawn once, so scrolling stays light.
    val base =
        pick(
            "Your apps are",
            "base",
            "auto",
            listOf("auto" to "Auto", "light" to "White", "dark" to "Dark"),
        )
    live {
        (base.parent as View).visibility =
            if (Looks.of(cfg.str("look", "ink")).flips) View.VISIBLE else View.GONE
    }
    knob("Strength", "strength", 10, 100, 100, 5)
    note(
        "E-ink is easy on the eyes for long reading. Blueprint and the terminals turn white apps dark. On Auto they follow your dark theme, so dark apps stay dark."
    )
    how("Each look is a table of 12 numbers, worked out for how a screen mixes light.")
}

/** The beach with a sheet drawn over it, for the pages below. */
private class SheetView(
    a: android.content.Context,
    val r: Float = dpf(28),
    val scale: Float = 1f,
    val spec: () -> String,
) : android.widget.FrameLayout(a) {
    private val clip = Path()

    init {
        addView(BeachView(a, r))
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        clip.rewind()
        clip.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        Sheets.draw(canvas, width, height, spec(), resources.displayMetrics.density * scale)
        canvas.restore()
    }
}

private fun Page.sheetHero() {
    val v = SheetView(a) { ScreenLook.sheet(setOf(tool.id)) }
    hero(v)
    live { v.invalidate() }
}

private fun Page.sheetHow() =
    how(
        "With Shizuku it's a still picture on a layer above everything, status bar included. It's drawn once, so it needs no work after that, and touches go through. " +
            "Without Shizuku it's a normal overlay."
    )

fun Page.textures() {
    sheetHero()
    gallery(
        "Kind",
        Sheets.textures.map { (id, name) ->
            Triple(
                id,
                name,
                SheetView(a, dpf(13)) { "texture:$id:55" }
                    .apply { setLayerType(View.LAYER_TYPE_HARDWARE, null) },
            )
        },
        56,
        { cfg.str("kind", "paper") },
    ) {
        save("kind", it)
    }
    knob("Strength", "strength", 10, 100, 40, 5)
    flag("Leave it out of screenshots", null, "clean", true)
    note("Paper goes well with the E-ink look. Old TV goes well with everything.")
    sheetHow()
}

fun Page.covers() {
    sheetHero()
    chips(
        "Ready ones",
        listOf("4,0,0,0" to "Camera hole", "0,40,0,0" to "Comments", "12,12,0,0" to "Cinema"),
        {
            listOf("top", "bottom", "left", "right").joinToString(",") {
                cfg.int(it, if (it == "bottom") 30 else 0).toString()
            }
        },
    ) { v ->
        v.split(',').zip(listOf("top", "bottom", "left", "right")).forEach { (n, k) ->
            cfg.set(k, n)
        }
        save("top", cfg.int("top", 0))
    }
    for ((k, n) in
        listOf("top" to "Top", "bottom" to "Bottom", "left" to "Left", "right" to "Right")) knob(
        "$n edge",
        k,
        0,
        45,
        if (k == "bottom") 30 else 0,
        1,
    )
    flag("Leave it out of screenshots", null, "clean", true)
    note("Real black, so on an OLED screen that part turns off. Apps still get touches there.")
    sheetHow()
}

fun Page.gridLines() {
    sheetHero()
    gallery(
        "Lines",
        Sheets.grids.map { (id, name) ->
            Triple(
                id,
                name,
                SheetView(a, dpf(13)) { "grid:$id:12:${Color.argb(230, 255, 255, 255)}" },
            )
        },
        56,
        { cfg.str("kind", "thirds") },
    ) {
        save("kind", it)
    }
    knob("Size", "step", 8, 64, 24, 4) { "$it dp" }
    swatches(
        listOf(
            ScreenLook.GRID,
            Color.argb(150, 60, 160, 255),
            Color.argb(150, 90, 255, 120),
            Color.argb(150, 255, 255, 255),
            Color.argb(150, 0, 0, 0),
        ),
        { cfg.int("color", ScreenLook.GRID) },
    ) {
        save("color", it)
    }
    flag("Leave it out of screenshots", null, "clean", true)
    note("For lining up photos, drawings or app layouts. Size only changes Squares and Columns.")
    sheetHow()
}

fun Page.crosshair() {
    sheetHero()
    gallery(
        "Shape",
        Sheets.crosses.map { (id, name) ->
            Triple(
                id,
                name,
                SheetView(a, dpf(13)) { "cross:$id:20:${cfg.int("color", ScreenLook.CROSS)}:0:0" }
                    .also { v -> live { v.invalidate() } },
            )
        },
        56,
        { cfg.str("kind", "gap") },
    ) {
        save("kind", it)
    }
    knob("Size", "size", 10, 80, 28, 2) { "$it dp" }
    swatches(
        listOf(ScreenLook.CROSS, Color.RED, Color.CYAN, Color.YELLOW, Color.MAGENTA, Color.WHITE),
        { cfg.int("color", ScreenLook.CROSS) },
    ) {
        save("color", it)
    }
    knob("Left to right", "x", -120, 120, 0, 1) { "$it dp" }
    knob("Top to bottom", "y", -120, 120, 0, 1) { "$it dp" }
    flag("Leave it out of screenshots", null, "clean", true)
    note(
        "Some online games don't like tools that help you aim. Read their rules before you use it there.",
        R.drawable.ic_warning,
    )
    sheetHow()
}

fun Page.nightClock() {
    pick(
        "Look",
        "face",
        "digits",
        listOf("digits" to "Digits", "hands" to "Hands", "words" to "Words"),
    )
    swatches(
        listOf(
            Color.rgb(150, 20, 10),
            Color.rgb(150, 90, 40),
            Color.rgb(70, 90, 130),
            Color.rgb(110, 110, 110),
        ),
        { cfg.int("color", Color.rgb(150, 20, 10)) },
    ) {
        save("color", it)
    }
    flag("Show seconds", null, "seconds", false)
    knob("Brightness", "light", 1, 60, 6, 1)
    button("Start", R.drawable.ic_schedule, Screen.Style.MAIN, 20) { lab("clock") }
    note(
        "For the bedside table while charging. It moves a little every minute, so nothing burns in. Tap to leave."
    )
}

fun Page.lab(id: String) =
    a.startActivity(Intent(a, LabActivity::class.java).putExtra(LabActivity.TEST, id))

fun Page.ruler() {
    button("Open the ruler", R.drawable.ic_straighten, Screen.Style.MAIN, 20) { lab("ruler") }
    pick("Units", "unit", "cm", listOf("cm" to "Centimeters", "in" to "Inches"))
    knob("Fix the size", "fix", 90, 110, 100, 1, 100)
    val card =
        object : View(a) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG)

            override fun onDraw(g: Canvas) {
                p.color = c.third
                val w = Rulers.mm(53.98f) // The short side of every bank card.
                g.drawRoundRect(
                    0f,
                    0f,
                    minOf(w, width.toFloat()),
                    height.toFloat(),
                    dpf(12),
                    dpf(12),
                    p,
                )
            }
        }
    head("Check it")
    words(
        "Hold the short side of a bank card against the block. If the widths don't match, move the slider above."
    )
    add(card, 10)
    live {
        card.layoutParams = card.layoutParams.apply { height = Rulers.mm(30f).toInt() }
        card.invalidate()
    }
}

object Rulers {
    /** Real millimeters in pixels, as far as the phone tells the truth about its screen. */
    fun mm(v: Float) =
        v / 25.4f * app.resources.displayMetrics.xdpi * Cfg("ruler").int("fix", 100) / 100f
}
