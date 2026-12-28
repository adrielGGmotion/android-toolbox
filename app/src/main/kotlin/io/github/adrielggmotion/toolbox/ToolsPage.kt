package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs

/**
 * Every tool: search on top, then one group at a time, with the tools that belong together under
 * one heading.
 */
class ToolsPage(
    private val a: MainActivity,
    private var group: Group,
    private val went: (Group) -> Unit,
) : Place {
    private val c = a.c
    private val body = a.column()
    private val scroll =
        Swipes(a) { by -> step(by) }
            .apply {
                id = R.id.scroll
                addView(body)
                isVerticalScrollBarEnabled = false
                isFillViewport = true
            }
    private val tabs = a.row()
    private val rail =
        HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(20), 0, dp(12), 0)
            addView(tabs)
        }
    private val search: EditText = a.field("Search ${Toolbox.tools.size} tools") {}
    private val clear =
        a.iconButton(R.drawable.ic_close, "Clear", android.graphics.Color.TRANSPARENT, c.soft) {
            search.setText("")
        }
    private val top = a.column()
    override val view = a.column()
    private var tiles = emptyList<ToolTile>()

    init {
        search.apply {
            background = round(c.card, 28)
            minHeight = dp(56)
            maxLines = 1
            setPadding(dp(54), dp(14), dp(54), dp(14))
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            addTextChangedListener(
                object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                    override fun afterTextChanged(s: Editable) = show()
                }
            )
        }
        top.addView(
            FrameLayout(a).apply {
                addView(search, FrameLayout.LayoutParams(FILL, WRAP))
                addView(
                    a.icon(R.drawable.ic_search, c.soft),
                    FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER_VERTICAL).apply {
                        marginStart = dp(18)
                    },
                )
                addView(
                    clear,
                    FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER_VERTICAL or Gravity.END)
                        .apply { marginEnd = dp(4) },
                )
            },
            LinearLayout.LayoutParams(FILL, WRAP).apply { setMargins(dp(20), 0, dp(20), dp(10)) },
        )
        for (g in Group.entries) tabs.addView(
            tab(g),
            LinearLayout.LayoutParams(WRAP, dp(48)).apply { marginEnd = dp(8) },
        )
        top.addView(rail, LinearLayout.LayoutParams(FILL, WRAP).apply { bottomMargin = dp(8) })
        view.isFocusableInTouchMode = true // It takes the cursor when the search is over.
        view.addView(top)
        view.addView(scroll, LinearLayout.LayoutParams(FILL, 0, 1f))
        show()
    }

    private fun tab(g: Group) = a.row {
        setPadding(dp(16), 0, dp(20), 0)
        addView(a.icon(g.icon, c.soft, 20))
        gap(8)
        addView(a.text(g.title, 15, 600, c.soft).apply { maxLines = 1 })
        tag = g
        contentDescription = g.title
        role("android.widget.RadioButton", true)
        setOnClickListener {
            tick()
            pick(g)
        }
    }

    private fun pick(g: Group) {
        if (g == group) return scroll.smoothScrollTo(0, 0)
        group = g
        went(g)
        show()
        if (motionAllowed())
            body.apply {
                alpha = 0f
                animate().alpha(1f).setDuration(180).setInterpolator(ease).start()
            }
    }

    private fun step(by: Int) {
        if (search.text.isBlank())
            Group.entries.getOrNull(group.ordinal + by)?.let {
                rail.tick()
                pick(it)
            }
    }

    private fun show() {
        val q = search.text.toString()
        val looking = q.isNotBlank()
        clear.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
        rail.visibility = if (looking) View.GONE else View.VISIBLE
        body.removeAllViews()
        scroll.scrollTo(0, 0)
        val made = ArrayList<ToolTile>()
        if (looking) {
            val found = Toolbox.search(q)
            if (found.isEmpty())
                body.wide(a.text("No tool for \"${q.trim()}\" yet.", 16, 500, c.soft), 8)
            else made += body.tiles(a, found, a.pageWidth, 4)
        } else
            for ((n, s) in Toolbox.shelves.filter { it.group == group }.withIndex()) {
                body.addView(
                    a.text(s.title, 20, 700).apply { isAccessibilityHeading = true },
                    LinearLayout.LayoutParams(FILL, WRAP).apply {
                        setMargins(dp(4), dp(if (n == 0) 8 else 28), dp(4), dp(12))
                    },
                )
                val tools = s.ids.mapNotNull { Toolbox.of(it) }
                // Two of them show what they do to the screen.
                val big = tools[0].id in PICTURES
                if (big)
                    ToolTile(a, tools[0], ToolTile.Kind.WIDE).let {
                        made += it
                        body.addView(it, LinearLayout.LayoutParams(FILL, dp(196)))
                    }
                made +=
                    body.tiles(
                        a,
                        if (big) tools.drop(1) else tools,
                        a.pageWidth,
                        if (big) 10 else 0,
                    )
            }
        tiles = made
        mark()
    }

    private fun mark() {
        for (i in 0 until tabs.childCount) {
            val v = tabs.getChildAt(i) as LinearLayout
            val on = v.tag == group
            val fg = if (on) c.onMain else c.soft
            v.background =
                pressable(
                    round(if (on) c.main else c.card, if (on) 24 else 14),
                    c.ink,
                    if (on) 24 else 14,
                )
            (v.getChildAt(0) as android.widget.ImageView).imageTintList =
                android.content.res.ColorStateList.valueOf(fg)
            (v.getChildAt(2) as android.widget.TextView).setTextColor(fg)
            v.isSelected = on
            if (on) rail.post { rail.smoothScrollTo(v.left - (rail.width - v.width) / 2, 0) }
        }
    }

    override fun update() = tiles.forEach { it.update() }

    override fun insets(top: Int, bottom: Int) {
        view.setPadding(0, top + dp(12), 0, 0)
        body.setPadding(dp(20), 0, dp(20), bottom + dp(24))
    }

    fun type() {
        search.requestFocus()
        search.post { a.getSystemService(InputMethodManager::class.java).showSoftInput(search, 0) }
    }

    fun hush() {
        view.requestFocus()
        a.getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(search.windowToken, 0)
    }

    override fun back(): Boolean {
        if (search.text.isEmpty()) return false
        search.setText("")
        hush()
        return true
    }

    override fun toTop() {
        if (!back()) scroll.smoothScrollTo(0, 0)
    }

    private companion object {
        val PICTURES = setOf("red", "dots")
    }
}

/** A list that also hears a swipe to the side, to go to the next group. */
@SuppressLint("ViewConstructor")
private class Swipes(a: Screen, private val side: (Int) -> Unit) : ScrollView(a) {
    private var downX = 0f
    private var downY = 0f

    /**
     * It only listens, so taps and scrolling stay as they are. A swipe that counts lets go of the
     * tile under it.
     */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = e.x
            downY = e.y
        }
        val dx = e.x - downX
        if (
            e.actionMasked == MotionEvent.ACTION_UP &&
                abs(dx) > dp(72) &&
                abs(dx) > 2 * abs(e.y - downY)
        ) {
            e.action = MotionEvent.ACTION_CANCEL
            post { side(if ((dx < 0) != (layoutDirection == LAYOUT_DIRECTION_RTL)) 1 else -1) }
        }
        return super.dispatchTouchEvent(e)
    }
}
