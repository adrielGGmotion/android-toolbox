package io.github.adrielggmotion.toolbox

import android.content.Intent
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.PaintDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Screen() {
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var strip: LinearLayout
    private lateinit var rocker: Rocker
    private lateinit var hint: TextView
    private lateinit var pill: TextView
    private lateinit var notice: LinearLayout
    private lateinit var modes: LinearLayout
    private lateinit var shelves: LinearLayout
    private lateinit var results: LinearLayout
    private lateinit var search: EditText
    private lateinit var bar: LinearLayout
    private val tiles = ArrayList<ToolTile>()
    private val heads = LinkedHashMap<Group, View>()
    private var plugged: List<String>? = null
    private val sockets = HashMap<String, StripSocket>()
    private var starred: Set<String>? = null
    private var stars: LinearLayout? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        body = column { clipChildren = false; clipToPadding = false }
        scroll = ScrollView(this).apply {
            addView(body)
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }
        root.addView(scroll, FrameLayout.LayoutParams(FILL, FILL))
        header()
        stripRow()
        searchField()
        notice = column()
        side(notice, 0)
        modes = row()
        body.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(20), dp(18), dp(20), 0)
            addView(modes)
        })
        shelves = column()
        body.addView(shelves)
        results = column { visibility = View.GONE }
        side(results, 16)
        buildShelves()
        bottomBar()
        handle(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); handle(i) }

    private fun handle(i: Intent) {
        if (i.action == UNPLUG) { i.action = null; Work.io { Bus.report(Plugs.unplugAll()); Bus.changed() } }
        // Launchers and automation apps can open a page with the extra "tool". It only opens, it never turns anything on.
        i.getStringExtra(ToolActivity.ID)?.let { id -> i.removeExtra(ToolActivity.ID); if (Toolbox.of(id) != null) ToolActivity.open(this, id) }
    }

    private fun side(v: View, top: Int) = body.addView(v, LinearLayout.LayoutParams(FILL, WRAP).apply { setMargins(dp(20), dp(top), dp(20), 0) })

    override fun onInsets() {
        body.setPadding(0, insetTop + dp(14), 0, insetBottom + dp(108))
        (bar.layoutParams as FrameLayout.LayoutParams).bottomMargin = insetBottom + dp(14)
        // With the keyboard up, the found tools need the room more than the shortcuts do.
        bar.visibility = if (root.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true) View.GONE else View.VISIBLE
        bar.requestLayout()
    }

    private fun header() = side(row {
        addView(text("Android\nToolbox", 34, 800).apply { letterSpacing = -.02f; setLineSpacing(0f, .88f) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        pill = text("", 14, 600).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            minHeight = dp(40)
            gravity = Gravity.CENTER
            setOnClickListener { startActivity(AccessActivity.gates(this@MainActivity)) }
            role("android.widget.Button")
        }
        addView(pill)
        gap(8)
        addView(iconButton(R.drawable.ic_settings, "Settings") { startActivity(Intent(this@MainActivity, AccessActivity::class.java)) })
    }, 0)

    private fun stripRow() {
        strip = row { clipChildren = false; background = StripBody(c); gravity = Gravity.TOP }
        rocker = Rocker(this, c).apply { 
            setOnClickListener { thunk(!lit); press() }
            setOnLongClickListener {
                confirm("Unplug everything?", "Every tool leaves the outlet, and the phone gets its own values back. The options of each tool stay.", "Unplug") { Work.io { Bus.report(Plugs.unplugAll()); Bus.changed() } }
                true
            }
        }
        val frame = FrameLayout(this).apply { clipChildren = false }
        val h = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = true
            clipToPadding = false
            clipChildren = false
            setPadding(dp(20), 0, 0, 0)
            addView(strip, FrameLayout.LayoutParams(WRAP, WRAP))
            // The cables swing a little when the strip moves.
            setOnScrollChangeListener { _, x, _, old, _ -> sockets.values.forEach { it.swing((old - x) / dpf(60)) } }
        }
        frame.addView(h, FrameLayout.LayoutParams(FILL, WRAP))
        hint = text("", 14, 500, c.soft).apply { gravity = Gravity.CENTER }
        frame.addView(hint, FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM).apply { setMargins(dp(24), 0, dp(24), dp(if (resources.configuration.fontScale > 1.2f) 4 else 18)) })
        body.addView(frame, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(8) })
    }

    private fun showStrip() {
        val powered = Plugs.on().map { it.id }.toSet()
        val now = Plugs.plugged().map { it.id }
        val old = plugged
        val going = Outlet.going
        rocker.set(going ?: (powered - Held.firm).isNotEmpty(), (now - Held.firm).isNotEmpty())
        fun lit(id: String) = going ?: (id in powered)
        val gone = Outlet.out() - powered
        if (old != null && now.toSet() == old.toSet()) { sockets.forEach { (id, s) -> s.live = lit(id) && id !in gone; s.out = id in gone }; return }
        sockets.clear()
        strip.removeAllViews()
        strip.addView(rocker)
        val ordered = (old.orEmpty().filter { it in now } + now.filter { it !in old.orEmpty() })
        plugged = ordered
        ordered.forEachIndexed { i, id ->
            val tool = Toolbox.of(id) ?: return@forEachIndexed
            strip.addView(StripSocket(this, c, tool, i, old != null && id !in old) { remove(tool) }.apply {
                setOnClickListener { tap(tool, this) }
                setOnLongClickListener { ToolActivity.open(this@MainActivity, id, it); true }
                this.out = id in gone
                live = lit(id) && !this.out
                sockets[id] = this
            })
        }
        for (i in 0 until maxOf(1, 4 - now.size)) strip.addView(StripSocket(this, c, null, 0, false) {})
        hint.text = if (now.isEmpty()) "Tap a socket below to plug something in" else ""
        hint.visibility = if (now.isEmpty()) View.VISIBLE else View.GONE
    }

    /** A tap pulls the plug out but leaves it hanging there, and the next tap puts it back. */
    private fun tap(tool: Tool, s: StripSocket) {
        if (Outlet.going != null) return
        val on = tool.plug?.isOn() == true
        s.thunk(!on)
        if (!on) return flip(tool, true)
        fun pop() = Work.io {
            val r = Outlet.pop(tool.id)
            Bus.report(r)
            if (r.ok && r.msg == null && !home.getBoolean("knows_pop", false)) {
                home.edit().putBoolean("knows_pop", true).apply()
                Bus.say("${tool.name} is off. Tap to plug it back in, or pull it down to remove it.")
            }
        }
        // The lock wants to know that it's you.
        if (tool.id == "lock" && AppLock.secure) Ask(this, "Turn off App lock", null) { ok -> if (ok) { AppLock.proven(); pop() } }.start() else pop()
    }

    /** Pulled down all the way: off, and gone from the strip. */
    private fun remove(tool: Tool) { if (tool.plug?.isOn() == true) flip(tool, false) else Work.io { Outlet.forget(tool.id); Bus.changed() } }

    private fun press() {
        if (Outlet.going != null) return
        val order = plugged.orEmpty()
        if (rocker.lit) return Work.io { Bus.report(Outlet.cut(order)) }
        if (!Rescue.known) return Rescue.first(this) { press() }
        Work.io {
            val (r, ask) = Outlet.power()
            Bus.report(r)
            // These could make the screen hard to use, so they ask again, like the first time.
            if (ask.isNotEmpty()) Work.ui { if (!isFinishing) Countdown.start(this, Plugs.of(ask[0])!!, ask.drop(1)) }
        }
    }

    private fun searchField() {
        search = field("Search ${Toolbox.tools.size} tools") {}
        search.apply {
            background = round(c.card, 26)
            setPadding(dp(52), dp(14), dp(20), dp(14))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable) = find(s.toString())
            })
        }
        val f = FrameLayout(this).apply {
            addView(search, FrameLayout.LayoutParams(FILL, WRAP))
            addView(icon(R.drawable.ic_search, c.soft, 22), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER_VERTICAL).apply { marginStart = dp(18) })
        }
        side(f, 0)
    }

    private fun find(q: String) {
        val on = q.isNotBlank()
        shelves.visibility = if (on) View.GONE else View.VISIBLE
        (modes.parent as View).visibility = shelves.visibility
        notice.visibility = shelves.visibility
        results.visibility = if (on) View.VISIBLE else View.GONE
        tiles.removeAll { it.parent?.parent == results }
        results.removeAllViews()
        if (!on) return
        val found = Toolbox.search(q)
        if (found.isEmpty()) results.addView(text("No tool for \"${q.trim()}\" yet.", 16, 500, c.soft))
        else grid(results, found)
    }

    private fun buildShelves() {
        shelves.removeAllViews()
        tiles.clear()
        heads.clear()
        starred = Toolbox.stars()
        val favorites = Toolbox.tools.filter { it.id in starred!! }
        if (favorites.isNotEmpty()) shelf("Starred", favorites)
        for (g in Group.entries) {
            val all = Toolbox.tools.filter { it.group == g }
            if (all.isEmpty()) continue
            heads[g] = shelf(g.title, all, big = g == Group.SCREEN)
            if (g == Group.APPS) side2(nope())
        }
    }

    private fun side2(v: View) = shelves.addView(v, LinearLayout.LayoutParams(FILL, WRAP).apply { setMargins(dp(20), dp(10), dp(20), 0) })

    private fun shelf(title: String, tools: List<Tool>, big: Boolean = false): View {
        val head = text(title, 22, 700).apply { isAccessibilityHeading = true }
        shelves.addView(head, LinearLayout.LayoutParams(FILL, WRAP).apply { setMargins(dp(24), dp(30), dp(24), dp(12)) })
        val box = column()
        shelves.addView(box, LinearLayout.LayoutParams(FILL, WRAP).apply { marginStart = dp(20); marginEnd = dp(20) })
        if (big) {
            wideTile(box, tools[0])
            val two = row { gravity = Gravity.TOP }
            box.addView(two, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(10) })
            for (i in 1..2) {
                val t = ToolTile(this, tools[i], ToolTile.Kind.PICTURE)
                tiles += t
                two.addView(t, LinearLayout.LayoutParams(0, dp(188), 1f).apply { if (i == 2) marginStart = dp(10) })
            }
            grid(box, tools.drop(3), 10)
        } else grid(box, tools)
        return head
    }

    private fun wideTile(box: LinearLayout, tool: Tool) {
        val t = ToolTile(this, tool, ToolTile.Kind.WIDE)
        tiles += t
        box.addView(t, LinearLayout.LayoutParams(FILL, dp(196)))
    }

    private fun grid(box: LinearLayout, tools: List<Tool>, top: Int = 0) {
        val columns = if (resources.configuration.screenWidthDp >= 600) 4 else 2
        tools.chunked(columns).forEachIndexed { n, line ->
            val r = row { gravity = Gravity.FILL_VERTICAL }
            for (i in 0 until columns) {
                val lp = LinearLayout.LayoutParams(0, FILL, 1f).apply { if (i > 0) marginStart = dp(10) }
                val tool = line.getOrNull(i)
                if (tool == null) r.addView(View(this), lp)
                else ToolTile(this, tool, ToolTile.Kind.SMALL).let { tiles += it; r.addView(it, lp) }
            }
            box.addView(r, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(if (n == 0) top else 10) })
        }
    }

    /** Permissions are the job of another app, so this only points there. */
    private fun nope() = row {
        background = pressable(round(c.card, 24), c.ink, 24)
        setPadding(dp(18), dp(14), dp(18), dp(14))
        minimumHeight = dp(56)
        addView(icon(R.drawable.ic_shield, c.soft, 22))
        gap(14)
        addView(text("Looking for permissions? That's the job of Nope.", 15, 500, c.soft), LinearLayout.LayoutParams(0, WRAP, 1f))
        setOnClickListener {
            val app = packageManager.getInstalledApplications(0).firstOrNull { packageManager.getApplicationLabel(it).toString() == "Nope" }
            val i = app?.let { packageManager.getLaunchIntentForPackage(it.packageName) }
            if (i != null) startActivity(i) else say("Nope isn't installed on this phone.")
        }
    }

    private fun bottomBar() {
        bar = row {
            background = round(c.second, 30)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            elevation = dpf(4)
        }
        for (g in Group.entries) bar.addView(ImageView(this).apply {
            setImageResource(g.icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(11), dp(12), dp(11), dp(12))
            contentDescription = g.title
            tooltipText = g.title
            tag = g
            setOnClickListener {
                tick()
                if (search.text.isNotEmpty()) search.setText("")
                scroll.post { scroll.smoothScrollTo(0, y(heads[g]!!) - insetTop - dp(16)) }
            }
        }, LinearLayout.LayoutParams(dp(46), dp(48)))
        val shade = View(this).apply {
            background = PaintDrawable().apply {
                shape = android.graphics.drawable.shapes.RectShape()
                shaderFactory = object : android.graphics.drawable.ShapeDrawable.ShaderFactory() {
                    override fun resize(w: Int, h: Int): Shader = LinearGradient(0f, 0f, 0f, h.toFloat(), fade(c.bg, 0f), c.bg, Shader.TileMode.CLAMP)
                }
            }
        }
        root.addView(shade, FrameLayout.LayoutParams(FILL, dp(110), Gravity.BOTTOM))
        root.addView(bar, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> markGroup() }
        bar.post { markGroup() }
    }

    private fun y(v: View): Int {
        var top = 0
        var x: View = v
        while (x != body) { top += x.top; x = x.parent as View }
        return top
    }

    private fun markGroup() {
        val at = scroll.scrollY + insetTop + scroll.height / 3
        val end = scroll.scrollY >= body.height - scroll.height - dp(4)
        val now = if (scroll.scrollY < dp(60)) null else if (end) Group.entries.last() else heads.entries.lastOrNull { y(it.value) < at }?.key
        for (i in 0 until bar.childCount) {
            val v = bar.getChildAt(i) as ImageView
            val on = v.tag == now
            v.background = pressable(if (on) round(c.main, 24) else null, c.onSecond, 24)
            v.imageTintList = android.content.res.ColorStateList.valueOf(if (on) c.onMain else c.onSecond)
            v.isSelected = on
        }
    }

    override fun onChanged() {
        showStrip()
        if (starred != Toolbox.stars()) buildShelves()
        tiles.forEach { it.update() }
        val s = Shell.state
        pill.text = when (s) {
            Shell.State.READY -> "Shizuku on"
            Shell.State.DENIED -> "Allow Shizuku"
            Shell.State.STOPPED -> "Shizuku off"
            Shell.State.MISSING -> "No Shizuku"
        }
        val good = s == Shell.State.READY
        pill.background = pressable(round(if (good) c.card else c.third, 20), c.ink, 20)
        pill.setTextColor(if (good) c.soft else c.onThird)
        showNotice(s)
        showModes()
    }

    private fun showNotice(s: Shell.State) {
        notice.removeAllViews()
        if (search.text.isNotEmpty()) return
        val (title, line, act) = when {
            s == Shell.State.DENIED -> Triple("Shizuku is running", "Allow Android Toolbox to use it, and every tool wakes up.", "Allow" to { Shell.askPermission() })
            s == Shell.State.READY && !Sys.canWriteSecure && !home.getBoolean("skip_setup", false) ->
                Triple("One tap, then less Shizuku", "Give Android Toolbox settings access now, and many tools keep working even when Shizuku is off.",
                    "Set it up" to { startActivity(AccessActivity.gates(this)) })
            else -> return
        }
        notice.wide(column {
            background = round(c.third, 28)
            setPadding(dp(22), dp(18), dp(22), dp(18))
            addView(text(title, 19, 700, c.onThird))
            wide(text(line, 15, 400, c.onThird), 4)
            addView(button(act.first, style = Style.MAIN) { act.second() }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(14) })
        }, 16)
    }

    private fun showModes() {
        modes.removeAllViews()
        for (m in Modes.all()) modes.addView(ModeCard(this, m) { Rescue.first(this) { Modes.flip(m) } }, LinearLayout.LayoutParams(dp(136), modeHeight()).apply { marginEnd = dp(10) })
        modes.addView(column {
            gravity = Gravity.CENTER
            background = pressable(round(c.card, 24), c.ink, 24)
            addView(icon(R.drawable.ic_add, c.soft))
            addView(text("New mode", 14, 600, c.soft).apply { gravity = Gravity.CENTER })
            role("android.widget.Button")
            contentDescription = "New mode"
            setOnClickListener { startActivity(Intent(this@MainActivity, ModesActivity::class.java)) }
        }, LinearLayout.LayoutParams(dp(104), modeHeight()))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (search.text.isNotEmpty()) search.setText("") else @Suppress("DEPRECATION") super.onBackPressed()
    }

    fun flip(tool: Tool, on: Boolean) = ToolActions.flip(this, tool, on)

    companion object { const val UNPLUG = "io.github.adrielggmotion.toolbox.UNPLUG" }
}

/** One tool on the home screen. The socket flips it, the rest of the tile opens it. */
class ToolTile(private val a: Screen, val tool: Tool, private val kind: Kind) : FrameLayout(a) {
    enum class Kind { SMALL, PICTURE, WIDE }

    private val c = a.c
    private val plug = tool.plug
    private val socket = SocketIcon(a, c, tool.icon)
    private val name = a.text(tool.name, if (kind == Kind.WIDE) 22 else 16, if (kind == Kind.WIDE) 700 else 600)
    private val state = a.text("", 14, 400, c.soft).apply { maxLines = if (kind == Kind.SMALL || a.resources.configuration.fontScale > 1.2f) 3 else 2 }
    private var beach: BeachView? = null
    private var number: TextView? = null

    init {
        val pad = dp(14)
        clipToOutline = true
        background = round(c.card, 26)
        when (kind) {
            Kind.SMALL -> {
                minimumHeight = dp(128)
                addView(a.column {
                    setPadding(pad, pad, pad, pad)
                    addView(socket, LinearLayout.LayoutParams(dp(56), dp(44)))
                    addView(name, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(10) })
                    addView(state, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(1) })
                })
            }
            Kind.PICTURE -> {
                if (tool.id == "dots") beach = BeachView(a, 0f).also { it.dots = 2; addView(it, LayoutParams(FILL, FILL).apply { bottomMargin = dp(60) }) }
                else number = a.text("", 54, 800, c.main).apply { gravity = Gravity.END; letterSpacing = -.03f; includeFontPadding = false }
                    .also { addView(it, LayoutParams(FILL, WRAP).apply { setMargins(pad, dp(14), dp(18), 0) }) }
                addView(socket, LayoutParams(dp(56), dp(44)).apply { setMargins(pad, pad, 0, 0) })
                addView(a.column {
                    if (beach != null) { background = round(c.card, 0); setPadding(pad, dp(9), pad, dp(12)) } else setPadding(pad, 0, pad, dp(12))
                    addView(name)
                    addView(state)
                }, LayoutParams(FILL, WRAP, Gravity.BOTTOM))
            }
            Kind.WIDE -> {
                beach = BeachView(a, 0f).also { addView(it, LayoutParams(FILL, FILL).apply { bottomMargin = dp(70) }) }
                addView(a.row {
                    background = round(c.card, 0)
                    setPadding(pad, dp(11), dp(18), dp(12))
                    addView(socket, LinearLayout.LayoutParams(dp(62), dp(48)))
                    gap(14)
                    addView(a.column { addView(name); addView(state) }, LinearLayout.LayoutParams(0, WRAP, 1f))
                }, LayoutParams(FILL, WRAP, Gravity.BOTTOM))
            }
        }
        foreground = pressable(null, c.ink, 26)
        setOnClickListener { ToolActivity.open(a, tool.id, it) }
        springy()
        role("android.widget.Button")
        if (plug != null) socket.apply {
            contentDescription = "${tool.name} switch"
            role("android.widget.Switch", true)
            setOnClickListener { thunk(!plug.isOn()); ToolActions.flip(a, tool, !plug.isOn()) }
        } else socket.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        update()
    }

    fun update() {
        val on = plug?.isOn() ?: false
        socket.set(on)
        socket.isSelected = on
        val box = if (on) c.on else c.card
        if (kind == Kind.SMALL || beach == null) (background as android.graphics.drawable.GradientDrawable).setColor(box)
        else ((getChildAt(if (kind == Kind.WIDE) 1 else 2).background) as android.graphics.drawable.GradientDrawable).setColor(box)
        socket.offBox = c.cardHigh
        name.setTextColor(if (on) c.onOn else c.ink)
        state.setTextColor(if (on) c.onOn else c.soft)
        state.text = if (on) plug!!.status() else tool.line
        contentDescription = "${tool.name}. ${if (on) plug!!.status() else tool.line}"
        if (kind == Kind.WIDE) beach?.matrix = ScreenLook.preview("red")
        if (tool.id == "dots") beach?.dots = Cfg("dots").int("pattern", 2)
        number?.apply { text = Math.round(ScreenLook.screen.refreshRate).toString(); setTextColor(if (on) c.onOn else c.main) }
    }
}

object ToolActions {
    /** Turns a tool on or off from any screen, asking first when the tool can cause trouble. */
    fun flip(a: Screen, tool: Tool, on: Boolean) {
        val plug = tool.plug ?: return
        if (on) {
            val missing = tool.need.missing()
            if (missing != null) return needSheet(a, tool, missing)
            if (!Rescue.known) return Rescue.first(a) { flip(a, tool, true) }
            if (tool.id in Countdown.risky) return Countdown.start(a, plug)
            if (tool.id == "freeze" && FreezePlug.picked().isEmpty()) return ToolActivity.open(a, tool.id)
            plug.warning?.let { w ->
                return a.confirm("Turn on ${tool.name}?", w, "Turn on") { go(plug, true) }.let {}
            }
        }
        // The lock wants to know that it's you.
        if (!on && tool.id == "lock" && AppLock.secure) return Ask(a, "Turn off App lock", null) { ok -> if (ok) { AppLock.proven(); go(plug, false) } else Bus.changed() }.start()
        go(plug, on)
    }

    private fun go(plug: Plug, on: Boolean) = Work.io { plug.turn(on).let { if (it.ok) Outlet.forget(plug.id); Bus.report(it) }; Bus.changed() }

    fun needSheet(a: Screen, tool: Tool, missing: String) {
        a.sheet { close ->
            addView(a.text("${tool.name} needs a hand", 24, 700))
            wide(a.text("$missing.".replace("..", "."), 16, 400, a.c.soft), 8)
            if (tool.need == Need.DRAW || tool.need == Need.SHIZUKU_OR_DRAW)
                wide(a.button("Allow drawing over apps", R.drawable.ic_layers, Screen.Style.MAIN) { close(); a.openOverlayAccess() }, 20)
            wide(a.button("Open Access", R.drawable.ic_settings) { close(); a.startActivity(AccessActivity.gates(a)) }, 10)
        }
    }
}

/** Reused by the home screen and the modes sheet. */
class ModeCard(a: Screen, val mode: Mode, click: () -> Unit) : LinearLayout(a) {
    init {
        val c = a.c
        val on = Modes.active == mode.id && !Modes.sleeping
        orientation = VERTICAL
        background = pressable(round(if (on) c.main else c.card, if (on) 32 else 24), c.ink, 24)
        setPadding(dp(16), dp(14), dp(12), dp(12))
        val fg = if (on) c.onMain else c.ink
        addView(a.icon(mode.icon, if (on) c.onMain else c.main))
        addView(View(a), LayoutParams(1, 0, 1f))
        addView(a.text(mode.name, 16, 600, fg).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        addView(a.text(if (on) "On" else "${mode.tools.size} ${if (mode.tools.size == 1) "tool" else "tools"}", 13, 400, if (on) c.onMain else c.soft))
        isSelected = on
        contentDescription = "${mode.name} mode"
        role("android.widget.Switch", true)
        springy()
        setOnClickListener { thunk(!on); click() }
    }
}
