package io.github.adrielggmotion.toolbox

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import rikka.shizuku.Shizuku

/** What a shell command printed. */
class Out(val code: Int, val out: String, val err: String) {
    val ok
        get() = code == 0

    val text
        get() = (out + "\n" + err).trim()

    /** Many `cmd` tools report failure in words and still exit with 0. */
    val refused: Boolean
        get() =
            !ok ||
                Regex(
                        "Exception|^Error|^Failed |Permission Denial|not permitted|Failure|Unknown command|not of game type|Can't find service",
                        RegexOption.MULTILINE,
                    )
                    .containsMatchIn(text)

    val reason: String
        get() =
            text
                .lineSequence()
                .map { it.trim() }
                .firstOrNull {
                    it.isNotEmpty() && !it.startsWith("at ") && !it.startsWith("Exception occurred")
                }
                ?.replace(Regex("^[\\w.$]+(Exception|Error): "), "")
                ?.removePrefix("Error: ")
                ?.take(160) ?: "no answer (code $code)"
}

/** The app's side of Shizuku: knows if it's there, and runs commands through [ShellService]. */
object Shell {
    enum class State {
        MISSING,
        STOPPED,
        DENIED,
        READY,
    }

    private const val MANAGER = "moe.shizuku.privileged.api"
    private const val ASK = 7

    @Volatile private var service: IBinder? = null
    @Volatile private var closing = false
    private val lock = ReentrantLock()
    private val arrived = lock.newCondition()

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(app.packageName, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .version(BuildInfo.CODE)
    }

    private val conn =
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) =
                lock.withLock {
                    service = binder?.takeIf { it.pingBinder() }
                    arrived.signalAll()
                }

            override fun onServiceDisconnected(name: ComponentName?) {
                lock.withLock {
                    service = null
                    arrived.signalAll()
                }
                // The screen effects lived in that process, so put them back if it only restarted.
                // When it was sent to rest, that would wake it right up again.
                if (closing) closing = false else Work.io { Held.resume() }
            }
        }

    fun init() {
        Shizuku.addBinderReceivedListenerSticky {
            Bus.changed()
            if (state == State.READY)
                Work.io {
                    Countdown.afterCrash()
                    Held.resume()
                    Rescue.sync()
                    BlackWhite.lift()
                }
        }
        Shizuku.addBinderDeadListener {
            lock.withLock { service = null }
            if (AppLock.isOn()) AppLock.asleep(true)
            Bus.changed()
        }
        Shizuku.addRequestPermissionResultListener { _, result ->
            Bus.changed()
            if (result == PackageManager.PERMISSION_GRANTED) Work.io { Held.resume() }
        }
    }

    val state: State
        get() =
            try {
                when {
                    Shizuku.pingBinder() ->
                        if (Shizuku.isPreV11()) State.STOPPED
                        else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED)
                            State.READY
                        else State.DENIED
                    installed() -> State.STOPPED
                    else -> State.MISSING
                }
            } catch (e: Exception) {
                State.STOPPED
            }

    /** True while the helper process is up. */
    val bound
        get() = service != null

    val ready
        get() = state == State.READY

    private fun installed() =
        try {
            app.packageManager.getPackageInfo(MANAGER, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }

    fun askPermission() {
        try {
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                Bus.say(
                    "Shizuku remembers a no. Open Shizuku, then Authorized apps, and turn Android Toolbox on."
                )
                openManager()
            } else Shizuku.requestPermission(ASK)
        } catch (e: Exception) {
            Bus.say("Shizuku isn't answering. Start it first.")
        }
    }

    fun openManager(): Boolean {
        val i = app.packageManager.getLaunchIntentForPackage(MANAGER) ?: return false
        app.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    /** Blocks until the service is up. Never call this on the main thread. */
    private fun binder(): IBinder? {
        lock.withLock { service?.let { if (it.pingBinder()) return it else service = null } }
        if (!ready) return null
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        return lock.withLock {
            // A helper that is just closing can take the new connection down with it, so ask again.
            while (service == null && ready && System.nanoTime() < end) {
                Work.ui {
                    try {
                        if (service == null) {
                            closing = false
                            Shizuku.bindUserService(args, conn)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "bind failed", e)
                    }
                }
                arrived.await(1500, TimeUnit.MILLISECONDS)
            }
            service
        }
    }

    /** The helper goes away after a minute without work, unless a screen effect lives in it. */
    private val busy = java.util.concurrent.atomic.AtomicInteger()
    private val idle = Runnable { rest() }

    private fun rest() {
        if (busy.get() > 0) Work.main.postDelayed(idle, 60_000)
        else if (!FrontApp.active && Held.all().none { it in ScreenLook.ids }) close()
    }

    private inline fun <T> call(code: Int, fill: (Parcel) -> Unit, read: (Parcel) -> T): T? {
        busy.incrementAndGet()
        val b =
            binder()
                ?: run {
                    busy.decrementAndGet()
                    return null
                }
        Work.main.removeCallbacks(idle)
        Work.main.postDelayed(idle, 60_000)
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            fill(data)
            b.transact(code, data, reply, 0)
            reply.readException()
            read(reply)
        } catch (e: Exception) {
            Log.w(TAG, "shell call $code failed", e)
            null
        } finally {
            busy.decrementAndGet()
            data.recycle()
            reply.recycle()
        }
    }

    /**
     * Only the test build sets this: it answers in the phone's place, with lists from other phones.
     */
    var stand: ((String) -> String?)? = null

    fun run(cmd: String, timeoutMs: Int = 20_000): Out {
        stand?.invoke(cmd)?.let {
            return Out(0, it, "")
        }
        val out =
            call(
                ShellService.EXEC,
                {
                    it.writeString(cmd)
                    it.writeInt(timeoutMs)
                },
            ) {
                Out(it.readInt(), String(it.createByteArray()!!), String(it.createByteArray()!!))
            }
        return out ?: Out(-1, "", if (ready) "Shizuku didn't answer" else needText())
    }

    /**
     * Sends the wanted screen effects. The answer says what worked and how, null means no answer.
     */
    fun screen(state: Bundle): Bundle? =
        call(ShellService.SCREEN, { it.writeBundle(state) }) { it.readBundle(null) }

    /** Tries every way to change the screen, one after the other. Takes about ten seconds. */
    fun checkScreen(root: Boolean): String? =
        call(ShellService.CHECK, { it.writeInt(if (root) 1 else 0) }) { it.readString() }

    fun wifi(): List<SavedWifi>? =
        call(ShellService.WIFI, {}) { r ->
            r.createStringArrayList()?.chunked(4)?.map {
                SavedWifi(it[0], it[1], it[2], it[3] == "true")
            }
        }

    /** [to] hears the name of every app that comes to the front. Null stops it. */
    fun watchFront(to: IBinder?): Boolean =
        call(ShellService.WATCH, { it.writeStrongBinder(to) }) { it.readInt() == 1 } ?: false

    /** The newest screenshot, if it was taken after [time]. The phone's gallery isn't read. */
    fun shot(time: Long): NewShot? =
        call(ShellService.SHOT, { it.writeLong(time) }) { r ->
            r.readString()?.let { NewShot(it, r.readLong(), r.readFileDescriptor()) }
        }

    fun deleteShot(path: String): Boolean =
        call(ShellService.UNSHOT, { it.writeString(path) }) { it.readInt() == 1 } ?: false

    /** The bars of the system and what is behind them, as it is right now. */
    fun bars(): Bars? =
        call(ShellService.BARS, {}) { if (it.readInt() == 1) Bars.read(it) else null }

    /** Puts what [from] holds into the screenshot at [path]. */
    fun replaceShot(path: String, from: android.os.ParcelFileDescriptor): Boolean =
        call(
            ShellService.RESHOT,
            {
                it.writeFileDescriptor(from.fileDescriptor)
                it.writeString(path)
            },
        ) {
            it.readInt() == 1
        } ?: false

    /**
     * Scrolls and joins. Takes as long as the page is. [bare] leaves the bars of the system out.
     */
    fun scrollShot(
        to: android.os.ParcelFileDescriptor,
        most: Int,
        tell: IBinder,
        bare: Boolean,
    ): Res {
        val said =
            call(
                ShellService.SCROLL,
                {
                    it.writeFileDescriptor(to.fileDescriptor)
                    it.writeInt(most)
                    it.writeStrongBinder(tell)
                    it.writeInt(if (bare) 1 else 0)
                },
            ) {
                it.readString()
            } ?: return Res.fail("Shizuku didn't answer. Try again.")
        return Res(said[0] == '1', said.drop(1).ifEmpty { null })
    }

    /** One step further down. */
    fun moreScroll() {
        call(ShellService.MORE, {}) {}
    }

    fun stopScroll() {
        call(ShellService.STOP, {}) {}
    }

    /** Leaves one surface of this app out of screenshots and recordings. */
    fun ghost(s: android.view.SurfaceControl): Boolean =
        call(ShellService.GHOST, { s.writeToParcel(it, 0) }) { it.readInt() == 1 } ?: false

    /**
     * Watches for fingerprint questions, and knows about the lock screen. How many questions it
     * saw, and what the screen said.
     */
    fun finger(watch: Boolean, locked: Boolean): Pair<Int, String>? =
        call(
            ShellService.FINGER,
            {
                it.writeInt(if (watch) 1 else 0)
                it.writeInt(if (locked) 1 else 0)
            },
        ) {
            it.readInt() to it.readString().orEmpty()
        }

    /** 0 when Shizuku was started with root, 2000 when it came from adb. */
    val uid: Int
        get() =
            try {
                Shizuku.getUid()
            } catch (_: Exception) {
                -1
            }

    /** Ends the helper process. The system then drops every screen effect by itself. */
    fun close() {
        lock.withLock {
            if (service == null) return
            service = null
            closing = true
        }
        Work.ui {
            try {
                Shizuku.unbindUserService(args, conn, true)
            } catch (e: Exception) {
                Log.w(TAG, "unbind failed", e)
            }
        }
    }

    fun needText() =
        when (state) {
            State.MISSING -> "This needs Shizuku, and it isn't installed."
            State.STOPPED -> "This needs Shizuku. It's installed but not running."
            State.DENIED -> "Shizuku is running, but Android Toolbox isn't allowed to use it yet."
            State.READY -> "Shizuku didn't answer. Try again."
        }
}
