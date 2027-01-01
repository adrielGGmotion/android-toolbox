package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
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
import kotlin.math.pow
import kotlin.math.roundToInt

/** The ways to draw, from thin to thick. */
enum class Pen(val label: String, val icon: Int, private val thin: Float, private val thick: Float) {
    INK("Pen", R.drawable.ic_ink_pen, .004f, .03f),
    MARKER("Marker", R.drawable.ic_ink_highlighter, .016f, .09f),
    GLOW("Glow", R.drawable.ic_stylus_laser_pointer, .004f, .03f),
    PIXELS("Pixelate", R.drawable.ic_background_grid_small, .03f, .2f),
    BLUR("Blur", R.drawable.ic_blur_circular, .03f, .2f);

    /** Each step on the way is the same part thicker, so thin ones can be set well too. */
    fun size(t: Float) = thin * (thick / thin).pow(t)
}

/** What the toolbar offers. The pens of one kind are in one group. */
enum class Task(val label: String, val icon: Int, val pens: List<Pen>) {
    CROP("Crop", R.drawable.ic_crop, listOf()),
    DRAW("Draw", R.drawable.ic_ink_pen, listOf(Pen.INK, Pen.MARKER, Pen.GLOW)),
    HIDE("Hide", R.drawable.ic_blur_circular, listOf(Pen.PIXELS, Pen.BLUR)),
}

/** One line drawn with a finger, in pixels of the picture. [width] too. */
class Stroke(val path: Path, val color: Int, val width: Float, val pen: Pen) {
    fun draw(g: Canvas, p: Paint, cover: Cover) {
        p.style = Paint.Style.STROKE
        p.strokeJoin = Paint.Join.ROUND
        p.strokeCap = if (pen == Pen.MARKER) Paint.Cap.SQUARE else Paint.Cap.ROUND
        p.strokeWidth = width
        when (pen) {
            Pen.INK -> p.color = color
            Pen.MARKER -> p.color = fade(color, .42f)
            Pen.GLOW -> {
                // Light around it, the color, and a bright line inside.
                p.color = color
                p.strokeWidth = width * 1.5f
                p.maskFilter = BlurMaskFilter(width * 1.6f, BlurMaskFilter.Blur.NORMAL)
                g.drawPath(path, p)
                p.maskFilter = null
                p.strokeWidth = width
                g.drawPath(path, p)
                p.color = Colors.mix(color, Color.WHITE, .85f)
                p.strokeWidth = width * .5f
            }
            Pen.PIXELS -> cover.pixels(p)
            Pen.BLUR -> cover.blur(p)
        }
        g.drawPath(path, p)
        p.shader = null
        p.isFilterBitmap = true
    }
}

/**
 * What pixelate and blur put over the picture. Both are made from a version of it that is so small
 * that what was there can't be read anymore, and the saved picture only gets that.
 */
class Cover(private val art: Bitmap, private val whole: Rect) {
    private fun small(across: Int): Bitmap {
        // Halving again and again looks at every pixel, so nothing sharp gets through.
        val h = maxOf(1, across * whole.height() / whole.width())
        var b = art
        while (b.width > across * 2 && b.height > h * 2) {
            val next = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
            if (b !== art) b.recycle()
            b = next
        }
        return Bitmap.createScaledBitmap(b, across, h, true).also { if (b !== art && it !== b) b.recycle() }
    }

    private fun over(b: Bitmap) =
        BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(
                Matrix().apply {
                    setScale(whole.width() / b.width.toFloat(), whole.height() / b.height.toFloat())
                }
            )
        }

    private val blocks by lazy { over(small(34)) }
    private val fog by lazy { over(soften(small(72))) }

    fun pixels(p: Paint) {
        p.color = Color.BLACK
        p.isFilterBitmap = false
        p.shader = blocks
    }

    fun blur(p: Paint) {
        p.color = Color.BLACK
        p.isFilterBitmap = true
        p.shader = fog
    }

    /** Three plain averages in a row come very close to a real blur. */
    private fun soften(b: Bitmap): Bitmap {
        val w = b.width
        val h = b.height
        var from = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        var to = IntArray(w * h)
        repeat(3) {
            for (across in listOf(true, false)) {
                for (y in 0 until h) for (x in 0 until w) {
                    var r = 0
                    var g = 0
                    var u = 0
                    for (d in -2..2) {
                        val v =
                            if (across) from[y * w + (x + d).coerceIn(0, w - 1)]
                            else from[(y + d).coerceIn(0, h - 1) * w + x]
                        r += Color.red(v)
                        g += Color.green(v)
                        u += Color.blue(v)
                    }
                    to[y * w + x] = Color.rgb(r / 5, g / 5, u / 5)
                }
                from = to.also { to = from }
            }
        }
        return Bitmap.createBitmap(from, w, h, Bitmap.Config.ARGB_8888)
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
    private lateinit var undo: IconKey
    private lateinit var redo: IconKey
    private lateinit var dock: Dock
    private lateinit var keep: Fab
    private var task = Task.CROP
    private val keys = HashMap<Task, IconKey>()

    /** The pen that was used last, and how thick, for each task. */
    private val pens = HashMap(Task.entries.associateWith { it.pens.firstOrNull() })
    private val thick = HashMap(Task.entries.associateWith { 45 })
    private var ideas: List<Rect> = emptyList()
    private var saved: Edit? = null
    private var shared = false
    private var ink = INKS[0]

    override val scrims
        get() = false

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
        val k = BarColors(c)
        // Alone a key is round. Two that belong together are one shape, cut in the middle.
        fun key(icon: Int, label: String, wide: Int = 46, click: () -> Unit) =
            IconKey(this, icon, label, c.surface, c.ink, wide) { click() }
        fun pair(a: IconKey, b: IconKey) =
            KeyGroup(this, 2).also {
                it.addView(a.join(false, true))
                it.addView(b.join(true, false))
            }
        undo = key(R.drawable.ic_undo, "Undo") { view.undo() }
        redo = key(R.drawable.ic_redo, "Redo") { view.redo() }
        top = row {
            addView(key(R.drawable.ic_close, "Close", 48) { leave() })
            addView(View(this@ShotActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(pair(undo, redo), LinearLayout.LayoutParams(WRAP, WRAP))
            addView(
                pair(
                    key(R.drawable.ic_delete, "Delete") { remove() },
                    key(R.drawable.ic_share, "Share") { share() },
                ),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) },
            )
        }
        root.addView(top, FrameLayout.LayoutParams(FILL, WRAP, Gravity.TOP))
        tray = FrameLayout(this)
        tray.clipChildren = false
        val pill = Pill(this, k)
        pill.fill(
            *Task.entries
                .map { t ->
                    IconKey(this, t.icon, t.label, Color.TRANSPARENT, k.ink, 48, KeySize.BAR, t.label) { pick(t) }
                        .also {
                            it.role("android.widget.RadioButton", true)
                            keys[t] = it
                        }
                }
                .toTypedArray()
        )
        keep = Fab(this, R.drawable.ic_save, "Save", k.button, k.onButton) { save() }
        dock = Dock(this, pill, keep)
        foot = column {
            gravity = Gravity.CENTER_HORIZONTAL
            clipToPadding = false
            clipChildren = false
            addView(tray, LinearLayout.LayoutParams(FILL, dp(TRAY)))
            addView(dock, LinearLayout.LayoutParams(FILL, dp(Fab.MOST)))
        }
        root.addView(foot, FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM))
        val soft = motionAllowed() && state == null
        fun away(t: Float) {
            top.translationY = -dpf(140) * t
        }
        if (soft) away(1f)
        Work.load({ Ideas.read(shot.copy) }) { r ->
            if (r == null || isDestroyed) return@load finish()
            val from = intent.getIntArrayExtra(FROM)?.let { Rect(it[0], it[1], it[2], it[3]) }
            view.set(r.first, r.second, from.takeIf { state == null })
            Shots.opened()
            if (soft) Spring(1f, Spring.Kind.MOVE, show = ::away).go(0f)
            pick(Task.CROP)
            dock.ready()
            dock.open()
            Work.load({ Ideas.find(r.first, r.second) }) {
                ideas = it
                if (!isDestroyed && task == Task.CROP) pick(Task.CROP, true)
            }
        }
        refresh()
    }

    override fun onInsets() {
        if (!::foot.isInitialized) return
        top.setPadding(dp(14), insetTop + dp(8), dp(14), 0)
        foot.setPadding(0, 0, 0, insetBottom + dp(6))
        view.room(insetTop + dp(64), insetBottom + dp(6 + Fab.MOST + TRAY + 8))
    }

    private fun pick(t: Task, again: Boolean = false) {
        if (t == task && tray.childCount > 0 && !again) return
        task = t
        view.pen = pens[t]
        val k = BarColors(c)
        val first = tray.childCount == 0
        keys.forEach { (q, b) ->
            val on = q == t
            b.pick(on, if (on) k.picked else Color.TRANSPARENT, if (on) k.onPicked else k.ink)
            b.say(on, first)
        }
        tray.removeAllViews()
        val fresh =
            when (t) {
                Task.CROP -> crops()
                Task.DRAW -> column {
                    addView(row { addView(kinds(t)); addView(slider(t), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) }) }, LinearLayout.LayoutParams(FILL, dp(48)))
                    addView(inks(), LinearLayout.LayoutParams(FILL, dp(48)).apply { topMargin = dp(6) })
                    setPadding(dp(20), 0, dp(20), 0)
                }
                Task.HIDE -> column {
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(kinds(t), LinearLayout.LayoutParams(WRAP, dp(48)))
                    addView(slider(t), LinearLayout.LayoutParams(FILL, dp(48)).apply { topMargin = dp(6) })
                    setPadding(dp(36), 0, dp(36), 0)
                }
            }
        fresh.clipToPadding = false
        fresh.clipChildren = false
        tray.addView(fresh, FrameLayout.LayoutParams(FILL, WRAP, Gravity.CENTER_VERTICAL))
        rise(fresh)
        brush()
    }

    /** What belongs to the tool comes up out of the toolbar. */
    private fun rise(v: View) {
        if (!motionAllowed()) return
        v.translationY = dpf(36)
        v.alpha = 0f
        Spring(1f, Spring.Kind.FAST) { v.translationY = dpf(36) * it }.go(0f)
        Spring(0f, Spring.Kind.LOOK) { v.alpha = it.coerceIn(0f, 1f) }.go(1f)
    }

    /** Material's connected buttons. The one in use is round all the way. */
    private fun kinds(t: Task) =
        KeyGroup(this, 2).apply {
            for ((i, p) in t.pens.withIndex()) {
                val b =
                    IconKey(
                        this@ShotActivity,
                        p.icon,
                        p.label,
                        c.surface,
                        c.ink,
                        52,
                        KeySize.BAR,
                        p.label.takeIf { t == Task.HIDE },
                    ) {
                        pens[t] = p
                        view.pen = p
                        for (n in 0 until childCount) mark(getChildAt(n) as IconKey, t.pens[n] == p)
                        brush()
                    }
                b.role("android.widget.RadioButton", true)
                b.join(i > 0, i < t.pens.size - 1)
                b.say(true, true)
                mark(b, pens[t] == p)
                addView(b)
            }
        }

    private fun mark(b: IconKey, on: Boolean) = b.pick(on, if (on) c.main else c.surface, if (on) c.onMain else c.ink)

    private fun slider(t: Task) =
        SliderView(this, c, "Thickness", 0, 100, 1, thick[t]!!, { "$it percent" }) { v, done ->
            thick[t] = v
            brush()
            view.hint(!done)
        }

    /** The crop ideas are small pictures of what you'd get. */
    private fun crops() =
        HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = true
            addView(
                row {
                    gravity = Gravity.CENTER
                    setPadding(dp(16), 0, dp(16), 0)
                    clipChildren = false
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
                        addView(t, LinearLayout.LayoutParams(dp(64), dp(88)).apply { marginStart = dp(if (i == 0) 0 else 8) })
                    }
                }
            )
        }

    private fun inks() = row {
        for (k in INKS) addView(
            Dot(this@ShotActivity, c, k, { ink == k }) {
                ink = k
                brush()
            },
            LinearLayout.LayoutParams(0, FILL, 1f),
        )
    }

    private fun brush() {
        view.ink = ink
        view.thick = (pens[task] ?: Pen.INK).size(thick[task]!! / 100f)
        each<Dot> { it.show() }
    }

    private inline fun <reified T : View> each(what: (T) -> Unit) {
        val todo = ArrayDeque<View>(listOf(tray))
        while (todo.isNotEmpty()) {
            val v = todo.removeFirst()
            if (v is T) what(v) else if (v is ViewGroup) for (i in 0 until v.childCount) todo += v.getChildAt(i)
        }
    }

    private fun refresh() {
        if (!::undo.isInitialized) return
        for ((b, on) in listOf(undo to view.canUndo, redo to view.canRedo)) {
            b.isEnabled = on
            b.animate().alpha(if (on) 1f else .38f).setDuration(120).start()
        }
        each<CropIdea> { it.show() }
    }

    private val plain
        get() = view.now.let { it.strokes.isEmpty() && it.crop == view.whole }

    private fun out(): String {
        val base = shot.name.substringBeforeLast('.').removeSuffix("_edit")
        if (plain) return "${base}_edit.${shot.name.substringAfterLast('.')}"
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
            FileOutputStream(f).use { Export.write(shot.copy, e, it, f.name, view.cover) }
            Work.ui { if (!isDestroyed) Shots.share(this, f) }
        }
    }

    private fun save(then: () -> Unit = {}) {
        val e = view.now
        val name = out()
        val same = plain
        keep.busy = true
        val since = android.os.SystemClock.uptimeMillis()
        Work.slow {
            val uri =
                Shots.keep(name, shot.path) { p ->
                    FileOutputStream(p.fileDescriptor).use { to ->
                        // Nothing changed, so it's the same file again, without losing any quality.
                        if (same) shot.copy.inputStream().use { it.copyTo(to) }
                        else Export.write(shot.copy, e, to, name, view.cover)
                    }
                }
            // A shape that only blinks looks like a mistake.
            Thread.sleep((since + 600 - android.os.SystemClock.uptimeMillis()).coerceIn(0, 600))
            Work.ui {
                keep.busy = false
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
        /** How high the place above the toolbar is. */
        const val TRAY = 104
        const val COPY = "copy"
        const val PATH = "path"
        const val URI = "uri"
        const val FROM = "from"

        val INKS =
            listOf(
                Color.rgb(229, 57, 53),
                Color.rgb(255, 214, 10),
                Color.rgb(48, 176, 84),
                Color.rgb(30, 136, 229),
                Color.rgb(126, 87, 225),
                Color.rgb(240, 98, 166),
                Color.BLACK,
                Color.WHITE,
            )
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

    /** None is cropping. */
    var pen: Pen? = null
        set(v) {
            val was = field
            field = v
            if ((was == null) != (v == null)) {
                handles.go(if (v == null) 1f else 0f)
                fit(true)
            }
        }

    lateinit var cover: Cover
        private set

    /** While the thickness changes, the picture shows how thick that is. */
    fun hint(on: Boolean) {
        removeCallbacks(unhint)
        if (!on) return unhint.run()
        tip.go(1f)
        postDelayed(unhint, 900)
    }

    private val tip = Spring(0f, Spring.Kind.FAST) { invalidate() }
    private val unhint = Runnable { tip.go(0f) }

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
    private var ox = 0f // From the finger to the side it holds.
    private var oy = 0f
    private var fingers = 0
    private val handles = Spring(0f, Spring.Kind.LOOK) { invalidate() }
    private val grid = Spring(0f, Spring.Kind.LOOK) { invalidate() }
    private val veils = Spring(0f, Spring.Kind.SLOW) { invalidate() }

    /** Where the picture and the frame come from, where they go, and how far they are. */
    private val a = FloatArray(7)
    private val b = FloatArray(7)
    private val way =
        Spring(1f, Spring.Kind.MOVE, .001f) { t ->
            fun of(i: Int) = a[i] + (b[i] - a[i]) * t
            scale = maxOf(.01f, of(0))
            x = of(1)
            y = of(2)
            if (grab and 31 == 0) {
                frame.set(of(3), of(4), of(5), of(6))
                frame.intersect(0f, 0f, whole.right.toFloat(), whole.bottom.toFloat())
            }
            place()
        }

    private val pinch =
        ScaleGestureDetector(
            c,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(d: ScaleGestureDetector): Boolean {
                    val s = (scale * d.scaleFactor).coerceIn(least(limits()) * .8f, dpf(8))
                    val q = s / scale
                    x = d.focusX - (d.focusX - x) * q
                    y = d.focusY - (d.focusY - y) * q
                    scale = s
                    place()
                    return true
                }
            },
        )

    /** [from] is a place on the screen where the picture was already. It grows out of it. */
    fun set(b: Bitmap, size: Rect, from: Rect?) {
        art = b
        whole = Rect(size)
        cover = Cover(b, whole)
        past.clear()
        past += Edit(Rect(size), emptyList())
        at = 0
        frame.set(size)
        fit(false)
        if (motionAllowed() && isLaidOut) {
            if (from != null) {
                scale = from.width() / whole.width().toFloat()
                x = from.left.toFloat()
                y = from.top.toFloat()
            } else {
                scale *= .9f
                x += width * .05f
                y += (up + height - down) / 2f * .1f
            }
            place()
            fit(true)
        }
        handles.go(1f)
        veils.go(1f)
        changed()
    }

    fun free() {
        way.stop()
        art = null
    }

    fun picture() = art

    fun room(top: Int, bottom: Int) {
        if (up == top && down == bottom) return
        up = top
        down = bottom
        fit(false)
    }

    override fun onSizeChanged(w: Int, h: Int, a: Int, b: Int) {
        fit(false)
        // Pulling a side near the edge of the screen shouldn't go back. Android allows this much.
        val mid = h / 2
        val far = dp(100)
        systemGestureExclusionRects =
            listOf(Rect(0, mid - far, dp(48), mid + far), Rect(w - dp(48), mid - far, w, mid + far))
    }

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
        if (now.crop != was) fit(true, top = true)
        invalidate()
        changed()
    }

    fun crop(r: Rect) {
        if (!ready) return
        if (r != now.crop) push(Edit(Rect(r), now.strokes))
        // Also when it was picked already: then it comes back into view.
        fit(true, top = true)
    }

    // Where the picture is on the screen.

    /** While cropping you can look at all of it, and while drawing only at what is left. */
    private fun limits() = RectF(if (pen == null || !ready) whole else now.crop)

    /** The scale that shows all of [r], as big as it gets. */
    private fun least(r: RectF): Float {
        if (r.isEmpty || width == 0) return 1f
        // A cut out part keeps some room around it, so its sides can still be pulled out.
        val part = pen == null && r.width() < whole.width() - 1
        val low = pen == null && r.height() < whole.height() - 1
        val w = width - dpf(if (part) 88 else 40)
        val h = height - up - down - dpf(if (low) 56 else 0)
        val all = minOf(w / r.width(), h / r.height())
        // A long page would be a thread. It gets a width that can be read, and moves.
        return minOf(maxOf(all, minOf(w * .62f / r.width(), dpf(3))), dpf(3))
    }

    /** Brings what is left of the picture into view. [top] starts a long one at its top. */
    private fun fit(soft: Boolean, top: Boolean = false) {
        if (whole.isEmpty || width == 0 || !ready) return
        val r = RectF(now.crop)
        val s = least(r)
        val h = height - up - down
        val ty =
            if (r.height() * s <= h) up + h / 2f - r.centerY() * s
            else if (top || !soft) up - r.top * s
            else {
                // Keeps the part that is in the middle.
                val mid = (up + h / 2f - y) / scale
                (up + h / 2f - mid * s).coerceIn(up + h - r.bottom * s, up - r.top * s)
            }
        move(s, width / 2f - r.centerX() * s, ty, soft)
    }

    private fun move(s: Float, tx: Float, ty: Float, soft: Boolean) {
        val f = RectF(now.crop)
        if (!soft || !motionAllowed() || !isLaidOut) {
            way.stop()
            scale = s
            x = tx
            y = ty
            frame.set(f)
            return place()
        }
        a[0] = scale
        a[1] = x
        a[2] = y
        a[3] = frame.left
        a[4] = frame.top
        a[5] = frame.right
        a[6] = frame.bottom
        b[0] = s
        b[1] = tx
        b[2] = ty
        b[3] = f.left
        b[4] = f.top
        b[5] = f.right
        b[6] = f.bottom
        way.stop()
        way.restart(0f)
        way.go(1f)
    }

    private fun place() {
        m.setScale(scale, scale)
        m.postTranslate(x, y)
        m.invert(back)
        invalidate()
    }

    /** After a pinch or a push, nothing stays out of reach. */
    private fun settle() {
        val r = limits()
        val s = maxOf(scale, least(r))
        val h = height - up - down
        val q = s / scale
        val cx = width / 2f
        val cy = up + h / 2f
        var tx = cx - (cx - x) * q
        var ty = cy - (cy - y) * q
        val w = width - dpf(40)
        // While cropping the frame may stand anywhere on the screen.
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
        val drawing = pen != null
        g.save()
        g.concat(m)
        if (drawing) {
            clip.rewind()
            // A whole screenshot has the corners of the screen. One that was cut hardly has any.
            val r =
                if (now.crop == whole)
                    ScreenLook.corner() * whole.width() / minOf(ScreenLook.size().x, ScreenLook.size().y)
                else dpf(3) / scale
            clip.addRoundRect(frame, r, r, Path.Direction.CW)
            g.clipPath(clip)
        } else g.clipRect(whole)
        g.drawBitmap(b, null, whole, p)
        // Some lines are see-through, so each is drawn once and in order.
        for (s in now.strokes) s.draw(g, line, cover)
        stroke?.draw(g, line, cover)
        g.restore()
        if (drawing) {
            // A white picture on a white page still needs an edge.
            line.style = Paint.Style.STROKE
            line.strokeWidth = dpf(1)
            line.color = fade(k.ink, .14f)
            clip.transform(m)
            g.drawPath(clip, line)
        }
        if (handles.at > .01f) frame(g, handles.at.coerceAtMost(1f))
        // A long page goes on behind the buttons, but softly.
        veil(g, 0f, up.toFloat())
        veil(g, height.toFloat(), height - down.toFloat())
        if (tip.at > .02f) {
            val r = thick * whole.width() * scale / 2 * tip.at
            val y = up + (height - up - down) / 2f
            line.style = Paint.Style.FILL
            line.color = Color.WHITE
            g.drawCircle(width / 2f, y, r + dpf(3) * tip.at, line)
            line.color = if (pen in Task.HIDE.pens) k.main else ink
            g.drawCircle(width / 2f, y, r, line)
        }
    }

    private fun veil(g: Canvas, from: Float, to: Float) {
        val much = veils.at.coerceIn(0f, 1f)
        shade.shader =
            android.graphics.LinearGradient(
                0f,
                from,
                0f,
                to,
                intArrayOf(fade(k.bg, much), fade(k.bg, .92f * much), fade(k.bg, 0f)),
                floatArrayOf(0f, .72f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        g.drawRect(0f, minOf(from, to), width.toFloat(), maxOf(from, to), shade)
    }

    private fun frame(g: Canvas, seen: Float) {
        val r = RectF(frame)
        m.mapRect(r)
        val all = RectF(whole)
        m.mapRect(all)
        line.style = Paint.Style.FILL
        line.color = fade(k.bg, .72f * seen)
        g.save()
        g.clipOutRect(r)
        g.drawRect(all.left - 1, all.top - 1, all.right + 1, all.bottom + 1, line)
        g.restore()
        line.style = Paint.Style.STROKE
        line.strokeCap = Paint.Cap.ROUND
        if (grid.at > .01f) {
            line.strokeWidth = dpf(1)
            for (i in 1..2) for ((w, c) in listOf(2.5f to Color.BLACK, 1f to Color.WHITE)) {
                line.color = fade(c, grid.at.coerceAtMost(1f) * seen * (if (c == Color.BLACK) .25f else .8f))
                line.strokeWidth = dpf(w)
                val gx = r.left + r.width() * i / 3
                val gy = r.top + r.height() * i / 3
                g.drawLine(gx, r.top, gx, r.bottom, line)
                g.drawLine(r.left, gy, r.right, gy, line)
            }
        }
        line.color = fade(k.main, seen)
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
        val mid = (maxOf(r.top, up.toFloat()) + minOf(r.bottom, (height - down).toFloat())) / 2
        g.drawLine(r.left, mid - n, r.left, mid + n, line)
        g.drawLine(r.right, mid - n, r.right, mid + n, line)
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
                way.stop()
                fingers = 1
                px = e.x
                py = e.y
                val pen = pen
                if (pen == null) {
                    frame.set(now.crop)
                    grab = edge(e.x, e.y)
                    if (grab != 32) grid.go(1f)
                    val r = RectF(frame)
                    m.mapRect(r)
                    ox = (if (grab and 4 != 0) r.right else r.left) - e.x
                    oy = (if (grab and 8 != 0) r.bottom else r.top) - e.y
                } else start(e, pen)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Two fingers move the picture. A line that had just begun was never meant.
                fingers = 2
                stroke = null
                if (grab != 0) {
                    frame.set(now.crop)
                    grid.go(0f)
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
                } else if (pen == null) pull(e)
                else if (stroke == null) start(e, pen!!)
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
                else if (e.actionMasked == MotionEvent.ACTION_CANCEL) fit(true)
                else if (pen == null) {
                    val r = Rect()
                    frame.round(r)
                    if (r != now.crop) push(Edit(r, now.strokes))
                    grab = 0
                    fit(true)
                } else if (s != null) {
                    val q = to(e)
                    s.path.lineTo(q[0], q[1])
                    push(Edit(now.crop, now.strokes + s))
                }
                grid.go(0f)
                grab = 0
                fingers = 0
                invalidate()
            }
        }
        return true
    }

    /** A line begins where the finger is on the picture, and not beside it. */
    private fun start(e: MotionEvent, pen: Pen) {
        val q = to(e)
        if (!frame.contains(q[0], q[1])) return
        px = e.x
        py = e.y
        val line = Path()
        line.moveTo(q[0], q[1])
        line.lineTo(q[0] + .1f, q[1])
        stroke = Stroke(line, ink, thick * whole.width(), pen)
        invalidate()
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
        if (grab == 32) {
            x += e.x - px
            y += e.y - py
            place()
        }
        px = e.x
        py = e.y
        if (grab == 32) return
        hold()
        if (!following && outside()) {
            following = true
            postOnAnimation(follow)
        }
    }

    /** The side that is held goes to the finger. */
    private fun hold() {
        val qx = (px + ox - x) / scale
        val qy = (py + oy - y) / scale
        val least = minOf(whole.width(), whole.height()) * .06f
        val w = RectF(whole)
        if (grab == 16)
            frame.offsetTo(
                qx.coerceIn(w.left, w.right - frame.width()),
                qy.coerceIn(w.top, w.bottom - frame.height()),
            )
        if (grab and 1 != 0) frame.left = qx.coerceIn(w.left, frame.right - least)
        if (grab and 4 != 0) frame.right = qx.coerceIn(frame.left + least, w.right)
        if (grab and 2 != 0) frame.top = qy.coerceIn(w.top, frame.bottom - least)
        if (grab and 8 != 0) frame.bottom = qy.coerceIn(frame.top + least, w.bottom)
        invalidate()
    }

    // When the finger pulls a side out of view, the picture makes room for it.

    private var following = false
    private val follow =
        object : Runnable {
            override fun run() {
                if (grab == 0 || grab == 32 || art == null || !outside()) {
                    following = false
                    return
                }
                val r = RectF(frame)
                val s = least(r)
                val h = height - up - down
                val near = .14f
                if (s < scale * .995f) {
                    val q = scale + (s - scale) * near
                    val tx = width / 2f - r.centerX() * q
                    val ty = up + h / 2f - r.centerY() * q
                    x += (tx - x) * near
                    y += (ty - y) * near
                    scale = q
                } else {
                    // It can't get smaller, so it moves along.
                    val step = dpf(9)
                    val box = RectF(frame)
                    m.mapRect(box)
                    if (sideUp(box)) y += step
                    if (sideDown(box)) y -= step
                    if (grab and 1 != 0 && box.left < dpf(18)) x += step
                    if (grab and 4 != 0 && box.right > width - dpf(18)) x -= step
                }
                place()
                hold()
                postOnAnimation(this)
            }
        }

    private fun sideUp(b: RectF) =
        (grab and 2 != 0 || grab == 16) && b.top < up + dpf(4) && frame.top > whole.top

    private fun sideDown(b: RectF) =
        (grab and 8 != 0 || grab == 16) && b.bottom > height - down - dpf(4) && frame.bottom < whole.bottom

    private fun outside(): Boolean {
        val b = RectF(frame)
        m.mapRect(b)
        return sideUp(b) ||
            sideDown(b) ||
            (grab and 1 != 0 || grab == 16) && b.left < dpf(18) && frame.left > whole.left ||
            (grab and 4 != 0 || grab == 16) && b.right > width - dpf(18) && frame.right < whole.right
    }
}

/** A color. It's round, and the one in use gets bigger and squarer, like Material's picked buttons. */
@SuppressLint("ViewConstructor")
class Dot(c: Context, private val k: Colors, private val color: Int, private val on: () -> Boolean, click: () -> Unit) :
    View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var was = on()
    private val grow = Spring(if (was) 1f else 0f, Spring.Kind.FAST) { invalidate() }
    private val press = Spring(0f, Spring.Kind.FAST) { invalidate() }

    init {
        contentDescription = NAMES.getOrElse(ShotActivity.INKS.indexOf(color)) { "Color" }
        role("android.widget.RadioButton", true)
        setOnClickListener {
            it.tick()
            click()
        }
        isSelected = was
    }

    override fun setPressed(on: Boolean) {
        if (on != isPressed) press.go(if (on) 1f else 0f)
        super.setPressed(on)
    }

    fun show() {
        val v = on()
        isSelected = v
        if (v == was) return
        was = v
        grow.go(if (v) 1f else 0f)
    }

    override fun onDraw(g: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val t = grow.at
        val r = dpf(13) + dpf(5) * t - dpf(2) * press.at
        val corner = (r + (dpf(11) - r) * maxOf(t, press.at * .6f)).coerceIn(dpf(6), maxOf(dpf(6), r))
        // White on white and black on black still need an edge.
        val plain = color == Color.WHITE || color == Color.BLACK
        for ((c, more) in listOfNotNull((fade(k.ink, .28f) to dpf(1)).takeIf { plain }, color to 0f)) {
            p.color = c
            g.drawRoundRect(x - r - more, y - r - more, x + r + more, y + r + more, corner + more, corner + more, p)
        }
    }

    private companion object {
        val NAMES = listOf("Red", "Yellow", "Green", "Blue", "Purple", "Pink", "Black", "White")
    }
}

/** A small picture of one crop. The one in use gets rounder, with a thick edge. */
@SuppressLint("ViewConstructor")
class CropIdea(c: Context, private val k: Colors, private val v: EditView, private val r: Rect) :
    View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clip = Path()
    private val grow = Spring(0f, Spring.Kind.FAST) { invalidate() }

    init {
        role("android.widget.RadioButton", true)
        springy()
        if (v.ready && v.now.crop == r) {
            isSelected = true
            grow.jump(1f)
        }
    }

    fun show() {
        val on = v.ready && v.now.crop == r
        if (on != isSelected) {
            isSelected = on
            grow.go(if (on) 1f else 0f)
        }
    }

    override fun onDraw(g: Canvas) {
        val b = v.picture() ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        val t = grow.at
        p.style = Paint.Style.FILL
        p.color = Colors.mix(k.surface, k.main, t.coerceIn(0f, 1f))
        val out = dpf(12) + dpf(8) * t
        g.drawRoundRect(0f, 0f, w, h, out, out, p)
        val e = dpf(4)
        val s = b.width / v.whole.width().toFloat()
        val src = RectF(r.left * s, r.top * s, r.right * s, r.bottom * s)
        // It fills its place, and shows its top when it's longer.
        val room = (w - 2 * e) / (h - 2 * e)
        if (src.width() / src.height() < room) src.bottom = src.top + src.width() / room
        else {
            val less = (src.width() - src.height() * room) / 2
            // A wide one is shown whole, or it would look like another crop.
            if (less < src.width() * .12f) src.inset(less, 0f)
        }
        val q = minOf((w - 2 * e) / src.width(), (h - 2 * e) / src.height())
        val x = (w - src.width() * q) / 2
        val y = (h - src.height() * q) / 2
        val to = RectF(x, y, x + src.width() * q, y + src.height() * q)
        clip.rewind()
        val corner = if (to.height() > h - 3 * e) out - e else dpf(4)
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

    fun write(from: File, e: Edit, to: FileOutputStream, name: String, cover: Cover) {
        val r = BitmapRegionDecoder.newInstance(from.path)
        try {
            val w = e.crop.width()
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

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
                for (s in e.strokes) s.draw(g, p, cover)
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
            // The bar, as it really looks: 360 dp are 100 of these.
            val u = w / 100
            val y = h - 9 * u
            val k = BarColors(c)
            fun box(x: Float, up: Float, wide: Float, high: Float, r: Float, color: Int) {
                p.color = color
                g.drawRoundRect(x * u, y - (up + high) * u, (x + wide) * u, y - up * u, r * u, r * u, p)
            }
            box(3.3f, 0f, 18.9f, 38.9f, 3.4f, k.box)
            box(5f, 1.7f, 15.5f, 35.5f, 1.7f, c.bg)
            for (i in 0..5) box(7f, 32f - 5f * i, if (i % 3 == 2) 7f else 11.5f, 2f, 1f, fade(c.soft, .55f))
            box(25.6f, 0f, 53.3f, 17.8f, 8.9f, k.box)
            box(42.2f, 2.2f, 20f, 13.4f, 6.7f, k.main)
            box(81.1f, 1.1f, 15.6f, 15.6f, 4.4f, k.button)
            for ((x, color) in listOf(34.5f to k.ink, 52.2f to k.onMain, 70f to k.ink, 88.9f to k.onButton))
                box(x - 2.2f, 6.7f, 4.4f, 4.4f, 2.2f, color)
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
    flag(
        "Without system UI",
        "Leaves the status bar and the navigation bar out of your screenshots, long ones too.",
        "bare",
        false,
    )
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
        "The arrows go down one step for each press, or keep going while you hold them. Tap the check mark when you have enough."
    )
    note(
        "Scrolling can't work in games, maps and video feeds, or in apps that don't allow screenshots. When a page turns into another one, it stops and you keep what it has. Android's own Settings hide the bar."
    )
    how(
        "Android says when any picture is new, and the shell then looks for a fresh file in the screenshot folders. To go down, it drags the page, takes pictures and joins the rows that match. A long picture is written row by row, so it takes little memory. Without system UI, Android draws the open app alone, and that fills the places where the bars were. Where that can't work, the bars are cut off."
    )
}
