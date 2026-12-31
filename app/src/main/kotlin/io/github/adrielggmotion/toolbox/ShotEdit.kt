package io.github.adrielggmotion.toolbox

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** One line drawn with a finger, in pixels of the picture. */
class Stroke(val path: Path, val color: Int, val width: Float, val marker: Boolean) {
    fun on(p: Paint) {
        p.style = Paint.Style.STROKE
        p.strokeJoin = Paint.Join.ROUND
        p.strokeCap = if (marker) Paint.Cap.SQUARE else Paint.Cap.ROUND
        p.strokeWidth = width
        p.color = if (marker) fade(color, .42f) else color
    }
}

/** How the picture looks at one moment. Going back is only showing an older one. */
class Edit(val crop: Rect, val strokes: List<Stroke>)

/** Crop, draw, share and delete, for one screenshot of any length. */
class ShotActivity : Screen() {
    private lateinit var shot: ShotFile
    private lateinit var view: EditView
    private lateinit var tray: FrameLayout
    private lateinit var top: LinearLayout
    private lateinit var foot: LinearLayout
    private lateinit var undo: Morph
    private lateinit var redo: Morph
    private var mode = Mode.CROP
    private val modes = HashMap<Mode, ModeButton>()
    private var ideas: List<Rect> = emptyList()
    private var saved: Edit? = null
    private var shared = false
    private var ink = INKS[0]
    private var size = 1

    override val scrims
        get() = false

    enum class Mode(val label: String, val icon: Int) {
        CROP("Crop", R.drawable.ic_crop),
        PEN("Pen", R.drawable.ic_ink_pen),
        MARKER("Marker", R.drawable.ic_ink_highlighter),
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val copy = File(intent.getStringExtra(COPY) ?: return finish())
        shot =
            ShotFile(
                copy,
                intent.getStringExtra(PATH),
                intent.getStringExtra(URI)?.let { Uri.parse(it) },
            )
        view = EditView(this, c)
        view.changed = ::refresh
        root.addView(view, FrameLayout.LayoutParams(FILL, FILL))
        top = row {
            addView(Morph(this@ShotActivity, R.drawable.ic_close, "Close", c.cardHigh, c.ink) { leave() })
            addView(View(this@ShotActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(
                Morph(this@ShotActivity, R.drawable.ic_delete, "Delete", c.cardHigh, c.ink) {
                    remove()
                }
            )
            gap(8)
            addView(
                Morph(this@ShotActivity, R.drawable.ic_save, "Save", c.second, c.onSecond) { save() }
            )
            gap(8)
            addView(
                Morph(this@ShotActivity, R.drawable.ic_share, "Share", c.main, c.onMain, 72) {
                    share()
                }
            )
        }
        root.addView(top, FrameLayout.LayoutParams(FILL, WRAP, Gravity.TOP))
        tray = FrameLayout(this)
        undo = Morph(this, R.drawable.ic_undo, "Undo", Color.TRANSPARENT, c.ink, 44) { view.undo() }
        redo = Morph(this, R.drawable.ic_redo, "Redo", Color.TRANSPARENT, c.ink, 44) { view.redo() }
        foot = column {
            gravity = Gravity.CENTER_HORIZONTAL
            clipToPadding = false
            clipChildren = false
            addView(tray, LinearLayout.LayoutParams(FILL, dp(84)))
            addView(
                row {
                    background = round(c.cardHigh, 36)
                    elevation = dpf(6)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    for (m in Mode.entries) {
                        val b = ModeButton(this@ShotActivity, c, m) { pick(m) }
                        modes[m] = b
                        addView(b)
                        gap(2)
                    }
                    addView(
                        View(this@ShotActivity).apply { background = round(c.line, 1) },
                        LinearLayout.LayoutParams(dp(2), dp(28)).apply {
                            marginStart = dp(4)
                            marginEnd = dp(4)
                        },
                    )
                    addView(undo)
                    addView(redo)
                },
                LinearLayout.LayoutParams(WRAP, dp(72)),
            )
        }
        root.addView(foot, FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM))
        if (motionAllowed() && state == null) {
            foot.translationY = dpf(120)
            foot.animate().translationY(0f).setDuration(420).setInterpolator(spring).start()
            top.translationY = -dpf(80)
            top.animate().translationY(0f).setDuration(340).setInterpolator(ease).start()
        }
        Work.load({ Ideas.read(shot.copy) }) { r ->
            if (r == null || isDestroyed) return@load finish()
            view.set(r.first, r.second)
            pick(Mode.CROP)
            Work.load({ Ideas.find(r.first, r.second) }) {
                ideas = it
                if (!isDestroyed && mode == Mode.CROP) pick(Mode.CROP)
            }
        }
        refresh()
    }

    override fun onInsets() {
        if (!::foot.isInitialized) return
        top.setPadding(dp(14), insetTop + dp(8), dp(14), 0)
        foot.setPadding(0, 0, 0, insetBottom + dp(14))
        view.room(insetTop + dp(72), insetBottom + dp(14 + 72 + 84 + 8))
    }

    private fun pick(m: Mode) {
        val fresh = mode != m || tray.childCount == 0
        mode = m
        view.mode = m
        modes.forEach { (k, b) -> b.pick(k == m) }
        val t = if (m == Mode.CROP) crops() else inks()
        tray.removeAllViews()
        tray.addView(t, FrameLayout.LayoutParams(FILL, FILL))
        val line = (t as? ViewGroup)?.getChildAt(0) as? ViewGroup ?: return
        if (fresh) line.arrive()
        brush()
    }

    private fun side(fill: LinearLayout.() -> Unit) =
        HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            isFillViewport = true
            addView(
                row {
                    gravity = Gravity.CENTER
                    setPadding(dp(12), 0, dp(12), 0)
                    fill()
                }
            )
        }

    /** The crop ideas are small pictures of what you'd get. */
    private fun crops() = side {
        val whole = view.whole
        for ((i, r) in (listOf(whole) + ideas).withIndex()) {
            val t =
                CropIdea(this@ShotActivity, c, view, r).apply {
                    contentDescription = if (i == 0) "The whole picture" else "Crop idea $i"
                    setOnClickListener {
                        it.tick()
                        view.crop(r)
                    }
                }
            addView(t, LinearLayout.LayoutParams(dp(56), dp(68)).apply { marginEnd = dp(8) })
        }
    }

    private fun inks() = side {
        for (k in INKS) addView(
            Dot(this@ShotActivity, c, k, { ink == k }) {
                ink = k
                brush()
            }
        )
        gap(6)
        for (s in 0..2) addView(
            Dot(this@ShotActivity, c, null, { size == s }, s) {
                size = s
                brush()
            }
        )
    }

    private fun brush() {
        view.ink = ink
        view.thick = (if (mode == Mode.MARKER) MARKER else PEN)[size]
        ((tray.getChildAt(0) as? ViewGroup)?.getChildAt(0) as? ViewGroup)?.let { l ->
            for (i in 0 until l.childCount) (l.getChildAt(i) as? Dot)?.show()
        }
    }

    private fun refresh() {
        if (!::undo.isInitialized) return
        for ((b, on) in listOf(undo to view.canUndo, redo to view.canRedo)) {
            b.isEnabled = on
            b.animate().alpha(if (on) 1f else .32f).setDuration(120).start()
        }
        val l = (tray.getChildAt(0) as? ViewGroup)?.getChildAt(0) as? ViewGroup ?: return
        for (i in 0 until l.childCount) (l.getChildAt(i) as? CropIdea)?.show()
    }

    private val plain
        get() = view.now.let { it.strokes.isEmpty() && it.crop == view.whole }

    private fun out(): String {
        val base = shot.name.substringBeforeLast('.').removeSuffix("_edit")
        // A very long one is written row by row, and only PNG can do that.
        val big = view.now.crop.let { it.width().toLong() * it.height() > Export.BIG }
        val jpg = !big && Shots.kind(shot.name) == "image/jpeg"
        return "${base}_edit.${if (jpg) "jpg" else "png"}"
    }

    private fun share() {
        shared = true
        if (plain) return Shots.share(this, shot.copy)
        val e = view.now
        val f = File(Shots.folder, out())
        Work.slow {
            FileOutputStream(f).use { Export.write(shot.copy, e, it, f.name) }
            Work.ui { if (!isDestroyed) Shots.share(this, f) }
        }
    }

    private fun save(then: () -> Unit = {}) {
        if (plain) {
            say("It's saved already. Nothing changed.")
            return then()
        }
        val e = view.now
        val name = out()
        Work.slow {
            val uri =
                Shots.keep(name, shot.path) { p ->
                    FileOutputStream(p.fileDescriptor).use { Export.write(shot.copy, e, it, name) }
                }
            Work.ui {
                if (uri == null) say("Android didn't take the picture.")
                else {
                    saved = e
                    if (!isDestroyed) say("Saved next to the original")
                    then()
                }
            }
        }
    }

    private fun remove() =
        confirm("Delete this screenshot?", "It leaves your gallery for good.", "Delete", true) {
            Work.slow {
                val ok = Shots.delete(shot)
                Work.ui {
                    if (ok) finish()
                    else say(if (Shell.ready) "Android didn't let it go." else Shell.needText())
                }
            }
        }

    private fun leave() {
        if (!view.ready || plain || saved === view.now) return finish()
        sheet { close ->
            addView(text("Keep your changes?", 24, 700))
            wide(
                button("Save", R.drawable.ic_save, Style.MAIN) {
                    close()
                    save { finish() }
                },
                18,
            )
            wide(
                button("Leave without saving") {
                    close()
                    finish()
                },
                10,
            )
        }
    }

    /** Another screenshot, while this one is still open. */
    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.getStringExtra(COPY) == shot.copy.path) return
        intent = i
        recreate()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = leave()

    override fun onDestroy() {
        if (::view.isInitialized) view.free()
        if (isFinishing && ::shot.isInitialized && !shared) Work.slow { shot.copy.delete() }
        super.onDestroy()
        Work.tidySoon()
    }

    companion object {
        const val COPY = "copy"
        const val PATH = "path"
        const val URI = "uri"

        val INKS =
            listOf(
                Color.rgb(229, 57, 53),
                Color.rgb(255, 214, 10),
                Color.rgb(48, 176, 84),
                Color.rgb(30, 136, 229),
                Color.BLACK,
                Color.WHITE,
            )

        /** In parts of the picture's width. */
        val PEN = floatArrayOf(.006f, .011f, .02f)
        val MARKER = floatArrayOf(.022f, .038f, .06f)
    }
}

/** The picture, the crop frame, and the lines on it. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class EditView(c: Context, private val k: Colors) : View(c) {
    private var art: Bitmap? = null
    var whole = Rect()
        private set

    private val past = ArrayList<Edit>()
    private var at = -1
    val now
        get() = past[at]

    val ready
        get() = at >= 0

    val canUndo
        get() = at > 0

    val canRedo
        get() = at < past.size - 1

    var changed: () -> Unit = {}
    var ink = Color.RED
    var thick = .01f
    var mode = ShotActivity.Mode.CROP
        set(v) {
            if (field == v) return
            field = v
            fit(true)
        }

    private var up = 0
    private var down = 0
    private val frame = RectF() // The crop as it's drawn right now.
    private val m = Matrix() // From the picture to the screen.
    private val back = Matrix()
    private var scale = 1f
    private var x = 0f
    private var y = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint()
    private val clip = Path()
    private var stroke: Stroke? = null
    private var grab = 0 // 1 left, 2 top, 4 right, 8 bottom, 16 the whole frame, 32 the picture
    private var px = 0f
    private var py = 0f
    private var grid = 0f
    private var run: ValueAnimator? = null
    private var glide: ValueAnimator? = null
    private var fingers = 0

    private val pinch =
        ScaleGestureDetector(
            c,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(d: ScaleGestureDetector): Boolean {
                    val s = (scale * d.scaleFactor).coerceIn(least() * .8f, dpf(8))
                    val q = s / scale
                    x = d.focusX - (d.focusX - x) * q
                    y = d.focusY - (d.focusY - y) * q
                    scale = s
                    place()
                    return true
                }
            },
        )

    fun set(b: Bitmap, size: Rect) {
        art = b
        whole = Rect(size)
        past.clear()
        past += Edit(Rect(size), emptyList())
        at = 0
        frame.set(size)
        fit(false)
        if (motionAllowed()) {
            alpha = 0f
            scaleX = .94f
            scaleY = .94f
            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(ease).start()
        }
        changed()
    }

    fun free() {
        run?.cancel()
        glide?.cancel()
        art = null
    }

    fun picture() = art

    fun room(top: Int, bottom: Int) {
        if (up == top && down == bottom) return
        up = top
        down = bottom
        fit(false)
    }

    override fun onSizeChanged(w: Int, h: Int, a: Int, b: Int) = fit(false)

    // What was done, and back.

    private fun push(e: Edit) {
        while (past.size > at + 1) past.removeAt(past.size - 1)
        past += e
        at++
        changed()
    }

    fun undo() = step(-1)

    fun redo() = step(1)

    private fun step(by: Int) {
        if (at + by !in past.indices) return
        val was = now.crop
        at += by
        if (now.crop != was) glide()
        invalidate()
        changed()
    }

    fun crop(r: Rect) {
        if (!ready || r == now.crop) return
        push(Edit(Rect(r), now.strokes))
        glide()
    }

    private fun glide() {
        glide?.cancel()
        val to = RectF(now.crop)
        val from = RectF(frame)
        if (!motionAllowed()) {
            frame.set(to)
            fit(false)
            return
        }
        glide =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 380
                interpolator = spring
                addUpdateListener {
                    val t = it.animatedValue as Float
                    frame.set(
                        from.left + (to.left - from.left) * t,
                        from.top + (to.top - from.top) * t,
                        from.right + (to.right - from.right) * t,
                        from.bottom + (to.bottom - from.bottom) * t,
                    )
                    frame.intersect(RectF(whole))
                    invalidate()
                }
                start()
            }
        fit(true)
    }

    // Where the picture is on the screen.

    /** While cropping all of it shows, and while drawing only what is left. */
    private fun shown() = RectF(if (mode == ShotActivity.Mode.CROP || !ready) whole else now.crop)

    private fun least(): Float {
        val r = shown()
        if (r.isEmpty || width == 0) return 1f
        val w = width - dpf(40)
        val h = (height - up - down).toFloat()
        val all = minOf(w / r.width(), h / r.height())
        // A long page would be a thread. It gets a width that can be read, and moves.
        return maxOf(all, minOf(w * .62f / r.width(), dpf(3)))
    }

    private fun fit(soft: Boolean) {
        if (whole.isEmpty || width == 0) return
        val r = shown()
        val s = least()
        val tx = width / 2f - r.centerX() * s
        val h = height - up - down
        val ty =
            if (r.height() * s <= h) up + h / 2f - r.centerY() * s
            else up - maxOf(r.top, minOf(now.crop.top.toFloat(), r.bottom - h / s)) * s
        move(s, tx, ty, soft)
    }

    private fun move(s: Float, tx: Float, ty: Float, soft: Boolean) {
        run?.cancel()
        if (!soft || !motionAllowed() || !isLaidOut) {
            scale = s
            x = tx
            y = ty
            return place()
        }
        val s0 = scale
        val x0 = x
        val y0 = y
        run =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 340
                interpolator = ease
                addUpdateListener {
                    val t = it.animatedValue as Float
                    scale = s0 + (s - s0) * t
                    x = x0 + (tx - x0) * t
                    y = y0 + (ty - y0) * t
                    place()
                }
                start()
            }
    }

    private fun place() {
        m.setScale(scale, scale)
        m.postTranslate(x, y)
        m.invert(back)
        invalidate()
    }

    /** After a pinch or a push, nothing stays out of reach. */
    private fun settle() {
        val r = shown()
        val s = maxOf(scale, least())
        val h = height - up - down
        val q = s / scale
        val cx = width / 2f
        val cy = up + h / 2f
        var tx = cx - (cx - x) * q
        var ty = cy - (cy - y) * q
        val w = width - dpf(40)
        tx =
            if (r.width() * s <= w) cx - r.centerX() * s
            else tx.coerceIn(width - dpf(20) - r.right * s, dpf(20) - r.left * s)
        ty =
            if (r.height() * s <= h) cy - r.centerY() * s
            else ty.coerceIn(up + h - r.bottom * s, up - r.top * s)
        move(s, tx, ty, true)
    }

    // Drawing.

    override fun onDraw(g: Canvas) {
        val b = art ?: return
        val drawing = mode != ShotActivity.Mode.CROP
        g.save()
        g.concat(m)
        if (drawing) {
            clip.rewind()
            val r = dpf(14) / scale
            clip.addRoundRect(frame, r, r, Path.Direction.CW)
            g.clipPath(clip)
        }
        g.drawBitmap(b, null, whole, p)
        // Some lines are see-through, so each is drawn once and in order.
        for (s in now.strokes) {
            s.on(line)
            g.drawPath(s.path, line)
        }
        stroke?.let {
            it.on(line)
            g.drawPath(it.path, line)
        }
        g.restore()
        if (!drawing) frame(g)
        // A long page goes on behind the buttons, but softly.
        veil(g, 0f, up.toFloat())
        veil(g, height.toFloat(), height - down.toFloat())
    }

    private fun veil(g: Canvas, from: Float, to: Float) {
        shade.shader =
            android.graphics.LinearGradient(
                0f,
                from,
                0f,
                to,
                intArrayOf(k.bg, fade(k.bg, .92f), fade(k.bg, 0f)),
                floatArrayOf(0f, .72f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        g.drawRect(0f, minOf(from, to), width.toFloat(), maxOf(from, to), shade)
    }

    private fun frame(g: Canvas) {
        val r = RectF(frame)
        m.mapRect(r)
        val all = RectF(whole)
        m.mapRect(all)
        line.style = Paint.Style.FILL
        line.color = fade(k.bg, .72f)
        g.save()
        g.clipOutRect(r)
        g.drawRect(all.left - 1, all.top - 1, all.right + 1, all.bottom + 1, line)
        g.restore()
        line.style = Paint.Style.STROKE
        line.strokeCap = Paint.Cap.ROUND
        if (grid > 0) {
            line.strokeWidth = dpf(1)
            for (i in 1..2) for ((w, c) in listOf(2.5f to Color.BLACK, 1f to Color.WHITE)) {
                line.color = fade(c, grid * (if (c == Color.BLACK) .25f else .8f))
                line.strokeWidth = dpf(w)
                val gx = r.left + r.width() * i / 3
                val gy = r.top + r.height() * i / 3
                g.drawLine(gx, r.top, gx, r.bottom, line)
                g.drawLine(r.left, gy, r.right, gy, line)
            }
        }
        line.color = k.main
        line.strokeWidth = dpf(2)
        g.drawRect(r, line)
        // Fat corners and bars, easy to see and to hold.
        line.strokeWidth = dpf(6)
        line.strokeJoin = Paint.Join.ROUND
        val l = minOf(dpf(22), r.width() / 3, r.height() / 3)
        for ((cx, sx) in listOf(r.left to 1f, r.right to -1f)) for ((cy, sy) in
            listOf(r.top to 1f, r.bottom to -1f)) {
            clip.rewind()
            clip.moveTo(cx + sx * l, cy)
            clip.quadTo(cx, cy, cx, cy)
            clip.lineTo(cx, cy + sy * l)
            g.drawPath(clip, line)
        }
        val n = dpf(12)
        // The sides stay in sight on a long page.
        val seen = (maxOf(r.top, up.toFloat()) + minOf(r.bottom, (height - down).toFloat())) / 2
        g.drawLine(r.left, seen - n, r.left, seen + n, line)
        g.drawLine(r.right, seen - n, r.right, seen + n, line)
        g.drawLine(r.centerX() - n, r.top, r.centerX() + n, r.top, line)
        g.drawLine(r.centerX() - n, r.bottom, r.centerX() + n, r.bottom, line)
    }

    // Fingers.

    private fun to(e: MotionEvent): FloatArray =
        floatArrayOf(e.x, e.y).also { back.mapPoints(it) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!ready) return true
        pinch.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                run?.cancel()
                fingers = 1
                px = e.x
                py = e.y
                if (mode == ShotActivity.Mode.CROP) {
                    grab = edge(e.x, e.y)
                    if (grab != 32) lines(true)
                } else {
                    val q = to(e)
                    stroke =
                        Stroke(
                            Path().apply {
                                moveTo(q[0], q[1])
                                lineTo(q[0] + .1f, q[1])
                            },
                            ink,
                            thick * whole.width(),
                            mode == ShotActivity.Mode.MARKER,
                        )
                    invalidate()
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Two fingers move the picture. A line that had just begun was never meant.
                fingers = 2
                stroke = null
                if (grab != 0) {
                    frame.set(now.crop)
                    lines(false)
                }
                grab = 0
                middle(e)
                invalidate()
            }
            MotionEvent.ACTION_MOVE ->
                if (fingers == 2) {
                    val ox = px
                    val oy = py
                    middle(e)
                    x += px - ox
                    y += py - oy
                    place()
                } else if (mode == ShotActivity.Mode.CROP) pull(e)
                else {
                    val q = to(e)
                    val o = floatArrayOf(px, py).also { back.mapPoints(it) }
                    if (hypot(e.x - px, e.y - py) > dpf(1.5f)) {
                        stroke?.path?.quadTo(o[0], o[1], (o[0] + q[0]) / 2, (o[1] + q[1]) / 2)
                        px = e.x
                        py = e.y
                        invalidate()
                    }
                }
            MotionEvent.ACTION_POINTER_UP -> middle(e)
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                val s = stroke
                stroke = null
                if (fingers == 2 || grab == 32) settle()
                else if (e.actionMasked == MotionEvent.ACTION_CANCEL) frame.set(now.crop)
                else if (mode == ShotActivity.Mode.CROP) {
                    val r = Rect()
                    frame.round(r)
                    if (r != now.crop) push(Edit(r, now.strokes))
                } else if (s != null) {
                    val q = to(e)
                    s.path.lineTo(q[0], q[1])
                    push(Edit(now.crop, now.strokes + s))
                }
                lines(false)
                grab = 0
                fingers = 0
                invalidate()
            }
        }
        return true
    }

    private fun middle(e: MotionEvent) {
        val gone = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
        var n = 0
        px = 0f
        py = 0f
        for (i in 0 until e.pointerCount) if (i != gone) {
            px += e.getX(i)
            py += e.getY(i)
            n++
        }
        px /= n
        py /= n
    }

    private fun edge(ex: Float, ey: Float): Int {
        val r = RectF(frame)
        m.mapRect(r)
        val near = dpf(28)
        val inX = ex > r.left - near && ex < r.right + near
        val inY = ey > r.top - near && ey < r.bottom + near
        var g = 0
        if (inX && inY) {
            // When the frame is small, the nearer side wins.
            if (abs(ex - r.left) < near && ex < r.centerX()) g = g or 1
            else if (abs(ex - r.right) < near) g = g or 4
            if (abs(ey - r.top) < near && ey < r.centerY()) g = g or 2
            else if (abs(ey - r.bottom) < near) g = g or 8
        }
        if (g != 0) return g
        return if (r.contains(ex, ey) && now.crop != whole) 16 else 32
    }

    private fun pull(e: MotionEvent) {
        val dx = (e.x - px) / scale
        val dy = (e.y - py) / scale
        if (grab == 32) {
            x += e.x - px
            y += e.y - py
            place()
        } else {
            val least = minOf(whole.width(), whole.height()) * .06f
            val w = RectF(whole)
            if (grab == 16)
                frame.offset(
                    dx.coerceIn(w.left - frame.left, w.right - frame.right),
                    dy.coerceIn(w.top - frame.top, w.bottom - frame.bottom),
                )
            if (grab and 1 != 0)
                frame.left = (frame.left + dx).coerceIn(w.left, frame.right - least)
            if (grab and 4 != 0)
                frame.right = (frame.right + dx).coerceIn(frame.left + least, w.right)
            if (grab and 2 != 0)
                frame.top = (frame.top + dy).coerceIn(w.top, frame.bottom - least)
            if (grab and 8 != 0)
                frame.bottom = (frame.bottom + dy).coerceIn(frame.top + least, w.bottom)
            invalidate()
        }
        px = e.x
        py = e.y
    }

    private var fading: ValueAnimator? = null

    private fun lines(on: Boolean) {
        fading?.cancel()
        fading =
            ValueAnimator.ofFloat(grid, if (on) 1f else 0f).apply {
                duration = 160
                addUpdateListener {
                    grid = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }
}

/** A tool of the editor. The one in use grows and says its name. */
@SuppressLint("ViewConstructor")
class ModeButton(a: Screen, private val c: Colors, m: ShotActivity.Mode, click: () -> Unit) :
    LinearLayout(a) {
    private val back = round(Color.TRANSPARENT, 26)
    private val icon = a.icon(m.icon, c.ink)
    private val name = a.text(m.label, 15, 650, c.onMain).apply { maxLines = 1 }
    private val full by lazy {
        name.measure(0, 0)
        name.measuredWidth + dp(10)
    }
    private var on = false
    private var run: ValueAnimator? = null

    init {
        gravity = Gravity.CENTER
        background = pressable(back, c.ink, 26)
        addView(icon)
        addView(name, LayoutParams(0, WRAP))
        layoutParams = LayoutParams(WRAP, dp(52))
        setPadding(dp(14), 0, dp(14), 0)
        contentDescription = m.label
        role("android.widget.RadioButton", true)
        setOnClickListener {
            it.tick()
            click()
        }
    }

    fun pick(v: Boolean) {
        isSelected = v
        if (v == on) return
        on = v
        run?.cancel()
        fun at(t: Float) {
            val q = t.coerceIn(0f, 1f)
            back.setColor(fade(c.main, q))
            icon.imageTintList =
                android.content.res.ColorStateList.valueOf(Colors.mix(c.ink, c.onMain, q))
            name.alpha = q
            name.setPadding(dp(10), 0, 0, 0)
            name.layoutParams = name.layoutParams.apply { width = (full * maxOf(0f, t)).toInt() }
        }
        val from = if (v) 0f else 1f
        if (!motionAllowed()) return at(1 - from)
        run =
            ValueAnimator.ofFloat(from, 1 - from).apply {
                duration = 320
                interpolator = if (v) spring else ease
                addUpdateListener { at(it.animatedValue as Float) }
                start()
            }
    }
}

/** A color or a thickness. The one in use turns into a cookie. */
@SuppressLint("ViewConstructor")
class Dot(
    c: Context,
    private val k: Colors,
    private val color: Int?,
    private val on: () -> Boolean,
    private val size: Int = 0,
    click: () -> Unit,
) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private var t = 0f
    private var was = false
    private var run: ValueAnimator? = null

    init {
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(56))
        contentDescription =
            if (color == null) listOf("Thin", "Medium", "Thick")[size]
            else NAMES.getOrElse(ShotActivity.INKS.indexOf(color)) { "Color" }
        role("android.widget.RadioButton", true)
        setOnClickListener {
            it.tick()
            click()
        }
        was = on()
        t = if (was) 1f else 0f
        isSelected = was
    }

    fun show() {
        val v = on()
        isSelected = v
        if (v == was) return
        was = v
        run?.cancel()
        run =
            ValueAnimator.ofFloat(t, if (v) 1f else 0f).apply {
                duration = if (motionAllowed()) 320 else 0
                interpolator = if (v) spring else ease
                addUpdateListener {
                    t = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    override fun onDraw(g: Canvas) {
        val x = width / 2f
        val y = height / 2f
        if (color == null) {
            p.color = Colors.mix(k.cardHigh, k.second, t.coerceIn(0f, 1f))
            shape.rewind()
            if (t > .02f) shape.cookie(x, y, dpf(15) + dpf(3.5f) * t, t * .5f)
            else shape.addCircle(x, y, dpf(15), Path.Direction.CW)
            g.drawPath(shape, p)
            p.color = k.ink
            g.drawCircle(x, y, dpf(2.5f + 2.2f * size), p)
            return
        }
        // White on white and black on black still need an edge.
        for ((c, more) in listOf(fade(k.ink, .28f) to dpf(1.5f), color to 0f)) {
            p.color = c
            shape.rewind()
            if (t > .02f) shape.cookie(x, y, dpf(13) + dpf(5) * t + more, t * .5f)
            else shape.addCircle(x, y, dpf(13) + more, Path.Direction.CW)
            g.drawPath(shape, p)
        }
    }

    private companion object {
        val NAMES =
            listOf("Red", "Yellow", "Green", "Blue", "Black", "White")
    }
}

/** A small picture of one crop. */
@SuppressLint("ViewConstructor")
class CropIdea(c: Context, private val k: Colors, private val v: EditView, private val r: Rect) :
    View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clip = Path()

    init {
        role("android.widget.RadioButton", true)
        springy()
        show()
    }

    fun show() {
        val on = v.ready && v.now.crop == r
        if (on != isSelected) isSelected = on
        invalidate()
    }

    override fun onDraw(g: Canvas) {
        val b = v.picture() ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        p.style = Paint.Style.FILL
        p.color = if (isSelected) k.main else k.cardHigh
        val out = dpf(if (isSelected) 14 else 18)
        g.drawRoundRect(0f, 0f, w, h, out, out, p)
        val e = dpf(if (isSelected) 3 else 2)
        val s = b.width / v.whole.width().toFloat()
        val src = RectF(r.left * s, r.top * s, r.right * s, r.bottom * s)
        // Long ones show their top.
        val tall = src.width() * (h - 2 * e) / (w - 2 * e)
        if (src.height() > tall * 1.6f) src.bottom = src.top + tall
        val q = minOf((w - 2 * e) / src.width(), (h - 2 * e) / src.height())
        val x = (w - src.width() * q) / 2
        val y = (h - src.height() * q) / 2
        val to = RectF(x, y, x + src.width() * q, y + src.height() * q)
        clip.rewind()
        // One that fills the button has its corners too.
        val corner = if (to.width() > w - 3 * e && to.height() > h - 3 * e) out - e else dpf(5)
        clip.addRoundRect(to, corner, corner, Path.Direction.CW)
        g.save()
        g.clipPath(clip)
        p.alpha = 255
        g.drawBitmap(b, Rect().also { src.round(it) }, to, p)
        g.restore()
    }
}

/** Reads the picture small enough for memory, and looks for good ways to crop it. */
object Ideas {
    private const val MOST = 3_600_000L // Pixels on screen, about 14 MB.

    /** The picture to show, and the size of the real one. */
    fun read(f: File): Pair<Bitmap, Rect>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return null
        val size = Rect(0, 0, o.outWidth, o.outHeight)
        var s = 1
        while (o.outWidth.toLong() * o.outHeight / (s * s) > MOST) s *= 2
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        return if (b == null) null else b to size
    }

    /**
     * Without the bars, and then the biggest boxes that stand out from the page: photos, cards,
     * dialogs, messages.
     */
    fun find(b: Bitmap, whole: Rect): List<Rect> {
        val out = ArrayList<Rect>()
        val screen = ScreenLook.size()
        val k = whole.width() / b.width.toFloat()
        if (whole.width() == minOf(screen.x, screen.y) || whole.width() == maxOf(screen.x, screen.y)) {
            val i =
                app.getSystemService(android.view.WindowManager::class.java)
                    .maximumWindowMetrics
                    .windowInsets
                    .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars())
            if (i.top + i.bottom > 0 && whole.height() > (i.top + i.bottom) * 3)
                out += Rect(0, i.top, whole.right, whole.bottom - i.bottom)
        }
        val cell = maxOf(4, b.width / 72)
        val cols = b.width / cell
        val rows = b.height / cell
        if (cols < 8 || rows < 8) return out
        // One color for each cell, and whether it's calm.
        val line = IntArray(b.width * cell)
        val tone = IntArray(cols * rows)
        val busy = BooleanArray(cols * rows)
        for (r in 0 until rows) {
            b.getPixels(line, 0, b.width, 0, r * cell, b.width, cell)
            for (q in 0 until cols) {
                var red = 0
                var green = 0
                var blue = 0
                var low = 255
                var high = 0
                for (dy in 0 until cell step 2) for (dx in 0 until cell step 2) {
                    val v = line[dy * b.width + q * cell + dx]
                    red += Color.red(v)
                    green += Color.green(v)
                    blue += Color.blue(v)
                    low = minOf(low, Color.green(v))
                    high = maxOf(high, Color.green(v))
                }
                val n = ((cell + 1) / 2) * ((cell + 1) / 2)
                tone[r * cols + q] = Color.rgb(red / n, green / n, blue / n)
                busy[r * cols + q] = high - low > 24
            }
        }
        // The page is the color most of its calm cells have.
        val page =
            tone.indices
                .filter { !busy[it] }
                .groupingBy { tone[it] and 0xF8F8F8 }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key ?: return out
        fun far(v: Int) =
            abs(Color.red(v) - Color.red(page)) +
                abs(Color.green(v) - Color.green(page)) +
                abs(Color.blue(v) - Color.blue(page)) > 15
        val mark = BooleanArray(cols * rows) { far(tone[it]) }
        val seen = BooleanArray(cols * rows)
        val found = ArrayList<Rect>()
        val queue = IntArray(cols * rows)
        for (start in mark.indices) {
            if (!mark[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            val box = Rect(cols, rows, 0, 0)
            while (head < tail) {
                val i = queue[head++]
                val q = i % cols
                val r = i / cols
                box.left = minOf(box.left, q)
                box.top = minOf(box.top, r)
                box.right = maxOf(box.right, q + 1)
                box.bottom = maxOf(box.bottom, r + 1)
                for ((dq, dr) in NEXT) {
                    val x = q + dq
                    val y = r + dr
                    if (x !in 0 until cols || y !in 0 until rows) continue
                    val j = y * cols + x
                    if (mark[j] && !seen[j]) {
                        seen[j] = true
                        queue[tail++] = j
                    }
                }
            }
            val area = box.width() * box.height()
            // A box is mostly full. Words and lines between things aren't.
            if (
                box.width() >= cols * .28f &&
                    box.height() >= maxOf(5, cols / 12) &&
                    area > cols * minOf(rows, cols * 2) * .035f &&
                    area < cols * rows * .86f &&
                    tail > area * .62f
            )
                found += box
        }
        for (r in found.sortedByDescending { it.width() * it.height() }.take(5)) {
            val e = edge(b, r, cell, page)
            out +=
                Rect(
                    (e.left * k).roundToInt(),
                    (e.top * k).roundToInt(),
                    (e.right * k).roundToInt(),
                    (e.bottom * k).roundToInt(),
                )
        }
        return out
            .map { it.apply { intersect(whole) } }
            .filter { it != whole && it.width() > 40 && it.height() > 40 }
            .distinct()
    }

    /** From cells to the exact pixel where the page ends and the box begins. */
    private fun edge(b: Bitmap, box: Rect, cell: Int, page: Int): Rect {
        val r = Rect(box.left * cell, box.top * cell, box.right * cell, box.bottom * cell)
        fun other(x: Int, y: Int): Boolean {
            val v = b.getPixel(x.coerceIn(0, b.width - 1), y.coerceIn(0, b.height - 1))
            return abs(Color.red(v) - Color.red(page)) +
                abs(Color.green(v) - Color.green(page)) +
                abs(Color.blue(v) - Color.blue(page)) > 15
        }
        fun column(x: Int) =
            x in 0 until b.width && (1..11).count { other(x, r.top + r.height() * it / 12) } >= 4
        fun line(y: Int) =
            y in 0 until b.height && (1..11).count { other(r.left + r.width() * it / 12, y) } >= 4
        return Rect(
            (r.left - cell..r.left + cell).firstOrNull(::column) ?: r.left,
            (r.top - cell..r.top + cell).firstOrNull(::line) ?: r.top,
            ((r.right + cell downTo r.right - cell).firstOrNull(::column) ?: (r.right - 1)) + 1,
            ((r.bottom + cell downTo r.bottom - cell).firstOrNull(::line) ?: (r.bottom - 1)) + 1,
        )
    }

    private val NEXT = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
}

/** Writes the finished picture. A long one goes piece by piece, so it never fills the memory. */
object Export {
    const val BIG = 8_000_000L
    private const val PIECE = 512

    fun write(from: File, e: Edit, to: FileOutputStream, name: String) {
        val r = BitmapRegionDecoder.newInstance(from.path)
        try {
            val w = e.crop.width()
            val p = Paint(Paint.ANTI_ALIAS_FLAG)

            /** Fills [b] with what starts at [top]. The file is read in pieces here too. */
            fun fill(b: Bitmap, top: Int) {
                val g = Canvas(b)
                g.translate(-e.crop.left.toFloat(), -top.toFloat())
                val end = minOf(e.crop.bottom, top + b.height)
                for (y in top until end step PIECE) {
                    val box = Rect(e.crop.left, y, e.crop.right, minOf(end, y + PIECE))
                    val part = r.decodeRegion(box, null)
                    g.drawBitmap(part, e.crop.left.toFloat(), y.toFloat(), null)
                    part.recycle()
                }
                for (s in e.strokes) {
                    s.on(p)
                    g.drawPath(s.path, p)
                }
            }
            if (w.toLong() * e.crop.height() <= BIG) {
                val b = Bitmap.createBitmap(w, e.crop.height(), Bitmap.Config.ARGB_8888)
                fill(b, e.crop.top)
                val jpg = Shots.kind(name) == "image/jpeg"
                b.compress(
                    if (jpg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG,
                    95,
                    to,
                )
                b.recycle()
                return
            }
            val png = PngWriter(to, w)
            val line = IntArray(w)
            val b = Bitmap.createBitmap(w, PIECE, Bitmap.Config.ARGB_8888)
            for (y in e.crop.top until e.crop.bottom step PIECE) {
                fill(b, y)
                for (i in 0 until minOf(PIECE, e.crop.bottom - y)) {
                    b.getPixels(line, 0, w, 0, i, w, 1)
                    png.argb(line, 0)
                }
            }
            b.recycle()
            png.finish()
        } finally {
            r.recycle()
        }
    }
}

fun Page.shotTool() {
    val phone =
        PhoneArt(a, c) { g, w, h, p ->
            article(g, w, h, p, fade(c.soft, .55f), 9)
            // The bar, as it really looks.
            val u = w / 100
            val y = h - 9 * u
            p.color = c.main
            g.drawRoundRect(6 * u, y - 40 * u, 30 * u, y, 7 * u, 7 * u, p)
            p.color = c.bg
            g.drawRoundRect(8 * u, y - 38 * u, 28 * u, y - 2 * u, 5 * u, 5 * u, p)
            p.color = fade(c.soft, .55f)
            for (i in 0..4) g.drawRoundRect(
                11 * u,
                y - (34 - 6 * i) * u,
                (if (i % 3 == 2) 19 else 25) * u,
                y - (31.5f - 6 * i) * u,
                u,
                u,
                p,
            )
            p.color = c.cardHigh
            g.drawRoundRect(34 * u, y - 23 * u, 94 * u, y, 11.5f * u, 11.5f * u, p)
            for ((i, x) in listOf(46f, 61.5f, 74f, 86.5f).withIndex()) {
                p.color = if (i == 0) c.main else c.second
                val r = if (i == 0) 8.5f else 5.6f
                g.drawRoundRect((x - r) * u, y - 17.5f * u, (x + r) * u, y - 5.5f * u, 6 * u, 6 * u, p)
            }
        }
    hero(phone, 200)
    live { phone.invalidate() }
    if (!Sys.canDraw)
        button("Allow drawing over apps", R.drawable.ic_layers, Screen.Style.MAIN) {
            a.openOverlayAccess()
        }
    button("Try it now", R.drawable.ic_screenshot_monitor) {
        val m = tool.need.missing()
        when {
            m != null -> ToolActions.needSheet(a, tool, m)
            tool.plug?.isOn() != true -> a.say("Turn it on first.")
            else -> io { Shell.run("input keyevent 120") }
        }
    }
    knob("The bar stays", "stay", 3, 15, 6, 1) { "$it seconds" }
    flag(
        "Close the phone's own bar",
        "It also closes the notification panel when that's open.",
        "alone",
        !isSamsung,
    )
    knob("Longest scroll", "most", 5, 40, 15, 5) { "$it screens" }
    if (isSamsung)
        note(
            "Samsung shows its own bar too, so turn that one off: Settings, Advanced features, Screenshots and screen recorder, then the toolbar switch."
        )
    note(
        "Scrolling can't work in games, maps and video feeds, or in apps that don't allow screenshots. When a page changes too much, it stops and you keep what it has. Android's own Settings hide the bar."
    )
    how(
        "Android says when any picture is new, and the shell then looks for a fresh file in the screenshot folders. To scroll, it drags the page, takes pictures and joins the rows that match. A long picture is written row by row, so it takes little memory."
    )
}
