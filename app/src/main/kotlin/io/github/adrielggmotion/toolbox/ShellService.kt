package io.github.adrielggmotion.toolbox

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.Parcel
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku with the rights of `adb shell`. Shizuku creates it by name, only for this
 * app. It holds no logic of its own: it runs a command, or keeps the screen effects alive.
 */
class ShellService() : Binder() {
    @Suppress("unused") constructor(context: Context) : this()

    private val engine = lazy {
        // The other ways end with this process, but what root changed would stay.
        Runtime.getRuntime().addShutdownHook(Thread { stopScreen() })
        ScreenEngine()
    }
    private val screen by engine

    private fun stopScreen() {
        if (engine.isInitialized()) screen.stop()
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        try {
            answer(code, data, reply, flags)
        } finally {
            tidySoon(code == SCREEN || code == CHECK || code == SCROLL)
        }

    private fun answer(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        when (code) {
            DESTROY -> exitProcess(0)
            EXEC -> {
                val r = exec(data.readString()!!, data.readInt())
                reply?.writeNoException()
                reply?.writeInt(r.first)
                reply?.writeByteArray(r.second)
                reply?.writeByteArray(r.third)
            }
            SCREEN -> {
                val state = data.readBundle(javaClass.classLoader) ?: Bundle()
                val answer =
                    try {
                        screen.apply(state)
                    } catch (e: Throwable) {
                        Bundle().apply {
                            putStringArrayList(ScreenEngine.LOG, arrayListOf("engine: $e"))
                        }
                    }
                reply?.writeNoException()
                reply?.writeBundle(answer)
            }
            CHECK -> {
                val report =
                    try {
                        screen.check(data.readInt() == 1)
                    } catch (e: Throwable) {
                        "check=stopped $e"
                    }
                reply?.writeNoException()
                reply?.writeString(report)
            }
            WIFI -> {
                val all =
                    try {
                        savedWifi()
                    } catch (e: Throwable) {
                        android.util.Log.w("AndroidToolbox", "no wifi list", e)
                        null
                    }
                reply?.writeNoException()
                reply?.writeStringList(all)
            }
            WATCH -> {
                val ok =
                    try {
                        apps.watch(data.readStrongBinder())
                        true
                    } catch (e: Throwable) {
                        android.util.Log.w("AndroidToolbox", "can't watch apps", e)
                        false
                    }
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
            }
            SHOT -> {
                val s =
                    try {
                        ShotShell.newest(data.readLong())
                    } catch (e: Exception) {
                        android.util.Log.w("AndroidToolbox", "can't look for screenshots", e)
                        null
                    }
                reply?.writeNoException()
                reply?.writeString(s?.path)
                if (s != null) {
                    reply?.writeLong(s.time)
                    s.file.use { reply?.writeFileDescriptor(it.fileDescriptor) }
                }
            }
            UNSHOT -> {
                val ok = ShotShell.delete(data.readString()!!)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
            }
            BARS -> {
                val b =
                    try {
                        BarShell.look()
                    } catch (e: Exception) {
                        android.util.Log.w("AndroidToolbox", "can't find the bars", e)
                        null
                    }
                reply?.writeNoException()
                reply?.writeInt(if (b != null) 1 else 0)
                if (b != null && reply != null) b.write(reply)
            }
            RESHOT -> {
                val ok =
                    data.readFileDescriptor().use { ShotShell.replace(data.readString()!!, it) }
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
            }
            SCROLL -> {
                val said =
                    try {
                        data.readFileDescriptor().use {
                            "1" +
                                ShotShell.scroll(
                                    it,
                                    data.readInt(),
                                    data.readStrongBinder(),
                                    data.readInt() == 1,
                                )
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("AndroidToolbox", "can't scroll", e)
                        "0" + ((e as? Refused)?.said ?: "This phone can't do it: $e")
                    }
                reply?.writeNoException()
                reply?.writeString(said)
            }
            MORE -> {
                ShotShell.more()
                reply?.writeNoException()
            }
            STOP -> {
                ShotShell.stop()
                reply?.writeNoException()
            }
            GHOST -> {
                val ok =
                    try {
                        val s = android.view.SurfaceControl.CREATOR.createFromParcel(data)
                        val t = android.view.SurfaceControl.Transaction()
                        t.javaClass
                            .getMethod(
                                "setSkipScreenshot",
                                android.view.SurfaceControl::class.java,
                                Boolean::class.java,
                            )
                            .invoke(t, s, true)
                        t.apply()
                        true
                    } catch (e: Throwable) {
                        android.util.Log.w("AndroidToolbox", "can't leave a window out", e)
                        false
                    }
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
            }
            FINGER -> {
                val said =
                    try {
                        fingers.set(data.readInt() == 1, data.readInt() == 1)
                    } catch (e: Throwable) {
                        "$e"
                    }
                reply?.writeNoException()
                reply?.writeInt(fingers.seen)
                reply?.writeString(said)
            }
            else -> return super.onTransact(code, data, reply, flags)
        }
        return true
    }

    /**
     * Android tells apps when to clean up, but not this process: it isn't one. So it does that by
     * itself once it has been quiet for a moment. Pictures and reports of the screen can be many
     * megabytes.
     */
    @Volatile private var tidied = 0L
    private val waiting = java.util.concurrent.atomic.AtomicBoolean()

    private fun tidySoon(big: Boolean) {
        if (!waiting.compareAndSet(false, true)) return
        thread(isDaemon = true, name = "tidy") {
            // Right after screen work, or once a minute at most when it only runs commands.
            Thread.sleep(
                if (big) 3000L else maxOf(3000L, 60_000 - (System.nanoTime() - tidied) / 1_000_000)
            )
            waiting.set(false)
            tidied = System.nanoTime()
            Runtime.getRuntime().gc()
        }
    }

    private val fingers by lazy { FingerWatch { screen.reading(it) } }
    private val apps by lazy { FrontWatch() }

    /** Name, kind, password and hidden or not, one after the other. */
    @android.annotation.SuppressLint("PrivateApi")
    private fun savedWifi(): List<String> {
        val service =
            Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, "wifi")
        val wifi =
            Class.forName("android.net.wifi.IWifiManager\$Stub")
                .getMethod("asInterface", android.os.IBinder::class.java)
                .invoke(null, service)!!
        val ask =
            wifi.javaClass.methods
                .filter { it.name == "getPrivilegedConfiguredNetworks" }
                .maxBy { it.parameterCount }
        var strings = 0
        val args =
            ask.parameterTypes
                .map { t ->
                    when (t) {
                        String::class.java -> if (strings++ == 0) "com.android.shell" else null
                        Bundle::class.java ->
                            Bundle().apply {
                                putParcelable(
                                    "EXTRA_PARAM_KEY_ATTRIBUTION_SOURCE",
                                    android.content.AttributionSource.Builder(
                                            android.os.Process.myUid()
                                        )
                                        .setPackageName("com.android.shell")
                                        .build(),
                                )
                            }
                        else -> null
                    }
                }
                .toTypedArray()
        val slice = ask.invoke(wifi, *args) ?: return emptyList()
        @Suppress("UNCHECKED_CAST", "DEPRECATION")
        val list =
            slice.javaClass.getMethod("getList").invoke(slice)
                as List<android.net.wifi.WifiConfiguration>
        @Suppress("DEPRECATION")
        return list
            .groupBy { it.SSID to it.preSharedKey }
            .flatMap { (_, same) ->
                val w = same[0]
                val kinds =
                    same
                        .map { x ->
                            when {
                                x.allowedKeyManagement.get(8) -> "WPA3"
                                x.allowedKeyManagement.get(1) || x.allowedKeyManagement.get(4) ->
                                    "WPA2"
                                x.allowedKeyManagement.get(2) || x.allowedKeyManagement.get(3) ->
                                    "Work or school login"
                                x.wepKeys.any { !it.isNullOrEmpty() } -> "WEP"
                                else -> "Open"
                            }
                        }
                        .distinct()
                        .sorted()
                        .joinToString(" and ")
                fun bare(s: String?) = s.orEmpty().removeSurrounding("\"")
                listOf(
                    bare(w.SSID),
                    kinds,
                    bare(w.preSharedKey ?: w.wepKeys.firstOrNull { !it.isNullOrEmpty() }),
                    w.hiddenSSID.toString(),
                )
            }
    }

    private fun exec(cmd: String, timeoutMs: Int): Triple<Int, ByteArray, ByteArray> {
        val p = ProcessBuilder("sh", "-c", cmd).start()
        p.outputStream.close()
        val out = java.io.ByteArrayOutputStream()
        val err = java.io.ByteArrayOutputStream()
        val a = thread { p.inputStream.readInto(out, MAX_OUT) }
        val b = thread { p.errorStream.readInto(err, MAX_ERR) }
        val done = p.waitFor(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        if (!done) p.destroyForcibly()
        a.join(500)
        b.join(500)
        return Triple(
            if (done) p.exitValue() else 124,
            out.toByteArray(),
            if (done) err.toByteArray()
            else err.toByteArray() + "Took too long, stopped.".toByteArray(),
        )
    }

    private fun InputStream.readInto(keep: java.io.ByteArrayOutputStream, max: Int) {
        val buf = ByteArray(8192)
        try {
            while (true) {
                val n = read(buf)
                if (n < 0) break
                if (keep.size() < max) keep.write(buf, 0, minOf(n, max - keep.size()))
            }
        } catch (_: java.io.IOException) {
            // The process was stopped: what was read so far is still good.
        }
    }

    companion object {
        const val EXEC = 1
        const val SCREEN = 2
        const val CHECK = 3
        const val WIFI = 4
        const val WATCH = 5
        const val GHOST = 6
        const val FINGER = 7
        const val SHOT = 8
        const val UNSHOT = 9
        const val SCROLL = 10
        const val STOP = 11
        const val MORE = 12
        const val BARS = 13
        const val RESHOT = 14
        const val DESTROY = 16777115 // Fixed by Shizuku.
        private const val MAX_OUT = 700_000 // One binder call carries about 1 MB.
        private const val MAX_ERR = 40_000
    }
}

/**
 * Tells the app when another app comes to the front. Android calls, so nothing has to keep looking.
 */
@android.annotation.SuppressLint("PrivateApi")
private class FrontWatch {
    private val manager: Any =
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
    private var last = ""
    private var tell: android.os.IBinder? = null
    private val hand =
        android.os.Handler(android.os.HandlerThread("front").apply { start() }.looper)
    private val look = Runnable { look() }
    private val soon = Runnable { look() }

    /** Any call means that something moved. Which one doesn't matter. */
    private val ear =
        object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                // Now, for the app lock, and once more when things have settled.
                if (!hand.hasCallbacks(soon)) hand.post(soon)
                hand.removeCallbacks(look)
                hand.postDelayed(look, 120)
                return true
            }
        }
    private var listening = false

    fun watch(to: android.os.IBinder?) {
        tell = to
        last = ""
        if (to != null && !listening) {
            val type = Class.forName("android.app.ITaskStackListener")
            val fake =
                java.lang.reflect.Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, m, _
                    ->
                    if (m.name == "asBinder") ear else null
                }
            manager.javaClass.getMethod("registerTaskStackListener", type).invoke(manager, fake)
            listening = true
        }
        hand.post(look)
    }

    private fun front(): String? =
        try {
            val task =
                manager.javaClass.getMethod("getFocusedRootTaskInfo").invoke(manager)
                    as android.app.TaskInfo?
            // A permission question sits inside the app's own task, so the app under it is the one
            // that counts.
            val top = task?.topActivity?.packageName
            if (top != null && Passing.has(top)) task.baseActivity?.packageName ?: top else top
        } catch (_: ReflectiveOperationException) {
            val dump =
                ProcessBuilder("sh", "-c", "dumpsys activity activities | grep -m1 ResumedActivity")
                    .start()
                    .inputStream
                    .bufferedReader()
                    .readText()
            Regex(" ([\\w.]+)/").find(dump)?.groupValues?.get(1)
        }

    private fun look() {
        val to = tell ?: return
        val now = front() ?: return
        if (now == last) return
        last = now
        val p = Parcel.obtain()
        try {
            p.writeString(now)
            to.transact(1, p, null, android.os.IBinder.FLAG_ONEWAY)
        } catch (_: android.os.RemoteException) {
            tell = null
        } finally {
            p.recycle()
        }
    }
}
