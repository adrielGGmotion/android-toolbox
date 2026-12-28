package io.github.adrielggmotion.toolbox

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Only what the app may do, for whoever comes from a tool that misses something. The same cards are
 * in Settings.
 */
class AccessActivity : Screen() {
    private lateinit var page: SettingsPage

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        page = SettingsPage(this)
        root.addView(
            ScrollView(this).apply {
                id = R.id.scroll
                addView(page.body)
                isVerticalScrollBarEnabled = false
            },
            FrameLayout.LayoutParams(FILL, FILL),
        )
    }

    override fun onInsets() =
        page.body.setPadding(dp(20), insetTop + dp(8), dp(20), insetBottom + dp(40))

    override fun onChanged() {
        page.body.removeAllViews()
        page.body.addView(
            iconButton(R.drawable.ic_arrow_back, "Back", Color.TRANSPARENT) { finish() }
                .apply {
                    layoutParams =
                        LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = -dp(10) }
                }
        )
        page.body.wide(
            text("Access", 34, 800).apply {
                letterSpacing = -.02f
                isAccessibilityHeading = true
            },
            14,
        )
        page.access()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) =
        page.answered(p, r)

    companion object {
        fun open(c: Context) = c.startActivity(intent(c))

        fun intent(c: Context) = Intent(c, AccessActivity::class.java)
    }
}
