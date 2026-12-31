package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Binder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceControlViewHost
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

/** A screenshot this app works on: its own copy, and where the real one is. */
class ShotFile(val copy: File, val path: String?, val uri: Uri?) {
    val name
        get() = File(path ?: copy.name).name
}

/**
 * Waits for screenshots and offers what to do with them. Android only says that some picture is
 * new. Which one it is, the shell looks up, in the screenshot folders and nowhere else.
 */
@SuppressLint("StaticFieldLeak")
object Shots {
    const val ID = "shots"
    private val cfg = Cfg(ID)
    private var since = 0L
    private val seen = LinkedHashSet<String>()
    private var bar: ShotBar? = null
    private val look = Runnable { Work.slow { find() } }
    val folder
        get() = File(app.cacheDir, "shots").apply { mkdirs() }

    private val ear =
        object : ContentObserver(Work.main) {
            override fun onChange(own: Boolean, uri: Uri?) {
                Work.main.removeCallbacks(look)
                Work.main.postDelayed(look, 60)
            }
        }

    fun set(on: Boolean): Res {
        if (on && !Sys.canDraw) return Res.fail("Allow drawing over apps in Access first.")
        app.contentResolver.unregisterContentObserver(ear)
        if (on) {
            since = System.currentTimeMillis()
            app.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                ear,
            )
        } else Work.ui { bar?.close() }
        return Res.OK
    }

    private fun find() {
        if (!Held.isOn(ID) || !Shell.ready) return
        // Taken in the last seconds, or it's an old one that something else touched.
        val after = maxOf(since, System.currentTimeMillis() - 12_000)
        repeat(6) {
            val s = Shell.shot(after)
            if (s != null) {
                if (!mine(s.path)) return s.file.close()
                // Shared ones stay a while, because the other app may still be reading.
                folder.listFiles()?.forEach {
                    if (it.lastModified() < System.currentTimeMillis() - 3_600_000) it.delete()
                }
                val copy = File(folder, File(s.path).name)
                ParcelFileDescriptor.AutoCloseInputStream(s.file).use { i ->
                    copy.outputStream().use { i.copyTo(it) }
                }
                if (cfg.flag("alone", !isSamsung))
                    Shell.run("cmd activity broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
                return offer(ShotFile(copy, s.path, null))
            }
            Thread.sleep(200)
        }
    }

    fun offer(s: ShotFile) {
        val art = thumb(s.copy, dp(64), dp(112)) ?: return
        Work.ui {
            bar?.close()
            bar = ShotBar(s, art, cfg.int("stay", 6)).also { it.show() }
        }
    }

    /** The bar doesn't come up for this one again. False when it was known already. */
    private fun mine(path: String): Boolean =
        synchronized(seen) {
            if (seen.size > 40) seen.remove(seen.first())
            seen.add(path)
        }

    /** A copy is only kept while something shows it, or while another app may be reading it. */
    fun gone(b: ShotBar, clean: Boolean) {
        if (bar === b) bar = null
        if (clean) Work.slow { b.shot.copy.delete() }
    }

    fun edit(s: ShotFile) =
        app.startActivity(
            Intent(app, ShotActivity::class.java)
                .putExtra(ShotActivity.COPY, s.copy.path)
                .putExtra(ShotActivity.PATH, s.path)
                .putExtra(ShotActivity.URI, s.uri?.toString())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )

    fun share(c: Context, f: File) {
        val uri = Uri.parse("content://${app.packageName}.shots/${Uri.encode(f.name)}")
        val send =
            Intent(Intent.ACTION_SEND).apply {
                type = kind(f.name)
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        c.startActivity(
            Intent.createChooser(send, null)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    fun delete(s: ShotFile): Boolean {
        val ok =
            if (s.uri != null) app.contentResolver.delete(s.uri, null, null) > 0
            else s.path != null && Shell.deleteShot(s.path)
        if (ok) s.copy.delete()
        return ok
    }

    fun kind(name: String) =
        when (name.substringAfterLast('.').lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }

    /** Puts a new picture beside the phone's own screenshots. [write] fills it. */
    fun keep(name: String, beside: String?, write: (ParcelFileDescriptor) -> Unit): Uri? {
        val r = app.contentResolver
        val top = if (beside?.contains("/DCIM/") ?: isSamsung) "DCIM" else "Pictures"
        val uri =
            r.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, kind(name))
                    put(MediaStore.Images.Media.RELATIVE_PATH, "$top/Screenshots")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                },
            ) ?: return null
        try {
            r.openFileDescriptor(uri, "rw")!!.use(write)
            r.query(uri, arrayOf(MediaStore.Images.Media.DATA), null, null)?.use {
                // The name changes once more when it's done, from hidden to its real one.
                if (it.moveToFirst())
                    mine(File(File(it.getString(0)).parentFile, name).path)
            }
            r.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null)
            return uri
        } catch (e: Exception) {
            r.delete(uri, null, null)
            throw e
        }
    }

    /** Only as many pixels as [w] by [h] needs. A very long picture shows its top. */
    fun thumb(f: File, w: Int, h: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return null
        val high = minOf(o.outHeight, o.outWidth * h / w)
        val r = android.graphics.BitmapRegionDecoder.newInstance(f.path)
        return try {
            r.decodeRegion(
                android.graphics.Rect(0, 0, o.outWidth, high),
                BitmapFactory.Options().apply {
                    inSampleSize = Integer.highestOneBit(maxOf(1, o.outWidth / w))
                },
            )
        } finally {
            r.recycle()
        }
    }

    /** Scrolls the open app and joins what it shows. The bar stays, but no picture has it. */
    fun scroll(b: ShotBar, stop: ShotBar.Run) = Work.slow {
        val time = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ROOT)
        val name = "Screenshot_${time.format(java.util.Date())}_long.png"
        val f = File(folder, name)
        val ear =
            object : Binder() {
                override fun onTransact(c: Int, d: Parcel, r: Parcel?, flags: Int): Boolean {
                    if (c == 1) d.readInt().let { n -> Work.ui { stop.count(n) } }
                    return true
                }
            }
        val r =
            ParcelFileDescriptor.open(
                    f,
                    ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE,
                )
                .use { Shell.scrollShot(it, cfg.int("most", 15), ear) }
        if (!r.ok) {
            Work.ui { b.back(r.msg ?: "That didn't work here.") }
            return@slow
        }
        val uri =
            keep(name, b.shot.path) { out ->
                f.inputStream().use { i ->
                    ParcelFileDescriptor.AutoCloseOutputStream(out).use { i.copyTo(it) }
                }
            }
        val next = ShotFile(f, null, uri)
        val art = thumb(f, dp(64), dp(112))
        Work.ui {
            b.close()
            if (art != null) bar = ShotBar(next, art, 9, r.msg).also { it.show() }
        }
    }
}

/** Hands out the copy that is shared, and only to the app that was picked. */
class ShotProvider : ContentProvider() {
    private fun file(uri: Uri) = File(Shots.folder, File(uri.lastPathSegment ?: "").name)

    override fun onCreate() = true

    override fun getType(uri: Uri) = Shots.kind(uri.lastPathSegment ?: "")

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun query(
        uri: Uri,
        want: Array<out String>?,
        w: String?,
        a: Array<out String>?,
        s: String?,
    ): Cursor {
        val names = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(names).apply { file(uri).let { addRow(arrayOf(it.name, it.length())) } }
    }

    override fun insert(uri: Uri, v: ContentValues?): Uri? = null

    override fun delete(uri: Uri, w: String?, a: Array<out String>?) = 0

    override fun update(uri: Uri, v: ContentValues?, w: String?, a: Array<out String>?) = 0
}

/**
 * A window over other apps that screenshots don't see. The views live in a surface of their own,
 * and the shell can leave that one out.
 */
class GhostWindow(private val body: View, private val w: Int, private val h: Int, up: Int) {
    @Volatile
    var unseen = false
        private set

    private var host: SurfaceControlViewHost? = null
    private val view =
        SurfaceView(app).apply {
            setZOrderOnTop(true)
            holder.setFormat(PixelFormat.TRANSLUCENT)
            holder.addCallback(
                object : SurfaceHolder.Callback {
                    override fun surfaceCreated(s: SurfaceHolder) = start()

                    override fun surfaceChanged(s: SurfaceHolder, f: Int, w: Int, h: Int) {}

                    override fun surfaceDestroyed(s: SurfaceHolder) {}
                }
            )
        }
    private val lp =
        Windows.params(w, h).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = up
        }

    fun show() = Windows.wm.addView(view, lp)

    private fun start() {
        if (host == null)
            host =
                SurfaceControlViewHost(view.context, ScreenLook.screen, view.hostToken).also {
                    it.setView(body, w, h)
                    view.setChildSurfacePackage(it.surfacePackage!!)
                }
        val s = view.surfaceControl
        Work.slow { unseen = s.isValid && Shell.ghost(s) }
    }

    fun close() {
        try {
            Windows.wm.removeView(view)
        } catch (_: RuntimeException) {}
        host?.release()
        host = null
    }
}

/** What shows after a screenshot: a small picture of it, and what to do with it. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ShotBar(val shot: ShotFile, art: Bitmap, private val stay: Int, private val said: String? = null) {
    private val c = Colors(app)
    private val high = dp(136)
    private val wide = minOf(ScreenLook.size().x, dp(400))
    private val row = LinearLayout(app).apply { gravity = Gravity.BOTTOM }
    private val pill = LinearLayout(app).apply { gravity = Gravity.CENTER_VERTICAL }
    private val picture = Picture(app, art, c)
    private val body =
        FrameLayout(app).apply {
            clipChildren = false
            clipToPadding = false
        }
    private var window: GhostWindow? = null
    private var ended = false
    private val leave = Runnable { close() }
    private var delete: Runnable? = null

    init {
        pill.background = round(c.cardHigh, 36).apply { setStroke(dp(1), fade(c.ink, .1f)) }
        pill.elevation = dpf(6)
        pill.setPadding(dp(10), dp(10), dp(10), dp(10))
        row.clipChildren = false
        row.clipToPadding = false
        row.addView(picture, LinearLayout.LayoutParams(dp(64), dp(112)))
        row.addView(pill, LinearLayout.LayoutParams(WRAP, dp(72)).apply { marginStart = dp(10) })
        body.addView(
            row,
            FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(10)
            },
        )
        picture.setOnClickListener { edit() }
        picture.contentDescription = "Screenshot. Tap to edit."
        drag()
    }

    fun show() {
        actions(first = true)
        window = GhostWindow(body, wide, high, dp(36)).also { it.show() }
        if (motionAllowed()) {
            picture.pivotX = 0f
            picture.pivotY = dpf(112)
            picture.scaleX = 1.5f
            picture.scaleY = 1.5f
            picture.alpha = 0f
            picture.rotation = -7f
            picture.animate().alpha(1f).setDuration(120).start()
            picture.springTo(1f, 0f, 60)
        }
        wait()
    }

    private fun View.springTo(size: Float, turn: Float, after: Long) =
        android.animation.AnimatorSet().apply {
            val v = this@springTo
            playTogether(
                android.animation.ObjectAnimator.ofFloat(v, View.SCALE_X, size),
                android.animation.ObjectAnimator.ofFloat(v, View.SCALE_Y, size),
                android.animation.ObjectAnimator.ofFloat(v, View.ROTATION, turn),
            )
            startDelay = after
            duration = 420
            interpolator = spring
            start()
        }

    private fun wait(s: Int = stay) {
        body.removeCallbacks(leave)
        body.postDelayed(leave, s * 1000L)
    }

    private fun fill(vararg v: View) {
        pill.removeAllViews()
        v.forEachIndexed { i, x ->
            pill.addView(
                x,
                (x.layoutParams as? LinearLayout.LayoutParams
                        ?: LinearLayout.LayoutParams(WRAP, WRAP))
                    .apply { if (i > 0) marginStart = dp(6) },
            )
            if (motionAllowed()) {
                x.scaleX = .3f
                x.scaleY = .3f
                x.alpha = 0f
                x.animate().alpha(1f).setStartDelay(70L + 45L * i).setDuration(90).start()
                x.springTo(1f, 0f, 70L + 45L * i)
            }
        }
        if (motionAllowed() && pill.isLaidOut) {
            android.transition.TransitionManager.beginDelayedTransition(
                pill,
                android.transition.ChangeBounds().setDuration(260).setInterpolator(ease),
            )
        }
    }

    private fun actions(first: Boolean = false) {
        val list = ArrayList<View>()
        list += Morph(app, R.drawable.ic_crop, "Crop and draw", c.main, c.onMain, 64) { edit() }
        if (said == null && shot.uri == null)
            list +=
                Morph(app, R.drawable.ic_swipe_vertical, "Scroll", c.second, c.onSecond) { scroll() }
        list +=
            Morph(app, R.drawable.ic_share, "Share", c.second, c.onSecond) {
                Shots.share(app, shot.copy)
                close(clean = false)
            }
        list += Morph(app, R.drawable.ic_delete, "Delete", c.second, c.onSecond) { remove() }
        fill(*list.toTypedArray())
        if (first && said != null) note(said)
    }

    private fun words(s: String, size: Float = 15f) =
        TextView(app).apply {
            text = s
            textSize = size
            typeface = Fonts.of(600)
            setTextColor(c.ink)
            maxWidth = wide - dp(190)
            maxLines = 3
            setPadding(dp(8), 0, dp(4), 0)
        }

    private fun edit() {
        Shots.edit(shot)
        close(clean = false)
    }

    /** Nothing is gone until the bar is, so there's time to think again. */
    private fun remove() {
        val job = Runnable {
            Work.slow {
                if (!Shots.delete(shot)) Work.ui { Bus.say("Android didn't let it go.") }
            }
        }
        delete = job
        picture.animate().alpha(.35f).setDuration(200).start()
        fill(
            words("Deleted"),
            Morph(app, R.drawable.ic_undo, "Undo", c.main, c.onMain, 64) {
                delete = null
                picture.animate().alpha(1f).setDuration(200).start()
                actions()
                wait()
            },
        )
        wait(4)
    }

    private fun note(s: String) {
        fill(words(s, 14f), Morph(app, R.drawable.ic_check, "OK", c.main, c.onMain) { actions(); wait() })
        wait(8)
    }

    fun back(s: String) {
        picture.busy = false
        note(s)
    }

    interface Run {
        fun count(tenths: Int)
    }

    private fun scroll() {
        body.removeCallbacks(leave)
        val number = words("1 screen")
        number.fontFeatureSettings = "tnum"
        picture.busy = true
        fill(
            number,
            Morph(app, R.drawable.ic_check, "Stop here", c.main, c.onMain, 64) {
                number.text = "Joining"
                Work.slow { Shell.stopScroll() }
            },
        )
        val run =
            object : Run {
                override fun count(tenths: Int) {
                    if (number.text != "Joining")
                        number.text = "${tenths / 10}.${tenths % 10} screens"
                }
            }
        Shots.scroll(this, run)
    }

    private fun drag() {
        var y = 0f
        var x = 0f
        var on = false
        picture.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = e.rawX
                    y = e.rawY
                    on = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x
                    val dy = maxOf(0f, e.rawY - y)
                    if (!on && maxOf(kotlin.math.abs(dx), dy) > dp(10) && !picture.busy) on = true
                    if (on) {
                        row.translationX = dx
                        row.translationY = dy
                        row.alpha = 1 - maxOf(kotlin.math.abs(dx), dy) / dpf(220)
                    }
                }
                MotionEvent.ACTION_UP ->
                    if (!on) v.performClick()
                    else if (row.alpha < .75f) close(quick = true)
                    else
                        row.animate()
                            .translationX(0f)
                            .translationY(0f)
                            .alpha(1f)
                            .setInterpolator(spring)
                            .setDuration(320)
                            .start()
            }
            true
        }
    }

    /** [clean] is false when another screen still needs the copy. */
    fun close(clean: Boolean = true, quick: Boolean = false) {
        if (ended) return
        ended = true
        body.removeCallbacks(leave)
        delete?.run()
        val end = {
            window?.close()
            window = null
            Shots.gone(this, clean)
        }
        if (!motionAllowed() || quick || !clean) return end()
        row.animate()
            .translationY(dpf(60))
            .alpha(0f)
            .setInterpolator(ease)
            .setDuration(200)
            .withEndAction(end)
            .start()
    }

    /** The small screenshot. While the page scrolls, a ring of light goes around it. */
    private class Picture(c: Context, private val art: Bitmap, private val k: Colors) : View(c) {
        private val p =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
        private val m = Matrix()
        private val box = RectF()
        private val shape = Path()
        var busy = false
            set(v) {
                field = v
                invalidate()
            }

        init {
            elevation = dpf(6)
            outlineProvider =
                object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) =
                        o.setRoundRect(0, 0, v.width, v.height, dpf(20))
                }
        }

        override fun onDraw(g: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            edge.color = k.cardHigh
            g.drawRoundRect(0f, 0f, w, h, dpf(20), dpf(20), edge)
            val e = dpf(4)
            box.set(e, e, w - e, h - e)
            val s = maxOf(box.width() / art.width, box.height() / art.height)
            m.setScale(s, s)
            m.postTranslate(e, e)
            p.shader.setLocalMatrix(m)
            g.drawRoundRect(box, dpf(16), dpf(16), p)
            if (!busy) return
            // Material's cookie turns while it works.
            edge.color = fade(Color.BLACK, .35f)
            g.drawRoundRect(box, dpf(16), dpf(16), edge)
            shape.rewind()
            shape.cookie(w / 2, h / 2, dpf(19), android.os.SystemClock.uptimeMillis() % 6000 / 667f)
            edge.color = k.main
            g.drawPath(shape, edge)
            if (motionAllowed()) postInvalidateOnAnimation()
        }
    }
}

/** A round button whose corners tighten under the finger, like Material 3 Expressive does it. */
@SuppressLint("ViewConstructor")
class Morph(
    c: Context,
    icon: Int,
    label: String,
    box: Int,
    ink: Int,
    wide: Int = 52,
    click: (View) -> Unit,
) : ImageView(c) {
    private val back = round(box, 26)
    private var soft = dpf(26)
    private var run: android.animation.ValueAnimator? = null
    var tight = false
        set(v) {
            field = v
            to(if (v) dpf(15) else dpf(26))
        }

    init {
        setImageResource(icon)
        imageTintList = android.content.res.ColorStateList.valueOf(ink)
        scaleType = ScaleType.CENTER
        background = pressable(back, ink, 26)
        contentDescription = label
        tooltipText = label
        role("android.widget.Button")
        layoutParams = LinearLayout.LayoutParams(dp(wide), dp(52))
        setOnClickListener {
            it.tick()
            click(it)
        }
    }

    fun paint(box: Int, ink: Int) {
        back.setColor(box)
        imageTintList = android.content.res.ColorStateList.valueOf(ink)
    }

    override fun setPressed(on: Boolean) {
        val was = isPressed
        super.setPressed(on)
        if (on != was) to(if (on) dpf(10) else if (tight) dpf(15) else dpf(26))
    }

    private fun to(r: Float) {
        run?.cancel()
        if (!motionAllowed()) {
            soft = r
            back.cornerRadius = r
            return
        }
        run =
            android.animation.ValueAnimator.ofFloat(soft, r).apply {
                duration = 220
                interpolator = spring
                addUpdateListener {
                    soft = (it.animatedValue as Float).coerceAtLeast(0f)
                    back.cornerRadius = soft
                }
                start()
            }
    }
}
