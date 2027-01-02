package io.github.adrielggmotion.toolbox

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Process
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import java.io.File
import java.util.Calendar
import java.util.zip.ZipFile

// More pages of the Apps group.

/**
 * Takes preinstalled apps off, for this user only. The app stays in the system part, so it can
 * always come back.
 */
fun Page.appRemover() {
    val list = a.column()
    val gone = a.text("Looking...", 17, 700)
    val box = a.column {
        addView(gone)
        wide(list, 4)
    }
    fun load() {
        if (waits(box.parent as View)) return
        Work.load({
            fun names(f: String) =
                Shell.run("pm list packages $f --user 0")
                    .out
                    .lines()
                    .map { it.removePrefix("package:").trim() }
                    .filter { it.isNotEmpty() }
                    .toSet()
            (names("-s -u") - names("-s")).sorted()
        }) { l ->
            gone.text = if (l.isEmpty()) "Nothing removed" else "Removed, ${l.size}"
            list.removeAllViews()
            for (p in l) list.wide(
                a.row {
                    minimumHeight = dp(52)
                    addView(
                        a.column {
                            addView(a.text(cfg.str("n_$p", p), 16, 600))
                            if (cfg.str("n_$p", "").isNotEmpty())
                                addView(a.text(p, 13, 400, c.soft))
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f),
                    )
                    addView(
                        a.button("Bring back") {
                            io {
                                Bus.report(
                                    Shell.run("cmd package install-existing --user 0 ${q(p)}").let {
                                        if (it.refused) Res.fail(it.reason)
                                        else Res(true, "It's back")
                                    }
                                )
                                Work.ui { load() }
                            }
                        }
                    )
                },
                4,
            )
        }
    }
    button("Remove preinstalled apps", R.drawable.ic_delete_sweep, Screen.Style.MAIN, 18) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        pickApps("Which ones to remove?", true, guard = true, first = "system") { apps ->
            val (own, mine) =
                apps.partition {
                    app.packageManager
                        .getApplicationInfo(it, PackageManager.MATCH_DISABLED_COMPONENTS)
                        .flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
                }
            if (own.isEmpty())
                return@pickApps a.say(
                    if (mine.isEmpty()) "Nothing picked"
                    else "Those aren't preinstalled. Uninstall them the normal way."
                )
            a.confirm(
                "Remove ${own.size} ${if (own.size == 1) "app" else "apps"}?",
                own.joinToString(", ") { Apps.label(it) } +
                    "\n\nTheir data goes away. You can bring the apps back here, empty.",
                "Remove",
                true,
            ) {
                io {
                    var bad: Res? = null
                    for (p in own) {
                        cfg.set("n_$p", Apps.label(p))
                        Shell.run("pm uninstall --user 0 ${q(p)}").let {
                            if (it.refused) bad = Res.fail("${Apps.label(p)}: ${it.reason}")
                        }
                    }
                    Bus.report(bad ?: Res(true, "Removed"))
                    Work.ui { load() }
                }
            }
        }
    }
    card { wide(box) }
    load()
    note(
        "Look up a name you don't know before you remove it. Freezing it first in Freezer is the safer test.",
        R.drawable.ic_warning,
    )
    note("A factory reset brings everything back too.")
    how(
        "The apps stay on the phone's read-only part, so this frees almost no space. They just stop existing for you.",
        "pm uninstall --user 0 com.example.app",
        "cmd package install-existing --user 0 com.example.app",
    )
}

fun Page.apkInstaller() {
    val state = words("Pick an .apk or .apks file.", 18)
    flag(
        "Allow very old apps",
        "Android blocks apps made for very old versions. This lets them in.",
        "old",
        true,
    )
    flag(
        "Allow an older version",
        "Goes back to an older version of the same app, if Android agrees.",
        "down",
        false,
    )
    button("Pick a file", R.drawable.ic_folder, Screen.Style.MAIN) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        a.onResult = { r, d ->
            val uri = d?.data
            if (r == android.app.Activity.RESULT_OK && uri != null) {
                state.text = "Reading the file..."
                Work.load({ Installer.unpack(uri) }) { parts ->
                    if (parts == null) {
                        state.text = "That isn't an app file."
                        return@load
                    }
                    val info = a.packageManager.getPackageArchiveInfo(parts.main.path, 0)
                    val name =
                        info?.applicationInfo?.let {
                            it.sourceDir = parts.main.path
                            it.publicSourceDir = parts.main.path
                            a.packageManager.getApplicationLabel(it).toString()
                        } ?: parts.main.name
                    state.text = "Pick an .apk or .apks file."
                    val old = info?.let { i ->
                        try {
                            a.packageManager.getPackageInfo(i.packageName, 0).versionName
                        } catch (_: PackageManager.NameNotFoundException) {
                            null
                        }
                    }
                    a.confirm(
                        "Install $name?",
                        "Version ${info?.versionName ?: "?"}" +
                            (if (old != null) ", you have $old now" else "") +
                            "\n${info?.packageName ?: ""}\n\nOnly install files from places you trust.",
                        "Install",
                    ) {
                        state.text = "Installing $name..."
                        Work.load({
                            Installer.install(parts, cfg.flag("old", true), cfg.flag("down", false))
                        }) { res ->
                            state.text = if (res.ok) "$name is installed." else res.msg
                        }
                    }
                }
            }
        }
        @Suppress("DEPRECATION")
        try {
            a.startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*"),
                2,
            )
        } catch (_: Exception) {
            a.say("No file picker here.")
        }
    }
    note(
        "Also takes the .apks files that APK grabber makes, and .xapk and .apkm without extra data."
    )
    how(
        "The package manager of the shell user takes files that the normal installer turns away.",
        "pm install --bypass-low-target-sdk-block app.apk",
    )
}

object Installer {
    class Parts(val main: File, val all: List<File>)

    fun unpack(uri: Uri): Parts? {
        val dir =
            File(app.externalCacheDir ?: return null, "install").apply {
                deleteRecursively()
                mkdirs()
            }
        val file = File(dir, "base.apk")
        app.contentResolver.openInputStream(uri)?.use { i ->
            file.outputStream().use { i.copyTo(it) }
        } ?: return null
        val inner =
            try {
                ZipFile(file).use { z ->
                    z.entries()
                        .asSequence()
                        .filter { it.name.endsWith(".apk") && !it.isDirectory }
                        .map { it.name }
                        .toList()
                }
            } catch (_: java.io.IOException) {
                return null
            }
        val plain =
            try {
                ZipFile(file).use { it.getEntry("AndroidManifest.xml") != null }
            } catch (_: java.io.IOException) {
                false
            }
        if (plain) return Parts(file, listOf(file))
        if (inner.isEmpty()) return null
        val out =
            ZipFile(file).use { z ->
                inner.mapIndexed { n, e ->
                    File(dir, "part$n.apk").also { f ->
                        z.getInputStream(z.getEntry(e)).use { i ->
                            f.outputStream().use { i.copyTo(it) }
                        }
                    } to e
                }
            }
        file.delete()
        val main =
            out.firstOrNull { it.second.substringAfterLast('/') == "base.apk" }
                ?: out.firstOrNull {
                    !it.second.contains("config.") && !it.second.contains("split_")
                }
                ?: out[0]
        return Parts(main.first, out.map { it.first })
    }

    fun install(p: Parts, old: Boolean, down: Boolean): Res {
        val flags =
            "-r --user 0" +
                (if (old && android.os.Build.VERSION.SDK_INT >= 34) " --bypass-low-target-sdk-block"
                else "") +
                if (down) " -d" else ""
        val total = p.all.sumOf { it.length() }
        // The installer reads from the shell's own folder, not from ours.
        val tmp = "/data/local/tmp/toolbox_install"
        val lines = StringBuilder("rm -rf $tmp; mkdir -p $tmp; ")
        p.all.forEachIndexed { i, f -> lines.append("cp ${q(f.path)} $tmp/$i.apk; ") }
        if (p.all.size == 1) lines.append("pm install $flags $tmp/0.apk; ")
        else {
            lines.append("S=\$(pm install-create $flags -S $total | sed 's/.*\\[//; s/\\].*//'); ")
            p.all.forEachIndexed { i, f ->
                lines.append("pm install-write -S ${f.length()} \$S p$i $tmp/$i.apk >/dev/null; ")
            }
            lines.append("pm install-commit \$S; ")
        }
        lines.append("rm -rf $tmp")
        val r = Shell.run(lines.toString(), 180_000)
        p.main.parentFile?.deleteRecursively()
        if (r.out.contains("Success")) return Res.OK
        val why = Regex("INSTALL_\\w+").find(r.text)?.value
        return Res.fail(
            when (why) {
                "INSTALL_FAILED_VERSION_DOWNGRADE" ->
                    "You have a newer version, and Android won't go back."
                "INSTALL_FAILED_UPDATE_INCOMPATIBLE" ->
                    "It's signed by someone else than the one you have. Remove that one first."
                "INSTALL_FAILED_NO_MATCHING_ABIS" -> "It's made for another kind of processor."
                "INSTALL_FAILED_OLDER_SDK" -> "It needs a newer Android."
                "INSTALL_FAILED_INSUFFICIENT_STORAGE" -> "Not enough space."
                else -> "Android refused: ${why ?: r.reason}"
            }
        )
    }
}

/** What an app is made with and who else is inside, from its files and its list of parts. */
object XRay {
    private val kits =
        listOf(
            "libflutter.so" to "Flutter",
            "libreactnativejni.so" to "React Native",
            "libreactnative.so" to "React Native",
            "libhermes.so" to "React Native",
            "libunity.so" to "Unity",
            "libUE4.so" to "Unreal Engine",
            "libUnreal.so" to "Unreal Engine",
            "libgodot_android.so" to "Godot",
            "libmonodroid.so" to ".NET",
            "libgdx.so" to "libGDX",
            "libcocos2dcpp.so" to "Cocos2d",
            "assets/www/index.html" to "a web page inside (Cordova)",
            "assets/public/index.html" to "a web page inside (Capacitor)",
            "assets/composeResources" to "Compose Multiplatform",
            "androidx.compose.ui_ui.version" to "Jetpack Compose",
        )
    private val guests =
        listOf(
            "com.google.firebase.analytics" to "Google Analytics",
            "com.google.android.gms.measurement" to "Google Analytics",
            "com.google.android.gms.ads" to "Google Ads",
            "com.google.firebase.crashlytics" to "Crashlytics",
            "com.facebook.ads" to "Facebook Ads",
            "com.facebook" to "Facebook",
            "com.appsflyer" to "AppsFlyer",
            "com.adjust.sdk" to "Adjust",
            "io.branch" to "Branch",
            "com.applovin" to "AppLovin",
            "com.unity3d.ads" to "Unity Ads",
            "com.unity3d.services" to "Unity Ads",
            "com.ironsource" to "ironSource",
            "com.vungle" to "Vungle",
            "com.mbridge" to "Mintegral",
            "com.bytedance.sdk" to "Pangle",
            "com.inmobi" to "InMobi",
            "com.amazon.device.ads" to "Amazon Ads",
            "com.mixpanel" to "Mixpanel",
            "com.amplitude" to "Amplitude",
            "com.braze" to "Braze",
            "com.appboy" to "Braze",
            "com.onesignal" to "OneSignal",
            "com.segment" to "Segment",
            "com.clevertap" to "CleverTap",
            "com.kochava" to "Kochava",
            "com.singular" to "Singular",
            "io.sentry" to "Sentry",
            "com.bugsnag" to "Bugsnag",
            "com.microsoft.clarity" to "Microsoft Clarity",
            "com.yandex.metrica" to "Yandex",
            "com.flurry" to "Flurry",
            "com.urbanairship" to "Airship",
            "com.moengage" to "MoEngage",
        )

    fun madeWith(files: List<String>): String? {
        val hits = ArrayList<String>()
        for (f in files) try {
            ZipFile(f).use { z ->
                z.entries().asSequence().forEach { e ->
                    kits
                        .firstOrNull { it.first in e.name }
                        ?.let { if (it.second !in hits) hits += it.second }
                }
            }
        } catch (_: java.io.IOException) {}
        return hits.minByOrNull { h -> kits.indexOfFirst { it.second == h } }
    }

    fun guests(names: List<String>, own: String): List<String> =
        names
            .filter { !it.startsWith(own) }
            .mapNotNull { n -> guests.firstOrNull { n.startsWith(it.first) }?.second }
            .distinct()
            .sorted()
}

fun Page.appXray() {
    val box = a.column()
    fun open(p: String) {
        val pm = a.packageManager
        @Suppress("DEPRECATION")
        val i: PackageInfo =
            try {
                pm.getPackageInfo(
                    p,
                    PackageManager.GET_ACTIVITIES or
                        PackageManager.GET_SERVICES or
                        PackageManager.GET_RECEIVERS or
                        PackageManager.GET_PROVIDERS or
                        PackageManager.GET_SIGNING_CERTIFICATES or
                        PackageManager.MATCH_DISABLED_COMPONENTS,
                )
            } catch (_: Exception) {
                return a.say("Android didn't open that one.")
            }
        val ai = i.applicationInfo ?: return
        box.removeAllViews()
        box.addView(
            a.column {
                background = round(c.card, 26)
                setPadding(dp(20), dp(16), dp(20), dp(16))
                addView(appRow(p, p))
                fact(this, "Version", "${i.versionName ?: "?"} (${i.longVersionCode})")
                fact(
                    this,
                    "Made for Android",
                    "${droid(ai.targetSdkVersion)}, runs from ${droid(ai.minSdkVersion)}",
                )
                val from =
                    try {
                        pm.getInstallSourceInfo(p).installingPackageName
                    } catch (_: Exception) {
                        null
                    }
                fact(
                    this,
                    "Came from",
                    if (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0)
                        "The phone itself"
                    else
                        from?.let {
                            if (
                                it == "com.google.android.packageinstaller" ||
                                    it == "com.android.shell"
                            )
                                "A file"
                            else Apps.label(it)
                        } ?: "Unknown",
                )
                val day = java.text.DateFormat.getDateInstance()
                fact(this, "Installed", day.format(i.firstInstallTime))
                fact(this, "Updated", day.format(i.lastUpdateTime))
                val files = listOf(ai.sourceDir) + ai.splitSourceDirs.orEmpty()
                fact(
                    this,
                    "App size",
                    android.text.format.Formatter.formatShortFileSize(
                        a,
                        files.sumOf { File(it).length() },
                    ),
                )
                fun n(k: Int, one: String) = "$k $one${if (k == 1) "" else "s"}"
                fact(
                    this,
                    "Parts",
                    "${n(i.activities?.size ?: 0, "screen")}, ${n(i.services?.size ?: 0, "service")}, ${n(i.receivers?.size ?: 0, "listener")}",
                )
                val kit = a.text("Looking...", 16, 600)
                addView(
                    a.row {
                        addView(
                            a.text("Made with", 15, 400, c.soft),
                            LinearLayout.LayoutParams(0, WRAP, 1f),
                        )
                        addView(kit)
                        setPadding(0, dp(6), 0, dp(6))
                    }
                )
                Work.load({ XRay.madeWith(files) }) { kit.text = it ?: "Android's own tools" }
                i.signingInfo?.apkContentsSigners?.firstOrNull()?.let { s ->
                    val hash =
                        java.security.MessageDigest.getInstance("SHA-256")
                            .digest(s.toByteArray())
                            .joinToString("") { "%02X".format(it) }
                    wide(
                        a.text("Signed by $hash", 13, 400, c.soft).apply {
                            setTextIsSelectable(true)
                        },
                        8,
                    )
                }
            }
        )
        val names =
            listOf(
                    i.activities.orEmpty().map { it.name },
                    i.services.orEmpty().map { it.name },
                    i.receivers.orEmpty().map { it.name },
                    i.providers.orEmpty().map { it.name },
                )
                .flatten()
        val g = XRay.guests(names, p)
        box.wide(
            a.column {
                background = round(if (g.isEmpty()) c.card else c.third, 26)
                setPadding(dp(20), dp(16), dp(20), dp(16))
                val fg = if (g.isEmpty()) c.ink else c.onThird
                addView(
                    a.text(
                        if (g.isEmpty()) "No known trackers in its list of parts"
                        else "Who else is inside",
                        17,
                        700,
                        fg,
                    )
                )
                if (g.isNotEmpty()) wide(a.text(g.joinToString(", "), 16, 500, fg), 4)
            },
            12,
        )
        box.wide(
            Grid(a, dp(8), 2).apply {
                addView(
                    a.button("Open") {
                        pm.getLaunchIntentForPackage(p)?.let { a.open(it) }
                            ?: a.say("It has no screen to open.")
                    }
                )
                addView(
                    a.button("Android's page") {
                        a.open(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:$p"),
                            )
                        )
                    }
                )
                if (Apps.untouchable(p) == null) {
                    addView(a.button("Stop it") { shell("am force-stop ${q(p)}", "Stopped") })
                    addView(
                        a.button("Clear its cache") {
                            shell("pm clear --cache-only ${q(p)}", "Cache cleared")
                        }
                    )
                }
            },
            14,
        )
    }
    button("Pick an app", R.drawable.ic_apps, Screen.Style.MAIN, 18) {
        pickApps("Look at which app?", false) { it.firstOrNull()?.let(::open) }
    }
    add(box, 16)
    note(
        "Trackers are guessed from the names of its parts. A tracker that hides its name won't show, so an empty list isn't a promise."
    )
}

private fun droid(sdk: Int) =
    when (sdk) {
        in 21..22 -> "5"
        23 -> "6"
        in 24..25 -> "7"
        in 26..27 -> "8"
        28 -> "9"
        in 29..30 -> "${sdk - 19}"
        in 31..32 -> "12"
        in 33..40 -> "${sdk - 20}"
        else -> if (sdk < 21) "4 or older" else "$sdk"
    }

/** Runs a command from a button and says how it went. */
fun Page.shell(cmd: String, done: String) {
    if (!Shell.ready) return a.say(Shell.needText())
    io {
        Bus.report(
            Shell.run(cmd).let {
                if (it.refused) Res.fail("Android refused: ${it.reason}") else Res(true, done)
            }
        )
    }
}

/** The app that is on screen. */
object Front {
    class Seen(val pkg: String, val screen: String, val task: Int)

    fun seen(): Seen? {
        val o = Shell.run("dumpsys activity activities | grep -m1 -E 'ResumedActivity[:=]'").out
        val m = Regex("([\\w.]+)/([\\w.$]+)[ }].*?t(\\d+)").find(o) ?: return null
        return Seen(
            m.groupValues[1],
            m.groupValues[2].let { if (it.startsWith(".")) m.groupValues[1] + it else it },
            m.groupValues[3].toInt(),
        )
    }

    fun close(): Res {
        if (!Shell.ready) return Res.fail(Shell.needText())
        val s = seen() ?: return Res.fail("Couldn't tell which app is open.")
        Apps.untouchable(s.pkg)?.let {
            return Res.fail("${Apps.label(s.pkg)} has to stay. $it.")
        }
        val r = Shell.run("cmd statusbar collapse; am force-stop ${q(s.pkg)}")
        return if (r.refused) Res.fail(r.reason) else Res(true, "Closed ${Apps.label(s.pkg)}")
    }

    fun pin(): Res {
        if (!Shell.ready) return Res.fail(Shell.needText())
        val locked = Shell.run("dumpsys activity activities | grep -m1 mLockTaskModeState").out
        if (locked.isNotBlank() && "NONE" !in locked)
            return Shell.run("am task lock stop").let {
                if (it.refused) Res.fail(it.reason) else Res(true, "You can leave again")
            }
        val s = seen() ?: return Res.fail("Couldn't tell which app is open.")
        val r = Shell.run("cmd statusbar collapse; sleep 0.4; am task lock ${s.task}")
        return if (r.refused) Res.fail(r.reason)
        else Res(true, "Locked in ${Apps.label(s.pkg)}. Tap the tile again to leave.")
    }
}

fun Page.closeFront() {
    button(
        "Close the app behind this one",
        R.drawable.ic_cancel_presentation,
        Screen.Style.MAIN,
        18,
    ) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        a.say("Go to the app. It closes in 4 seconds.")
        Work.slow {
            Thread.sleep(4000)
            Bus.report(Front.close())
        }
    }
    note(
        "Made for a tile: open quick settings over a frozen app and tap it.",
        R.drawable.ic_widgets,
    )
    note("It really stops the app, not only hides it. A game may lose what it didn't save.")
    how("The same as Force stop on the app's page.", "am force-stop com.example.app")
}

fun Page.whatScreen() {
    val out = card(18) {}
    val seen = LinkedHashMap<String, String>()
    fun show() {
        out.removeAllViews()
        if (seen.isEmpty())
            out.addView(
                a.text(
                    "Press the button, then walk through any app for 10 seconds.",
                    15,
                    400,
                    c.soft,
                )
            )
        seen.forEach { (s, p) -> out.addView(appRow(p, s.removePrefix(p)) { copyText(s) }) }
    }
    show()
    button("Watch for 10 seconds", R.drawable.ic_visibility, Screen.Style.MAIN) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        seen.clear()
        a.say("Go and open something")
        Work.slow {
            repeat(14) {
                Front.seen()
                    ?.takeIf { it.pkg != app.packageName }
                    ?.let { s -> Work.ui { seen[s.screen] = s.pkg } }
                Thread.sleep(500)
            }
            Work.ui { show() }
            Bus.say("Done. Come back to see the names.")
        }
    }
    note(
        "Shows the real name of each screen, for shortcuts, automation apps and bug reports. Tap one to copy it."
    )
}

fun Page.copyText(s: String) {
    a.getSystemService(android.content.ClipboardManager::class.java)
        .setPrimaryClip(android.content.ClipData.newPlainText("Android Toolbox", s))
    if (android.os.Build.VERSION.SDK_INT < 33) a.say("Copied")
}

fun Page.pinApp() {
    button("Lock the app behind this one", R.drawable.ic_lock, Screen.Style.MAIN, 18) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        a.say("Go to the app. It locks in 4 seconds.")
        Work.slow {
            Thread.sleep(4000)
            Bus.report(Front.pin())
        }
    }
    button("Unlock", R.drawable.ic_lock_open, top = 10) { shell("am task lock stop", "Unlocked") }
    note(
        "For handing your phone to a kid or a friend. Home, recents and notifications stop working until you leave."
    )
    note(
        "To leave, hold back and recents together, or swipe up and hold. The tile works too.",
        R.drawable.ic_info,
    )
    how(
        "It's Android's app pinning, without going through the recent apps.",
        "am task lock 42",
        "am task lock stop",
    )
}

fun Page.linkOpeners() {
    val list = a.column()
    button("Keep apps away from links", R.drawable.ic_link_off, Screen.Style.MAIN, 18) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        pickApps("Which ones stop opening links?", true) { apps ->
            io {
                var bad: Res? = null
                for (p in apps) Ledger.run(
                        "links",
                        "links/$p",
                        "Links: ${Apps.label(p)}",
                        "pm set-app-links-allowed --user 0 --package ${q(p)} false",
                        listOf("pm set-app-links-allowed --user 0 --package ${q(p)} true"),
                    )
                    .let { if (!it.ok) bad = it }
                Bus.report(bad ?: Res(true, "Their links open in your browser now"))
                Bus.changed()
            }
        }
    }
    card { addView(list) }
    live {
        list.removeAllViews()
        val now = Ledger.all().filter { it.tool == "links" }
        if (now.isEmpty())
            list.addView(a.text("Every app may open its own links.", 15, 400, c.soft))
        for (e in now) list.addView(
            appRow(
                e.id.removePrefix("links/"),
                "Links go to the browser",
                a.iconButton(R.drawable.ic_undo, "Allow again") {
                    io {
                        Bus.report(Ledger.restore(e))
                        Bus.changed()
                    }
                },
            )
        )
    }
    note(
        "For when a link should open in your browser with its ad blocker, and not in the shop's app."
    )
    how(
        "Android has this per app under \"Open by default\", many taps deep.",
        "pm set-app-links-allowed --user 0 --package com.example.app false",
    )
}

object Keyboards {
    private val imm
        get() = app.getSystemService(InputMethodManager::class.java)

    fun all(): List<Pair<String, String>> =
        imm.enabledInputMethodList.map { it.id to it.loadLabel(app.packageManager).toString() }

    fun now(): String =
        Settings.Secure.getString(app.contentResolver, "default_input_method").orEmpty()

    fun use(id: String): Res =
        if (Shell.ready)
            Shell.run("ime set ${q(id)}").let { if (it.refused) Res.fail(it.reason) else Res.OK }
        else Sys.put(Sys.SECURE, "default_input_method", id)

    fun next(): Res {
        val l = all()
        if (l.size < 2) return Res.fail("There's only one keyboard turned on.")
        val n = l[(l.indexOfFirst { it.first == now() } + 1) % l.size]
        return use(n.first).then { Res(true, n.second) }
    }
}

fun Page.keyboardSwitch() {
    chips("Now", Keyboards.all(), { Keyboards.now() }) { id ->
        io {
            Bus.report(Keyboards.use(id).then { Res(true, "Switched") })
            Work.ui { update() }
        }
    }
    val f = a.field("Try it here") {}
    add(f, 14)
    button("Turn on more keyboards", R.drawable.ic_keyboard) {
        a.open(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
    }
    note(
        "As a tile, each tap goes to the next keyboard. Good for a second one with other languages, or for passwords.",
        R.drawable.ic_widgets,
    )
    how("The keyboard is one setting.", "ime set com.example/.Keyboard")
}

/** Usage access is a switch in Settings. With Shizuku, one tap here does it. */
private fun Page.usage(then: () -> Unit) {
    fun ok() =
        a.getSystemService(android.app.AppOpsManager::class.java)
            .unsafeCheckOpNoThrow("android:get_usage_stats", Process.myUid(), a.packageName) ==
            android.app.AppOpsManager.MODE_ALLOWED
    if (ok()) return then()
    val box = card(18, c.third) {}
    box.addView(a.text("Android keeps these numbers behind \"Usage access\".", 16, 500, c.onThird))
    box.addView(
        a.button("Allow it", style = Screen.Style.MAIN) {
            if (Shell.ready)
                io {
                    val r = Shell.run("cmd appops set ${a.packageName} GET_USAGE_STATS allow")
                    Thread.sleep(300)
                    Work.ui {
                        if (ok()) {
                            (box.parent as? android.view.ViewGroup)?.removeView(box)
                            then()
                        } else a.say(r.reason)
                    }
                }
            else a.open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        },
        LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(12) },
    )
}

private fun since(range: String): Long =
    Calendar.getInstance()
        .apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            when (range) {
                "week" -> add(Calendar.DAY_OF_YEAR, -6)
                "month" -> add(Calendar.DAY_OF_YEAR, -29)
            }
        }
        .timeInMillis

private val ranges = listOf("day" to "Today", "week" to "7 days", "month" to "30 days")

private fun Page.bars(list: LinearLayout, rows: List<Triple<String, Double, String>>) {
    list.removeAllViews()
    if (rows.isEmpty()) return list.addView(a.text("No numbers here yet.", 15, 400, c.soft))
    val top = rows.firstOrNull()?.second ?: 1.0
    for ((p, v, s) in rows) {
        list.addView(appRow(p, s))
        list.barUnder(BarView(a, (v / top).toFloat(), c.main, c.cardHigh))
    }
}

fun Page.appTime() {
    val list = a.column()
    val sum = a.text("", 34, 800, c.main)
    val line = a.text("Counting...", 15, 400, c.soft)
    val spot = a.column()
    add(spot, 6)
    val box =
        card(18) {
            addView(sum)
            addView(line)
            wide(list, 8)
        }
    fun load() {
        val from = since(cfg.str("range", "day"))
        Work.load({
            val um = a.getSystemService(UsageStatsManager::class.java)
            val e = um.queryEvents(from, System.currentTimeMillis())
            val ev = UsageEvents.Event()
            val began = HashMap<String, Long>()
            val total = HashMap<String, Long>()
            var unlocks = 0
            fun end(p: String, t: Long) {
                began.remove(p)?.let { total[p] = (total[p] ?: 0) + t - it }
            }
            while (e.hasNextEvent()) {
                e.getNextEvent(ev)
                when (ev.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        began.keys.toList().forEach {
                            if (it != ev.packageName) end(it, ev.timeStamp)
                        }
                        began.putIfAbsent(ev.packageName, ev.timeStamp)
                    }
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.ACTIVITY_STOPPED -> end(ev.packageName, ev.timeStamp)
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE ->
                        began.keys.toList().forEach { end(it, ev.timeStamp) }
                    UsageEvents.Event.KEYGUARD_HIDDEN -> unlocks++
                }
            }
            began.keys.toList().forEach { end(it, System.currentTimeMillis()) }
            total.entries
                .filter { it.value > 5000 && it.key != a.packageName }
                .sortedByDescending { it.value } to unlocks
        }) { (l, unlocks) ->
            fun t(ms: Long) =
                (ms / 60_000).let {
                    if (it < 1) "under a minute"
                    else if (it < 60) "$it min" else "${it / 60} h ${it % 60} min"
                }
            sum.text = t(l.sumOf { it.value })
            line.text = "Unlocked $unlocks ${if (unlocks == 1) "time" else "times"}"
            bars(list, l.take(15).map { Triple(it.key, it.value.toDouble(), t(it.value)) })
        }
    }
    box.visibility = android.view.View.GONE
    usage {
        box.visibility = android.view.View.VISIBLE
        load()
    }
    chips(null, ranges.take(2), { cfg.str("range", "day") }) {
        cfg.set("range", it)
        load()
    }
    note("Android only keeps the details for about a week. Nothing leaves your phone.")
}

fun Page.dataEaters() {
    val list = a.column()
    val box = card(18) { addView(list) }
    fun load() {
        list.removeAllViews()
        list.addView(a.text("Counting...", 15, 400, c.soft))
        val type =
            if (cfg.str("net", "mobile") == "mobile") ConnectivityManager.TYPE_MOBILE
            else ConnectivityManager.TYPE_WIFI
        Work.load({
            val m = HashMap<Int, Long>()
            try {
                @Suppress("DEPRECATION")
                val s =
                    a.getSystemService(NetworkStatsManager::class.java)
                        .querySummary(
                            type,
                            null,
                            since(cfg.str("range", "month")),
                            System.currentTimeMillis(),
                        )
                val b = NetworkStats.Bucket()
                while (s.hasNextBucket()) {
                    s.getNextBucket(b)
                    m[b.uid] = (m[b.uid] ?: 0) + b.rxBytes + b.txBytes
                }
                s.close()
            } catch (_: Exception) {}
            m.entries
                .filter { it.value > 50_000 && it.key >= 10000 }
                .sortedByDescending { it.value }
                .mapNotNull { e -> Apps.owner(e.key)?.let { it.first to e.value } }
                .take(16)
        }) { l ->
            if (l.isEmpty()) {
                list.removeAllViews()
                list.addView(a.text("Nothing used here.", 15, 400, c.soft))
            } else
                bars(
                    list,
                    l.map {
                        Triple(
                            it.first,
                            it.second.toDouble(),
                            android.text.format.Formatter.formatShortFileSize(a, it.second),
                        )
                    },
                )
        }
    }
    box.visibility = android.view.View.GONE
    usage {
        box.visibility = android.view.View.VISIBLE
        load()
    }
    pickThen("net", "mobile", listOf("mobile" to "Mobile data", "wifi" to "Wi-Fi")) { load() }
    pickThen("range", "month", ranges) { load() }
    if (Toolbox.of("fire") != null) note("App firewall can take the greedy ones offline.")
}

private fun Page.pickThen(
    key: String,
    def: String,
    options: List<Pair<String, String>>,
    then: () -> Unit,
) =
    chips(null, options, { cfg.str(key, def) }) {
        cfg.set(key, it)
        then()
    }

fun Page.appSizes() {
    val list = a.column()
    val box =
        card(18) {
            addView(list)
            list.addView(a.text("Measuring every app...", 15, 400, c.soft))
        }
    var loaded = false
    var all: List<Pair<String, LongArray>> = emptyList()
    fun size(b: Long) = android.text.format.Formatter.formatShortFileSize(a, b)
    fun show() {
        val by = cfg.str("by", "all")
        fun v(x: LongArray) =
            when (by) {
                "app" -> x[0]
                "data" -> x[1] - x[2]
                "cache" -> x[2]
                else -> x[0] + x[1]
            }
        if (loaded)
            bars(
                list,
                all.sortedByDescending { v(it.second) }
                    .take(20)
                    .filter { v(it.second) > 0 }
                    .map { Triple(it.first, v(it.second).toDouble(), size(v(it.second))) },
            )
    }
    box.visibility = android.view.View.GONE
    usage {
        box.visibility = android.view.View.VISIBLE
        Work.load({
            val sm = a.getSystemService(StorageStatsManager::class.java)
            (Apps.packages() - a.packageName).mapNotNull { i ->
                try {
                    sm.queryStatsForPackage(
                            android.os.storage.StorageManager.UUID_DEFAULT,
                            i,
                            Process.myUserHandle(),
                        )
                        .let {
                            i to longArrayOf(it.appBytes, it.getDataBytes(), it.getCacheBytes())
                        }
                } catch (_: Exception) {
                    null
                }
            }
        }) {
            all = it
            loaded = true
            show()
        }
    }
    pickThen(
        "by",
        "all",
        listOf(
            "all" to "Everything",
            "app" to "The app",
            "data" to "Its data",
            "cache" to "Its cache",
        ),
    ) {
        show()
    }
    note("Sweep clears every cache at once.")
}

fun Page.whoStarts() {
    val list = a.column()
    card(18) { addView(list) }
    val limited = {
        Ledger.all().filter { it.tool == "rest" }.map { it.id.removePrefix("rest/") }.toSet()
    }
    Work.load({
        val pm = a.packageManager
        listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED)
            .flatMap { pm.queryBroadcastReceivers(Intent(it), 0) }
            .map { it.activityInfo.packageName }
            .distinct()
            .filter {
                it != a.packageName &&
                    pm.getApplicationInfo(it, 0).flags and
                        android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0
            }
            .sortedBy { Apps.label(it).lowercase() }
    }) { l ->
        val held = limited()
        list.addView(
            a.text(if (l.isEmpty()) "None of your apps" else "${l.size} of your apps", 17, 700)
        )
        l.forEach {
            list.addView(appRow(it, if (it in held) "Limited, so it can't stay" else null))
        }
    }
    button("Limit some of them", R.drawable.ic_hourglass_bottom) { ToolActivity.open(a, "rest") }
    note(
        "They asked Android to wake them when the phone starts. Android has no switch for that, but a limited app can't keep running after it."
    )
}

fun Page.notificationLog() {
    button("Open the history", R.drawable.ic_history, Screen.Style.MAIN, 18) {
        a.open(Intent("android.settings.NOTIFICATION_HISTORY"))
    }
    note(
        "Once it's on, Android remembers every notification for a day, also the ones you swiped away or that someone deleted. Turn it on before you need it."
    )
    how(
        "One setting that is off on most phones.",
        "settings put secure notification_history_enabled 1",
    )
}
