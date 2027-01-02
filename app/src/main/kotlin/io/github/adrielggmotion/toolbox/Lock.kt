package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Binder
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Parcel
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/** Questions that Android puts over an app. The app is still there behind them. */
object Passing {
    private val names =
        Regex("^android$|systemui|permissioncontroller|intentresolver|packageinstaller")

    fun has(p: String) = names.containsMatchIn(p)
}

/** Which app is on screen, for everyone here who wants to know. Android calls, nothing polls. */
object FrontApp {
    private val ears = java.util.concurrent.ConcurrentHashMap<String, (String) -> Unit>()
    @Volatile
    var now = ""
        private set

    val active
        get() = ears.isNotEmpty()

    private val ear =
        object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != 1) return super.onTransact(code, data, reply, flags)
                now = data.readString() ?: return true
                ears.values.forEach { it(now) }
                return true
            }
        }

    /**
     * Asks again even when someone is listening already, because Shizuku's side may have restarted.
     */
    fun listen(who: String, tell: (String) -> Unit): Boolean {
        ears[who] = tell
        return Shell.ready && Shell.watchFront(ear)
    }

    /** Says once more what is in front, even if nothing changed. */
    fun again() = Work.slow { if (active && Shell.ready) Shell.watchFront(ear) }

    fun drop(who: String) {
        if (ears.remove(who) == null || ears.isNotEmpty()) return
        now = ""
        if (Shell.bound) Shell.watchFront(null)
    }
}

/**
 * Asks for the phone's own lock before some apps show.
 *
 * It never closes or stops an app: a screen of this app comes on top, and the way out without
 * unlocking is the home screen. A cover hides the app until that screen is there. If the screen
 * doesn't come, the cover goes away by itself and leaves the home screen.
 */
@SuppressLint("StaticFieldLeak")
object AppLock : Plug("lock") {
    val picked: List<String>
        get() = cfg.str("apps", "").split(',').filter { it.isNotEmpty() }

    override fun isOn() = Held.isOn(id)

    override fun status() =
        if (isOn()) picked.count { Apps.installed(it) }.let { "$it locked" } else "Off"

    override fun plug(): Res =
        (if (isOn()) Held.refresh(id) else Held.turn(id, true)).also { boot() }

    /** After a restart the app says that the lock waits for Shizuku. */
    private fun boot() =
        BootReceiver.enable(
            isOn() || io.github.adrielggmotion.toolbox.home.getBoolean("after_restart", false)
        )

    /** Only right after the phone's lock was passed. */
    override fun unplug(): Res =
        if (secure && !passed()) Res.fail("App lock stays on. Turn it off on its own page.")
        else Held.turn(id, false).also { boot() }

    private var proof = 0L

    private fun passed() = proof != 0L && SystemClock.elapsedRealtime() - proof < 20_000

    fun proven() {
        proof = SystemClock.elapsedRealtime()
    }

    val secure
        get() = app.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Everything below runs on the main thread. */
    private var on = false
    private val open =
        HashMap<String, Long>() // The app, and when it was left. 0 while it's in front.
    private var front = ""
    private var home = ""
    private var fresh = 0L // When the phone was unlocked.
    private var cover: View? = null
    var asking: String? = null
    var screen: LockActivity? = null

    fun set(want: Boolean): Res {
        if (!want) {
            onUi { stop() }
            FrontApp.drop(id)
            return Res.OK
        }
        if (picked.isEmpty()) return Res.fail("Pick the apps to lock first.")
        if (!secure)
            return Res.fail("Set a PIN, pattern or password in Android first. This uses that one.")
        if (!Sys.canDraw) return Res.fail("Allow drawing over apps in Access first.")
        onUi { start() }
        if (!Shell.ready) return Res.OK.also { asleep(true) } // It wakes up when Shizuku does.
        asleep(false)
        return if (FrontApp.listen(id) { p -> Work.main.postAtFrontOfQueue { seen(p) } }) Res.OK
        else Res.fail("Shizuku didn't answer. Try again.")
    }

    private fun start() {
        open.keys.filter { it !in picked }.forEach { open.remove(it) }
        if (on) return
        on = true
        home =
            app.packageManager
                .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                ?.activityInfo
                ?.packageName
                .orEmpty()
        app.registerReceiver(
            phone,
            IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
        )
    }

    private fun stop() {
        if (!on) return
        on = false
        app.unregisterReceiver(phone)
        open.clear()
        uncover()
        screen?.finish()
        front = ""
    }

    private val phone =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        open.clear()
                        if (front in picked) cover(front)
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        fresh = SystemClock.elapsedRealtime()
                        back()
                    }
                    // Without a keyguard in between there is no "present", only the light.
                    Intent.ACTION_SCREEN_ON ->
                        if (!app.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
                            back()
                }
            }

            private fun back() {
                if (front in picked) check(front) else uncover()
            }
        }

    private fun seen(p: String) {
        if (!on || Passing.has(p)) return
        // An app can put its next screen over the lock's one. Then it has to ask again.
        if (p == front) {
            if (p in picked && open[p] != 0L) check(p)
            return
        }
        // The lock's own screen isn't going anywhere, it stands in for the app.
        if (p == app.packageName && asking != null) return
        // Only an app that was really open gets the time to come back. One that was still asking
        // doesn't.
        if (open[front] == 0L) open[front] = SystemClock.elapsedRealtime()
        front = p
        if (p in picked) check(p)
        else {
            if (screen == null) asking = null
            uncover()
        }
    }

    /** Shows the app if it may, or asks. */
    private fun check(p: String) {
        if (free(p)) {
            open[p] = 0L
            uncover()
            return
        }
        open.remove(p)
        cover(p)
        ask(p)
    }

    private fun free(p: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (!secure) return true // The phone's lock is gone, so there is nothing to ask for.
        val grace = if (cfg.flag("fresh", true)) cfg.int("grace", 60) * 1000L else 0L
        if (fresh != 0L && now - fresh < grace) return true
        val left = open[p] ?: return false
        val stay = cfg.int("stay", 60)
        return left == 0L || stay < 0 || now - left < stay * 1000L
    }

    private var rounds = 0
    private var since = 0L

    private fun ask(p: String) {
        asking = p
        val t = SystemClock.elapsedRealtime()
        if (t - since > 15_000) {
            since = t
            rounds = 0
        }
        if (++rounds > 8) {
            rounds = 0
            return leave()
        } // Something keeps pushing itself in front.
        val i =
            Intent(app, LockActivity::class.java)
                .putExtra("app", p)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
        try {
            app.startActivity(i)
        } catch (e: RuntimeException) {
            android.util.Log.w(TAG, "lock screen", e)
        }
        // Some phones refuse a screen from the background, but not from the shell.
        Work.main.postDelayed(
            {
                if (asking == p && screen?.there != true)
                    Work.slow {
                        Shell.run(
                            "am start -f 0x10810000 -n ${app.packageName}/${LockActivity::class.java.name} --es app ${q(p)}"
                        )
                    }
            },
            900,
        )
        Work.main.removeCallbacks(guard)
        Work.main.postDelayed(guard, 5000)
    }

    /**
     * The lock's screen never came. Nobody may be stuck behind the cover, so everything ends at
     * home.
     */
    private val guard = Runnable { if (asking != null && screen?.there != true) leave() }

    fun passed(p: String) {
        asking = null
        open[p] = 0L
        front = p
        uncover()
    }

    /** Without unlocking. The app stays as it was, behind the home screen. */
    fun leave() {
        val h =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            (screen ?: app).startActivity(h)
        } catch (_: RuntimeException) {
            Work.slow { Shell.run("input keyevent 3") }
        }
        asking = null
        front = home
        val s = screen
        Work.main.postDelayed(
            {
                s?.finish()
                if (asking == null) uncover()
            },
            350,
        )
    }

    /**
     * The app came over the lock's screen, or the person went somewhere else. Android knows which.
     */
    fun lost(p: String, left: Boolean) {
        if (asking == p) asking = null
        if (!left && front == p) cover(p)
        FrontApp.again()
        Work.main.removeCallbacks(guard2)
        Work.main.postDelayed(guard2, 3000)
    }

    private val guard2 = Runnable {
        if (asking == null && front !in picked) uncover()
        else if (cover != null && screen?.there != true) leave()
    }

    /** The volume buttons take a stuck cover away, but they don't unlock anything. */
    fun release() {
        if (cover != null || asking != null) leave()
    }

    private fun cover(p: String) {
        if (cover != null || !Sys.canDraw) return
        val c = Colors(app)
        val v =
            FrameLayout(app).apply {
                setBackgroundColor(c.bg)
                addView(
                    ImageView(app).apply { Apps.icon(p, this, 96) },
                    FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER).apply {
                        bottomMargin = dp(120)
                    },
                )
            }
        try {
            Windows.wm.addView(
                v,
                Windows.params(-1, -1).apply {
                    format = PixelFormat.OPAQUE
                    windowAnimations = 0
                    title = "App lock"
                },
            )
            cover = v
        } catch (e: RuntimeException) {
            android.util.Log.w(TAG, "no cover", e)
        }
    }

    fun uncover() {
        cover?.let {
            try {
                Windows.wm.removeViewImmediate(it)
            } catch (_: RuntimeException) {}
        }
        cover = null
    }

    /** Locked apps are open while Shizuku is off, and that shouldn't be a surprise. */
    fun asleep(yes: Boolean) {
        val nm = app.getSystemService(NotificationManager::class.java)
        if (!yes) return nm.cancel(8)
        nm.createNotificationChannel(
            NotificationChannel(
                "lock",
                "App lock is paused",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
        nm.notify(
            8,
            Notification.Builder(app, "lock")
                .setSmallIcon(R.drawable.ic_lock_open)
                .setContentTitle("App lock is paused")
                .setContentText("Shizuku stopped, so your locked apps are open. Start it again.")
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        app,
                        8,
                        AccessActivity.intent(app),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                )
                .build(),
        )
    }
}

/** Android's own question: finger, face, PIN, pattern or password. The app never sees any of it. */
class Ask(
    private val a: Activity,
    private val title: String,
    private val line: String?,
    private val done: (Boolean) -> Unit,
) {
    private var stop: CancellationSignal? = null
    private var tries = 0
    val busy
        get() = stop != null

    fun start() {
        if (busy) return
        val s = CancellationSignal().also { stop = it }
        try {
            BiometricPrompt.Builder(a)
                .setTitle(title)
                .apply { if (line != null) setSubtitle(line) }
                .setConfirmationRequired(false)
                .setAllowedAuthenticators(
                    Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL
                )
                .build()
                .authenticate(
                    s,
                    a.mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(
                            r: BiometricPrompt.AuthenticationResult
                        ) {
                            stop = null
                            done(true)
                        }

                        override fun onAuthenticationError(code: Int, text: CharSequence?) {
                            stop = null
                            // Android gives up by itself when the screen is still moving. That's
                            // not a no.
                            if (
                                code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED &&
                                    tries++ < 3 &&
                                    !a.isFinishing
                            )
                                root(a).postDelayed({ if (!a.isFinishing) start() }, 350)
                            else done(false)
                        }
                    },
                )
        } catch (e: RuntimeException) {
            stop = null
            android.util.Log.w(TAG, "no lock prompt", e)
            done(false)
        }
    }

    fun cancel() {
        tries = 9
        stop?.cancel()
        stop = null
    }

    private fun root(a: Activity) = a.window.decorView
}

/** Stands in front of a locked app until the phone's lock is passed. */
class LockActivity : Screen() {
    private var pkg = ""
    private lateinit var ask: Ask
    private lateinit var say: android.widget.TextView
    private lateinit var art: ImageView
    private var over = false
    private var gone = false
    var there = false
        private set

    override fun onResume() {
        super.onResume()
        there = true
    }

    override fun onPause() {
        there = false
        super.onPause()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        gone = true
    }

    override val scrims
        get() = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        pkg = intent.getStringExtra("app").orEmpty()
        // Only when the lock itself asked for it. Opened any other way, there is nothing to unlock.
        if (AppLock.asking != pkg || pkg.isEmpty()) return finish()
        AppLock.screen = this
        art = ImageView(this).apply { Apps.icon(pkg, this, 96) }
        say =
            text("Locked", 16, 500, c.soft).apply {
                gravity = Gravity.CENTER
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
        val badge =
            FrameLayout(this).apply {
                addView(art, FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER))
                addView(
                    icon(R.drawable.ic_lock, c.onMain, 20).apply {
                        background = round(c.main, 22).apply { setStroke(dp(4), c.bg) }
                        setPadding(dp(10), dp(10), dp(10), dp(10))
                    },
                    FrameLayout.LayoutParams(dp(44), dp(44), Gravity.BOTTOM or Gravity.END),
                )
            }
        root.addView(
            column {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(badge, LinearLayout.LayoutParams(dp(116), dp(116)))
                wide(text(Apps.label(pkg), 28, 800).apply { gravity = Gravity.CENTER }, 18)
                wide(say, 4)
            },
            FrameLayout.LayoutParams(FILL, WRAP, Gravity.CENTER).apply { bottomMargin = dp(120) },
        )
        root.addView(
            column {
                setPadding(dp(28), 0, dp(28), 0)
                wide(button("Unlock", R.drawable.ic_fingerprint, Style.MAIN) { ask.start() })
                wide(button("Go home", R.drawable.ic_home) { leave() }, 10)
            },
            FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM).apply { bottomMargin = dp(48) },
        )
        ask =
            Ask(this, "Unlock ${Apps.label(pkg)}", null) { ok ->
                if (ok) pass()
                else {
                    say.text = "Still locked"
                    if (motionAllowed()) shake()
                }
            }
        root.viewTreeObserver.addOnPreDrawListener(
            object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    root.viewTreeObserver.removeOnPreDrawListener(this)
                    root.postDelayed({ AppLock.uncover() }, 120)
                    return true
                }
            }
        )
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.getStringExtra("app") != pkg) {
            finish()
            AppLock.asking?.let { startActivity(i) }
        }
    }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has && !over && !asked && ::ask.isInitialized) {
            asked = true
            ask.start()
        }
    }

    private var asked = false

    private fun shake() =
        art.animate()
            .translationX(dpf(10))
            .setDuration(60)
            .withEndAction {
                art.animate().translationX(-dpf(8)).setDuration(70).withEndAction {
                    art.animate().translationX(0f).setDuration(90)
                }
            }
            .let {}

    private fun pass() {
        over = true
        AppLock.passed(pkg)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, if (motionAllowed()) R.anim.unlock else 0)
    }

    private fun leave() {
        over = true
        ask.cancel()
        AppLock.leave()
    }

    @Deprecated("Deprecated in Java") override fun onBackPressed() = leave()

    /** Left with the home gesture or for another app: the lock starts over the next time. */
    override fun onStop() {
        super.onStop()
        if (over || isChangingConfigurations || !::ask.isInitialized) return
        ask.cancel()
        over = true
        AppLock.screen = null
        AppLock.lost(pkg, gone)
        finish()
    }

    override fun onDestroy() {
        if (AppLock.screen === this) AppLock.screen = null
        super.onDestroy()
    }
}

/** The lock's page: what turns it off or frees an app asks first. */
fun Page.appLock() {
    fun guarded(what: String, go: () -> Unit) {
        if (!AppLock.isOn() || !AppLock.secure) return go()
        Ask(a, what, "App lock is on") { ok ->
                if (ok) {
                    AppLock.proven()
                    go()
                } else update()
            }
            .start()
    }
    val art =
        PhoneArt(a, c) { g, w, h, p ->
            val r = w * .17f
            p.color = c.second
            g.drawRect(0f, 0f, w, h, p)
            p.color = c.main
            g.drawCircle(w / 2, h * .42f, r * 1.7f, p)
            p.color = c.onMain
            g.drawRoundRect(
                w / 2 - r * .8f,
                h * .42f - r * .15f,
                w / 2 + r * .8f,
                h * .42f + r * 1.0f,
                r * .25f,
                r * .25f,
                p,
            )
            p.style = android.graphics.Paint.Style.STROKE
            p.strokeWidth = r * .26f
            val mid = h * .42f
            g.drawPath(
                android.graphics.Path().apply {
                    moveTo(w / 2 - r * .5f, mid)
                    lineTo(w / 2 - r * .5f, mid - r * .45f)
                    arcTo(
                        w / 2 - r * .5f,
                        mid - r * .95f,
                        w / 2 + r * .5f,
                        mid + r * .05f,
                        180f,
                        180f,
                        false,
                    )
                    lineTo(w / 2 + r * .5f, mid)
                },
                p,
            )
            p.style = android.graphics.Paint.Style.FILL
        }
    hero(art, 190)
    val list = a.column()
    card(18) { addView(list) }
    live {
        list.removeAllViews()
        val l = AppLock.picked.filter { Apps.installed(it) }
        if (l.isEmpty())
            list.addView(
                a.text(
                    "No apps picked yet. Good ones: gallery, chats, your bank, and Settings, so nobody can switch this off there.",
                    15,
                    400,
                    c.soft,
                )
            )
        else l.forEach { list.addView(appRow(it, null)) }
    }
    button("Pick apps", R.drawable.ic_apps, Screen.Style.MAIN) {
        guarded("Change the locked apps") {
            pickApps("Lock which apps?", true, AppLock.picked) { new ->
                val bad = new.firstOrNull { AppLockRules.never(it) != null }
                val ok = new.filter { AppLockRules.never(it) == null }
                save("apps", ok.joinToString(","))
                if (ok.isEmpty() && AppLock.isOn()) {
                    AppLock.proven()
                    io { AppLock.turn(false) }
                }
                if (bad != null)
                    a.say("${Apps.label(bad)} can't be locked. ${AppLockRules.never(bad)}.")
            }
        }
    }
    chips(
        "Stay open after you leave",
        listOf(0 to "No", 10 to "10 s", 60 to "1 min", 300 to "5 min", -1 to "Until screen off"),
        { cfg.int("stay", 60) },
    ) { v ->
        val was = cfg.int("stay", 60)
        val looser = v < 0 && was >= 0 || was >= 0 && v > was
        if (looser) guarded("Keep apps open longer") { save("stay", v) } else save("stay", v)
    }
    toggle(
        "Peace after unlocking the phone",
        "Doesn't ask again if you just unlocked the phone.",
        { cfg.flag("fresh", true) },
    ) { on ->
        if (on) guarded("Don't ask right after unlocking") { save("fresh", true) }
        else save("fresh", false)
    }
    chips(
        "For how long",
        listOf(15 to "15 s", 60 to "1 min", 300 to "5 min"),
        { if (cfg.flag("fresh", true)) cfg.int("grace", 60) else -1 },
    ) { v ->
        if (v > cfg.int("grace", 60) || !cfg.flag("fresh", true))
            guarded("Don't ask right after unlocking") {
                cfg.set("fresh", true)
                save("grace", v)
            }
        else save("grace", v)
    }
    head("What it can't do")
    note(
        "It stops curious people, not someone who knows Android. Force stopping or removing this app ends the lock, so lock Settings too.",
        R.drawable.ic_shield,
    )
    note(
        "It works while Shizuku runs. After a restart your apps are open until Shizuku starts, and you get a notice.",
        R.drawable.ic_warning,
    )
    note(
        "The app can show for a blink before the lock comes. Notifications, the preview in recent apps, and a second app in split screen aren't covered."
    )
    how(
        "Android says which app comes to the front. If it's on your list, a cover goes up and Android asks for your finger, face or PIN. The app behind it keeps running. The outlet, modes and rules can't turn this off, and the volume buttons only take you home."
    )
}

object AppLockRules {
    fun never(p: String): String? =
        if (p == "com.android.settings") null
        else
            Apps.untouchable(p)?.takeIf {
                it != "Then nothing could bring it back" ||
                    p == app.packageName ||
                    p == "moe.shizuku.privileged.api"
            }
                ?: if (
                    p ==
                        app.getSystemService(android.telecom.TelecomManager::class.java)
                            ?.defaultDialerPackage
                )
                    "You may need it for an emergency"
                else null
}
