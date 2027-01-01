package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.UserManager
import android.text.TextPaint
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * Android hands its Material You colors to apps in two sets. The old one has shades with numbers
 * (system_accent1_200), the new one has colors with a job (system_primary_dark). A phone can update
 * one of them and forget the other, and then half of the apps look wrong. This reads both, so the
 * odd one shows.
 */
object ColorSets {
    class Row(val name: String, val colors: List<Int?>)

    class Block(val title: String, val rows: List<Row>, val key: Int?)

    class Look(
        val dark: Boolean,
        val old: Block,
        val new: Block?,
        val own: Block,
        val pick: Int?,
        val style: String?,
        val apps: Pair<IntArray, IntArray?>,
    )

    private val tones = listOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)

    /** The names are looked up one by one, because every Android version added some. */
    @SuppressLint("DiscouragedApi")
    private fun Context.sys(name: String): Int? =
        resources
            .getIdentifier("system_$name", "color", "android")
            .takeIf { it != 0 }
            ?.let { runCatching { getColor(it) }.getOrNull() }

    fun json(): JSONObject? = raw()?.let { runCatching { JSONObject(it) }.getOrNull() }

    fun raw(): String? =
        Sys.get(Sys.SECURE, "theme_customization_overlay_packages")?.takeIf {
            it.isNotBlank() && it != "null"
        }

    fun read(a: Context): Look {
        val dark = Colors(a).dark
        val end = if (dark) "dark" else "light"
        fun row(name: String, parts: List<String>) = Row(name, parts.map { a.sys(it) })
        fun ends(vararg s: String) = listOf("light", "dark").flatMap { e -> s.map { "${it}_$e" } }
        val old =
            Block(
                "Old set, Android 12",
                (listOf("accent1", "accent2", "accent3", "neutral1", "neutral2") +
                        if (a.sys("error_200") != null) listOf("error") else emptyList())
                    .map { p -> row(p, tones.map { "${p}_$it" }) },
                a.sys("accent1_${if (dark) 200 else 600}"),
            )
        val main = a.sys("primary_$end")
        fun part(p: String) =
            row(
                p,
                ends(p, "on_$p", "${p}_container", "on_${p}_container") +
                    listOf(
                        "${p}_fixed",
                        "${p}_fixed_dim",
                        "on_${p}_fixed",
                        "on_${p}_fixed_variant",
                    ),
            )
        val ground =
            arrayOf(
                "background",
                "surface_dim",
                "surface",
                "surface_bright",
                "surface_container_lowest",
                "surface_container_low",
                "surface_container",
                "surface_container_high",
                "surface_container_highest",
                "surface_variant",
                "on_surface",
                "on_surface_variant",
            )
        val new =
            if (main == null) null
            else
                Block(
                    "New set, Android 14",
                    listOf(
                        part("primary"),
                        part("secondary"),
                        part("tertiary"),
                        row("surface light", ground.map { "${it}_light" }),
                        row("surface dark", ground.map { "${it}_dark" }),
                        row(
                            "lines, error",
                            ends(
                                "outline",
                                "outline_variant",
                                "control_activated",
                                "error",
                                "on_error",
                                "error_container",
                            ),
                        ),
                    ),
                    main,
                )
        val attrs =
            intArrayOf(
                android.R.attr.colorAccent,
                android.R.attr.colorPrimary,
                android.R.attr.colorPrimaryDark,
                android.R.attr.colorSecondary,
                android.R.attr.colorBackground,
                android.R.attr.colorBackgroundFloating,
            )
        fun theme(id: Int): List<Int?> = attrs.map { at ->
            val t =
                ContextThemeWrapper(a.applicationContext, id).obtainStyledAttributes(intArrayOf(at))
            try {
                if (t.hasValue(0)) t.getColor(0, 0) else null
            } catch (e: Exception) {
                null
            } finally {
                t.recycle()
            }
        }
        val own =
            theme(android.R.style.Theme_DeviceDefault_Light) +
                theme(android.R.style.Theme_DeviceDefault)
        val j = json()
        val pick =
            j?.optString("android.theme.customization.system_palette")
                ?.trim()
                ?.trimStart('#')
                ?.takeIf { it.length in 6..8 }
                ?.toLongOrNull(16)
                ?.let { (it.toInt() and 0xFFFFFF) or (0xFF shl 24) }
        fun shades(vararg n: String) = IntArray(n.size) { a.sys(n[it]) ?: Color.GRAY }
        // The same choice that Google's Material library makes: numbers up to Android 13, jobs from
        // Android 14 on.
        val byNumber =
            if (dark)
                shades(
                    "neutral1_900",
                    "accent2_700",
                    "accent1_200",
                    "accent1_800",
                    "accent1_700",
                    "neutral1_100",
                    "accent3_200",
                )
            else
                shades(
                    "neutral1_10",
                    "accent2_100",
                    "accent1_600",
                    "accent1_0",
                    "accent1_100",
                    "neutral1_900",
                    "accent3_600",
                )
        val byJob =
            if (main == null) null
            else
                shades(
                    "surface_$end",
                    "secondary_container_$end",
                    "primary_$end",
                    "on_primary_$end",
                    "primary_container_$end",
                    "on_surface_$end",
                    "tertiary_$end",
                )
        return Look(
            dark,
            old,
            new,
            Block(
                "The phone's own theme",
                listOf(Row("theme", own)),
                own.getOrNull(if (dark) attrs.size else 0),
            ),
            pick,
            j?.optString("android.theme.customization.theme_style")?.ifEmpty { null },
            byNumber to byJob,
        )
    }

    fun hex(c: Int?) = if (c == null) "none" else "%06X".format(c and 0xFFFFFF)

    /** A color in one word. */
    fun word(c: Int?): String {
        if (c == null) return "missing"
        val h = FloatArray(3).also { Color.colorToHSV(c, it) }
        return when {
            h[1] < .09f || h[2] < .06f -> "gray"
            h[0] < 14 || h[0] >= 345 -> "red"
            h[0] < 42 -> "orange"
            h[0] < 68 -> "yellow"
            h[0] < 158 -> "green"
            h[0] < 188 -> "teal"
            h[0] < 250 -> "blue"
            h[0] < 288 -> "purple"
            else -> "pink"
        }
    }

    /** True when both are the same kind of color. Shades may differ. */
    fun near(a: Int?, b: Int?): Boolean {
        if (a == null || b == null) return false
        if (word(a) == word(b)) return true
        if (word(a) == "gray" || word(b) == "gray") return false
        val x = FloatArray(3).also { Color.colorToHSV(a, it) }[0]
        val y = FloatArray(3).also { Color.colorToHSV(b, it) }[0]
        return Math.abs(x - y).let { minOf(it, 360 - it) } < 24
    }

    /**
     * Some styles move the main color away from the pick on purpose, so then the pick says nothing.
     */
    fun keepsPick(style: String?) = style !in listOf("EXPRESSIVE", "MONOCHROMATIC", "FRUIT_SALAD")

    /** The answer, in one or two sentences. */
    fun verdict(l: Look): String {
        val old = word(l.old.key)
        val new = l.new?.let { word(it.key) }
        val pick = l.pick?.takeIf { keepsPick(l.style) }
        return when {
            new == null ->
                if (pick == null || near(pick, l.old.key))
                    "This Android has one set, and it's $old."
                else "You picked ${word(pick)}, but the colors are $old."
            !near(l.old.key, l.new.key) ->
                when {
                    near(pick, l.new.key) ->
                        "The old set is stuck on $old. The new one has your ${word(pick)}."
                    near(pick, l.old.key) ->
                        "The new set is stuck on $new. The old one has your ${word(pick)}."
                    else -> "The two sets don't match: $old and $new."
                }
            pick != null && !near(pick, l.new.key) ->
                "Both sets are $new, but you picked ${word(pick)}."
            pick != null -> "Both sets follow your ${word(pick)}."
            else -> "Both sets are $new."
        }
    }

    /**
     * A color layer that another app left on. Since Android 17 the phone writes your pick under new
     * names (system_accent1_200_dark), and the old names only point there. A layer that still fills
     * in the old names covers them.
     */
    class Left(val app: String, val parts: List<Pair<Int, String>>)

    /**
     * Runs off the main thread. Layers of the phone itself never count, only those that another app
     * made for all of Android.
     */
    fun left(): Left? {
        if (!Shell.ready) return null
        val out = ArrayList<Pair<Int, String>>()
        var stem = ""
        for ((id, _) in users()) {
            var target = ""
            for (s in Shell.run("cmd overlay list --user $id").out.lines()) {
                if (!s.startsWith("[") && !s.startsWith("---")) {
                    if (s.isNotBlank()) target = s.trim()
                    continue
                }
                val name = s.substringAfter(' ').trim()
                if (!s.startsWith("[x]") || target != "android" || !other.containsMatchIn(name))
                    continue
                stem = name.substringAfter(':').substringBefore('_')
                out += id to name
            }
        }
        return if (out.isEmpty()) null
        else
            Left(
                if (stem.contains("colorblendr", true)) "ColorBlendr"
                else stem.substringAfterLast('.'),
                out,
            )
    }

    private val other =
        Regex(
            "^(android|com\\.android\\.shell):[\\w.]*(colorblendr|dynamic_theme)",
            RegexOption.IGNORE_CASE,
        )

    /** Switched off in the name of [tool], which then knows how to put it back. */
    fun clear(l: Left, tool: String = "sets"): Res {
        var bad = Res.OK
        for ((id, name) in l.parts) {
            fun cmd(on: Boolean) =
                "cmd overlay ${if (on) "enable" else "disable"} --user $id ${q(name)}"
            Ledger.run(
                    tool,
                    "sets/$id/$name",
                    "${l.app} color layer" + if (id == 0) "" else ", user $id",
                    cmd(false),
                    // It can be gone by then: a restart drops some layers.
                    listOf(
                        "if cmd overlay list --user $id | grep -qF ${q(name)}; then ${cmd(true)}; fi"
                    ),
                )
                .let { if (!it.ok) bad = it }
        }
        return bad
    }

    /** What only Android itself knows. Runs off the main thread. */
    class Facts(val lines: List<Pair<String, String>>, val more: String)

    private val mine =
        Regex(
            "accent|neutral|dynamic|monet|palette|themepicker|colorblendr",
            RegexOption.IGNORE_CASE,
        )

    private fun kind(id: Int, flags: Int) =
        when {
            id == 0 -> "main"
            id == 95 -> "Dual Messenger"
            id == 150 -> "Secure Folder"
            flags and 0x20 != 0 -> "work or Island"
            else -> "extra"
        }

    /** A user's name is often a real name, so only the number and the flags are kept. */
    private fun users() =
        Regex("UserInfo\\{(\\d+):.*:([0-9a-fA-F]+)\\}")
            .findAll(Shell.run("pm list users").out)
            .map { it.groupValues[1].toInt() to (it.groupValues[2].toLongOrNull(16)?.toInt() ?: 0) }
            .toList()
            .ifEmpty { listOf(0 to 0) }

    fun profiles() = users().map { it.first }

    fun facts(a: Context, l: Look): Facts {
        val out = ArrayList<Pair<String, String>>()
        val more = StringBuilder()
        val j = json()
        val at = j?.optLong("_applied_timestamp")?.takeIf { it > 0 }
        out +=
            "Saved pick" to
                if (j == null) "none, so the wallpaper decides"
                else
                    listOfNotNull(
                            hex(l.pick).takeIf { l.pick != null } ?: "from the wallpaper",
                            l.style?.lowercase()?.replace('_', ' '),
                            j.optString("android.theme.customization.color_source").ifEmpty {
                                null
                            },
                            at?.let {
                                android.text.format.DateUtils.getRelativeTimeSpanString(it)
                                    .toString()
                            },
                        )
                        .joinToString(", ")
        val wall = runCatching {
            a.getSystemService(WallpaperManager::class.java)
                .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        }
            .getOrNull()
        out +=
            "Wallpaper" to
                (listOfNotNull(wall?.primaryColor, wall?.secondaryColor, wall?.tertiaryColor)
                    .joinToString(" ") { hex(it.toArgb()) }
                    .ifEmpty { "not told" })
        if (!Shell.ready) {
            val n =
                runCatching { a.getSystemService(UserManager::class.java).userProfiles.size }
                    .getOrNull() ?: 1
            out += "Profiles" to if (n == 1) "one that apps can see" else "$n that apps can see"
            out += "Color layers" to "needs Shizuku"
            return Facts(out, "")
        }
        val users = users()
        out +=
            "Profiles" to
                users.joinToString(", ") { (id, f) ->
                    if (id == 0) "main" else "${kind(id, f)} ($id)"
                }
        for ((id, _) in users) {
            val list = Shell.run("cmd overlay list --user $id").out.lines()
            val layers = layers(list)
            out +=
                (if (id == 0) "Layers, main" else "Layers, user $id") to
                    layers.joinToString(", ") { "${it.first} ${it.second}" }.ifEmpty { "none" }
            more.append("Layers for $id\n")
            var target = ""
            for (s in list) {
                if (s.isNotBlank() && !s.startsWith("[") && !s.startsWith("---")) target = s.trim()
                if (s.startsWith("[") || s.startsWith("---"))
                    if (mine.containsMatchIn(s) || target == "android" && s.startsWith("[x]"))
                        more.append("  $target $s\n")
            }
        }
        val end = if (l.dark) "dark" else "light"
        fun ask(n: String) =
            Shell.run("cmd overlay lookup --user 0 android android:color/system_$n")
                .out
                .trim()
                .let {
                    Regex("#([0-9a-fA-F]{8})").find(it)?.groupValues?.get(1)?.drop(2)?.uppercase()
                }
        val o = ask("accent1_${if (l.dark) 200 else 600}")
        val n = ask("primary_$end")
        if (o != null || n != null) {
            val same = (o == null || o == hex(l.old.key)) && (n == null || n == hex(l.new?.key))
            out +=
                "Android says" to
                    if (same) "the same as this app sees"
                    else "old ${o ?: "?"}, new ${n ?: "?"}, not what this app sees"
        }
        more.append("Who sets it\n")
        for (k in listOf("accent1_200", "accent1_200_dark", "primary_dark")) {
            more.append("  $k\n")
            Shell.run("cmd overlay lookup --user 0 --verbose android android:color/system_$k")
                .out
                .lines()
                .filter { "verlaid" in it || "Found" in it || it.startsWith("#") || "rror" in it }
                .take(12)
                .forEach { more.append("    ${it.trim().take(220)}\n") }
        }
        if (isSamsung) {
            val keys =
                Regex(
                    "^([\\w.]*(?:wallpapertheme|colortheme|color_theme|palette|current_sec_active_theme|monet)[\\w.]*)=(.*)$",
                    RegexOption.IGNORE_CASE,
                )
            val found =
                listOf("system", "secure", "global")
                    .flatMap { t ->
                        Shell.run("settings list $t")
                            .out
                            .lines()
                            .mapNotNull { keys.find(it.trim()) }
                            .map { Triple(t, it.groupValues[1], it.groupValues[2].take(160)) }
                    }
                    .filter { it.second != "theme_customization_overlay_packages" }
            out +=
                "Samsung" to
                    (found
                        .filter {
                            it.second.startsWith("wallpapertheme_state") ||
                                it.second.startsWith("current_sec_active")
                        }
                        .joinToString(", ") {
                            "${it.second.removePrefix("current_sec_active_")} ${it.third.ifEmpty { "empty" }.take(28)}"
                        }
                        .ifEmpty { "no color setting found" })
            more.append("Samsung settings\n")
            found.forEach { more.append("  ${it.first} ${it.second}=${it.third}\n") }
        }
        more.append("Theme service\n")
        Shell.run(
                "dumpsys activity service com.android.systemui/.SystemUIService ThemeOverlayController 2>/dev/null | head -c 6000"
            )
            .out
            .lines()
            .map { it.trim() }
            .filter {
                it.startsWith("m") && '=' in it || it.startsWith("seed") || it.startsWith("style")
            }
            .take(40)
            .forEach { more.append("  ${it.trim().take(300)}\n") }
        more.append("Theme log\n")
        Shell.run(
                "logcat -d -v brief -t 2000 ThemeOverlayController:V ThemeOverlayApplier:V OverlayManager:W OverlayManagerServiceImpl:W *:S 2>/dev/null | tail -n 25"
            )
            .out
            .lines()
            .filter { it.isNotBlank() && !it.startsWith("---") }
            .forEach { more.append("  ${it.trim().take(300)}\n") }
        return Facts(out, more.toString())
    }

    /** The parts of Android that carry the colors, and whether each is on: "accent" to "on". */
    fun layers(list: List<String>): List<Pair<String, String>> =
        list
            .mapNotNull { s ->
                val m = Regex("^(\\[[x ]\\]|---)\\s+(\\S+)").find(s) ?: return@mapNotNull null
                val name = m.groupValues[2]
                if (!name.contains(':') || !mine.containsMatchIn(name)) return@mapNotNull null
                name
                    .substringAfter(':')
                    .replace("com.drdisagree.colorblendr", "ColorBlendr")
                    .replace("_dynamic_theme", "") to
                    when (m.groupValues[1]) {
                        "[x]" -> "on"
                        "---" -> "broken"
                        else -> "off"
                    }
            }
            .distinct()

    fun phone() =
        "Android ${Build.VERSION.RELEASE}" +
            (if (isSamsung && Shell.ready)
                ", One UI ${Shell.run("getprop ro.build.version.oneui").out.trim().toIntOrNull()?.let { "${it / 10000}.${it / 100 % 100}" } ?: "?"}"
            else "") +
            ", ${Build.MODEL}"

    fun text(l: Look, f: Facts, phone: String) = buildString {
        append(
            "Android Toolbox ${BuildInfo.NAME}, color check\n$phone, ${if (l.dark) "dark" else "light"} theme\n${verdict(l)}\n\n"
        )
        for (b in listOfNotNull(l.old, l.new, l.own)) {
            append(b.title).append('\n')
            for (r in b.rows) append("  ${r.name}: ${r.colors.joinToString(" ") { hex(it) }}\n")
        }
        append('\n')
        f.lines.forEach { append("${it.first}: ${it.second}\n") }
        append("Setting: ${raw() ?: "empty"}\n")
        append(f.more)
    }
}

/** All sets in one picture, made to fit one screenshot. */
@SuppressLint("ViewConstructor")
class SetsView(private val a: Screen, private val l: ColorSets.Look) : View(a) {
    private val c = a.c
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val blocks = listOfNotNull(l.old, l.new, l.own)
    private val name = dpf(80)
    private val step = dpf(18)
    private val top = dpf(25)

    init {
        contentDescription =
            blocks.joinToString(". ") { "${it.title} is ${ColorSets.word(it.key)}" }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(
            MeasureSpec.getSize(w),
            blocks.sumOf { (top + step * it.rows.size).toDouble() }.toInt() + dp(4),
        )

    override fun onDraw(g: Canvas) {
        val pick = l.pick?.takeIf { ColorSets.keepsPick(l.style) }
        var y = 0f
        for (b in blocks) {
            t.typeface = Fonts.of(700)
            t.textSize = dpf(13.5f)
            t.color = c.ink
            t.textAlign = Paint.Align.LEFT
            g.drawText(b.title, 0f, y + dpf(18), t)
            // The word on the right is the answer for the whole set.
            val good =
                if (b === l.own) null else if (pick != null) ColorSets.near(b.key, pick) else null
            t.textAlign = Paint.Align.RIGHT
            val word = ColorSets.word(b.key)
            g.drawText(word, width - dpf(18), y + dpf(18), t)
            p.color = b.key ?: Color.TRANSPARENT
            p.style = Paint.Style.FILL
            g.drawCircle(width - dpf(7), y + dpf(13.5f), dpf(6), p)
            if (good != null) {
                val x = width - dpf(18) - t.measureText(word) - dpf(16)
                p.color = if (good) c.soft else c.warn
                p.style = Paint.Style.STROKE
                p.strokeWidth = dpf(2)
                p.strokeCap = Paint.Cap.ROUND
                val m = y + dpf(13.5f)
                if (good) {
                    g.drawLine(x, m, x + dpf(3), m + dpf(3.5f), p)
                    g.drawLine(x + dpf(3), m + dpf(3.5f), x + dpf(9), m - dpf(3.5f), p)
                } else {
                    g.drawLine(x + dpf(1), m - dpf(4), x + dpf(9), m + dpf(4), p)
                    g.drawLine(x + dpf(9), m - dpf(4), x + dpf(1), m + dpf(4), p)
                }
                p.style = Paint.Style.FILL
            }
            y += top
            t.textAlign = Paint.Align.LEFT
            t.typeface = Fonts.of(500)
            t.textSize = dpf(11.5f)
            t.color = c.soft
            for (r in b.rows) {
                g.drawText(r.name, 0f, y + dpf(12), t)
                val w = (width - name) / r.colors.size
                r.colors.forEachIndexed { i, col ->
                    box.set(name + i * w, y, name + (i + 1) * w - dpf(1.5f), y + step - dpf(3))
                    if (col == null) {
                        p.color = c.line
                        g.drawRect(
                            box.left + box.width() / 2 - dpf(3),
                            box.centerY() - dpf(.75f),
                            box.left + box.width() / 2 + dpf(3),
                            box.centerY() + dpf(.75f),
                            p,
                        )
                    } else {
                        p.color = col or (0xFF shl 24)
                        g.drawRoundRect(box, dpf(3), dpf(3), p)
                        // Colors close to the card still get an edge.
                        p.style = Paint.Style.STROKE
                        p.strokeWidth = dpf(.75f)
                        p.color = fade(c.ink, .16f)
                        g.drawRoundRect(box, dpf(3), dpf(3), p)
                        p.style = Paint.Style.FILL
                    }
                }
                y += step
            }
        }
    }
}

/** A tiny app painted with one of the sets: what the person sees in real apps. */
@SuppressLint("ViewConstructor")
class TinyApp(private val a: Screen, private val s: IntArray, private val label: String) : View(a) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Fonts.of(700)
            textSize = dpf(12.5f)
        }
    private val r = RectF()

    init {
        contentDescription = "$label: ${ColorSets.word(s[2])}"
    }

    override fun onDraw(g: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        fun pill(l: Float, tp: Float, rt: Float, b: Float, c: Int, rad: Float = (b - tp) / 2) {
            p.color = c
            r.set(l, tp, rt, b)
            g.drawRoundRect(r, rad, rad, p)
        }
        pill(0f, 0f, w, h, s[0], dpf(16))
        p.style = Paint.Style.STROKE
        p.strokeWidth = dpf(1)
        p.color = fade(a.c.ink, .16f)
        r.inset(dpf(.5f), dpf(.5f))
        g.drawRoundRect(r, dpf(16), dpf(16), p)
        p.style = Paint.Style.FILL
        t.color = s[5]
        g.drawText(label, dpf(12), dpf(21), t)
        pill(dpf(12), dpf(31), w * .56f, dpf(53), s[2])
        pill(dpf(24), dpf(39.5f), w * .56f - dpf(12), dpf(44.5f), s[3])
        pill(w * .56f + dpf(6), dpf(31), w - dpf(12), dpf(53), s[1])
        pill(dpf(12), h - dpf(17), w * .4f, h - dpf(11), s[4])
        pill(w * .4f + dpf(4), h - dpf(17), w * .62f, h - dpf(11), s[6])
    }
}

fun Page.colorCheck() {
    val face = a.column()
    hero(face, 0)
    face.layoutParams =
        face.layoutParams.apply { height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT }
    val under = a.column()
    val fix = a.column()
    var facts: ColorSets.Facts? = null
    var phone = ""
    var seen = ""
    fun draw() {
        val l = ColorSets.read(a)
        val now =
            (l.old.rows + (l.new?.rows ?: emptyList()))
                .flatMap { it.colors }
                .hashCode()
                .toString() + ColorSets.raw() + Shell.ready
        if (now == seen) return
        seen = now
        face.removeAllViews()
        face.addView(
            a.text(ColorSets.verdict(l), 19, 700).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
        )
        face.wide(fix)
        face.wide(
            a.row {
                addView(
                    TinyApp(
                        a,
                        l.apps.first,
                        if (l.apps.second == null) "Apps here" else "Older apps",
                    ),
                    LinearLayout.LayoutParams(0, dp(82), 1f),
                )
                l.apps.second?.let {
                    addView(
                        TinyApp(a, it, "Newer apps"),
                        LinearLayout.LayoutParams(0, dp(82), 1f).apply { marginStart = dp(10) },
                    )
                }
            },
            10,
        )
        face.wide(SetsView(a, l), 6)
        face.wide(under, 4)
        if (facts == null) under.wide(a.text("Reading the rest", 12, 500, c.soft), 2)
        Work.load({ ColorSets.left() }) { left ->
            fix.removeAllViews()
            // The way back is offered as long as something is switched off.
            val off = Ledger.has("sets")
            if (left == null && !off) return@load
            fix.wide(
                a.text(
                    when {
                        left == null -> "The leftover color layer is off."
                        left.parts.any { it.first == 0 } ->
                            "${left.app} left a color layer on. It covers the old set."
                        else ->
                            "${left.app} still has a color layer in your second profile, so apps there keep the old colors."
                    },
                    14,
                    500,
                    c.soft,
                ),
                2,
            )
            fix.wide(
                a.button(
                    if (left != null) "Switch it off" else "Put it back",
                    if (left != null) R.drawable.ic_layers else R.drawable.ic_undo,
                    if (left != null) Screen.Style.MAIN else Screen.Style.PLAIN,
                ) {
                    it.isEnabled = false
                    io {
                        val r =
                            if (left != null) ColorSets.clear(left) else Ledger.restoreTool("sets")
                        Bus.report(r)
                        seen = ""
                        // Android needs a moment to hand out the new colors.
                        Thread.sleep(1500)
                        Bus.changed()
                    }
                },
                8,
            )
        }
        Work.load({ ColorSets.facts(a.applicationContext, l) to ColorSets.phone() }) { (f, ph) ->
            facts = f
            phone = ph
            under.removeAllViews()
            for ((n, v) in f.lines + ("Phone" to ph)) under.wide(
                a.row {
                    gravity = android.view.Gravity.TOP
                    addView(a.text(n, 12, 500, c.soft), LinearLayout.LayoutParams(dp(104), WRAP))
                    addView(a.text(v, 12, 600), LinearLayout.LayoutParams(0, WRAP, 1f))
                },
                2,
            )
        }
    }
    live { draw() }
    button("Copy the details", R.drawable.ic_content_copy) {
        val f = facts ?: return@button a.say("Still reading. Try again in a moment.")
        a.getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(
                android.content.ClipData.newPlainText(
                    "Android Toolbox",
                    ColorSets.text(ColorSets.read(a), f, phone),
                )
            )
        if (Build.VERSION.SDK_INT < 33) a.say("Copied")
    }
    button("Change the colors", R.drawable.ic_format_paint) { ToolActivity.open(a, "palette") }
    note(
        "Android gives apps two sets of colors. Older apps read the first, newer apps read the second. When only one of them changes, half of your apps look wrong."
    )
    how(
        "Colors come from layers that Android puts over its own files. Shizuku lists the layers and the profiles. The names of profiles are left out.",
        "cmd overlay list --user 0",
        "pm list users",
        "settings get secure theme_customization_overlay_packages",
    )
}
