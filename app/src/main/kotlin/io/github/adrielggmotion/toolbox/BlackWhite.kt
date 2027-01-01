package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout

/**
 * Takes the color out of Android's Material You palette, so every app that follows it turns black
 * and white. Android has a gray style of its own, which any shell may pick. Its dark background is
 * a dark gray. Real black and white need a color layer on top, and Android only lets root make one.
 */
object BlackWhite {
    const val ID = "bw"
    private const val LAYER = "android_toolbox_black_white"
    private const val KEY = "theme_customization_overlay_packages"

    val ways = listOf("theme" to "Follow theme", "black" to "Black", "white" to "White")

    /** Root made the layer. Android throws away every layer from the shell when it restarts. */
    val pure
        get() = Ledger.all().any { it.tool == ID && it.id.startsWith("$ID/layer") }

    private const val LOOK =
        "{\"android.theme.customization.system_palette\":\"000000\"," +
            "\"android.theme.customization.accent_color\":\"000000\"," +
            "\"android.theme.customization.color_source\":\"preset\"," +
            "\"android.theme.customization.theme_style\":\"MONOCHROMATIC\"," +
            "\"_applied_timestamp\":"

    fun apply(p: SettingPlug, way: String): Res {
        // Both write the same setting, and each has to remember what was there before all of it.
        if (Ledger.has("palette")) Ledger.restoreTool("palette").let { if (!it.ok) return it }
        val same = p.isOn() && Sys.get(Sys.SECURE, KEY)?.startsWith(LOOK) == true
        return (if (same) Res.OK
            else
                p.put(
                    "Black and white colors",
                    Sys.SECURE,
                    KEY,
                    "$LOOK${System.currentTimeMillis()}}",
                ))
            .then { night(p, way) }
            .then { leftover() }
            .then { layer(p) }
    }

    private fun night(p: SettingPlug, way: String): Res {
        val old = Ledger.all().firstOrNull { it.tool == ID && it.id == "$ID/night" }
        if (way == "theme") return old?.let { Ledger.restore(it) } ?: Res.OK
        if (Ledger.has("dark")) Ledger.restoreTool("dark").let { if (!it.ok) return it }
        val was = Night.now()
        val to = if (way == "black") "yes" else "no"
        if (was == to) return Res.OK
        return p.run("night", "Dark theme", "cmd uimode night $to", "cmd uimode night $was")
    }

    /** A layer from another app would cover the old set, so it has to be off meanwhile. */
    private fun leftover(): Res = ColorSets.left()?.let { ColorSets.clear(it, ID) } ?: Res.OK

    private fun layer(p: SettingPlug): Res {
        if (!Shell.ready || Shell.uid != 0 || pure) return Res.OK
        val xml = buildString {
            append("<overlay>")
            for (n in names()) shade(n)?.let {
                append("<item target=\"color/$n\" value=\"0x%08x\"/>".format(gray(it)))
            }
            append("</overlay>")
        }
        // Android itself reads the file, and not every phone lets it look into the first folder.
        val made =
            listOf("/data/local/tmp", "/data/system").any { dir ->
                val f = "$dir/$LAYER.xml"
                !Shell.run(
                        "printf %s ${q(xml)} > $f && chmod 644 $f && " +
                            "cmd overlay fabricate --target android --name $LAYER --file $f; " +
                            "r=\$?; rm -f $f; exit \$r"
                    )
                    .refused
            }
        if (!made) return Res(true, "Your phone keeps the softer grays. It refused real black.")
        for (user in ColorSets.profiles()) {
            p.run(
                    "layer/$user",
                    "Black and white layer",
                    cmd("enable", user),
                    cmd("disable", user),
                    untilReboot = true,
                )
                .let { if (!it.ok) return it }
        }
        return Res.OK
    }

    private var lifted = 0L

    /**
     * After a restart the layer is gone, and root has to make it again. When Android only makes its
     * own colors again, for a new wallpaper, those land on top. Off and on again brings this one
     * up, and that needs no root.
     */
    fun lift() = Work.io {
        val p = Plugs.of(ID) as SettingPlug
        val now = SystemClock.elapsedRealtime()
        // All of this changes the phone's colors too, and that calls this again.
        if (!p.isOn() || !Shell.ready || !covered() || lifted > 0 && now - lifted < 10_000)
            return@io
        lifted = now
        if (!pure) layer(p)
        else
            for (e in Ledger.all().filter { it.id.startsWith("$ID/layer") }) {
                val user = e.id.substringAfterLast('/').toInt()
                Shell.run("${cmd("disable", user)}; ${cmd("enable", user)}")
            }
        Bus.changed()
    }

    private fun covered(): Boolean {
        val id =
            if (Build.VERSION.SDK_INT >= 34) android.R.color.system_surface_dark
            else android.R.color.system_neutral1_900
        return app.getColor(id) != Color.BLACK
    }

    private fun cmd(way: String, user: Int) =
        "cmd overlay $way --user $user com.android.shell:$LAYER"

    /** All the palette colors this Android has. Every version added some. */
    private fun names() =
        android.R.color::class.java.fields.map { it.name }.filter { it.startsWith("system_") }

    private fun gray(v: Int) = Color.rgb(v, v, v)

    // How light each shade gets, 0 to 255. Light themes take their background from the first shades
    // and dark ones from the last, so both ends are pure and the middle keeps cards apart.
    private val ground =
        mapOf(
            0 to 255,
            10 to 255,
            50 to 246,
            100 to 236,
            200 to 218,
            300 to 194,
            400 to 158,
            500 to 128,
            600 to 94,
            700 to 44,
            800 to 26,
            900 to 0,
            1000 to 0,
        )
    private val accent =
        mapOf(
            0 to 255,
            10 to 255,
            50 to 242,
            100 to 230,
            200 to 255,
            300 to 208,
            400 to 168,
            500 to 128,
            600 to 0,
            700 to 56,
            800 to 0,
            900 to 0,
            1000 to 0,
        )

    /**
     * The second and third accent paint whole cards too, which would get lost in the background.
     */
    private val quiet = accent + mapOf(200 to 218, 600 to 64)

    /** Colors with a job, for the light theme and the dark one. */
    private val jobs = buildMap {
        for (a in listOf("primary", "secondary", "tertiary")) {
            put(a, 0 to 255)
            put("on_$a", 255 to 0)
            put(
                "${a}_container",
                (if (a == "primary") 218 else 230) to (if (a == "primary") 62 else 48),
            )
            put("on_${a}_container", 0 to 255)
        }
        put("background", 255 to 0)
        put("on_background", 0 to 255)
        put("surface", 255 to 0)
        put("surface_dim", 222 to 0)
        put("surface_bright", 255 to 46)
        put("surface_container_lowest", 255 to 0)
        put("surface_container_low", 249 to 10)
        put("surface_container", 244 to 14)
        put("surface_container_high", 237 to 26)
        put("surface_container_highest", 229 to 38)
        put("surface_variant", 228 to 46)
        put("on_surface", 0 to 255)
        put("on_surface_variant", 64 to 196)
        put("outline", 118 to 140)
        put("outline_variant", 200 to 58)
        put("control_activated", 0 to 255)
        put("control_normal", 64 to 196)
    }

    /** Null for colors that have to stay, like the red of an error. */
    private fun shade(name: String): Int? {
        val dark = name.endsWith("_dark")
        val n = name.removePrefix("system_").removeSuffix("_dark").removeSuffix("_light")
        Regex("(neutral\\d|accent\\d)_(\\d+)").matchEntire(n)?.let {
            val (kind, step) = it.destructured
            return when {
                kind.startsWith("neutral") -> ground
                kind == "accent1" -> accent
                else -> quiet
            }[step.toInt()]
        }
        Regex("(on_)?(primary|secondary|tertiary)_fixed(_dim|_variant)?").matchEntire(n)?.let {
            val (on, _, end) = it.destructured
            return if (on.isNotEmpty()) (if (end == "_variant") 51 else 0)
            else if (end == "_dim") 200 else 226
        }
        return jobs[n]?.let { if (dark) it.second else it.first }
    }
}

/** One picture on the left half, another on the right. */
@SuppressLint("ViewConstructor")
private class Halves(a: Context, left: View, private val right: View) : FrameLayout(a) {
    init {
        addView(left)
        addView(right)
    }

    override fun drawChild(canvas: Canvas, child: View, time: Long): Boolean {
        canvas.save()
        if (child === right) canvas.clipRect(width / 2, 0, width, height)
        else canvas.clipRect(0, 0, width / 2, height)
        return super.drawChild(canvas, child, time).also { canvas.restore() }
    }
}

fun Page.blackWhite() {
    fun art(dark: Boolean) =
        TinyApp(
            a,
            (if (dark) listOf(0, 48, 255, 0, 62, 255, 158)
                else listOf(255, 226, 0, 255, 200, 0, 120))
                .map { Color.rgb(it, it, it) }
                .toIntArray(),
            "",
        )
    gallery(
        null,
        BlackWhite.ways.map { (id, name) ->
            Triple(
                id,
                name,
                if (id == "theme") Halves(a, art(true), art(false)) else art(id == "black"),
            )
        },
        82,
        { cfg.str("way", "theme") },
    ) {
        save("way", it)
    }
    paletteStrip()
    val limit = a.column()
    add(limit, 14)
    live {
        limit.removeAllViews()
        if (Shell.ready && Shell.uid != 0 && !BlackWhite.pure)
            limit.wide(
                a.text(
                    "The dark background is a very dark gray here. Real black needs Shizuku started with root, again after every restart.",
                    14,
                    400,
                    c.soft,
                )
            )
    }
    note(
        "Changes every app that follows your phone's colors. Apps with colors of their own keep them." +
            if (isSamsung)
                " One UI only listens when its own Color palette is on, so turn that on in Wallpaper and style first. Samsung's apps can stay blue."
            else ""
    )
    note("Turning it off brings your old colors back, also after a restart.")
    button("Some apps have the wrong color?", R.drawable.ic_rule) { ToolActivity.open(a, "sets") }
    how(
        "Picks Android's own gray style. With root, a layer on top makes it real black and white.",
        "settings put secure theme_customization_overlay_packages {...MONOCHROMATIC...}",
        "cmd overlay fabricate --target android ...",
    )
}
