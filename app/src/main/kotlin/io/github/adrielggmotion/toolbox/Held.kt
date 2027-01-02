package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Tools that only work while this app is alive: screen effects, overlays, keep awake, noise. While
 * at least one is on, [HoldService] keeps the process up with one quiet notification. When none is
 * on, nothing of the app runs.
 */
object Held {
    private const val KEY = "held"
    private const val BOOT = "held_boot"

    @Volatile private var wanted: Set<String> = emptySet()
    private var loaded = false

    fun isOn(id: String): Boolean {
        load()
        return id in wanted
    }

    fun all(): Set<String> {
        load()
        return wanted
    }

    @Synchronized
    private fun load() {
        if (loaded) return
        loaded = true
        val sameBoot = home.getInt(BOOT, -1) == bootCount()
        val all = home.getStringSet(KEY, null)?.toSet() ?: emptySet()
        wanted =
            if (sameBoot || home.getBoolean("after_restart", false)) all - momentary
            else all.intersect(firm)
    }

    /** These belong to the moment they were turned on in, so they never come back by themselves. */
    private val momentary = setOf("doze", "torch", "noise", "metro", "tapper", "sleep")

    /**
     * Only its own page turns this off. Nothing else here may, and it comes back after a restart.
     */
    val firm = setOf("lock")

    private fun store(ids: Set<String>) {
        wanted = ids
        home.edit().putStringSet(KEY, ids).putInt(BOOT, bootCount()).apply()
    }

    /** Runs on the io thread. */
    fun turn(id: String, on: Boolean): Res {
        load()
        val before = wanted
        store(if (on) before + id else before - id)
        val r = apply(id)
        if (!r.ok && on) {
            store(before)
            apply(null)
        }
        HoldService.sync()
        return r
    }

    /** Options of a tool that is on have changed. */
    fun refresh(id: String): Res = if (isOn(id)) apply(id) else Res.OK

    /** Puts effects back after the process or Shizuku was restarted. */
    fun resume() {
        load()
        // The volume buttons had to stop this app. What was on goes to the outlet, off, and nothing
        // starts by itself.
        if (Rescue.forced()) {
            Outlet.cut(emptyList())
            Bus.say("The volume buttons turned everything off")
        }
        Outlet.retry()
        // It doesn't come back after a restart, and then its screen timeout has to go too.
        if (!isOn("awake")) Ledger.restoreTool("awake")
        if (wanted.isEmpty()) return
        apply(null)
        HoldService.sync()
        Bus.changed()
    }

    /** Several at once, so the screen doesn't step through every color on the way back. */
    fun drop(ids: Set<String>) {
        load()
        if (wanted.none { it in ids }) return
        store(wanted - (ids - firm))
        apply(null)
        HoldService.sync()
    }

    fun clear() {
        store(wanted.intersect(firm))
        apply(null)
        HoldService.sync()
        if (wanted.isEmpty()) Shell.close()
    }

    private fun apply(changed: String?): Res {
        var r = Res.OK
        // One tool that can't work right now must not keep the others from coming back.
        fun part(ids: Set<String>, set: () -> Res) {
            if (changed == null || changed in ids) set().let { if (!it.ok) r = it }
        }
        part(ScreenLook.ids) { ScreenLook.apply(changed) }
        part(setOf("rules")) { Rules.set(isOn("rules")) }
        part(setOf("lock")) { AppLock.set(isOn("lock")) }
        part(setOf("float")) { FloatButton.set(isOn("float")) }
        part(setOf(Shots.ID)) { Shots.set(isOn(Shots.ID)) }
        part(setOf("sleep")) {
            if (changed != null || !isOn("sleep")) SleepTimer.set(isOn("sleep"))
            Res.OK
        }
        part(setOf("breaks")) { Breaks.set(isOn("breaks")) }
        part(setOf("neck")) { Neck.set(isOn("neck")) }
        part(setOf("bell")) {
            ChargeBell.set(isOn("bell"))
            Res.OK
        }
        part(setOf("metro")) {
            Metronome.set(isOn("metro"))
            Res.OK
        }
        part(setOf("eq")) { Equal.set(isOn("eq")) }
        part(setOf("place")) { FakePlace.set(isOn("place")) }
        part(setOf("tapper")) { Tapper.set(isOn("tapper")) }
        part(setOf("guide")) { Guide.set(isOn("guide")) }
        part(setOf("awake")) { Awake.set(isOn("awake")) }
        part(setOf("rotate")) { Rotation.set(isOn("rotate")) }
        part(setOf("meter")) { Meter.set(isOn("meter")) }
        part(setOf("shield")) { Shield.set(isOn("shield")) }
        part(setOf("noise")) {
            Noise.set(isOn("noise"))
            Res.OK
        }
        part(setOf("doze")) { DeepSleep.set(isOn("doze")) }
        part(setOf("torch")) { TorchLight.set(isOn("torch")) }
        return r
    }
}

class HoldService : Service() {
    private var landscape = false

    private val screenOn =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    // Moving the dots here costs nothing: the phone is waking up anyway.
                    Intent.ACTION_SCREEN_ON -> {
                        if (Held.isOn("dots") && Cfg("dots").flag("shift", true))
                            Work.io {
                                val c2 = Cfg("dots")
                                c2.set("phase", (c2.int("phase", 0) + 1) % 4)
                                Held.refresh("dots")
                            }
                        if (Held.isOn("doze"))
                            Work.io {
                                Held.turn("doze", false)
                                Bus.changed()
                            }
                        Meter.pause(false)
                        Breaks.screen(true)
                        Neck.screen(true)
                        Finger.locked()
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        Meter.pause(true)
                        Breaks.screen(false)
                        Neck.screen(false)
                        Finger.locked()
                    }
                    Intent.ACTION_USER_PRESENT -> Finger.locked()
                    Intent.ACTION_POWER_DISCONNECTED ->
                        if (Held.isOn("awake") && Cfg("awake").flag("plug", false))
                            Work.io {
                                Held.turn("awake", false)
                                Bus.changed()
                            }
                }
            }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        alive = this
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        registerReceiver(
            screenOn,
            IntentFilter(Intent.ACTION_SCREEN_ON).apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            },
        )
        registerReceiver(Rescue.volume, IntentFilter("android.media.VOLUME_CHANGED_ACTION"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == UNPLUG) {
            Work.io {
                Plugs.unplugAll().let(Bus::report)
                Bus.changed()
            }
        }
        show()
        if (Held.all().isEmpty()) stopSelf()
        return START_STICKY
    }

    private fun show() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Tools that are on", NotificationManager.IMPORTANCE_LOW)
                .apply {
                    description =
                        "Shown while a filter or overlay is on, with a button to turn everything off"
                    setShowBadge(false)
                }
        )
        val names = Held.all().mapNotNull { id -> Plugs.of(id)?.tool?.name }
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val off =
            PendingIntent.getService(
                this,
                1,
                Intent(this, HoldService::class.java).setAction(UNPLUG),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val n =
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_socket)
                .setContentTitle(if (names.isEmpty()) "Turning off" else names.joinToString(", "))
                .setContentText(
                    if (names.size == 1) "Plugged in" else "${names.size} tools plugged in"
                )
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(Notification.Action.Builder(null, "Unplug all", off).build())
                .apply {
                    if (Build.VERSION.SDK_INT >= 31)
                        setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
                .build()
        val type =
            if (Build.VERSION.SDK_INT < 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
            else
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    (if (Held.isOn("noise") || Held.isOn("metro"))
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    else 0)
        startForeground(1, n, type)
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        val now = c.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (now != landscape) {
            landscape = now
            // Android puts its own size back when the turn is over, so ask again after that.
            for (wait in longArrayOf(0, 600, 1800)) Work.main.postDelayed(
                {
                    Work.io {
                        Held.all()
                            .firstOrNull {
                                it == "shrink" ||
                                    wait == 0L && (it == "dots" || it in ScreenLook.sheets)
                            }
                            ?.let { Held.refresh(it) }
                    }
                },
                wait,
            )
        }
    }

    override fun onDestroy() {
        unregisterReceiver(screenOn)
        unregisterReceiver(Rescue.volume)
        alive = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "on"
        private const val UNPLUG = "unplug"
        private var alive: HoldService? = null

        fun sync() = Work.ui {
            val i = Intent(app, HoldService::class.java)
            try {
                val now = alive
                // Rules can change things while the app is closed, and then Android refuses a new
                // start, but not a new notification.
                if (Held.all().isEmpty()) app.stopService(i)
                else if (now != null) now.show() else app.startForegroundService(i)
            } catch (e: IllegalStateException) {
                // Not allowed from the background. The effect still works while the app is open.
                android.util.Log.w(TAG, "can't hold in the background", e)
            }
        }
    }
}

/**
 * Mixes every color tool that is on into one picture, then sends it to the engine or the overlay.
 */
object ScreenLook {
    val colors = setOf("red", "tint", "color", "smart", "dim", "mix", "looks", "mono")
    val sheets = setOf("texture", "cover", "grid", "cross")
    val ids = colors + sheets + setOf("dots", "shrink")
    private val overlayCan = sheets + setOf("red", "tint", "dim", "dots")

    private const val LR = .2126f
    private const val LG = .7152f
    private const val LB = .0722f

    val screen: Display
        get() = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

    @Suppress("DEPRECATION") fun size() = Point().also { screen.getRealSize(it) }

    /** How round the corners of this phone's screen are, in pixels. */
    fun corner(): Float {
        val r =
            if (Build.VERSION.SDK_INT < 31) 0
            else
                screen.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
        val id = app.resources.getIdentifier("rounded_corner_radius", "dimen", "android")
        val said = if (id == 0) 0 else app.resources.getDimensionPixelSize(id)
        return maxOf(r, said).let { if (it > 0) it.toFloat() else dpf(16) }
    }

    /** How each tool that is on works right now. */
    @Volatile
    var how: Map<String, How> = emptyMap()
        private set

    enum class How(val text: String) {
        AREA("Real filter, on the screen itself"),
        COPY("Real filter, on a live copy of the screen"),
        ROOT("Real filter, in the screen driver"),
        SETTING("Android's own switch"),
        LAYER("A layer that Android trusts"),
        WINDOW("Only a window on top, less exact"),
    }

    /** What the phone's parts said the last time, for the report. */
    @Volatile
    var log: List<String> = emptyList()
        private set

    /** Which way the person picked on the Filter check page. */
    var pick: String
        get() = home.getString("filter_way", "auto")!!
        set(v) {
            home.edit().putString("filter_way", v).apply()
        }

    /**
     * Keep the colors out of screenshots. Only the live copy and root can, so they go first then.
     */
    var clean: Boolean
        get() = home.getBoolean("filter_clean", true)
        set(v) {
            home.edit().putBoolean("filter_clean", v).apply()
        }

    /**
     * How the hidden copy was seen by the person: [DISPLAY] or [FROM_AREA] say which copy they saw,
     * "no" means neither. Null when nobody looked yet.
     *
     * A screenshot can't tell. Some phones leave out what is hidden from screenshots on the glass
     * too, and then every check looks fine while the eyes see no filter at all.
     */
    var eyes: String?
        get() =
            home.getString("filter_eyes", null)?.takeIf { it.endsWith("@$phone") }
                ?.substringBefore('@')
        set(v) {
            home.edit().putString("filter_eyes", v?.let { "$it@$phone" }).apply()
        }

    private val phone
        get() = android.os.Build.FINGERPRINT.hashCode()

    /** The copy that is being looked at right now, see [Look]. */
    @Volatile var trial: String? = null

    /** Android 11 has no way to keep one layer out of a screenshot. */
    val mayHide = Build.VERSION.SDK_INT >= 31

    /** Only hide what somebody has seen with their own eyes. */
    val hides
        get() =
            mayHide &&
                clean &&
                (trial != null ||
                    eyes == FROM_AREA ||
                    eyes == DISPLAY && verdict("display") != ScreenEngine.BAD)

    const val DISPLAY = "display"
    const val FROM_AREA = "area"

    /** The page can offer to keep [id] out of screenshots. */
    fun canHide(id: String) =
        mayHide && id in colors && Shell.ready && !hides && eyes != "no" && how[id].let {
            it == How.AREA || it == How.COPY
        }

    /** What a screenshot shows while [id] is on, or null when there's nothing to say. */
    fun shots(id: String): String? =
        if (canHide(id)) "It shows in screenshots. Tap to keep it out."
        else if (!clean || id !in colors) null
        else
            when (how[id]) {
                How.COPY ->
                    if (!hides || verdict("hidden") == "no")
                        "It still shows in screenshots. The Clean screenshot tile leaves it out."
                    else "It stays out of screenshots"
                How.ROOT -> "It stays out of screenshots"
                How.AREA ->
                    "This phone can't keep it out of screenshots by itself. The Clean screenshot tile can."
                How.WINDOW -> "It shows in screenshots. With Shizuku it can stay out."
                else -> null
            }

    private val here
        get() = "${android.os.Build.FINGERPRINT.hashCode()}/${BuildInfo.STAMP}"

    fun verdict(way: String): String? =
        home.getString("filter_$way", null)?.takeIf { it.endsWith("@$here") }?.substringBefore('@')

    fun verdict(way: String, v: String) {
        home.edit().putString("filter_$way", "$v@$here").apply()
    }

    /**
     * The ways to try on this phone, best first. One that failed before goes last, but it still
     * gets its turn: the reason may be gone.
     */
    private fun order(): List<String> =
        when (val p = pick) {
            "auto" ->
                (if (Shell.uid == 0) listOf(ScreenEngine.ROOT) else emptyList()) +
                    (if (hides) listOf(ScreenEngine.COPY, ScreenEngine.AREA)
                        else listOf(ScreenEngine.AREA, ScreenEngine.COPY))
                        .sortedBy { verdict(it) == ScreenEngine.BAD }
            "setting",
            "window" -> emptyList()
            else -> listOf(p)
        }

    /** Some tools off for a moment, without forgetting what was on. */
    @Volatile private var paused: Set<String> = emptySet()

    fun without(tools: Set<String>, block: () -> Res): Res {
        if (Held.all().none { it in tools }) return block()
        paused = tools
        return try {
            apply(null)
            block()
        } finally {
            paused = emptySet()
            apply(null)
        }
    }

    /** [changed] is the tool that was just switched, or null when putting everything back. */
    @Synchronized
    fun apply(changed: String?): Res {
        val on = Held.all().intersect(ids) - paused
        if (on.isEmpty()) {
            FilterOverlay.hide()
            how = emptyMap()
            Ledger.restoreTool("overlay")
            settings.forEach { Ledger.restoreTool("look_$it") }
            if (Shell.bound) {
                Shell.screen(Bundle())
                Finger.sync()
            }
            return Res.OK
        }
        val now = HashMap<String, How>()
        var why: String? = null
        val order = order()
        if (
            Shell.ready &&
                (order.isNotEmpty() || "dots" in on || "shrink" in on || on.any { it in sheets })
        ) {
            val b = Shell.screen(bundle(on, order))
            if (b == null) why = Shell.needText()
            else {
                log = b.getStringArrayList(ScreenEngine.LOG).orEmpty()
                Finger.sync()
                for (w in listOf(ScreenEngine.AREA, ScreenEngine.COPY)) b.getString("verdict_$w")
                    ?.let { if (it != ScreenEngine.UNSURE) verdict(w, it) }
                b.getString("verdict_display")?.let { verdict("display", it) }
                b.getString("verdict_hidden")?.let { verdict("hidden", it) }
                val real =
                    when (b.getString(ScreenEngine.WAY)) {
                        ScreenEngine.AREA -> How.AREA
                        ScreenEngine.COPY -> How.COPY
                        ScreenEngine.ROOT -> How.ROOT
                        else -> null
                    }
                if (real != null) on.filter { it in colors }.forEach { now[it] = real }
                else why = b.getString(ScreenEngine.SAID)
                if ("shrink" in on)
                    b.getString(ScreenEngine.MOVED).let {
                        if (it == "") now["shrink"] = How.AREA
                        else if (changed == "shrink") why = it
                    }
                if ("dots" in on)
                    b.getString(ScreenEngine.DOTTED).let {
                        if (it == "") now["dots"] = How.LAYER else if (changed == "dots") why = it
                    }
                if (on.any { it in sheets })
                    b.getString(ScreenEngine.SHEETED).let {
                        if (it == "")
                            on.filter { t -> t in sheets }.forEach { t -> now[t] = How.LAYER }
                        else if (changed in sheets) why = it
                    }
            }
        }

        // Android has its own switch for some of them. It's exact, but gives fewer choices.
        for (id in settings) {
            if (id in on && id !in now && pick != "window" && setting(id).ok) now[id] = How.SETTING
            else Ledger.restoreTool("look_$id")
        }

        // The rest waits for Shizuku. What a window can do still works.
        val window = on.filter { it !in now && it in overlayCan }.toSet()
        if (window.isEmpty() || !Sys.canDraw) {
            FilterOverlay.hide()
            Ledger.restoreTool("overlay")
        } else {
            // Android blocks touches under overlays that hide more than 80%. This lifts it while
            // the filter is on.
            if (Sys.canWriteSecure || Shell.ready)
                Ledger.put(
                    "overlay",
                    "Touch through dark overlays",
                    Sys.GLOBAL,
                    "maximum_obscuring_opacity_for_touch",
                    "1.0",
                )
            FilterOverlay.show(window)
            window.forEach { now[it] = How.WINDOW }
        }
        how = now
        if (changed == null || changed !in on || changed in now) return Res.OK
        val name = Plugs.of(changed)?.tool?.name
        return Res.fail(
            if (!Shell.ready)
                if (changed in overlayCan) "Start Shizuku, or allow drawing over apps in Access."
                else "$name: ${Shell.needText()}"
            else if (pick != "auto")
                "The way you picked in Filter check can't do $name. Set it back to Best one."
            else
                "$name can't work on this phone yet. ${why ?: "No way to do it was found"}. Filter check can tell more."
        )
    }

    /** Tools that Android can do alone, at least in part. */
    private val settings = listOf("dim", "smart", "color", "mono")

    private fun setting(id: String): Res =
        when (id) {
            "dim" -> {
                val r = android.content.res.Resources.getSystem()
                val there =
                    r.getIdentifier("config_reduceBrightColorsAvailable", "bool", "android").let {
                        it != 0 && r.getBoolean(it)
                    }
                if (!there) Res(false)
                else
                    Ledger.put(
                            "look_dim",
                            "Extra dim",
                            Sys.SECURE,
                            "reduce_bright_colors_level",
                            Cfg("dim").int("level", 50).coerceIn(0, 100).toString(),
                        )
                        .then {
                            Ledger.put(
                                "look_dim",
                                "Extra dim",
                                Sys.SECURE,
                                "reduce_bright_colors_activated",
                                "1",
                            )
                        }
            }
            // Android's own invert flips the colors too, so it's only the last resort for the smart
            // kind.
            "smart" ->
                Ledger.put(
                    "look_smart",
                    "Inverted colors",
                    Sys.SECURE,
                    "accessibility_display_inversion_enabled",
                    "1",
                )
            // Plain gray, without the real black. Better than nothing.
            "mono" ->
                if (!Shell.ready || Held.isOn("color")) Res(false)
                else
                    Ledger.run(
                        "look_mono",
                        "look/mono",
                        "Gray screen",
                        "cmd color_display set-saturation 0",
                        listOf("cmd color_display set-saturation 100"),
                        untilReboot = true,
                    )
            else -> {
                val level = Cfg("color").int("level", 100)
                if (level > 100 || !Shell.ready) Res(false)
                else
                    Ledger.run(
                        "look_color",
                        "look/color",
                        "Color strength",
                        "cmd color_display set-saturation $level",
                        listOf("cmd color_display set-saturation 100"),
                        untilReboot = true,
                    )
            }
        }

    private fun bundle(on: Set<String>, order: List<String>) =
        Bundle().apply {
            if (Finger.on) {
                putString(ScreenEngine.SPOT, Finger.way)
                putFloatArray(ScreenEngine.SPOT_AT, Finger.at)
            }
            putStringArray(ScreenEngine.WAYS, order.toTypedArray())
            putStringArray(
                ScreenEngine.SURE,
                order.filter { verdict(it) == ScreenEngine.GOOD || pick == it }.toTypedArray(),
            )
            putBoolean(ScreenEngine.CLEAN_FILTERS, hides)
            putBoolean(
                ScreenEngine.SKIP_DISPLAY,
                if (trial != null) trial == FROM_AREA
                else eyes == FROM_AREA || verdict("display") == ScreenEngine.BAD,
            )
            if (order.isNotEmpty() && on.any { it in colors })
                putFloatArray(ScreenEngine.COLOR, matrix(on))
            if ("shrink" in on) putFloatArray(ScreenEngine.GEOMETRY, geometry())
            val spec = sheet(on)
            if (spec.isNotEmpty()) {
                val s = this@ScreenLook.size()
                putString(ScreenEngine.SHEET, spec)
                putInt(ScreenEngine.SHEET_W, s.x)
                putInt(ScreenEngine.SHEET_H, s.y)
                putFloat(ScreenEngine.SHEET_DENSITY, app.resources.displayMetrics.density)
                putBoolean(
                    ScreenEngine.SHEET_CLEAN,
                    on.filter { it in sheets }.all { Cfg(it).flag("clean", true) },
                )
            }
            if ("dots" in on) {
                val c = Cfg("dots")
                putInt(ScreenEngine.PATTERN, c.int("pattern", 2))
                putInt(ScreenEngine.PHASE, c.int("phase", 0))
                putInt(ScreenEngine.BLOCK, c.int("block", 1))
                putBoolean(ScreenEngine.CLEAN_SHOTS, c.flag("clean", true))
                val s = this@ScreenLook.size()
                putInt(ScreenEngine.DOTS_W, s.x)
                putInt(ScreenEngine.DOTS_H, s.y)
            }
        }

    /** The still picture that [Sheets] draws, in one line. */
    fun sheet(on: Set<String>): String =
        listOf("cover", "texture", "grid", "cross")
            .filter { it in on }
            .joinToString("|") { id ->
                val c = Cfg(id)
                when (id) {
                    "texture" -> "texture:${c.str("kind", "paper")}:${c.int("strength", 40)}"
                    "grid" ->
                        "grid:${c.str("kind", "thirds")}:${c.int("step", 24)}:${c.int("color", GRID)}"
                    "cross" ->
                        "cross:${c.str("kind", "gap")}:${c.int("size", 28)}:${c.int("color", CROSS)}:${c.int("x", 0)}:${c.int("y", 0)}"
                    else ->
                        "cover:" +
                            listOf("top", "bottom", "left", "right").joinToString(",") {
                                c.int(it, if (it == "bottom") 30 else 0).toString()
                            }
                }
            }

    val GRID = Color.argb(150, 255, 60, 90)
    val CROSS = Color.rgb(90, 255, 120)

    private fun geometry(): FloatArray {
        val c = Cfg("shrink")
        val s = size()
        val z = c.int("size", 75) / 100f
        val x = (s.x * (1 - z)) * c.int("x", 50) / 100f
        val y = (s.y * (1 - z)) * c.int("y", 100) / 100f
        return if (c.flag("mirror", false)) floatArrayOf(-z, z, x + s.x * z, y)
        else floatArrayOf(z, z, x, y)
    }

    /** 3 columns (what red, green and blue turn into), then what gets added. */
    fun matrix(on: Set<String>): FloatArray {
        var m = ScreenEngine.IDENTITY.copyOf()
        fun add(n: FloatArray) {
            m = times(n, m)
        }
        if ("color" in on) add(saturation(Cfg("color").int("level", 100) / 100f))
        if ("mix" in on) add(mixed(Cfg("mix")))
        if ("smart" in on) add(smartInvert())
        if ("mono" in on) add(mono(Cfg("mono")))
        if ("looks" in on)
            add(
                fade(
                    Looks.of(Cfg("looks").str("look", "ink")).m,
                    Cfg("looks").int("strength", 100) / 100f,
                )
            )
        if ("red" in on) add(ink(1f, 0f, 0f)) else if ("tint" in on) add(tint(Cfg("tint")))
        var light = 1f
        if ("red" in on) light *= Cfg("red").int("level", 40) / 100f
        if ("dim" in on) light *= 1f - Cfg("dim").int("level", 50) / 100f
        // The screen mixes light, and eyes don't see half the light as half as bright. So the steps
        // follow the eyes.
        // Never fully black, even with both at their darkest.
        if (light < 1f) add(scale(Math.pow(maxOf(light, .1f).toDouble(), 2.2).toFloat()))
        return m
    }

    private fun scale(k: Float) = floatArrayOf(k, 0f, 0f, 0f, k, 0f, 0f, 0f, k, 0f, 0f, 0f)

    private fun saturation(s: Float): FloatArray {
        val i = 1 - s
        return floatArrayOf(
            i * LR + s,
            i * LR,
            i * LR,
            i * LG,
            i * LG + s,
            i * LG,
            i * LB,
            i * LB,
            i * LB + s,
            0f,
            0f,
            0f,
        )
    }

    /** Flips light and dark but keeps the hue, so photos of the sky stay blue. */
    private fun smartInvert(): FloatArray {
        if (Cfg("smart").str("kind", "smart") == "all")
            return floatArrayOf(-1f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, -1f, 1f, 1f, 1f)
        // The screen mixes light, not numbers, so light gray needs a push to land near black too.
        val k = 1 + Cfg("smart").int("push", 125) / 100f
        return floatArrayOf(
            1 - k * LR,
            -k * LR,
            -k * LR,
            -k * LG,
            1 - k * LG,
            -k * LG,
            -k * LB,
            -k * LB,
            1 - k * LB,
            1f,
            1f,
            1f,
        )
    }

    /** Everything drawn with a single color of light. */
    private fun ink(r: Float, g: Float, b: Float) =
        floatArrayOf(
            LR * r,
            LR * g,
            LR * b,
            LG * r,
            LG * g,
            LG * b,
            LB * r,
            LB * g,
            LB * b,
            0f,
            0f,
            0f,
        )

    /** Gray, with the dark grays pulled down to real black. White stays as bright as it was. */
    private fun mono(c: Cfg): FloatArray {
        val black = Math.pow(c.int("black", 20) / 100.0, 2.2).toFloat()
        // Everything between [low] and [high] stays gray.
        val (low, high) =
            when (c.str("grays", "all")) {
                "few" -> black to maxOf(black + .15f, .4f)
                "none" -> maxOf(black, .2f).let { it to it + .03f }
                else -> black to 1f
            }
        val k = 1 / (high - low)
        return if (c.flag("flip", false)) {
            // White has to land a bit below black, or light gray pages stay lit.
            val push = 1.15f
            floatArrayOf(
                -LR * k * push,
                -LR * k * push,
                -LR * k * push,
                -LG * k * push,
                -LG * k * push,
                -LG * k * push,
                -LB * k * push,
                -LB * k * push,
                -LB * k * push,
                (1 - low) * k,
                (1 - low) * k,
                (1 - low) * k,
            )
        } else
            floatArrayOf(
                LR * k,
                LR * k,
                LR * k,
                LG * k,
                LG * k,
                LG * k,
                LB * k,
                LB * k,
                LB * k,
                -low * k,
                -low * k,
                -low * k,
            )
    }

    private fun tint(c: Cfg): FloatArray {
        val color = c.int("color", Color.rgb(255, 170, 84))
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        val full =
            if (c.flag("ink", false)) ink(r, g, b)
            else floatArrayOf(r, 0f, 0f, 0f, g, 0f, 0f, 0f, b, 0f, 0f, 0f)
        val k = c.int("strength", 80) / 100f
        return fade(full, k)
    }

    private fun fade(m: FloatArray, k: Float) =
        FloatArray(12) { ScreenEngine.IDENTITY[it] * (1 - k) + m[it] * k }

    /** Red, green and blue apart, warmth, hue, contrast and the swaps, one after the other. */
    private fun mixed(c: Cfg): FloatArray {
        var m = ScreenEngine.IDENTITY.copyOf()
        fun add(n: FloatArray) {
            m = times(n, m)
        }
        val order = c.str("order", "rgb")
        if (order != "rgb")
            add(
                FloatArray(12) { i ->
                    if (i < 9 && "rgb".indexOf(order[i % 3]) == i / 3) 1f else 0f
                }
            )
        val hue = Math.toRadians(c.int("hue", 0).toDouble())
        if (hue != 0.0) {
            // Turns the color wheel and keeps gray where it is.
            val a = Math.cos(hue).toFloat()
            val s = Math.sin(hue).toFloat()
            add(
                floatArrayOf(
                    LR + a * (1 - LR) - s * LR,
                    LR - a * LR + s * .143f,
                    LR - a * LR - s * (1 - LR),
                    LG - a * LG - s * LG,
                    LG + a * (1 - LG) + s * .140f,
                    LG - a * LG + s * LG,
                    LB - a * LB + s * (1 - LB),
                    LB - a * LB - s * .283f,
                    LB + a * (1 - LB) + s * LB,
                    0f,
                    0f,
                    0f,
                )
            )
        }
        val warm = c.int("warm", 0) / 100f
        fun gain(k: String) = Math.pow(c.int(k, 100) / 100.0, 2.2).toFloat()
        add(
            floatArrayOf(
                gain("r") * (1 + warm * .15f),
                0f,
                0f,
                0f,
                gain("g") * (1 - maxOf(0f, warm) * .18f),
                0f,
                0f,
                0f,
                gain("b") * (1 - warm * .55f),
                0f,
                0f,
                0f,
            )
        )
        val k = c.int("contrast", 100) / 100f
        val lift = c.int("lift", 0) / 100f * .25f
        if (k != 1f || lift != 0f)
            add(scale(k).also { for (i in 9..11) it[i] = .18f * (1 - k) + lift })
        return m
    }

    private fun times(a: FloatArray, b: FloatArray) =
        FloatArray(12).also { o ->
            for (col in 0..3) for (row in 0..2) {
                var v = 0f
                for (k in 0..2) v += a[k * 3 + row] * b[col * 3 + k]
                if (col == 3) v += a[9 + row]
                o[col * 3 + row] = v
            }
        }

    /**
     * For the picture on a tool's page. With a real filter on, the picture already goes through it.
     */
    fun preview(id: String) =
        if (how[id].let { it == How.AREA || it == How.COPY || it == How.ROOT })
            ScreenEngine.IDENTITY
        else matrix(setOf(id))

    /** What the screen does to a color right now, for previews. */
    fun shade(m: FloatArray, c: Int): Int {
        fun light(v: Int) = Math.pow(v / 255.0, 2.2).toFloat()
        val i = floatArrayOf(light(Color.red(c)), light(Color.green(c)), light(Color.blue(c)))
        fun ch(row: Int) =
            (Math.pow(
                    (m[row] * i[0] + m[3 + row] * i[1] + m[6 + row] * i[2] + m[9 + row])
                        .coerceIn(0f, 1f)
                        .toDouble(),
                    1 / 2.2,
                ) * 255)
                .toInt()
        return Color.rgb(ch(0), ch(1), ch(2))
    }
}

/** The way without Shizuku: one see-through window. It can't cover the status bar. */
@SuppressLint("StaticFieldLeak") // Uses the application context only.
object FilterOverlay {
    private var view: FilterView? = null

    private class FilterView(c: Context) : View(c) {
        var dots: android.graphics.Paint? = null
        var sheet = ""
        var wash = 0

        override fun onDraw(canvas: Canvas) {
            if (wash != 0) canvas.drawColor(wash)
            if (sheet.isNotEmpty())
                ScreenLook.size().let {
                    Sheets.draw(canvas, it.x, it.y, sheet, resources.displayMetrics.density)
                }
            dots?.let { canvas.drawPaint(it) }
        }
    }

    fun show(on: Set<String>) = onUi {
        val v = view ?: FilterView(app)
        val dim = if ("dim" in on) Cfg("dim").int("level", 50) / 100f else 0f
        v.wash =
            when {
                "red" in on -> {
                    val level = Cfg("red").int("level", 40) / 100f
                    Color.argb(.86f, .55f * level * (1 - dim), 0f, 0f)
                }
                "tint" in on -> {
                    val c = Cfg("tint").int("color", Color.rgb(255, 170, 84))
                    val k = Cfg("tint").int("strength", 80) / 100f * .45f
                    Color.argb(
                        k + dim * (1 - k),
                        Color.red(c) / 255f * (1 - dim),
                        Color.green(c) / 255f * (1 - dim),
                        Color.blue(c) / 255f * (1 - dim),
                    )
                }
                else -> Color.argb(dim, 0f, 0f, 0f)
            }
        v.dots =
            if ("dots" in on)
                Dots.paint(
                    Cfg("dots").int("pattern", 2),
                    Cfg("dots").int("phase", 0),
                    Cfg("dots").int("block", 1),
                )
            else null
        v.sheet = ScreenLook.sheet(on)
        val lp =
            Windows.params(-1, -1).apply {
                val s = ScreenLook.size()
                width = maxOf(s.x, s.y)
                height = width
                gravity = Gravity.TOP or Gravity.START
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                alpha = Windows.maxSeeThrough()
            }
        if (view == null) {
            Windows.wm.addView(v, lp)
            view = v
        } else {
            Windows.wm.updateViewLayout(v, lp)
            v.invalidate()
        }
    }

    fun hide() = onUi {
        view?.let { Windows.wm.removeView(it) }
        view = null
    }
}

/** Runs on the main thread and waits, so callers on the io thread know the window is there. */
fun onUi(block: () -> Unit) {
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return block()
    val done = CountDownLatch(1)
    Work.main.post {
        try {
            block()
        } finally {
            done.countDown()
        }
    }
    done.await(5, TimeUnit.SECONDS)
}

object Windows {
    private val context: Context by lazy {
        app.createDisplayContext(ScreenLook.screen)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    }
    val wm: WindowManager by lazy { context.getSystemService(WindowManager::class.java) }

    fun params(w: Int, h: Int) =
        WindowManager.LayoutParams(
                w,
                h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            )
            .apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            }

    /** How solid an overlay may be before Android stops touches from passing through it. */
    fun maxSeeThrough(): Float =
        (Sys.get(Sys.GLOBAL, "maximum_obscuring_opacity_for_touch")?.toFloatOrNull() ?: .8f)
            .coerceIn(.1f, 1f)
}

/**
 * Keeps the screen on, in up to three ways at once. The wake lock needs no permission, but some
 * phones ignore it when it comes from an app in the background. A window that asks for the screen
 * counts like a video player, and a longer screen timeout works even when the phone closes this
 * app.
 */
object Awake {
    private const val ID = "awake"
    private var lock: PowerManager.WakeLock? = null
    private var view: View? = null
    private var until = 0L
    private val stop = Runnable {
        Work.io {
            Held.turn(ID, false)
            Bus.changed()
        }
    }

    val minutesLeft: Int
        get() = if (until == 0L) 0 else ((until - System.currentTimeMillis()) / 60_000).toInt() + 1

    /** True when the screen timeout can help too. */
    val strong
        get() = Sys.canWriteSystem || Shell.ready

    /** Runs on the io thread. */
    @Suppress("DEPRECATION")
    fun set(on: Boolean): Res {
        Work.main.removeCallbacks(stop)
        lock?.let { if (it.isHeld) it.release() }
        lock = null
        until = 0
        val c = Cfg(ID)
        val dim = c.flag("dim", false)
        val minutes = c.int("minutes", 30)
        if (Sys.canDraw || view != null) window(on && !dim && Sys.canDraw)
        if (!on) return Ledger.restoreTool(ID)
        lock =
            app.getSystemService(PowerManager::class.java)
                .newWakeLock(
                    if (dim) PowerManager.SCREEN_DIM_WAKE_LOCK
                    else PowerManager.SCREEN_BRIGHT_WAKE_LOCK,
                    "toolbox:awake",
                )
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        if (dim) Ledger.restoreTool(ID) else timeout(if (minutes > 0) minutes else 180)
        if (minutes > 0) {
            until = System.currentTimeMillis() + minutes * 60_000L
            Work.main.postDelayed(stop, minutes * 60_000L)
        }
        return Res.OK
    }

    /** Never forever, so the screen still goes off some day if the phone closes this app. */
    private fun timeout(minutes: Int) {
        if (!strong || Ledger.has("timeout")) return
        val ms = minutes * 60_000
        if (Ledger.has(ID) || Sys.int(Sys.SYSTEM, KEY, 0) < ms)
            Ledger.put(ID, "Screen timeout", Sys.SYSTEM, KEY, ms.toString())
    }

    private fun window(on: Boolean) = onUi {
        view?.let { Windows.wm.removeView(it) }
        view = null
        if (on)
            view =
                View(app).also {
                    Windows.wm.addView(
                        it,
                        Windows.params(1, 1).apply {
                            flags =
                                flags or
                                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        },
                    )
                }
    }

    private const val KEY = "screen_off_timeout"
}

/**
 * An invisible window that asks for an orientation. Android listens to it even over apps that
 * refuse.
 */
object Rotation {
    private var view: View? = null

    fun set(on: Boolean): Res {
        if (on && !Sys.canDraw) return Res.fail("Allow drawing over apps in Access first.")
        onUi {
            view?.let { Windows.wm.removeView(it) }
            view = null
            if (on) {
                val v = View(app)
                Windows.wm.addView(
                    v,
                    Windows.params(0, 0).apply {
                        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        screenOrientation =
                            Cfg("rotate")
                                .int(
                                    "way",
                                    android.content.pm.ActivityInfo
                                        .SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
                                )
                    },
                )
                view = v
            }
        }
        return Res.OK
    }
}

/** Blocks accidental touches: thin strips on the sides, or the whole screen for a short wipe. */
object Shield {
    private val views = ArrayList<View>()

    fun set(on: Boolean): Res {
        if (on && !Sys.canDraw) return Res.fail("Allow drawing over apps in Access first.")
        onUi {
            views.forEach { Windows.wm.removeView(it) }
            views.clear()
            if (!on) return@onUi
            val c = Cfg("shield")
            val w = (c.int("width", 10) * app.resources.displayMetrics.density).toInt()
            val show = c.flag("show", true)
            for (side in intArrayOf(Gravity.START, Gravity.END)) {
                val v = View(app)
                if (show) v.setBackgroundColor(Color.argb(60, 255, 120, 60))
                Windows.wm.addView(v, Windows.params(w, -1).apply { gravity = side or Gravity.TOP })
                v.post {
                    v.systemGestureExclusionRects =
                        listOf(android.graphics.Rect(0, 0, v.width, v.height))
                }
                views += v
            }
        }
        return Res.OK
    }
}

/** Pushes the phone into Android's deepest sleep now, not after an hour on a table. */
object DeepSleep {
    private var active = false

    fun set(on: Boolean): Res {
        if (on == active) return Res.OK
        if (!on) {
            active = false
            Shell.run("cmd deviceidle unforce")
            return Res.OK
        }
        val r = Shell.run("cmd deviceidle force-idle deep")
        if (r.refused || !r.out.contains("Now forced"))
            return Res.fail(if (Shell.ready) "Android refused: ${r.reason}" else Shell.needText())
        active = true
        // Screen off last. HoldService wakes the phone up again when the screen comes on.
        Shell.run("input keyevent 223")
        return Res.OK
    }
}
