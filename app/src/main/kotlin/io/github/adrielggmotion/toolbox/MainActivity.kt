package io.github.adrielggmotion.toolbox

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** The frame around Home, Tools and Settings. */
class MainActivity : Screen() {
    private lateinit var frame: FrameLayout
    private lateinit var nav: NavBar
    private var group = Group.SCREEN
    private val start by lazy { HomePage(this) }
    private val tools by lazy { ToolsPage(this, group) { group = it } }
    private val settings by lazy { SettingsPlace() }
    private var spot = Spot.HOME
    private val wide
        get() = resources.configuration.screenWidthDp >= 600

    /** How much room a page has, in dp. */
    val pageWidth
        get() = resources.configuration.screenWidthDp - if (wide) RAIL else 0

    override val footScrim
        get() = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        spot = Spot.entries[state?.getInt(SPOT) ?: 0]
        group = Group.entries[state?.getInt(GROUP) ?: 0]
        frame = FrameLayout(this)
        nav = NavBar(this, wide) { if (it == spot) place(it).toTop() else go(it) }
        root.addView(
            LinearLayout(this).apply {
                if (wide) {
                    addView(nav, LinearLayout.LayoutParams(dp(RAIL), FILL))
                    addView(frame, LinearLayout.LayoutParams(0, FILL, 1f))
                } else {
                    orientation = LinearLayout.VERTICAL
                    addView(frame, LinearLayout.LayoutParams(FILL, 0, 1f))
                    addView(nav, LinearLayout.LayoutParams(FILL, WRAP))
                }
            },
            FrameLayout.LayoutParams(FILL, FILL),
        )
        frame.addView(place(spot).view)
        nav.set(spot)
        handle(intent)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt(SPOT, spot.ordinal)
        out.putInt(GROUP, group.ordinal)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        handle(i)
    }

    private fun handle(i: Intent) {
        if (i.action == UNPLUG) {
            i.action = null
            Work.io {
                Bus.report(Plugs.unplugAll())
                Bus.changed()
            }
        }
        // Launchers and automation apps can open a page with the extra "tool". It only opens, it
        // never turns anything on.
        i.getStringExtra(ToolActivity.ID)?.let { id ->
            i.removeExtra(ToolActivity.ID)
            if (Toolbox.of(id) != null) ToolActivity.open(this, id)
        }
    }

    private fun place(s: Spot): Place =
        when (s) {
            Spot.HOME -> start
            Spot.TOOLS -> tools
            Spot.SETTINGS -> settings
        }

    fun go(to: Spot) {
        if (to == spot) return
        if (spot == Spot.TOOLS) tools.hush()
        spot = to
        nav.set(to)
        // The other places leave the screen, so nothing in them keeps moving.
        frame.removeAllViews()
        val p = place(to)
        frame.addView(p.view)
        onInsets()
        p.update()
        if (motionAllowed())
            p.view.apply {
                alpha = 0f
                scaleX = .97f
                scaleY = .97f
                animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(220)
                    .setInterpolator(ease)
                    .start()
            }
    }

    fun search() {
        go(Spot.TOOLS)
        tools.type()
    }

    override fun onInsets() {
        // With the keyboard up, the found tools need the room more than the bar does.
        val typing = root.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        nav.visibility = if (typing && !wide) View.GONE else View.VISIBLE
        nav.setPadding(0, if (wide) insetTop else 0, 0, insetBottom)
        place(spot).insets(insetTop, if (nav.visibility == View.GONE || wide) insetBottom else 0)
    }

    override fun onChanged() = place(spot).update()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (place(spot).back()) return
        if (spot != Spot.HOME) go(Spot.HOME) else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) =
        settings.page.answered(p, r)

    private inner class SettingsPlace : Place {
        val page = SettingsPage(this@MainActivity)
        override val view =
            ScrollView(this@MainActivity).apply {
                id = R.id.scroll
                addView(page.body)
                isVerticalScrollBarEnabled = false
            }

        override fun update() = page.update()

        override fun insets(top: Int, bottom: Int) =
            page.body.setPadding(dp(20), top + dp(20), dp(20), bottom + dp(24))

        override fun toTop() = view.smoothScrollTo(0, 0)
    }

    companion object {
        const val UNPLUG = "io.github.adrielggmotion.toolbox.UNPLUG"
        private const val RAIL = 88
        private const val SPOT = "spot"
        private const val GROUP = "group"
    }
}
