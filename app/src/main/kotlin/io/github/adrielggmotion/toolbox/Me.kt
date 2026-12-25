package io.github.adrielggmotion.toolbox

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/** Who made this: a face in a socket, with a cable to each button. The picture is inside the app, so nothing is loaded from anywhere. */
@SuppressLint("ViewConstructor")
class MeCard(private val a: Screen, private val seen: Boolean, private val onSeen: () -> Unit) : LinearLayout(a) {
    private val c = a.c
    private val pink = a.getColor(android.R.color.system_accent3_200) // The same in dark, where it can shine.
    private val face = BitmapFactory.decodeResource(resources, R.drawable.me, BitmapFactory.Options().apply { inScaled = false })
    private val photo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spot = View(a).apply { contentDescription = "Adriel's GitHub picture"; setOnClickListener { push(.9f) } }
    private val profile = plate("Profile", "GitHub profile", R.drawable.ic_person, c.main, c.onMain, "https://github.com/adrielGGmotion")
    private val sponsor = plate("Sponsor", "GitHub Sponsors", R.drawable.ic_favorite, pink, a.getColor(android.R.color.system_accent3_900), "https://github.com/sponsors/adrielGGmotion")
    private val plates = LinearLayout(a)
    private val cable = Path()
    private val part = Path()
    private val length = PathMeasure()
    private val box = RectF()
    private val at = Rect()
    private var grown = if (seen || !motionAllowed()) 1f else 0f
    private var growing = false
    private val sway = Sway { invalidate() }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = round(c.card, 32)
        setPadding(dp(14), dp(24), dp(14), dp(14))
        setWillNotDraw(false)
        addView(spot, LayoutParams(dp(218), dp(204)))
        // The cables hang on both sides of the name.
        addView(a.text("Adriel", 32, 800).apply { gravity = Gravity.CENTER; letterSpacing = -.02f }, side(16))
        addView(a.text("adrielGGmotion", 16, 500, c.soft).apply { gravity = Gravity.CENTER }, side(0))
        plates.addView(profile, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(8) })
        plates.addView(sponsor, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        addView(plates, LayoutParams(FILL, WRAP).apply { topMargin = dp(30) })
    }

    private fun side(top: Int) = LayoutParams(FILL, WRAP).apply { topMargin = dp(top); marginStart = dp(44); marginEnd = dp(44) }

    private fun plate(label: String, says: String, icon: Int, box: Int, ink: Int, page: String) = a.button(label, icon) {
        push(if (icon == R.drawable.ic_favorite) .9f else -.9f)
        a.open(Intent(Intent.ACTION_VIEW, Uri.parse(page)), "This phone has no browser to open it with.")
    }.also { b ->
        b as IconText
        b.background = pressable(round(box, 22), ink, 22)
        b.setTextColor(ink)
        b.tint(ink)
        b.textSize = 17f
        b.minimumHeight = dp(64)
        b.contentDescription = "$says, opens in the browser"
        b.springy()
    }

    private fun push(force: Float) { a.root.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); sway.push(force) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        grow()
    }

    /** The cables grow into the buttons the first time that the card is on the screen. */
    fun grow() {
        if (growing || grown == 1f || !getGlobalVisibleRect(at) || at.height() < height * .55f) return
        growing = true
        onSeen()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            interpolator = ease
            addUpdateListener { grown = it.animatedValue as Float; invalidate() }
            start()
        }
        postDelayed({ sway.push(.5f) }, 820)
    }

    override fun dispatchDraw(g: Canvas) {
        val x = spot.left + spot.width / 2f
        val y = spot.top + spot.height / 2f
        cable(g, -1, x, y, profile, c.main)
        cable(g, 1, x, y, sponsor, pink)

        // The socket: a plate with a shadow edge, like on the home screen, and the picture in it.
        box.set(spot.left.toFloat(), spot.top.toFloat(), spot.right.toFloat(), spot.bottom.toFloat())
        val rim = RectF(box).apply { inset(-dpf(7), -dpf(7)) }
        p.style = Paint.Style.FILL
        g.save()
        g.translate(0f, dpf(5))
        g.drawPath(shape(rim), Paint(Socket.paint(Colors.mix(c.on, c.ink, if (c.dark) .25f else .16f), dpf(38))))
        g.restore()
        g.drawPath(shape(rim), Socket.paint(c.on, dpf(38)))
        val s = maxOf(box.width() / face.width, box.height() / face.height)
        photo.shader = BitmapShader(face, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(x - face.width * s / 2, y - face.height * s / 2) })
        }
        photo.pathEffect = android.graphics.CornerPathEffect(dpf(32))
        g.drawPath(shape(box), photo)
        super.dispatchDraw(g)
    }

    /** The app's socket shape, a bit fuller so that nobody gets cut out of the picture. */
    private fun shape(r: RectF) = Path().apply {
        val nose = r.width() * .14f
        moveTo(r.left, r.centerY())
        lineTo(r.left + nose, r.top)
        lineTo(r.right - nose, r.top)
        lineTo(r.right, r.centerY())
        lineTo(r.right - nose, r.bottom)
        lineTo(r.left + nose, r.bottom)
        close()
    }

    private fun cable(g: Canvas, turn: Int, x: Float, y: Float, to: View, color: Int) {
        val top = plates.top.toFloat()
        val plug = if (turn < 0) plates.left + to.left + dpf(38) else plates.left + to.right - dpf(38)
        val x0 = x + turn * spot.width * .44f
        val y0 = y + spot.height * .10f
        val out = if (turn < 0) dpf(18) else width - dpf(18)
        val end = top - dpf(9)
        val swing = sway.at * dpf(9)
        cable.rewind()
        cable.moveTo(x0, y0)
        cable.cubicTo(x0 + turn * dpf(46), y0 + dpf(6), out + swing, y0 + dpf(34), out + swing, (y0 + end) / 2 + dpf(18))
        cable.cubicTo(out + swing, end - dpf(26), plug, end - dpf(34), plug, end)
        length.setPath(cable, false)
        part.rewind()
        length.getSegment(0f, length.length * grown, part, true)
        p.color = color
        p.style = Paint.Style.STROKE
        p.strokeWidth = dpf(7)
        p.strokeCap = Paint.Cap.ROUND
        g.drawPath(part, p)
        // The plug goes into the button at the very end.
        val t = ((grown - .86f) / .14f).coerceIn(0f, 1f)
        if (t == 0f) return
        p.style = Paint.Style.FILL
        g.drawRoundRect(plug - dpf(11) * t, end - dpf(5), plug + dpf(11) * t, top + dpf(4), dpf(5), dpf(5), p)
    }
}
