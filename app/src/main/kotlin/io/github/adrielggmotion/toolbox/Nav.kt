package io.github.adrielggmotion.toolbox

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout

/** The places of the main screen. The icon is filled only for the one you're in. */
enum class Spot(val title: String, val line: Int, val full: Int) {
    HOME("Home", R.drawable.ic_home_line, R.drawable.ic_home),
    TOOLS("Tools", R.drawable.ic_service_toolbox_line, R.drawable.ic_service_toolbox),
    SETTINGS("Settings", R.drawable.ic_settings_line, R.drawable.ic_settings),
}

/** What a place has to know how to do. */
interface Place {
    val view: View

    /** Something changed on the phone or in the app. Only the place on the screen hears it. */
    fun update()

    fun insets(top: Int, bottom: Int)

    fun toTop()

    /** True when there was something to close first. */
    fun back() = false
}

/** Names and icons at the bottom, or at the side when the screen is wide. */
@SuppressLint("ViewConstructor")
class NavBar(a: Screen, wide: Boolean, pick: (Spot) -> Unit) : LinearLayout(a) {
    private val items =
        Spot.entries.map {
            Item(a, it, wide).apply {
                setOnClickListener {
                    tick()
                    pick(spot)
                }
            }
        }

    init {
        orientation = if (wide) VERTICAL else HORIZONTAL
        gravity = Gravity.CENTER
        setBackgroundColor(a.c.card)
        items.forEach {
            addView(it, if (wide) LayoutParams(FILL, WRAP) else LayoutParams(0, WRAP, 1f))
        }
    }

    fun set(now: Spot) = items.forEach { it.set(it.spot == now) }

    private class Item(a: Screen, val spot: Spot, wide: Boolean) : LinearLayout(a) {
        private val c = a.c
        private val glyph = a.icon(spot.line, c.soft)
        private val name =
            a.text(spot.title, 13, 600, c.soft).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var t = 0f
        private var run: ValueAnimator? = null

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            minimumHeight = dp(if (wide) 68 else 64)
            setPadding(0, dp(10), 0, dp(8))
            background = pressable(null, c.ink, 20)
            setWillNotDraw(false)
            glyph.scaleType = ImageView.ScaleType.FIT_CENTER
            addView(glyph, LayoutParams(dp(24), dp(24)))
            addView(name, LayoutParams(WRAP, WRAP).apply { topMargin = dp(7) })
            contentDescription = spot.title
            role("android.widget.TabWidget")
        }

        fun set(on: Boolean) {
            if (isSelected == on) return
            isSelected = on
            glyph.setImageResource(if (on) spot.full else spot.line)
            glyph.imageTintList =
                android.content.res.ColorStateList.valueOf(if (on) c.onOn else c.soft)
            name.setTextColor(if (on) c.ink else c.soft)
            run?.cancel()
            if (!isLaidOut || !motionAllowed()) {
                t = if (on) 1f else 0f
                invalidate()
                return
            }
            run =
                ValueAnimator.ofFloat(t, if (on) 1f else 0f).apply {
                    duration = 220
                    interpolator = ease
                    addUpdateListener {
                        t = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
        }

        override fun onDraw(g: Canvas) {
            if (t <= 0f) return
            val x = width / 2f
            val y = glyph.top + glyph.height / 2f
            val w = dpf(30) * (.45f + .55f * t)
            p.color = fade(c.on, t)
            g.drawRoundRect(x - w, y - dpf(16), x + w, y + dpf(16), dpf(16), dpf(16), p)
        }
    }
}
