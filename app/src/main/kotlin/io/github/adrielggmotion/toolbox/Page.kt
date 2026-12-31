package io.github.adrielggmotion.toolbox

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** One tool, full screen. The tool itself fills the middle through [Page]. */
class ToolActivity : Screen() {
    private lateinit var page: Page
    private lateinit var body: LinearLayout
    private lateinit var tool: Tool
    var onResult: ((Int, Intent?) -> Unit)? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        tool =
            Toolbox.of(intent.getStringExtra(ID) ?: intent.data?.lastPathSegment ?: "")
                ?: return finish()
        title = tool.name
        if (state == null) Toolbox.opened(tool.id)
        body = column { clipToPadding = false }
        val scroll =
            ScrollView(this).apply {
                id = R.id.scroll
                addView(body)
                isFillViewport = true
                isVerticalScrollBarEnabled = false
            }
        root.addView(scroll, FrameLayout.LayoutParams(FILL, FILL))
        page = Page(this, tool, body)
        page.frame()
        if (state == null)
            body.arrive(1) // New colors build the page again, and then it's already there.
    }

    override fun onInsets() {
        if (::body.isInitialized)
            body.setPadding(dp(20), insetTop + dp(8), dp(20), insetBottom + dp(40))
    }

    override fun onChanged() {
        if (::page.isInitialized) page.update()
    }

    override fun onDestroy() {
        if (::page.isInitialized) page.closing.forEach { it() }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        onResult?.invoke(result, data)
        onResult = null
    }

    companion object {
        const val ID = "tool"

        fun intent(c: Context, id: String) = Intent(c, ToolActivity::class.java).putExtra(ID, id)

        /** Grows out of [from], when there is something to grow out of. */
        fun open(c: Context, id: String, from: View? = null) =
            c.startActivity(
                intent(c, id),
                if (from == null || !motionAllowed()) null
                else
                    android.app.ActivityOptions.makeClipRevealAnimation(
                            from,
                            0,
                            0,
                            from.width,
                            from.height,
                        )
                        .toBundle(),
            )
    }
}

/** The words a tool page is written in. */
class Page(val a: ToolActivity, val tool: Tool, private val box: LinearLayout) {
    val c
        get() = a.c

    val cfg: Cfg by lazy { tool.plug?.cfg ?: Cfg(tool.id) }
    val closing = ArrayList<() -> Unit>()
    private val updates = ArrayList<() -> Unit>()
    private val latest = Latest()
    private val heroSpot = FrameLayout(a)
    private var target: LinearLayout = box

    fun update() = updates.forEach { it() }

    /** Runs now and every time something changes. */
    fun live(block: () -> Unit) {
        updates += block
        block()
    }

    fun frame() {
        val star =
            a.iconButton(R.drawable.ic_star, "Star", Color.TRANSPARENT) {
                Toolbox.star(tool.id, tool.id !in Toolbox.stars())
                it.tick()
                update()
            }
        live {
            val on = tool.id in Toolbox.stars()
            star.imageTintList =
                android.content.res.ColorStateList.valueOf(if (on) c.main else fade(c.soft, .5f))
            star.contentDescription = if (on) "Remove star" else "Star this tool"
        }
        box.addView(
            a.row {
                addView(
                    a.iconButton(R.drawable.ic_arrow_back, "Back", Color.TRANSPARENT) { a.finish() }
                )
                addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
                if (tool.plug != null || tool.id in Tiles.actions)
                    addView(
                        a.iconButton(
                            R.drawable.ic_widgets,
                            "Add to quick settings",
                            Color.TRANSPARENT,
                        ) {
                            Tiles.offer(a, tool)
                        }
                    )
                addView(star)
            },
            LinearLayout.LayoutParams(FILL, WRAP).apply {
                marginStart = -dp(10)
                marginEnd = -dp(10)
            },
        )
        box.addView(heroSpot, LinearLayout.LayoutParams(FILL, WRAP))
        box.addView(
            a.text(tool.name, 34, 800).apply {
                letterSpacing = -.02f
                isAccessibilityHeading = true
            },
            LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(14) },
        )
        box.addView(
            a.text(tool.line, 17, 400, c.soft),
            LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(2) },
        )
        needs()
        if (tool.plug != null) switch()
        tool.page(this)
        if (tool.id in ScreenLook.colors) cleanFilters()
        if (heroSpot.childCount == 0)
            hero(
                PlugArt(
                        a,
                        c,
                        tool.icon,
                        tool.group.ordinal,
                        tool.plug?.let { { on -> ToolActions.flip(a, tool, on) } },
                    )
                    .also { art -> tool.plug?.let { p -> live { art.set(p.isOn()) } } },
                148,
            )
        ready = true
        tails.forEach { it() }
    }

    /** "How it works" always comes last, wherever the page asked for it. */
    private val tails = ArrayList<() -> Unit>()
    private var ready = false

    private fun needs() {
        val v = a.column()
        box.wide(v)
        var last: String? = "?"
        live {
            val m = tool.need.missing()
            if (m == last) return@live
            // These pages read the phone when they open, so they start over once Shizuku runs.
            if (m == null && last != "?" && tool.plug == null) a.recreate()
            last = m
            v.removeAllViews()
            if (m != null)
                v.wide(
                    a.row {
                        background = pressable(round(c.third, 22), c.onThird, 22)
                        setPadding(dp(18), dp(12), dp(14), dp(12))
                        addView(a.icon(R.drawable.ic_lock, c.onThird, 22))
                        gap(12)
                        addView(
                            a.text(m, 15, 500, c.onThird),
                            LinearLayout.LayoutParams(0, WRAP, 1f),
                        )
                        addView(a.icon(R.drawable.ic_chevron_right, c.onThird, 22))
                        role("android.widget.Button")
                        setOnClickListener { ToolActions.needSheet(a, tool, m) }
                    },
                    16,
                )
        }
    }

    /**
     * True without Shizuku. The card on top already says so, so [parts] that would stay empty go
     * away until it runs.
     */
    fun waits(vararg parts: View): Boolean {
        parts.forEach { it.visibility = if (Shell.ready) View.VISIBLE else View.GONE }
        return !Shell.ready
    }

    private fun switch() {
        val plug = tool.plug!!
        val state = a.text("", 20, 700)
        val sw = SwitchView(a, c, tool.name) { ToolActions.flip(a, tool, it) }
        val r = a.row {
            background = round(c.card, 28)
            setPadding(dp(22), dp(14), dp(18), dp(14))
            addView(state, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(sw)
            setOnClickListener { sw.performClick() }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        box.wide(r, 18)
        val filter = tool.id in ScreenLook.ids
        val how =
            a.text("", 14, 500, c.soft).apply {
                setOnClickListener {
                    if (ScreenLook.canHide(tool.id)) Look.ask(a) else ToolActivity.open(a, "filters")
                }
                setPadding(dp(4), dp(6), dp(4), dp(6))
            }
        if (filter) box.wide(how, 4)
        live {
            val on = plug.isOn()
            if (filter) {
                val way = ScreenLook.how[tool.id]
                how.visibility = if (on) View.VISIBLE else View.GONE
                how.text =
                    if (way == ScreenLook.How.SETTING && tool.id == "smart")
                        "Android's own invert, so colors flip too"
                    else
                        (way?.text ?: "Waiting for Shizuku") +
                            (ScreenLook.shots(tool.id)?.let { "\n$it" } ?: "")
                how.setTextColor(
                    if (way == ScreenLook.How.WINDOW || way == null) c.warn else c.soft
                )
            }
            sw.set(on)
            state.text =
                if (!on && tool.id in Outlet.off())
                    (if (tool.id in Outlet.out()) "Hangs in the outlet, off"
                    else "Plugged in, but off")
                else plug.status()
            (r.background as android.graphics.drawable.GradientDrawable).setColor(
                if (on) c.on else c.card
            )
            state.setTextColor(if (on) c.onOn else c.ink)
        }
    }

    /** An option was changed: save it, and apply it at once if the tool is on. */
    fun save(key: String, value: Any, done: Boolean = true) {
        cfg.set(key, value)
        tool.plug?.let { p ->
            if (tool.id !in Countdown.risky && (done || p.follows))
                latest.post { p.retune().let { if (!it.ok) Bus.report(it) } }
        }
        update()
    }

    fun io(block: () -> Unit) = Work.io(block)

    // Blocks

    fun hero(v: View, height: Int = 200) {
        heroSpot.addView(v, FrameLayout.LayoutParams(FILL, dp(height)).apply { topMargin = dp(6) })
    }

    private var first = true

    /** The first block gets a bit of air under the title. */
    fun add(v: View, top: Int = 12) {
        group = null
        last = null
        target.wide(v, if (first) maxOf(top, 22) else top)
        first = false
    }

    private var group: Stack? = null
    private var last: LinearLayout? = null

    /** One option. Options that follow each other become one group of cards. */
    fun option(v: LinearLayout, top: Int = 14, bottom: Int = 14) {
        val g =
            group
                ?: Stack(a, c).also {
                    add(it, 14)
                    group = it
                }
        v.setPadding(dp(18), dp(top), dp(18), dp(bottom))
        g.item(v)
        last = v
    }

    /** Something without its own name goes into the card of the option before it. */
    private fun attach(v: View, top: Int) {
        last?.wide(v, top) ?: option(a.column { addView(v, LinearLayout.LayoutParams(FILL, WRAP)) })
    }

    fun head(s: String) = add(a.text(s, 19, 700).apply { isAccessibilityHeading = true }, 28)

    fun words(s: String, top: Int = 12): TextView = a.text(s, 15, 400, c.soft).also { add(it, top) }

    fun note(s: String, icon: Int = R.drawable.ic_info) =
        add(
            a.row {
                gravity = Gravity.TOP
                addView(a.icon(icon, c.soft, 20))
                gap(12)
                addView(a.text(s, 15, 400, c.soft), LinearLayout.LayoutParams(0, WRAP, 1f))
            },
            18,
        )

    fun slider(
        label: String,
        min: Int,
        max: Int,
        start: Int,
        step: Int = 1,
        format: (Int) -> String = { "$it%" },
        mid: Int? = if (min < 0 && max > 0) 0 else null,
        change: (Int, Boolean) -> Unit,
    ): SliderView {
        val v = a.text(format(start), 17, 700, c.main).apply { fontFeatureSettings = "tnum" }
        val s =
            SliderView(a, c, label, min, max, step, start, format) { n, done ->
                v.text = format(n)
                change(n, done)
            }
        s.shown = { v.text = format(it) }
        s.mid = mid
        option(
            a.column {
                addView(
                    a.row {
                        addView(
                            a.text(label, 17, 600),
                            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(10) },
                        )
                        addView(v)
                    }
                )
                wide(s, 4)
            },
            14,
            10,
        )
        return s
    }

    /** A slider that writes straight into an option. */
    fun knob(
        label: String,
        key: String,
        min: Int,
        max: Int,
        def: Int,
        step: Int = 1,
        mid: Int? = if (min < 0 && max > 0) 0 else null,
        format: (Int) -> String = { "$it%" },
    ) =
        slider(label, min, max, cfg.int(key, def), step, format, mid) { v, done ->
                save(key, v, done)
            }
            .also { s -> live { if (s.value != cfg.int(key, def)) s.set(cfg.int(key, def)) } }

    fun <T> chips(
        label: String?,
        options: List<Pair<T, String>>,
        chosen: () -> T,
        pick: (T) -> Unit,
    ) {
        val f = Grid(a)
        val all = options.map { (v, name) ->
            v to
                Chip(a, c, name) {
                    pick(v)
                    update()
                }
        }
        all.forEach { f.addView(it.second) }
        named(label, f)
        live {
            val now = chosen()
            all.forEach { it.second.isSelected = it.first == now }
        }
    }

    fun named(label: String?, v: View) {
        if (label == null) attach(v, 8)
        else
            option(
                a.column {
                    addView(a.text(label, 17, 600))
                    wide(v, 10)
                },
                14,
                16,
            )
    }

    /** Choices that are easier to see than to read: a small picture of each, with its name. */
    fun <T> gallery(
        label: String?,
        items: List<Triple<T, String, View>>,
        high: Int,
        chosen: () -> T,
        pick: (T) -> Unit,
    ) {
        val f = Grid(a, dp(6), 3, 3)
        val all = items.map { (v, name, art) ->
            val t = a.text(name, 14, 600).apply { gravity = Gravity.CENTER }
            val base = round(c.cardHigh, 18)
            a.column {
                    minimumWidth = dp(84)
                    setPadding(dp(5), dp(5), dp(5), dp(8))
                    addView(art, LinearLayout.LayoutParams(FILL, dp(high)))
                    wide(t, 5)
                    background = pressable(base, c.ink, 18)
                    contentDescription = name
                    role("android.widget.RadioButton", true)
                    setOnClickListener {
                        it.tick()
                        pick(v)
                        update()
                    }
                    f.addView(this)
                }
                .let { box ->
                    { on: Boolean ->
                        box.isSelected = on
                        base.setColor(if (on) c.main else c.cardHigh)
                        t.setTextColor(if (on) c.onMain else c.ink)
                    }
                } to v
        }
        named(label, f)
        live {
            val now = chosen()
            all.forEach { (show, v) -> show(v == now) }
        }
    }

    /** Several can be on at once. */
    fun checks(
        label: String?,
        options: List<Pair<String, String>>,
        chosen: () -> Set<String>,
        pick: (Set<String>) -> Unit,
    ) {
        val f = Grid(a)
        val all = options.map { (id, name) ->
            id to
                Chip(a, c, name) {
                        val now = chosen()
                        pick(if (id in now) now - id else now + id)
                        update()
                    }
                    .apply { role("android.widget.CheckBox", true) }
        }
        all.forEach { f.addView(it.second) }
        named(label, f)
        live {
            val now = chosen()
            all.forEach { it.second.isSelected = it.first in now }
        }
    }

    fun pick(label: String?, key: String, def: String, options: List<Pair<String, String>>) =
        chips(label, options, { cfg.str(key, def) }) { save(key, it) }

    fun flag(title: String, hint: String?, key: String, def: Boolean) =
        toggle(title, hint, { cfg.flag(key, def) }) { save(key, it) }

    fun toggle(title: String, hint: String?, on: () -> Boolean, flip: (Boolean) -> Unit) {
        val sw = SwitchView(a, c, title, flip)
        option(
            a.row {
                addView(
                    a.column {
                        addView(a.text(title, 17, 600))
                        if (hint != null) addView(a.text(hint, 14, 400, c.soft))
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(14) },
                )
                addView(sw)
                setOnClickListener { sw.performClick() }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                minimumHeight = dp(64)
            },
            9,
            9,
        )
        live { sw.set(on()) }
    }

    fun button(
        label: String,
        icon: Int? = null,
        style: Screen.Style = Screen.Style.TONE,
        top: Int = 16,
        click: () -> Unit,
    ): TextView = a.button(label, icon, style) { click() }.also { add(it, top) }

    fun buttons(vararg b: Pair<String, () -> Unit>) =
        add(
            Grid(a, dp(8), 3).apply {
                b.forEach { (n, f) ->
                    addView(
                        a.button(n) { f() }.apply { setPadding(dp(16), dp(10), dp(16), dp(10)) }
                    )
                }
            },
            14,
        )

    /** Doors to other places: a name, an arrow, and maybe an icon. */
    /** Buttons that are easier to find by their picture. */
    fun tiles(items: List<Triple<String, Int, () -> Unit>>, most: Int = 4) =
        add(
            Grid(a, dp(8), most, 3).apply {
                for ((n, icon, f) in items) addView(
                    a.column {
                        gravity = Gravity.CENTER
                        minimumWidth = dp(88)
                        background = pressable(round(c.second, 22), c.onSecond, 22)
                        setPadding(dp(6), dp(14), dp(6), dp(12))
                        addView(a.icon(icon, c.onSecond, 24))
                        wide(a.text(n, 14, 600, c.onSecond).apply { gravity = Gravity.CENTER }, 6)
                        role("android.widget.Button")
                        contentDescription = n
                        springy()
                        setOnClickListener {
                            it.tick()
                            f()
                        }
                    }
                )
            },
            12,
        )

    fun links(items: List<Triple<String, Int?, () -> Unit>>, mono: Boolean = false) =
        items.forEach { (n, icon, f) ->
            option(
                a.row {
                    if (icon != null) {
                        addView(a.icon(icon, c.main, 22))
                        gap(14)
                    }
                    addView(
                        a.text(n, if (mono) 14 else 16, 600).apply {
                            if (mono) typeface = android.graphics.Typeface.MONOSPACE
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(10) },
                    )
                    addView(a.icon(R.drawable.ic_chevron_right, c.soft, 22))
                    minimumHeight = dp(56)
                    foreground = pressable(null, c.ink, 6)
                    role("android.widget.Button")
                    contentDescription = n
                    setOnClickListener { f() }
                },
                6,
                6,
            )
        }

    fun card(top: Int = 14, color: Int = c.card, block: LinearLayout.() -> Unit): LinearLayout =
        a.column {
                background = round(color, 26)
                setPadding(dp(20), dp(16), dp(20), dp(16))
                block()
            }
            .also { add(it, top) }

    fun fact(into: LinearLayout, label: String, value: String) =
        into.wide(
            a.row {
                addView(a.text(label, 15, 400, c.soft), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(
                    a.text(value, 16, 600).apply {
                        gravity = Gravity.END
                        setTextIsSelectable(true)
                        maxWidth = dp(220)
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(16) },
                )
                setPadding(0, dp(6), 0, dp(6))
            }
        )

    /** What really happens, for people who want to know. Closed at first. */
    fun how(text: String, vararg commands: String) {
        if (ready) howCard(text, commands) else tails += { howCard(text, commands) }
    }

    private fun howCard(text: String, commands: Array<out String>) {
        val inside = a.column {
            visibility = View.GONE
            addView(a.text(text, 15, 400, c.soft))
            for (cmd in commands) wide(
                a.text(cmd, 14, 400, c.ink).apply {
                    typeface = android.graphics.Typeface.MONOSPACE
                    background = round(c.cardHigh, 14)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    setTextIsSelectable(true)
                },
                10,
            )
        }
        val arrow = a.icon(R.drawable.ic_keyboard_arrow_down, c.soft)
        add(
            a.column {
                background = round(c.card, 26)
                setPadding(dp(20), dp(16), dp(18), dp(16))
                addView(
                    a.row {
                        addView(
                            a.text("How it works", 17, 600),
                            LinearLayout.LayoutParams(0, WRAP, 1f),
                        )
                        addView(arrow)
                        role("android.widget.Button")
                        setOnClickListener {
                            val open = inside.visibility == View.GONE
                            if (motionAllowed())
                                android.transition.TransitionManager.beginDelayedTransition(
                                    box,
                                    android.transition.AutoTransition().apply {
                                        ordering =
                                            android.transition.TransitionSet.ORDERING_TOGETHER
                                        duration = 220
                                        interpolator = ease
                                    },
                                )
                            inside.visibility = if (open) View.VISIBLE else View.GONE
                            arrow
                                .animate()
                                .rotation(if (open) 180f else 0f)
                                .setDuration(180)
                                .start()
                        }
                    }
                )
                wide(inside, 8)
            },
            30,
        )
    }

    fun swatches(colors: List<Int>, chosen: () -> Int, pick: (Int) -> Unit) {
        val f = Grid(a, dp(8), 6)
        val all = colors.map { color ->
            ImageView(a).apply {
                contentDescription = "Color #%06X".format(color and 0xFFFFFF)
                role("android.widget.RadioButton", true)
                minimumWidth = dp(40)
                minimumHeight = dp(46)
                scaleType = ImageView.ScaleType.CENTER
                setOnClickListener {
                    tick()
                    pick(color)
                    update()
                }
                f.addView(this)
            } to color
        }
        attach(f, 12)
        live {
            val now = chosen()
            for ((v, color) in all) {
                val on = color == now
                v.isSelected = on
                v.background =
                    pressable(
                        round(color, if (on) 23 else 13).apply {
                            if (Color.luminance(color) > .8f) setStroke(dp(1), c.line)
                        },
                        if (Color.luminance(color) > .5f) Color.BLACK else Color.WHITE,
                        23,
                    )
                v.setImageResource(if (on) R.drawable.ic_check else 0)
                v.imageTintList =
                    android.content.res.ColorStateList.valueOf(
                        if (Color.luminance(color) > .4f) Color.BLACK else Color.WHITE
                    )
            }
        }
    }

    /** Hue, saturation and brightness, for people who want their own color. */
    fun mixer(key: String, def: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(cfg.int(key, def), hsv)
        fun put(done: Boolean) = save(key, Color.HSVToColor(hsv), done)
        val picked = View(a)
        option(a.column { addView(picked, LinearLayout.LayoutParams(FILL, dp(56))) })
        live { picked.background = round(cfg.int(key, def), 16) }
        lateinit var s: SliderView
        val h =
            slider("Hue", 0, 359, hsv[0].toInt(), 1, { "$it°" }) { v, done ->
                hsv[0] = v.toFloat()
                s.invalidate()
                put(done)
            }
        s =
            slider("Purity", 0, 100, (hsv[1] * 100).toInt()) { v, done ->
                hsv[1] = v / 100f
                put(done)
            }
        h.track = { Color.HSVToColor(floatArrayOf(it * 359, .85f, 1f)) }
        s.track = { Color.HSVToColor(floatArrayOf(hsv[0], it, 1f)) }
        live {
            val n = FloatArray(3)
            Color.colorToHSV(cfg.int(key, def), n)
            if (Color.HSVToColor(hsv) != cfg.int(key, def)) {
                n.copyInto(hsv)
                h.set(hsv[0].toInt())
                s.set((hsv[1] * 100).toInt())
            }
        }
    }
}
