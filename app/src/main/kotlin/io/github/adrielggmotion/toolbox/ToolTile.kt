package io.github.adrielggmotion.toolbox

import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** One tool in a grid. The socket flips it, the rest of the tile opens it. */
class ToolTile(private val a: Screen, val tool: Tool, private val kind: Kind) : FrameLayout(a) {
    enum class Kind {
        SMALL,
        PICTURE,
        WIDE,
    }

    private val c = a.c
    private val plug = tool.plug
    private val socket = SocketIcon(a, c, tool.icon)
    private val name =
        a.text(tool.name, if (kind == Kind.WIDE) 22 else 16, if (kind == Kind.WIDE) 700 else 600)
    private val state =
        a.text("", 14, 400, c.soft).apply {
            maxLines =
                if (kind == Kind.SMALL || a.resources.configuration.fontScale > 1.2f) 3 else 2
        }
    /** Says that something is missing before the page is opened. */
    private val lock =
        a.icon(R.drawable.ic_lock, c.soft).apply {
            alpha = .7f
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    private var beach: BeachView? = null
    private var number: TextView? = null

    init {
        val pad = dp(14)
        clipToOutline = true
        background = round(c.card, 26)
        when (kind) {
            Kind.SMALL -> {
                minimumHeight = dp(128)
                addView(
                    a.column {
                        setPadding(pad, pad, pad, pad)
                        addView(socket, LinearLayout.LayoutParams(dp(56), dp(44)))
                        addView(
                            name,
                            LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(10) },
                        )
                        addView(
                            state,
                            LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(1) },
                        )
                    }
                )
            }
            Kind.PICTURE -> {
                if (tool.id == "dots")
                    beach =
                        BeachView(a, 0f).also {
                            it.dots = 2
                            addView(it, LayoutParams(FILL, FILL).apply { bottomMargin = dp(60) })
                        }
                else
                    number =
                        a.text("", 54, 800, c.main)
                            .apply {
                                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                                letterSpacing = -.03f
                                includeFontPadding = false
                                maxLines = 1
                                // "120" is wider than "60", and a narrow phone has less room.
                                setAutoSizeTextTypeUniformWithConfiguration(
                                    20,
                                    54,
                                    1,
                                    TypedValue.COMPLEX_UNIT_DIP,
                                )
                            }
                            .also {
                                addView(
                                    it,
                                    LayoutParams(FILL, dp(64)).apply {
                                        // Beside the icon, never on top of it.
                                        setMargins(pad + dp(56) + dp(6), dp(10), dp(16), 0)
                                    },
                                )
                            }
                addView(socket, LayoutParams(dp(56), dp(44)).apply { setMargins(pad, pad, 0, 0) })
                addView(
                    a.column {
                        if (beach != null) {
                            background = round(c.card, 0)
                            setPadding(pad, dp(9), pad, dp(12))
                        } else setPadding(pad, 0, pad, dp(12))
                        addView(name)
                        addView(state)
                    },
                    LayoutParams(FILL, WRAP, Gravity.BOTTOM),
                )
            }
            Kind.WIDE -> {
                beach =
                    BeachView(a, 0f).also {
                        addView(it, LayoutParams(FILL, FILL).apply { bottomMargin = dp(70) })
                    }
                addView(
                    a.row {
                        background = round(c.card, 0)
                        setPadding(pad, dp(11), dp(18), dp(12))
                        addView(socket, LinearLayout.LayoutParams(dp(62), dp(48)))
                        gap(14)
                        addView(
                            a.column {
                                addView(name)
                                addView(state)
                            },
                            LinearLayout.LayoutParams(0, WRAP, 1f),
                        )
                    },
                    LayoutParams(FILL, WRAP, Gravity.BOTTOM),
                )
            }
        }
        if (kind == Kind.SMALL)
            addView(
                lock,
                LayoutParams(dp(16), dp(16), Gravity.END).apply {
                    setMargins(0, dp(16), dp(16), 0)
                },
            )
        foreground = pressable(null, c.ink, 26)
        setOnClickListener { ToolActivity.open(a, tool.id, it) }
        springy()
        role("android.widget.Button")
        if (plug != null)
            socket.apply {
                contentDescription = "${tool.name} switch"
                role("android.widget.Switch", true)
                setOnClickListener {
                    thunk(!plug.isOn())
                    ToolActions.flip(a, tool, !plug.isOn())
                }
            }
        else socket.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        update()
    }

    fun update() {
        val on = plug?.isOn() ?: false
        val missing = tool.need.missing()
        lock.visibility = if (missing == null || on) View.GONE else View.VISIBLE
        socket.set(on)
        socket.isSelected = on
        val box = if (on) c.on else c.card
        if (kind == Kind.SMALL || beach == null)
            (background as android.graphics.drawable.GradientDrawable).setColor(box)
        else
            ((getChildAt(if (kind == Kind.WIDE) 1 else 2).background)
                    as android.graphics.drawable.GradientDrawable)
                .setColor(box)
        socket.offBox = c.cardHigh
        name.setTextColor(if (on) c.onOn else c.ink)
        state.setTextColor(if (on) c.onOn else c.soft)
        state.text = if (on) plug!!.status() else tool.line
        contentDescription =
            "${tool.name}. ${if (on) plug!!.status() else tool.line}" +
                if (missing == null || on) "" else ". $missing"
        if (tool.id == "red") beach?.matrix = ScreenLook.preview("red")
        if (tool.id == "dots") beach?.dots = Cfg("dots").int("pattern", 2)
        number?.apply {
            text = Math.round(ScreenLook.screen.refreshRate).toString()
            setTextColor(if (on) c.onOn else c.main)
        }
    }
}

/** Rows of tiles. As many next to each other as the screen has room for. */
fun LinearLayout.tiles(a: Screen, tools: List<Tool>, width: Int, top: Int = 0): List<ToolTile> {
    val made = ArrayList<ToolTile>()
    val columns = (width / 170).coerceIn(2, 6)
    tools.chunked(columns).forEachIndexed { n, line ->
        val r = a.row { gravity = Gravity.FILL_VERTICAL }
        for (i in 0 until columns) {
            val lp =
                LinearLayout.LayoutParams(0, FILL, 1f).apply { if (i > 0) marginStart = dp(10) }
            val tool = line.getOrNull(i)
            r.addView(
                if (tool == null) View(a)
                else ToolTile(a, tool, ToolTile.Kind.SMALL).also { made += it },
                lp,
            )
        }
        addView(
            r,
            LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(if (n == 0) top else 10) },
        )
    }
    return made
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
            if (tool.id == "freeze" && FreezePlug.picked().isEmpty())
                return ToolActivity.open(a, tool.id)
            plug.warning?.let { w ->
                return a.confirm("Turn on ${tool.name}?", w, "Turn on") { go(plug, true) }.let {}
            }
        }
        // The lock wants to know that it's you.
        if (!on && tool.id == "lock" && AppLock.secure)
            return Ask(a, "Turn off App lock", null) { ok ->
                    if (ok) {
                        AppLock.proven()
                        go(plug, false)
                    } else Bus.changed()
                }
                .start()
        go(plug, on)
    }

    private fun go(plug: Plug, on: Boolean) = Work.io {
        plug.turn(on).let {
            if (it.ok) Outlet.forget(plug.id)
            Bus.report(it)
        }
        Bus.changed()
    }

    fun needSheet(a: Screen, tool: Tool, missing: String) {
        a.sheet { close ->
            addView(a.text("${tool.name} needs a hand", 24, 700))
            wide(a.text("$missing.".replace("..", "."), 16, 400, a.c.soft), 8)
            if (tool.need == Need.DRAW || tool.need == Need.SHIZUKU_OR_DRAW)
                wide(
                    a.button("Allow drawing over apps", R.drawable.ic_layers, Screen.Style.MAIN) {
                        close()
                        a.openOverlayAccess()
                    },
                    20,
                )
            wide(
                a.button("Open Access", R.drawable.ic_settings) {
                    close()
                    a.startActivity(AccessActivity.intent(a))
                },
                10,
            )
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
        addView(
            a.text(mode.name, 16, 600, fg).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        addView(
            a.text(
                if (on) "On"
                else "${mode.tools.size} ${if (mode.tools.size == 1) "tool" else "tools"}",
                13,
                400,
                if (on) c.onMain else c.soft,
            )
        )
        isSelected = on
        contentDescription = "${mode.name} mode"
        role("android.widget.Switch", true)
        springy()
        setOnClickListener {
            thunk(!on)
            click()
        }
    }
}
