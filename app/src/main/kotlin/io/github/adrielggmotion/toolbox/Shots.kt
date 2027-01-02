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
import android.graphics.BitmapRegionDecoder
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
import android.os.Build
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
                // Right away, while the app still looks like it does in the picture.
                val bars = if (cfg.flag("bare", false)) Shell.bars() else null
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
                if (bars != null && whole(copy)) bare(copy, s.path, bars)
                if (cfg.flag("alone", !isSamsung))
                    Shell.run("cmd activity broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
                return offer(ShotFile(copy, s.path, null))
            }
            Thread.sleep(200)
        }
    }

    /** The picture without the system's bars takes the place of the one that has them. */
    private fun bare(copy: File, path: String, bars: Bars) {
        val new = File(folder, "bare_${copy.name}")
        try {
            if (
                bars.clean(copy, new) &&
                    ParcelFileDescriptor.open(new, ParcelFileDescriptor.MODE_READ_ONLY).use {
                        Shell.replaceShot(path, it)
                    }
            ) {
                new.renameTo(copy)
                android.media.MediaScannerConnection.scanFile(app, arrayOf(path), null, null)
            }
        } catch (e: Exception) {
            android.util.Log.w(TAG, "the bars stay in the picture", e)
        } finally {
            new.delete()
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
        val art = thumb(s.copy, dp(ShotBar.TALL), dp(ShotBar.TALL * 5 / 2)) ?: return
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

    /** Reads a picture piece by piece. */
    @Suppress("DEPRECATION")
    fun pieces(f: File): BitmapRegionDecoder =
        if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(f.path)
        else BitmapRegionDecoder.newInstance(f.path, false)!!

    /** Only as many pixels as [w] by [h] needs. A very long picture shows its top. */
    fun thumb(f: File, w: Int, h: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return null
        val high = minOf(o.outHeight, o.outWidth * h / w)
        val r = pieces(f)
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
                .use { Shell.scrollShot(it, cfg.int("most", 15), ear, cfg.flag("bare", false)) }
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
 * What shows after a screenshot: a small picture of it, Material's floating toolbar with what to do
 * with it, and a button that goes down the page, one step for each press.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ShotBar(var shot: ShotFile, art: Bitmap, private val stay: Int) {
    private val c = Colors(app)
    private val k = BarColors(c)
    private val wide = minOf(ScreenLook.size().x, dp(420))
    private val picture = Picture(app, art, k, wide - dp(292))
    private val pill = Pill(app, k)
    private val more =
        Fab(app, R.drawable.ic_keyboard_double_arrow_down, "Scroll down", k.button, k.onButton) { down() }
            .apply {
                // It goes on for as long as the finger stays.
                setOnLongClickListener {
                    held = true
                    down()
                    true
                }
                setOnTouchListener { _, e ->
                    if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL)
                        held = false
                    false
                }
            }
    private val row = Dock(app, pill, more, picture)
    private var done: IconKey? = null
    private val body = FrameLayout(app)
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
            // While it looks for the next part, the arrows are a shape that keeps changing.
            more.busy = v == Mode.WORK
            free = android.os.SystemClock.uptimeMillis() + 300
        }

    private var free = 0L
    private var held = false
    private var again = false
    private var enough = false
    private val rise =
        Spring(0f, Spring.Kind.MOVE) {
            picture.translationY = (1 - it) * dpf(170)
            picture.rotation = (1 - it) * -8
        }
    private val fall = Spring(0f, Spring.Kind.MOVE, .5f) { row.translationY = it }
    private val middle = Spring(0f, Spring.Kind.MOVE, .5f) { row.translationX = it }

    init {
        body.clipChildren = false
        body.addView(row, FrameLayout.LayoutParams(-1, -1).apply { bottomMargin = dp(12) })
        body.setOnClickListener { outside() }
        picture.setOnClickListener { if (mode == Mode.IDLE) edit() else finish() }
        picture.contentDescription = "Screenshot. Tap to edit."
        drag()
    }

    fun show() {
        actions()
        row.ready(shot.uri == null)
        rise.jump(0f)
        window = GhostWindow(body, wide, dp(HIGH), dp(UP), ::outside).also { it.show() }
        rise.go(1f)
        body.postDelayed({ if (!ended) row.open(shot.uri == null) }, if (motionAllowed()) 120 else 0)
        wait()
    }

    private fun wait(s: Int = stay) {
        body.removeCallbacks(bye)
        body.postDelayed(bye, s * 1000L)
    }

    private fun plain(icon: Int, label: String, click: () -> Unit) =
        IconKey(app, icon, label, Color.TRANSPARENT, k.ink, 48, KeySize.BAR) { click() }

    /** The one filled key in the toolbar. */
    private fun main(icon: Int, label: String, click: () -> Unit) =
        IconKey(app, icon, label, k.main, k.onMain, 72, KeySize.BAR) { click() }

    private fun actions() {
        mode = Mode.IDLE
        pill.fill(
            plain(R.drawable.ic_share, "Share") {
                Shots.share(app, shot.copy)
                close(clean = false)
            },
            main(R.drawable.ic_crop, "Crop and draw") { edit() },
            plain(R.drawable.ic_delete, "Delete") { remove() },
        )
        // A long one is as long as it gets.
        if (pill.goal > 0f) more.show(shot.uri == null)
    }

    private fun words(s: String) =
        TextView(app).apply {
            text = s
            textSize = 16f
            typeface = Fonts.of(600)
            setTextColor(k.ink)
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = android.view.ViewGroup.LayoutParams(-2, -2)
            maxWidth = wide - dp(28 + 12 + 16 + 72 + 12) - picture.layoutParams.width
            maxLines = 3
            setPadding(dp(14), 0, dp(10), 0)
        }

    private fun edit() {
        body.removeCallbacks(bye)
        val at = IntArray(2)
        picture.getLocationOnScreen(at)
        val e = Picture.EDGE
        val up = ScreenLook.size().y - dp(UP) - dp(HIGH)
        val x = (ScreenLook.size().x - wide) / 2 + at[0]
        delete = null
        // The bar stays until the editor has the picture in the same place.
        Shots.edit(shot, android.graphics.Rect(x + dp(e), up + at[1] + dp(e), x + picture.width - dp(e), up + at[1] + picture.height - dp(e)))
        ended = true
        row.close()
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
        picture.gone(true)
        more.show(false)
        pill.fill(
            words("Deleted"),
            main(R.drawable.ic_undo, "Undo") {
                delete = null
                picture.gone(false)
                actions()
                wait()
            },
        )
        wait(4)
    }

    private fun note(s: String) {
        more.show(false)
        pill.fill(
            words(s),
            main(R.drawable.ic_check, "OK") {
                actions()
                wait()
            },
        )
        wait(8)
    }

    // Going down the page.

    private fun down() {
        when (mode) {
            Mode.IDLE -> {
                if (delete != null || shot.uri != null) return
                body.removeCallbacks(bye)
                mode = Mode.WORK
                enough = false
                // The button is what matters now. The toolbar only keeps the way out.
                more.big(true)
                pill.fill(
                    IconKey(
                            app,
                            R.drawable.ic_check,
                            "Done",
                            Color.TRANSPARENT,
                            k.ink,
                            48,
                            KeySize.BAR,
                            "Done",
                        ) {
                            finish()
                        }
                        .also { done = it }
                )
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
    }

    /** The shell went down one step, or it can't. */
    fun stepped(state: Int, news: Bitmap?, rest: Bitmap?) {
        if (ended || mode == Mode.IDLE) return
        picture.grow(news, rest)
        if (state == ShotShell.END) {
            mode = Mode.END
            if (enough) return finish()
            // Nothing more to scroll, so the check mark is the one to press.
            more.big(false)
            more.paint(Colors.mix(k.picked, k.onPicked, .1f), fade(k.onPicked, .38f))
            done?.say(true)?.paint(k.main, k.onMain)
            return
        }
        mode = Mode.SCROLL
        if (enough) finish() else if (held || again) down()
    }

    /** In the middle of a step, it waits for that one. */
    private fun finish() {
        if (mode == Mode.WORK) enough = true
        if (mode != Mode.SCROLL && mode != Mode.END) return
        mode = Mode.WORK
        again = false
        Work.slow { Shell.stopScroll() }
    }

    private fun home() {
        held = false
        again = false
        done = null
        more.big(false)
        more.paint(k.button, k.onButton)
    }

    fun back(s: String) {
        if (ended) return
        home()
        note(s)
        mode = Mode.IDLE
    }

    /** The long picture is saved, and the bar goes on with that one. */
    fun became(s: ShotFile, said: String?) {
        shot = s
        if (ended) return
        actions()
        home()
        picture.top()
        if (said != null) note(said) else wait(9)
    }

    // Leaving.

    private fun outside() {
        if (android.os.SystemClock.uptimeMillis() < free) return
        when (mode) {
            Mode.IDLE -> close()
            Mode.WORK -> {} // It's the finger that scrolls.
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
                        fall.jump(dy)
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
                        fall.go(0f)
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
        // Back into the button first, and then all of it goes down.
        row.close()
        body.postDelayed(
            {
                val from = row.translationY
                Spring(0f, Spring.Kind.SLOW_LOOK, .02f) { row.translationY = from + it * dpf(190) }
                    .go(1f) { end(clean) }
            },
            110,
        )
    }

    private fun end(clean: Boolean) {
        delete?.run()
        delete = null
        window?.close()
        window = null
        Shots.gone(this, clean)
    }

    companion object {
        /** The finger that scrolls starts right above this. */
        private const val HIGH = 172
        private const val UP = 24

        /** The picture, without the edge around it. */
        const val TALL = 128
    }

    /**
     * The small screenshot, with the corners of the phone's own screen, and the toolbar's color around
     * it. While the page goes down, it moves with it.
     */
    private class Picture(c: Context, private val art: Bitmap, private val k: BarColors, most: Int) : View(c) {
        private val round = ScreenLook.corner() / minOf(ScreenLook.size().x, ScreenLook.size().y)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val shape = Path()
        private val parts = ArrayList<Bitmap>()
        private var rest: Bitmap? = null

        /** How far down it is, in widths, so it stays there when the size changes. */
        private val glide = Spring(0f, Spring.Kind.MOVE, .01f) { invalidate() }
        private var small = 1f
        private val press = Spring(1f, Spring.Kind.FAST) { size(it * small) }
        private val away =
            Spring(0f, Spring.Kind.FAST) {
                small = 1 - .14f * it
                alpha = (1 - .55f * it).coerceIn(0f, 1f)
                size(press.at * small)
            }

        init {
            val high = art.height / art.width.toFloat()
            val w = minOf(dpf(TALL) / high, most - dpf(2 * EDGE), dpf(120))
            layoutParams =
                FrameLayout.LayoutParams((w + dpf(2 * EDGE)).toInt(), (minOf(w * high, dpf(TALL)) + dpf(2 * EDGE)).toInt())
            outlineProvider =
                object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) =
                        o.setRoundRect(0, 0, v.width, v.height, corner() + dpf(EDGE))
                }
            elevation = dpf(3)
        }

        private fun corner() = round * minOf(width, height) - dpf(EDGE) * round

        private fun size(t: Float) {
            scaleX = t
            scaleY = t
        }

        override fun setPressed(on: Boolean) {
            if (on != isPressed) press.go(if (on) .93f else 1f)
            super.setPressed(on)
        }

        fun gone(on: Boolean) = away.go(if (on) 1f else 0f)

        fun grow(news: Bitmap?, rest: Bitmap?) {
            news?.let { parts += it }
            if (rest != null) this.rest = rest
            val tall = all().sumOf { it.height / it.width.toDouble() }.toFloat()
            val shown = (height - dpf(2 * EDGE)) / (width - dpf(2 * EDGE))
            glide.go(maxOf(0f, tall - shown))
            press.go(1f, 1.2f)
        }

        fun top() = glide.go(0f)

        private fun all() = parts + listOfNotNull(rest)

        override fun onDraw(g: Canvas) {
            val e = dpf(EDGE)
            val r = corner()
            p.style = Paint.Style.FILL
            p.color = k.box
            g.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r + e, r + e, p)
            val w = width - 2 * e
            val h = height - 2 * e
            shape.rewind()
            shape.addRoundRect(e, e, e + w, e + h, r, r, Path.Direction.CW)
            g.save()
            g.clipPath(shape)
            p.alpha = 255
            var y = -glide.at * w
            for (b in all().ifEmpty { listOf(art) }) {
                val t = b.height * w / b.width
                if (y < h && y + t > 0) g.drawBitmap(b, null, RectF(e, e + y, e + w, e + y + t), p)
                y += t
            }
            g.restore()
        }

        companion object {
            const val EDGE = 6
        }
    }
}
