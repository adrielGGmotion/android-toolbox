package io.github.adrielggmotion.toolbox

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject

/** Several tools at once, each with its own options. */
class Mode(
    val id: String,
    val name: String,
    val iconName: String,
    val tools: Map<String, Map<String, String>>,
    val mine: Boolean = false,
) {
    val icon: Int
        get() = Modes.icons[iconName] ?: R.drawable.ic_star
}

object Modes {
    val icons =
        linkedMapOf(
            "star" to R.drawable.ic_star,
            "moon" to R.drawable.ic_bedtime,
            "book" to R.drawable.ic_menu_book,
            "movie" to R.drawable.ic_movie,
            "calm" to R.drawable.ic_self_improvement,
            "battery" to R.drawable.ic_battery_full,
            "game" to R.drawable.ic_sports_esports,
            "rocket" to R.drawable.ic_rocket_launch,
            "forest" to R.drawable.ic_forest,
            "fire" to R.drawable.ic_local_fire_department,
            "mood" to R.drawable.ic_mood,
        )

    private val ready =
        listOf(
            Mode(
                "stars",
                "Stargazing",
                "star",
                mapOf("red" to mapOf("level" to "20"), "peek" to emptyMap()),
            ),
            Mode(
                "read",
                "Late reading",
                "book",
                mapOf(
                    "tint" to
                        mapOf(
                            "color" to Color.rgb(255, 170, 84).toString(),
                            "ink" to "false",
                            "strength" to "85",
                        ),
                    "dim" to mapOf("level" to "40"),
                    "peek" to emptyMap(),
                ),
            ),
            Mode(
                "movie",
                "Movie",
                "movie",
                mapOf(
                    "awake" to mapOf("minutes" to "180", "dim" to "false"),
                    "rotate" to
                        mapOf(
                            "way" to
                                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    .toString()
                        ),
                    "peek" to emptyMap(),
                ),
            ),
            Mode(
                "ereader",
                "E-reader",
                "book",
                mapOf(
                    "looks" to mapOf("look" to "ink", "strength" to "100"),
                    "texture" to mapOf("kind" to "paper", "strength" to "30"),
                    "anim" to mapOf("window" to "0", "transition" to "0", "animator" to "0"),
                    "peek" to emptyMap(),
                ),
            ),
            Mode(
                "retro",
                "Old TV",
                "mood",
                mapOf(
                    "texture" to mapOf("kind" to "tube", "strength" to "55"),
                    "mix" to mapOf("contrast" to "115", "warm" to "15"),
                ),
            ),
            Mode(
                "focus",
                "Less phone",
                "calm",
                mapOf("vision" to mapOf("mode" to "0"), "peek" to emptyMap()),
            ),
            Mode(
                "long",
                "Long day",
                "battery",
                mapOf(
                    "hz" to mapOf("hz" to "60", "way" to "cap"),
                    "dots" to mapOf("pattern" to "2"),
                    "saver" to emptyMap(),
                    "blur" to emptyMap(),
                ),
            ),
        )

    var active: String?
        get() = home.getString("mode", null)
        set(v) = home.edit().putString("mode", v).apply()

    /** The mode is still plugged in, but the outlet is off. */
    val sleeping: Boolean
        get() =
            active
                ?.let { id -> all().firstOrNull { it.id == id } }
                ?.tools
                ?.keys
                ?.let { t -> t.any(Outlet::sleeps) && t.none { Plugs.of(it)?.isOn() == true } }
                ?: false

    fun all(): List<Mode> {
        val gone = home.getStringSet("modes_hidden", emptySet())!!
        return own() +
            ready
                .filter { it.id !in gone }
                .map { m ->
                    Mode(m.id, m.name, m.iconName, m.tools.filterKeys { Toolbox.of(it) != null })
                }
    }

    private fun own(): List<Mode> {
        val a = JSONArray(home.getString("modes", "[]"))
        return List(a.length()) {
            val o = a.getJSONObject(it)
            val t = o.getJSONObject("tools")
            Mode(
                o.getString("id"),
                o.getString("name"),
                o.getString("icon"),
                t.keys().asSequence().associateWith { k -> map(t.getJSONObject(k)) },
                true,
            )
        }
    }

    private fun map(o: JSONObject) = o.keys().asSequence().associateWith { o.getString(it) }

    private fun store(list: List<Mode>) {
        val a = JSONArray()
        list.forEach { m ->
            a.put(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.name)
                    .put("icon", m.iconName)
                    .put("tools", JSONObject(m.tools.mapValues { JSONObject(it.value) }))
            )
        }
        home.edit().putString("modes", a.toString()).apply()
    }

    /** Saves what is plugged in right now, options included. */
    fun save(name: String, icon: String) {
        val tools =
            Plugs.plugged().filter { it.id !in Held.firm }.associate { it.id to it.cfg.snapshot() }
        store(own() + Mode("m${System.currentTimeMillis()}", name, icon, tools, true))
        Bus.changed()
    }

    fun delete(m: Mode) {
        if (active == m.id) active = null
        if (m.mine) store(own().filter { it.id != m.id })
        else
            home
                .edit()
                .putStringSet(
                    "modes_hidden",
                    home.getStringSet("modes_hidden", emptySet())!! + m.id,
                )
                .apply()
        Bus.changed()
    }

    fun bringBack() {
        home.edit().remove("modes_hidden").apply()
        Bus.changed()
    }

    fun flip(m: Mode) = Work.io {
        val was = active
        if (was == m.id && sleeping) {
            for (id in m.tools.keys) if (Outlet.sleeps(id))
                Plugs.of(id)!!.turn(true).let { if (it.ok) Outlet.forget(id) else Bus.report(it) }
            Bus.changed()
            return@io
        }
        if (was != null) leave()
        if (was != m.id) enter(m)
        Bus.changed()
    }

    private fun enter(m: Mode) {
        val before = JSONObject()
        val problems = ArrayList<String>()
        for ((id, options) in m.tools) {
            val plug = Plugs.of(id) ?: continue
            // What it was, so leaving the mode puts your own options back.
            before.put(
                id,
                JSONObject()
                    .put("on", plug.isOn())
                    .put("sleeps", Outlet.sleeps(id))
                    .put("cfg", JSONObject(plug.cfg.snapshot())),
            )
            plug.cfg.load(options)
            val r = if (plug.isOn()) plug.retune() else plug.turn(true)
            if (!r.ok) problems += r.msg ?: (plug.tool?.name ?: id)
        }
        home.edit().putString("mode_before", before.toString()).apply()
        active = m.id
        if (problems.size == m.tools.size) {
            leave()
            Bus.say(problems.first())
        } else if (problems.isNotEmpty()) Bus.say("${m.name} is on, but: ${problems.first()}")
    }

    private fun leave() {
        val before = JSONObject(home.getString("mode_before", "{}")!!)
        for (id in before.keys()) {
            val plug = Plugs.of(id) ?: continue
            val o = before.getJSONObject(id)
            plug.cfg.prefs.edit().clear().apply()
            plug.cfg.load(map(o.getJSONObject("cfg")))
            if (o.getBoolean("on")) plug.retune()
            else {
                plug.turn(false)
                if (!o.optBoolean("sleeps")) Outlet.forget(id)
            }
        }
        home.edit().remove("mode_before").apply()
        active = null
    }
}

/**
 * What opens from the quick settings tile: modes, starred switches and one button to end it all.
 */
class ModesSheetActivity : Screen() {
    override val scrims
        get() = false

    private lateinit var grid: LinearLayout
    private lateinit var quick: Grid
    private lateinit var card: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Holding one of the tiles asks for its settings, so that tool's own page opens instead.
        @Suppress("DEPRECATION")
        intent
            .getParcelableExtra<android.content.ComponentName>(Intent.EXTRA_COMPONENT_NAME)
            ?.let(Tiles::toolOf)
            ?.let {
                startActivity(ToolActivity.intent(this, it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
            }
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        root.setBackgroundColor(fade(Color.BLACK, .42f))
        root.setOnClickListener { finish() }
        grid = column()
        quick = Grid(this, dp(8), 3, 3)
        card = column {
            background = round(c.bg, 34)
            isClickable = true
            setPadding(dp(18), dp(18), dp(18), dp(18))
            addView(
                row {
                    addView(
                        text("Modes", 28, 800),
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(6) },
                    )
                    addView(
                        iconButton(R.drawable.ic_open_in_full, "Open Android Toolbox") {
                            startActivity(Intent(this@ModesSheetActivity, MainActivity::class.java))
                            finish()
                        }
                    )
                }
            )
            wide(grid, 14)
            wide(quick, 14)
            wide(
                button("Unplug everything", R.drawable.ic_power_off, Style.WARN) {
                    Work.io {
                        Bus.report(Plugs.unplugAll())
                        Bus.changed()
                    }
                },
                14,
            )
        }
        val scroll =
            ScrollView(this).apply {
                addView(card)
                isVerticalScrollBarEnabled = false
                setOnClickListener { finish() }
            }
        root.addView(scroll, FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM))
        if (motionAllowed())
            card.apply {
                translationY = dpf(120)
                alpha = 0f
                animate().translationY(0f).alpha(1f).setDuration(320).setInterpolator(ease).start()
            }
    }

    override fun onInsets() {
        (card.layoutParams as FrameLayout.LayoutParams).setMargins(
            dp(12),
            insetTop + dp(24),
            dp(12),
            insetBottom + dp(12),
        )
        card.requestLayout()
    }

    override fun onChanged() {
        grid.removeAllViews()
        Modes.all().chunked(2).forEachIndexed { i, two ->
            grid.wide(
                row {
                    two.forEachIndexed { n, m ->
                        addView(
                            ModeCard(this@ModesSheetActivity, m) {
                                Rescue.first(this@ModesSheetActivity) { Modes.flip(m) }
                            },
                            LinearLayout.LayoutParams(0, modeHeight(), 1f).apply {
                                if (n == 1) marginStart = dp(10)
                            },
                        )
                    }
                    if (two.size == 1)
                        addView(
                            View(context),
                            LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(10) },
                        )
                },
                if (i == 0) 0 else 10,
            )
        }
        quick.removeAllViews()
        val shown =
            (Toolbox.stars().toList() + listOf("red", "dots", "dim", "awake"))
                .distinct()
                .mapNotNull { Toolbox.of(it) }
                .filter { it.plug != null }
                .take(6)
        for (t in shown) quick.addView(
            Chip(this, c, t.name) { ToolActions.flip(this, t, !t.plug!!.isOn()) }
                .apply { isSelected = t.plug!!.isOn() }
        )
    }
}

/** Make a mode from what is on, or clear out old ones. */
class ModesActivity : Screen() {
    private lateinit var body: LinearLayout
    private var icon = "star"
    private var name = ""

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        body = column()
        root.addView(
            ScrollView(this).apply {
                addView(body)
                isVerticalScrollBarEnabled = false
            },
            FrameLayout.LayoutParams(FILL, FILL),
        )
    }

    override fun onInsets() =
        body.setPadding(dp(20), insetTop + dp(8), dp(20), insetBottom + dp(40))

    override fun onChanged() {
        body.removeAllViews()
        body.addView(
            iconButton(R.drawable.ic_arrow_back, "Back", Color.TRANSPARENT) { finish() }
                .apply {
                    layoutParams =
                        LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = -dp(10) }
                }
        )
        body.wide(text("New mode", 34, 800).apply { letterSpacing = -.02f }, 14)
        val on = Plugs.plugged().mapNotNull { it.tool }
        if (on.isEmpty()) {
            body.wide(
                text(
                    "A mode is a photo of what's plugged in. Turn on the tools you want, set them up, then come back here to save them together.",
                    17,
                    400,
                    c.soft,
                ),
                4,
            )
            body.wide(
                button("Pick tools", R.drawable.ic_electrical_services, Style.MAIN) { finish() },
                20,
            )
        } else {
            body.wide(
                text("It will remember these tools and how they're set now.", 17, 400, c.soft),
                4,
            )
            body.wide(
                Flow(this).apply {
                    on.forEach { t ->
                        addView(
                            text(t.name, 15, 550, c.onOn).apply {
                                background = round(c.on, 22)
                                setPadding(dp(16), dp(10), dp(16), dp(10))
                            }
                        )
                    }
                },
                16,
            )
            val f = field("Name", name) {}
            f.id = View.generateViewId()
            f.inputType =
                android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            f.typeface = Fonts.of(500)
            f.addTextChangedListener(
                object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                    override fun afterTextChanged(s: android.text.Editable) {
                        name = s.toString()
                    }
                }
            )
            body.wide(f, 20)
            val icons = Flow(this)
            fun paint() {
                icons.removeAllViews()
                for ((k, res) in Modes.icons) icons.addView(
                    iconButton(
                            res,
                            k,
                            if (k == icon) c.main else c.cardHigh,
                            if (k == icon) c.onMain else c.soft,
                        ) {
                            icon = k
                            paint()
                        }
                        .apply {
                            minimumWidth = dp(48)
                            minimumHeight = dp(48)
                        }
                )
            }
            paint()
            body.wide(icons, 12)
            body.wide(
                button("Save mode", R.drawable.ic_save, Style.MAIN) {
                    if (name.isBlank()) say("Give it a name first.")
                    else {
                        val n = name.trim()
                        name = ""
                        Modes.save(n, icon)
                        say("Saved")
                    }
                },
                18,
            )
        }
        body.wide(text("Your modes", 22, 700), 34)
        for (m in Modes.all()) body.wide(
            row {
                background = round(c.card, 24)
                setPadding(dp(18), dp(12), dp(8), dp(12))
                addView(icon(m.icon, c.main))
                gap(14)
                addView(
                    column {
                        addView(text(m.name, 17, 600))
                        addView(
                            text(
                                m.tools.keys.mapNotNull { Toolbox.of(it)?.name }.joinToString(", "),
                                14,
                                400,
                                c.soft,
                            )
                        )
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f),
                )
                addView(
                    iconButton(
                        R.drawable.ic_delete,
                        "Remove ${m.name}",
                        Color.TRANSPARENT,
                        c.soft,
                    ) {
                        confirm(
                            "Remove ${m.name}?",
                            if (m.mine) "This one is yours and can't come back."
                            else "You can bring the built-in modes back later.",
                            "Remove",
                            true,
                        ) {
                            Modes.delete(m)
                        }
                    }
                )
            },
            10,
        )
        if (home.getStringSet("modes_hidden", emptySet())!!.isNotEmpty())
            body.wide(
                button("Bring back the built-in modes", R.drawable.ic_restart_alt) {
                    Modes.bringBack()
                },
                14,
            )
    }
}
