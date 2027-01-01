package io.github.adrielggmotion.toolbox

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

const val TAG = "AndroidToolbox"

lateinit var app: App
    private set

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        app = this
        Shell.init()
        Work.io {
            Ledger.dropStale()
            Countdown.afterCrash()
            Held.resume()
        }
    }

    override fun onConfigurationChanged(new: Configuration) {
        super.onConfigurationChanged(new)
        BlackWhite.lift()
    }

    /** The app went out of sight. What can be made again doesn't have to wait in memory. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) Apps.forgetIcons()
    }
}

/** Outcome of a change. [msg] is written for people: it is shown as is. */
class Res(val ok: Boolean, val msg: String? = null) {
    inline fun then(next: () -> Res): Res = if (ok) next() else this

    companion object {
        val OK = Res(true)

        fun fail(msg: String) = Res(false, msg)
    }
}

object Work {
    val main = Handler(Looper.getMainLooper())

    /** One thread on purpose: changes to the phone happen in the order they were asked for. */
    private val io: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor {
        Thread(it, "toolbox-io")
    }

    /** For slow reads (app lists, dumps) that must not hold back a switch. */
    private val slow =
        Executors.newFixedThreadPool(2) { Thread(it, "toolbox-slow").apply { isDaemon = true } }

    fun io(block: () -> Unit) = io.execute { guard(block) }

    fun slow(block: () -> Unit) = slow.execute { guard(block) }

    fun ui(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    fun <T> load(read: () -> T, show: (T) -> Unit) = slow {
        val value = read()
        // A page that trips over a strange list says so. It doesn't take the app down.
        ui { guard { show(value) } }
    }

    /**
     * The files of other apps stay open until the next clean up of memory, and the heap here is so
     * small that Android sees no reason for one. After reading names and icons, ask for it.
     */
    fun tidySoon() {
        main.removeCallbacks(tidy)
        main.postDelayed(tidy, 1200)
    }

    private val tidy = Runnable { slow { Runtime.getRuntime().gc() } }

    private fun guard(block: () -> Unit) =
        try {
            block()
        } catch (e: Throwable) {
            Log.e(TAG, "background work failed", e)
            Trouble.note("app", "${e.javaClass.simpleName} ${e.message ?: ""}")
            ui {
                Bus.say("That didn't work on this phone. Filter check has a report that says why.")
            }
        }
}

/** Runs only the newest job for a key, so dragging a slider can't pile up work. */
class Latest {
    @Volatile private var pending: (() -> Unit)? = null

    fun post(job: () -> Unit) {
        val idle =
            synchronized(this) {
                val was = pending
                pending = job
                was == null
            }
        if (idle)
            Work.io {
                val next =
                    synchronized(this) {
                        val n = pending
                        pending = null
                        n
                    }
                next?.invoke()
            }
    }
}

/** Tells open screens that something changed, or shows a line of text. */
object Bus {
    private val watchers = CopyOnWriteArrayList<() -> Unit>()
    var speaker: ((String) -> Unit)? = null

    fun watch(w: () -> Unit) {
        watchers.add(w)
    }

    fun unwatch(w: () -> Unit) {
        watchers.remove(w)
    }

    fun changed() = Work.ui {
        watchers.forEach { it() }
        Tiles.refresh()
        Rescue.sync()
    }

    /** Only the screens. Nothing was turned on or off. */
    fun redraw() = Work.ui { watchers.forEach { it() } }

    fun say(text: String) = Work.ui {
        val s = speaker
        if (s != null) s(text)
        else android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_LONG).show()
    }

    fun report(r: Res) {
        if (r.msg != null) say(r.msg)
    }
}

/** Saved options of one tool. Modes copy these as plain strings. */
class Cfg(name: String) {
    val prefs: SharedPreferences = app.getSharedPreferences("tool_$name", Context.MODE_PRIVATE)

    fun str(key: String, def: String): String = prefs.getString(key, null) ?: def

    fun int(key: String, def: Int): Int = prefs.getString(key, null)?.toIntOrNull() ?: def

    fun flag(key: String, def: Boolean): Boolean =
        prefs.getString(key, null)?.toBooleanStrictOrNull() ?: def

    fun set(key: String, value: Any) = prefs.edit().putString(key, value.toString()).apply()

    fun snapshot(): Map<String, String> = prefs.all.mapValues { it.value.toString() }

    fun load(map: Map<String, String>) {
        val e = prefs.edit()
        map.forEach { (k, v) -> e.putString(k, v) }
        e.apply()
    }
}

val home: SharedPreferences by lazy { app.getSharedPreferences("home", Context.MODE_PRIVATE) }

val isSamsung: Boolean
    get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

fun bootCount(): Int = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)

/** Wraps a value for `sh`. */
fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

fun Float.trim(): String = if (this == toInt().toFloat()) toInt().toString() else toString().take(4)

/** The version of this build, as Android has it. */
object BuildInfo {
    private val info by lazy { app.packageManager.getPackageInfo(app.packageName, 0) }
    val NAME: String by lazy { info.versionName ?: "?" }
    val CODE: Int by lazy { info.longVersionCode.toInt() }
}

/** The pages on the web that the app can open. */
object Links {
    const val PROFILE = "https://github.com/adrielGGmotion"
    const val SPONSORS = "https://github.com/sponsors/adrielGGmotion"
    const val SOURCE = "https://github.com/adrielGGmotion/android-toolbox"
    const val SHIZUKU = "https://shizuku.rikka.app"
}
