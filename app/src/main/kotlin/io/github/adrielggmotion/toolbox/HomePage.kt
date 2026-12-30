package io.github.adrielggmotion.toolbox

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** What is plugged in, the modes, and the tools that are used most. */
class HomePage(private val a: MainActivity) : Place {
    private val c = a.c
    private val body = a.column {
        clipChildren = false
        clipToPadding = false
    }
    override val view =
        ScrollView(a).apply {
            id = R.id.scroll
            addView(body)
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }
    private lateinit var strip: LinearLayout
    private lateinit var rocker: Rocker
    private lateinit var hint: TextView
    private val pill =
        a.text("", 14, 600).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            minHeight = dp(48)
            gravity = Gravity.CENTER
            setOnClickListener { AccessActivity.open(a) }
            role("android.widget.Button")
        }
    private val notice = a.column()
    private val modes = a.row()
    private val shelves = a.column()
    private val tiles = ArrayList<ToolTile>()
    private var shown: List<String>? = null
    private var plugged: List<String>? = null
    private val sockets = HashMap<String, StripSocket>()

    init {
        side(
            a.row {
                addView(
                    a.text("Android\nToolbox", 34, 800).apply {
                        letterSpacing = -.02f
                        setLineSpacing(0f, .88f)
                        isAccessibilityHeading = true
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f),
                )
                addView(pill)
                gap(8)
                addView(a.iconButton(R.drawable.ic_search, "Search tools") { a.search() })
            },
            0,
        )
        stripRow()
        side(notice, 0)
        // No heading: the cables of the outlet end behind these cards.
        body.addView(
            HorizontalScrollView(a).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                setPadding(dp(20), 0, dp(20), 0)
                addView(modes)
            }
        )
        body.addView(shelves)
        side(
            a.button("See all ${Toolbox.tools.size} tools", R.drawable.ic_service_toolbox) {
                a.go(Spot.TOOLS)
            },
            24,
        )
    }

    override fun insets(top: Int, bottom: Int) =
        body.setPadding(0, top + dp(14), 0, bottom + dp(24))

    override fun toTop() = view.smoothScrollTo(0, 0)

    private fun side(v: View, top: Int) =
        body.addView(
            v,
            LinearLayout.LayoutParams(FILL, WRAP).apply { setMargins(dp(20), dp(top), dp(20), 0) },
        )

    private fun head(box: LinearLayout, title: String) =
        box.addView(
            a.text(title, 22, 700).apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(FILL, WRAP).apply {
                setMargins(dp(24), dp(28), dp(24), dp(12))
            },
        )

    override fun update() {
        showStrip()
        showShelves()
        tiles.forEach { it.update() }
        val s = Shell.state
        pill.text =
            when (s) {
                Shell.State.READY -> "Shizuku on"
                Shell.State.DENIED -> "Allow Shizuku"
                Shell.State.STOPPED -> "Shizuku off"
                Shell.State.MISSING -> "No Shizuku"
            }
        val good = s == Shell.State.READY
        pill.background = pressable(round(if (good) c.card else c.third, 24), c.ink, 24)
        pill.setTextColor(if (good) c.soft else c.onThird)
        showNotice(s)
        showModes()
    }

    /** Starred tools, or a few to start with, and the pages that were open last. */
    private fun showShelves() {
        val stars = Toolbox.stars().let { s -> Toolbox.tools.filter { it.id in s } }
        val top = stars.ifEmpty { Toolbox.first.map { Toolbox.of(it)!! } }
        val last = Toolbox.recent().filter { it !in top }.take(4)
        val now = top.map { it.id } + "|" + last.map { it.id }
        if (now == shown) return
        shown = now
        tiles.clear()
        shelves.removeAllViews()
        fun box() =
            a.column().also {
                shelves.addView(
                    it,
                    LinearLayout.LayoutParams(FILL, WRAP).apply {
                        marginStart = dp(20)
                        marginEnd = dp(20)
                    },
                )
            }
        head(shelves, if (stars.isEmpty()) "Good to start with" else "Starred")
        if (stars.isEmpty())
            box().apply {
                add(
                    ToolTile(a, top[0], ToolTile.Kind.WIDE),
                    this,
                    LinearLayout.LayoutParams(FILL, dp(196)),
                )
                val two = a.row { gravity = Gravity.TOP }
                wide(two, 10)
                for (i in 1..2) add(
                    ToolTile(a, top[i], ToolTile.Kind.PICTURE),
                    two,
                    LinearLayout.LayoutParams(0, dp(188), 1f).apply {
                        if (i == 2) marginStart = dp(10)
                    },
                )
            }
        else tiles += box().tiles(a, stars, a.pageWidth)
        if (last.isEmpty()) return
        head(shelves, "Opened last")
        tiles += box().tiles(a, last, a.pageWidth)
    }

    private fun add(t: ToolTile, to: LinearLayout, lp: LinearLayout.LayoutParams) {
        tiles += t
        to.addView(t, lp)
    }

    private fun stripRow() {
        strip = a.row {
            clipChildren = false
            background = StripBody(c)
            gravity = Gravity.TOP
        }
        rocker =
            Rocker(a, c).apply {
                setOnClickListener {
                    thunk(!lit)
                    press()
                }
                setOnLongClickListener {
                    a.confirm(
                        "Unplug everything?",
                        "Every tool leaves the outlet, and the phone gets its own values back. The options of each tool stay.",
                        "Unplug",
                    ) {
                        Work.io {
                            Bus.report(Plugs.unplugAll())
                            Bus.changed()
                        }
                    }
                    true
                }
            }
        val frame = FrameLayout(a).apply { clipChildren = false }
        val h =
            HorizontalScrollView(a).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                isFillViewport = true
                clipToPadding = false
                clipChildren = false
                setPadding(dp(20), 0, 0, 0)
                addView(strip, FrameLayout.LayoutParams(WRAP, WRAP))
                // The cables swing a little when the strip moves.
                setOnScrollChangeListener { _, x, _, old, _ ->
                    sockets.values.forEach { it.swing((old - x) / dpf(60)) }
                }
            }
        frame.addView(h, FrameLayout.LayoutParams(FILL, WRAP))
        hint = a.text("", 14, 500, c.soft).apply { gravity = Gravity.CENTER }
        frame.addView(
            hint,
            FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM).apply {
                setMargins(
                    dp(24),
                    0,
                    dp(24),
                    dp(if (a.resources.configuration.fontScale > 1.2f) 4 else 18),
                )
            },
        )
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
        if (old != null && now.toSet() == old.toSet()) {
            sockets.forEach { (id, s) ->
                s.live = lit(id) && id !in gone
                s.out = id in gone
            }
            return
        }
        sockets.clear()
        strip.removeAllViews()
        strip.addView(rocker)
        val ordered = (old.orEmpty().filter { it in now } + now.filter { it !in old.orEmpty() })
        plugged = ordered
        ordered.forEachIndexed { i, id ->
            val tool = Toolbox.of(id) ?: return@forEachIndexed
            strip.addView(
                StripSocket(a, c, tool, i, old != null && id !in old) { remove(tool) }
                    .apply {
                        setOnClickListener { tap(tool, this) }
                        setOnLongClickListener {
                            ToolActivity.open(a, id, it)
                            true
                        }
                        this.out = id in gone
                        live = lit(id) && !this.out
                        sockets[id] = this
                    }
            )
        }
        // Enough empty ones to fill the strip on a wide screen too.
        repeat(maxOf(1, maxOf(4, a.pageWidth / 94) - now.size)) {
            strip.addView(StripSocket(a, c, null, 0, false) {})
        }
        hint.text = if (now.isEmpty()) "Tap a socket to plug something in" else ""
        hint.visibility = if (now.isEmpty()) View.VISIBLE else View.GONE
    }

    /** A tap pulls the plug out but leaves it hanging there, and the next tap puts it back. */
    private fun tap(tool: Tool, s: StripSocket) {
        if (Outlet.going != null) return
        val on = tool.plug?.isOn() == true
        s.thunk(!on)
        if (!on) return ToolActions.flip(a, tool, true)
        fun pop() = Work.io {
            val r = Outlet.pop(tool.id)
            Bus.report(r)
            if (r.ok && r.msg == null && !home.getBoolean("knows_pop", false)) {
                home.edit().putBoolean("knows_pop", true).apply()
                Bus.say(
                    "${tool.name} is off. Tap to plug it back in, or pull it down to remove it."
                )
            }
        }
        // The lock wants to know that it's you.
        if (tool.id == "lock" && AppLock.secure)
            Ask(a, "Turn off App lock", null) { ok ->
                    if (ok) {
                        AppLock.proven()
                        pop()
                    }
                }
                .start()
        else pop()
    }

    /** Pulled down all the way: off, and gone from the strip. */
    private fun remove(tool: Tool) {
        if (tool.plug?.isOn() == true) ToolActions.flip(a, tool, false)
        else
            Work.io {
                Outlet.forget(tool.id)
                Bus.changed()
            }
    }

    private fun press() {
        if (Outlet.going != null) return
        val order = plugged.orEmpty()
        if (rocker.lit) return Work.io { Bus.report(Outlet.cut(order)) }
        if (!Rescue.known) return Rescue.first(a) { press() }
        Work.io {
            val (r, ask) = Outlet.power()
            Bus.report(r)
            // These could make the screen hard to use, so they ask again, like the first time.
            if (ask.isNotEmpty())
                Work.ui { if (!a.isFinishing) Countdown.start(a, Plugs.of(ask[0])!!, ask.drop(1)) }
        }
    }

    private fun showNotice(s: Shell.State) {
        notice.removeAllViews()
        val (title, line, act) =
            when {
                s == Shell.State.DENIED ->
                    Triple(
                        "Shizuku is running",
                        "Allow Android Toolbox to use it, and every tool wakes up.",
                        "Allow" to { Shell.askPermission() },
                    )
                s == Shell.State.READY &&
                    !Sys.canWriteSecure &&
                    !home.getBoolean("skip_setup", false) ->
                    Triple(
                        "One tap, then less Shizuku",
                        "Give Android Toolbox settings access now, and many tools keep working even when Shizuku is off.",
                        "Set it up" to { AccessActivity.open(a) },
                    )
                else -> return
            }
        notice.addView(
            a.column {
                background = round(c.third, 28)
                setPadding(dp(22), dp(18), dp(22), dp(18))
                addView(a.text(title, 19, 700, c.onThird))
                wide(a.text(line, 15, 400, c.onThird), 4)
                addView(
                    a.button(act.first, style = Screen.Style.MAIN) { act.second() },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(14) },
                )
            },
            LinearLayout.LayoutParams(FILL, WRAP).apply {
                topMargin = dp(16)
                bottomMargin = dp(16)
            },
        )
    }

    private fun showModes() {
        modes.removeAllViews()
        for (m in Modes.all()) modes.addView(
            ModeCard(a, m) { Rescue.first(a) { Modes.flip(m) } },
            LinearLayout.LayoutParams(dp(136), a.modeHeight()).apply { marginEnd = dp(10) },
        )
        modes.addView(
            a.column {
                gravity = Gravity.CENTER
                background = pressable(round(c.card, 24), c.ink, 24)
                addView(a.icon(R.drawable.ic_add, c.soft))
                addView(a.text("New mode", 14, 600, c.soft).apply { gravity = Gravity.CENTER })
                role("android.widget.Button")
                contentDescription = "New mode"
                setOnClickListener { a.startActivity(Intent(a, ModesActivity::class.java)) }
            },
            LinearLayout.LayoutParams(dp(104), a.modeHeight()),
        )
    }
}
