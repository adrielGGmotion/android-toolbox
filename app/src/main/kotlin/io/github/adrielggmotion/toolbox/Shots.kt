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
                // Some phones are still writing it.
                for (n in 1..10) {
                    if (whole(copy)) break
                    Thread.sleep(150)
                    Shell.shot(after)?.takeIf { it.path == s.path }?.let { more ->
                        ParcelFileDescriptor.AutoCloseInputStream(more.file).use { i ->
                            copy.outputStream().use { i.copyTo(it) }
                        }
                    }
                }
                if (cfg.flag("alone", !isSamsung))
                    Shell.run("cmd activity broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
                return offer(ShotFile(copy, s.path, null))
            }
            Thread.sleep(200)
        }
    }

    /** A PNG and a JPEG both say when they end. */
    private fun whole(f: File): Boolean {
        if (f.length() < 12) return false
        val end = ByteArray(8)
        java.io.RandomAccessFile(f, "r").use {
            it.seek(f.length() - 8)
            it.readFully(end)
        }
        return when (kind(f.name)) {
            "image/png" -> String(end, 0, 4, Charsets.ISO_8859_1) == "IEND"
            // Some phones put more behind the picture, so only an empty end means it isn't done.
            else -> end.any { it != 0.toByte() }
        }
    }

    fun offer(s: ShotFile) {
        val art = thumb(s.copy, dp(ShotBar.WIDE), dp(ShotBar.TALL)) ?: return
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

    /** [from] is where the small picture is on the screen, so the big one can grow out of it. */
    fun edit(s: ShotFile, from: android.graphics.Rect? = null) =
        app.startActivity(
            Intent(app, ShotActivity::class.java)
                .putExtra(ShotActivity.COPY, s.copy.path)
                .putExtra(ShotActivity.PATH, s.path)
                .putExtra(ShotActivity.URI, s.uri?.toString())
                .putExtra(ShotActivity.FROM, from?.let { intArrayOf(it.left, it.top, it.right, it.bottom) })
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.ActivityOptions.makeCustomAnimation(app, R.anim.soft_in, R.anim.stay)
                .apply {
                    if (android.os.Build.VERSION.SDK_INT >= 33)
                        splashScreenStyle = android.window.SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR
                }
                .toBundle(),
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

    /**
     * Goes down the open app one step for each press, and joins what it shows. The bar stays, but no
     * picture has it.
     */
    fun scroll(b: ShotBar) = Work.slow {
        val time = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ROOT)
        val name = "Screenshot_${time.format(java.util.Date())}_long.png"
        val f = File(folder, name)
        val ear =
            object : Binder() {
                override fun onTransact(c: Int, d: Parcel, r: Parcel?, flags: Int): Boolean {
                    if (c != 1) return super.onTransact(c, d, r, flags)
                    val state = d.readInt()
                    val news = strip(d)
                    val rest = strip(d)
                    Work.ui { b.stepped(state, news, rest) }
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
            f.delete()
            Work.ui { b.back(r.msg ?: "That didn't work here.") }
            return@slow
        }
        val uri =
            keep(name, b.shot.path) { out ->
                f.inputStream().use { i ->
                    ParcelFileDescriptor.AutoCloseOutputStream(out).use { i.copyTo(it) }
                }
            }
        val before = b.shot.copy
        Work.ui { b.became(ShotFile(f, null, uri), r.msg) }
        before.delete()
    }

    /** A few rows of the page, small, as the shell sends them. */
    private fun strip(d: Parcel): Bitmap? {
        val w = d.readInt()
        val h = d.readInt()
        val px = d.createByteArray() ?: return null
        if (w < 1 || h < 1 || px.size != w * h * 2) return null
        return Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565).apply {
            copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(px))
        }
    }

    /** The editor shows the picture now, right where the bar had it. */
    fun opened() = bar?.leave() ?: Unit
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
class GhostWindow(
    private val body: View,
    private val w: Int,
    private val h: Int,
    up: Int,
    private val outside: () -> Unit,
) {
    @Volatile
    var unseen = false
        private set

    private var host: SurfaceControlViewHost? = null

    @SuppressLint("ClickableViewAccessibility")
    private val view =
        SurfaceView(app).apply {
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) outside()
                false
            }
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
            flags = flags or android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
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

/**
 * What shows after a screenshot: a small picture of it, and Material's floating toolbar with what to
 * do with it. The button beside the toolbar goes down the page, one step for each press.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ShotBar(var shot: ShotFile, art: Bitmap, private val stay: Int) {
    private val c = Colors(app)
    private val k = BarColors(c, true)
    private val picture = Picture(app, art, k)
    private val fab = FabKey(app, R.drawable.ic_keyboard_double_arrow_down, "Scroll down", k) { down() }
    private val bar = FloatBar(app, k, fab)
    private val row = LinearLayout(app).apply { gravity = Gravity.BOTTOM }
    private val body = FrameLayout(app)
    private val wide = minOf(ScreenLook.size().x, dp(400))
    private var window: GhostWindow? = null
    private val bye = Runnable { close() }
    private var delete: Runnable? = null
    private var ended = false

    private enum class Mode {
        IDLE, // Choose what to do.
        SCROLL, // Each press goes down one step.
        WORK, // It goes down right now, or joins.
        END, // The page has no more.
    }

    private var mode = Mode.IDLE
        set(v) {
            field = v
            free = android.os.SystemClock.uptimeMillis() + 300
        }

    private var free = 0L
    private var held = false
    private var again = false
    private val rise = Spring(0f, Spring.Kind.MOVE) { row.translationY = (1 - it) * dpf(170) }
    private val middle = Spring(0f, Spring.Kind.MOVE, .5f) { row.translationX = it }

    init {
        for (v in listOf(row, body)) {
            v.clipChildren = false
            v.clipToPadding = false
        }
        row.addView(
            picture,
            LinearLayout.LayoutParams(dp(WIDE), picture.high).apply {
                marginEnd = dp(10)
                bottomMargin = dp(8)
            },
        )
        row.addView(bar)
        body.addView(
            row,
            FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(4)
            },
        )
        body.setOnClickListener { outside() }
        picture.setOnClickListener { if (mode == Mode.IDLE) edit() else finish() }
        picture.contentDescription = "Screenshot. Tap to edit."
        drag()
        fab.setOnLongClickListener {
            held = true
            down()
            true
        }
        fab.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL)
                held = false
            false
        }
    }

    fun show() {
        actions()
        bar.open(false, now = true)
        rise.jump(0f)
        window = GhostWindow(body, wide, dp(TALL + 24), dp(36), ::outside).also { it.show() }
        rise.go(1f)
        body.postDelayed({ bar.open(true) }, if (motionAllowed()) 110 else 0)
        wait()
    }

    private fun wait(s: Int = stay) {
        body.removeCallbacks(bye)
        body.postDelayed(bye, s * 1000L)
    }

    private fun plain(icon: Int, label: String, click: () -> Unit) =
        IconKey(app, icon, label, Color.TRANSPARENT, k.ink) { click() }

    private fun actions() {
        mode = Mode.IDLE
        bar.fill(
            IconKey(app, R.drawable.ic_crop, "Crop and draw", k.main, k.onMain, 64) { edit() },
            plain(R.drawable.ic_share, "Share") {
                Shots.share(app, shot.copy)
                close(clean = false)
            },
            plain(R.drawable.ic_delete, "Delete") { remove() },
        )
    }

    private fun words(s: String) =
        TextView(app).apply {
            text = s
            textSize = 14f
            typeface = Fonts.of(600)
            setTextColor(k.ink)
            maxWidth = wide - dp(WIDE + 10 + 64 + 16 + 64 + 28)
            maxLines = 3
            setPadding(dp(10), 0, dp(10), 0)
        }

    private fun edit() {
        body.removeCallbacks(bye)
        val at = IntArray(2)
        picture.getLocationOnScreen(at)
        val up = ScreenLook.size().y - dp(36) - dp(TALL + 24)
        val x = (ScreenLook.size().x - wide) / 2 + at[0]
        delete = null
        // The bar stays until the editor has the picture in the same place.
        Shots.edit(shot, android.graphics.Rect(x, up + at[1], x + picture.width, up + at[1] + picture.height))
        ended = true
        bar.open(false)
        body.postDelayed({ leave() }, 2500)
    }

    fun leave() {
        if (window == null) return
        window?.close()
        window = null
        delete?.run()
        delete = null
        Shots.gone(this, false)
    }

    /** Nothing is gone until the bar is, so there's time to think again. */
    private fun remove() {
        val job = Runnable {
            Work.slow {
                if (!Shots.delete(shot)) Work.ui { Bus.say("Android didn't let it go.") }
            }
        }
        delete = job
        picture.animate().alpha(.35f).setDuration(150).start()
        bar.fill(
            words("Deleted"),
            IconKey(app, R.drawable.ic_undo, "Undo", k.main, k.onMain, 64) {
                delete = null
                picture.animate().alpha(1f).setDuration(150).start()
                actions()
                wait()
            },
        )
        wait(4)
    }

    private fun note(s: String) {
        bar.fill(
            words(s),
            IconKey(app, R.drawable.ic_check, "OK", k.main, k.onMain) {
                actions()
                wait()
            },
        )
        wait(8)
    }

    // Going down the page.

    private fun down() {
        when (mode) {
            Mode.IDLE ->
                if (shot.uri != null) {
                    // It's a long one already. Then this button shares it.
                    Shots.share(app, shot.copy)
                    close(clean = false)
                    return
                } else {
                    if (delete != null) return
                    body.removeCallbacks(bye)
                    mode = Mode.WORK
                    bar.open(false)
                    middle.go((bar.width - dpf(80)) / 2)
                    picture.ready(true)
                    Shots.scroll(this)
                }
            Mode.SCROLL -> {
                mode = Mode.WORK
                again = false
                Work.slow { Shell.moreScroll() }
            }
            // One press ahead counts, more don't.
            Mode.WORK -> again = true
            Mode.END -> return finish()
        }
        fab.dip()
    }

    /** The shell went down one step, or it can't. */
    fun stepped(state: Int, news: Bitmap?, rest: Bitmap?) {
        if (ended || mode == Mode.IDLE) return
        picture.grow(news, rest)
        if (state == ShotShell.END) {
            mode = Mode.END
            fab.swap(R.drawable.ic_check, "Done")
            return
        }
        mode = Mode.SCROLL
        if (held || again) down()
    }

    private fun finish() {
        if (mode != Mode.SCROLL && mode != Mode.END) return
        mode = Mode.WORK
        again = false
        picture.ready(false)
        Work.slow { Shell.stopScroll() }
    }

    private fun home() {
        held = false
        again = false
        picture.ready(false)
        middle.go(0f)
        bar.open(true)
    }

    fun back(s: String) {
        if (ended) return
        fab.swap(R.drawable.ic_keyboard_double_arrow_down, "Scroll down")
        home()
        note(s)
        mode = Mode.IDLE
    }

    /** The long picture is saved, and the bar goes on with that one. */
    fun became(s: ShotFile, said: String?) {
        shot = s
        if (ended) return
        fab.swap(R.drawable.ic_share, "Share")
        actions()
        bar.fill(
            IconKey(app, R.drawable.ic_crop, "Crop and draw", k.main, k.onMain, 64) { edit() },
            plain(R.drawable.ic_delete, "Delete") { remove() },
        )
        home()
        picture.top()
        if (said != null) note(said) else wait(9)
    }

    // Leaving.

    private fun outside() {
        if (android.os.SystemClock.uptimeMillis() < free) return
        when (mode) {
            Mode.IDLE -> close()
            Mode.WORK -> {}
            else -> finish()
        }
    }

    private fun drag() {
        var y = 0f
        var x = 0f
        var vx = 0f
        var on = false
        var time = 0L
        picture.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = e.rawX
                    y = e.rawY
                    vx = 0f
                    on = false
                    v.isPressed = true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x
                    val dy = maxOf(0f, e.rawY - y)
                    if (!on && maxOf(kotlin.math.abs(dx), dy) > dp(10) && mode == Mode.IDLE) on = true
                    if (on) {
                        val dt = maxOf(1L, e.eventTime - time)
                        vx = vx * .4f + (dx - row.translationX) * 1000 / dt * .6f
                        middle.jump(dx)
                        row.translationY = dy
                    }
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    val dx = row.translationX
                    if (!on) {
                        if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                    } else if (row.translationY > dp(40)) close()
                    else if (kotlin.math.abs(dx + vx * .15f) > dp(90)) {
                        ended = true
                        middle.go((if (dx + vx > 0) 1 else -1) * wide * 1.1f, vx) {}
                        body.postDelayed({ end(true) }, 260)
                    } else {
                        middle.go(0f, vx)
                        rise.jump(1 - row.translationY / dpf(170))
                        rise.go(1f)
                    }
                }
            }
            time = e.eventTime
            true
        }
    }

    /** [clean] is false when another screen still needs the copy. */
    fun close(clean: Boolean = true) {
        if (ended) return
        ended = true
        if (mode != Mode.IDLE) Work.slow { Shell.stopScroll() }
        body.removeCallbacks(bye)
        if (!motionAllowed() || !clean) return end(clean)
        bar.open(false)
        val from = row.translationY
        Spring(0f, Spring.Kind.SLOW_LOOK, .02f) { row.translationY = from + it * dpf(190) }
            .go(1f) { end(clean) }
    }

    private fun end(clean: Boolean) {
        delete?.run()
        delete = null
        window?.close()
        window = null
        Shots.gone(this, clean)
    }

    companion object {
        const val WIDE = 56
        const val TALL = 124
    }

    /**
     * The small screenshot, with the corners of the phone's own screen. While the page goes down, it
     * grows with it.
     */
    private class Picture(c: Context, private val art: Bitmap, private val k: BarColors) : View(c) {
        val high = minOf(dp(TALL), dp(4) + dp(WIDE - 4) * art.height / art.width)
        private val round = ScreenLook.corner() * dp(WIDE) / minOf(ScreenLook.size().x, ScreenLook.size().y)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val shape = Path()
        private val parts = ArrayList<Bitmap>()
        private var rest: Bitmap? = null
        private val glide = Spring(0f, Spring.Kind.MOVE, .5f) { invalidate() }
        private val badge = Spring(0f, Spring.Kind.FAST) { invalidate() }
        private val press = Spring(1f, Spring.Kind.FAST) { scaleX = it; scaleY = it }
        private val check = c.getDrawable(R.drawable.ic_check)!!.mutate().apply { setTint(k.onMain) }

        init {
            elevation = dpf(3)
            outlineProvider =
                object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) =
                        o.setRoundRect(0, 0, v.width, v.height, round + dpf(2))
                }
        }

        override fun setPressed(on: Boolean) {
            if (on != isPressed) press.go(if (on) .94f else 1f)
            super.setPressed(on)
        }

        /** The check mark says that a tap is enough to be done. */
        fun ready(on: Boolean) = badge.go(if (on) 1f else 0f)

        fun grow(news: Bitmap?, rest: Bitmap?) {
            news?.let { parts += it }
            if (rest != null) this.rest = rest
            glide.go(maxOf(0f, tall() - (height - dpf(4))))
        }

        fun top() = glide.go(0f)

        private fun tall(): Float {
            val w = width - dpf(4)
            return (parts + listOfNotNull(rest)).sumOf { (it.height * w / it.width).toDouble() }.toFloat()
        }

        override fun onDraw(g: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val e = dpf(2)
            p.color = k.box
            g.drawRoundRect(0f, 0f, w, h, round + e, round + e, p)
            shape.rewind()
            shape.addRoundRect(e, e, w - e, h - e, round, round, Path.Direction.CW)
            g.save()
            g.clipPath(shape)
            p.alpha = 255
            if (parts.isEmpty() && rest == null) {
                val s = (w - 2 * e) / art.width
                g.drawBitmap(art, null, RectF(e, e, w - e, e + art.height * s), p)
            } else {
                var y = e - glide.at
                for (b in parts + listOfNotNull(rest)) {
                    val t = b.height * (w - 2 * e) / b.width
                    if (y < h && y + t > 0) g.drawBitmap(b, null, RectF(e, y, w - e, y + t), p)
                    y += t
                }
            }
            g.restore()
            if (badge.at < .02f) return
            val r = dpf(16) * badge.at
            p.color = k.main
            g.drawCircle(w / 2, h / 2, r, p)
            val i = (dpf(11) * badge.at).toInt()
            check.setBounds((w / 2).toInt() - i, (h / 2).toInt() - i, (w / 2).toInt() + i, (h / 2).toInt() + i)
            check.draw(g)
        }
    }
}
