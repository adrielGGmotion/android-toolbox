package io.github.adrielggmotion.toolbox

import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Pages of the Apps group.

fun Page.freezer() {
    val list = a.column()
    button("Pick apps", R.drawable.ic_apps, Screen.Style.MAIN, 18) {
        pickApps("Which ones to freeze?", true, FreezePlug.picked(), true) {
            save("apps", it.joinToString(","))
        }
    }
    card(14) { addView(list) }
    live {
        list.removeAllViews()
        val apps = FreezePlug.picked()
        if (apps.isEmpty())
            list.addView(
                a.text(
                    "No apps picked yet. Good ones: apps you open once a month and that never stop running.",
                    15,
                    400,
                    c.soft,
                )
            )
        for (p in apps) {
            val frozen = Ledger.all().any { it.id == "freeze/$p" }
            list.addView(
                appRow(
                    p,
                    if (frozen) "Frozen" else "Awake",
                    if (frozen)
                        a.button("Open") {
                            io {
                                val r = FreezePlug.thaw(p)
                                Work.ui {
                                    if (!r.ok) Bus.report(r)
                                    else
                                        a.packageManager.getLaunchIntentForPackage(p)?.let {
                                            a.open(it)
                                        } ?: a.say("${Apps.label(p)} has no screen to open.")
                                }
                                Bus.changed()
                            }
                        }
                    else null,
                )
            )
        }
    }
    pick("How", "how", "suspend", listOf("suspend" to "Pause it", "disable" to "Turn it off"))
    note(
        "Paused apps stay on your home screen in gray and can't run or notify. Turned off apps disappear until you thaw them, and lose their spot on the home screen."
    )
    how(
        "Two of Android's own ways to stop an app without deleting anything.",
        "pm suspend com.example.app",
        "pm disable-user --user 0 com.example.app",
    )
}

private class Rest(val id: String, val name: String, val cmd: (String) -> String)

private val rests =
    listOf(
        Rest("limit", "Limited") { "cmd appops set $it RUN_ANY_IN_BACKGROUND ignore" },
        Rest("strict", "Strict") {
            "cmd appops set $it RUN_ANY_IN_BACKGROUND ignore; am set-standby-bucket $it restricted"
        },
    )

fun Page.backgroundLimits() {
    val list = a.column()
    pick("Level", "level", "limit", rests.map { it.id to it.name })
    button("Limit apps", R.drawable.ic_add, Screen.Style.MAIN) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        pickApps("Which ones to limit?", true, guard = true) { apps ->
            io {
                val rest = rests.first { it.id == cfg.str("level", "limit") }
                var bad: Res? = null
                for (p in apps) Ledger.run(
                        "rest",
                        "rest/$p",
                        "${rest.name}: ${Apps.label(p)}",
                        rest.cmd(q(p)),
                        listOf(
                            "cmd appops set ${q(p)} RUN_ANY_IN_BACKGROUND default; am set-standby-bucket ${q(p)} active"
                        ),
                    )
                    .let { if (!it.ok) bad = it }
                Bus.report(
                    bad
                        ?: Res(
                            true,
                            "Limited ${apps.size} ${if (apps.size == 1) "app" else "apps"}",
                        )
                )
                Bus.changed()
            }
        }
    }
    card { addView(list) }
    live {
        list.removeAllViews()
        val now = Ledger.all().filter { it.tool == "rest" }
        if (now.isEmpty())
            list.addView(a.text("No app is limited by Android Toolbox.", 15, 400, c.soft))
        for (e in now) list.addView(
            appRow(
                e.id.removePrefix("rest/"),
                e.label.substringBefore(':'),
                a.iconButton(R.drawable.ic_undo, "Remove the limit") {
                    io {
                        Bus.report(Ledger.restore(e))
                        Bus.changed()
                    }
                },
            )
        )
    }
    note(
        "Limited apps can't start work after you leave them. Strict also lets them wake up only about once a day. Chats and alarms may come late, so leave those out.",
        R.drawable.ic_warning,
    )
    how(
        "The same as \"Restricted\" in the battery settings of an app, for many at once. Strict adds Android's lowest standby bucket.",
        "cmd appops set com.example.app RUN_ANY_IN_BACKGROUND ignore",
        "am set-standby-bucket com.example.app restricted",
    )
}

private class Hog(
    val pkg: String,
    val cpu: Float,
    val pids: List<Int>,
    val mb: Int,
    val parts: Map<String, Int>? = null,
    val each: List<Int> = emptyList(),
)

/**
 * What each process really takes, in MB. The number in top counts everything it can see, so the
 * parts of Android that all apps share would be in there again for every process.
 */
private fun shares(pids: List<Int>): Map<Int, Map<String, Int>> =
    pids
        .chunked(6)
        .flatMap { some ->
            Shell.run(
                    "for p in ${some.joinToString(" ")}; do echo \"@\$p\"; dumpsys meminfo --local -s \$p; done",
                    20_000,
                )
                .out
                .split('@')
                .mapNotNull { part ->
                    val pid =
                        part.substringBefore('\n').trim().toIntOrNull() ?: return@mapNotNull null
                    val said =
                        Regex("(?m)^\\s*([A-Z][A-Za-z ]+):\\s+(\\d+)")
                            .findAll(part)
                            .associate { it.groupValues[1].trim() to it.groupValues[2].toInt() }
                            .toMutableMap()
                    Regex("TOTAL SWAP[^:]*:\\s+(\\d+)").find(part)?.let {
                        said["Swap"] = it.groupValues[1].toInt()
                    }
                    val all = said["TOTAL PSS"] ?: said["TOTAL"] ?: return@mapNotNull null
                    pid to said + (ALL to all)
                }
        }
        .toMap()

private const val ALL = "All"

/** The parts, in words. The rest of the sum is what Android itself adds. */
private val memoryParts =
    listOf(
        "Pictures and drawing" to listOf("Graphics"),
        "Its own data" to listOf("Java Heap", "Native Heap", "Stack", "Private Other"),
        "Program and files" to listOf("Code"),
        "Android's share" to listOf("System"),
    )

fun Page.hogs() {
    val list = a.column()
    val sum = a.text("Looking...", 15, 500, c.soft)
    val box =
        card(18) {
            addView(sum)
            wide(list, 6)
        }
    var open = true
    fun load() {
        if (waits(box)) return
        Work.load({
            val cores = Runtime.getRuntime().availableProcessors()
            val names = Apps.packages()
            Shell.run("top -b -n 2 -d 1 -m 500 -q -o PID,%CPU,RES,ARGS -s 2").out.lines().let { l ->
                // The first round of top counts since boot, the second is now.
                val rows =
                    l.map { it.trim().split(Regex("\\s+")) }
                        .filter { it.size >= 4 && it[0].toIntOrNull() != null }
                val second = rows.drop(rows.size / 2)
                second
                    .mapNotNull { r ->
                        val pkg =
                            r[3].substringBefore(':').takeIf { it in names }
                                ?: return@mapNotNull null
                        Hog(
                            pkg,
                            (r[1].toFloatOrNull() ?: 0f) / cores,
                            listOf(r[0].toInt()),
                            size(r[2]),
                        )
                    }
                    .groupBy { it.pkg }
                    .map { (p, g) ->
                        Hog(
                            p,
                            g.sumOf { it.cpu.toDouble() }.toFloat(),
                            g.flatMap { it.pids },
                            g.sumOf { it.mb },
                        )
                    }
                    .sortedWith(compareByDescending<Hog> { it.cpu }.thenByDescending { it.mb })
                    .let { all ->
                        (all.take(9) + all.sortedByDescending { it.mb }.take(9)).distinctBy {
                            it.pkg
                        }
                    }
                    .let { some ->
                        val real = shares(some.flatMap { it.pids })
                        some.map { h ->
                            val mine = h.pids.mapNotNull { real[it] }
                            if (mine.isEmpty()) h
                            else
                                Hog(
                                    h.pkg,
                                    h.cpu,
                                    h.pids,
                                    mine.sumOf { it[ALL] ?: 0 } / 1024,
                                    mine
                                        .flatMap { it.entries }
                                        .groupBy({ it.key }, { it.value })
                                        .mapValues { it.value.sum() / 1024 },
                                    mine.map { (it[ALL] ?: 0) / 1024 }.sortedDescending(),
                                )
                        }
                    }
                    .sortedWith(compareByDescending<Hog> { it.cpu }.thenByDescending { it.mb })
                    .take(14)
            }
        }) { hogs ->
            if (!open) return@load
            sum.text =
                if (hogs.isEmpty()) "Android didn't share the list."
                else "Processor and memory, most hungry first"
            list.removeAllViews()
            // Without an answer from Android it's the rough number, and it says so.
            for (h in hogs) list.addView(
                appRow(
                    h.pkg,
                    "%.1f%% processor, ".format(h.cpu) +
                        (if (h.parts == null) "up to ${h.mb} MB" else "${h.mb} MB"),
                    if (Apps.untouchable(h.pkg) != null) null
                    else
                        a.button("Stop") {
                            io {
                                Bus.report(
                                    Shell.run("am force-stop ${q(h.pkg)}").let {
                                        if (it.refused) Res.fail(it.reason)
                                        else Res(true, "Stopped ${Apps.label(h.pkg)}")
                                    }
                                )
                            }
                            list.postDelayed({ load() }, 1500)
                        },
                    h.parts?.let { p ->
                        {
                            a.sheet { _ ->
                                addView(a.text(Apps.label(h.pkg), 22, 700))
                                wide(
                                    a.text(
                                        "${h.mb} MB" +
                                            if (h.each.size > 1)
                                                ", in ${h.each.size} parts that run side by side: ${h.each.joinToString(", ")} MB"
                                            else "",
                                        15,
                                        400,
                                        c.soft,
                                    ),
                                    2,
                                )
                                for ((name, keys) in memoryParts) {
                                    val n = keys.sumOf { p[it] ?: 0 }
                                    fact(this, name, "$n MB")
                                    wide(
                                        BarView(
                                            a,
                                            n / maxOf(1f, h.mb.toFloat()),
                                            c.main,
                                            c.cardHigh,
                                        ),
                                        0,
                                    )
                                }
                                p["Swap"]
                                    ?.takeIf { it > 0 }
                                    ?.let {
                                        wide(
                                            a.text(
                                                "$it MB of it is packed away, because it isn't needed right now.",
                                                14,
                                                400,
                                                c.soft,
                                            ),
                                            12,
                                        )
                                    }
                            }
                        }
                    },
                )
            )
        }
    }
    closing += { open = false }
    load()
    button("Look again", R.drawable.ic_refresh) {
        sum.text = "Looking..."
        load()
    }
    note(
        "Memory is what each app really takes, with its part of what apps share. A full memory isn't bad: Android empties it when needed. The processor number is the one that drains the battery. Tap an app to see where its memory goes."
    )
    how(
        "It reads the same list as the top command, two times, one second apart. Then it asks Android what each of those apps really takes.",
        "top -b -n 2 -d 1",
        "dumpsys meminfo --local -s 1234",
    )
}

private fun size(s: String): Int =
    when {
        s.endsWith("G") -> ((s.dropLast(1).toFloatOrNull() ?: 0f) * 1024).toInt()
        s.endsWith("M") -> (s.dropLast(1).toFloatOrNull() ?: 0f).toInt()
        s.endsWith("K") -> ((s.dropLast(1).toFloatOrNull() ?: 0f) / 1024).toInt()
        else -> (s.toLongOrNull() ?: 0L).let { (it / 1_048_576).toInt() }
    }

fun Page.sweep() {
    flag(
        "Close background apps",
        "Only the ones Android calls safe to close. What you hear or see stays.",
        "kill",
        true,
    )
    flag(
        "Clear caches",
        "Temporary files of all apps. No logins or photos are lost.",
        "cache",
        true,
    )
    val b =
        button("Sweep now", R.drawable.ic_cleaning_services, Screen.Style.MAIN, 20) {
            val m = tool.need.missing()
            if (m != null) return@button ToolActions.needSheet(a, tool, m)
            a.say("Sweeping...")
            io { Bus.report(Sweeper.run()) }
        }
    b.contentDescription = "Sweep now"
    note(
        "This won't make the phone faster by itself. It's good when storage is almost full, or before a heavy game."
    )
    how("Two commands.", "am kill-all", "pm trim-caches 99999G")
}

fun Page.tuneUp() {
    val picked = a.column()
    card(18) { addView(picked) }
    var now: String? = null
    fun state(p: String, text: android.widget.TextView) =
        Work.load({
            // The section of one app starts with its name in brackets.
            val dump = Shell.run("dumpsys package dexopt | grep -A 12 -F ${q("[$p]")}").out
            Regex("status=([a-z-]+)").find(dump)?.groupValues?.get(1)
        }) {
            text.text =
                when (it) {
                    null -> "Android doesn't say how it's compiled"
                    "speed" -> "Fully compiled"
                    "speed-profile" -> "Compiled where you use it most"
                    "verify",
                    "run-from-apk",
                    "extract",
                    "quicken" -> "Not compiled, it warms up as you use it"
                    else -> "State: $it"
                }
        }
    val line = a.text("", 14, 400, c.soft)
    fun show() {
        picked.removeAllViews()
        val p = now
        if (p == null)
            return picked.addView(a.text("Pick an app that feels slow to open.", 15, 400, c.soft))
        picked.addView(appRow(p, null))
        line.text = "Checking..."
        (line.parent as? android.view.ViewGroup)?.removeView(line)
        picked.addView(line)
        state(p, line)
    }
    show()
    fun work(what: String, cmd: String, p: String) {
        line.text = "$what... this can take a minute"
        io {
            val r = Shell.run("cmd package compile $cmd ${q(p)}", 180_000)
            Bus.report(
                if (r.refused || !r.out.contains("Success"))
                    Res.fail("Android refused: ${r.reason}")
                else Res(true, "Done")
            )
            Work.ui { if (now == p) state(p, line) }
        }
    }
    button("Pick an app", R.drawable.ic_apps, Screen.Style.MAIN) {
        val m = tool.need.missing()
        if (m != null) ToolActions.needSheet(a, tool, m)
        else
            pickApps("Tune up which app?", false) {
                now = it.firstOrNull()
                show()
            }
    }
    buttons(
        "Compile all of it" to
            {
                now?.let { work("Compiling", "-m speed -f", it) } ?: a.say("Pick an app first.")
            },
        "Back to normal" to
            {
                now?.let { work("Resetting", "--reset", it) } ?: a.say("Pick an app first.")
            },
    )
    note(
        "Android compiles apps little by little, at night, while charging. This does it now. The app opens faster and takes more storage. An update of the app starts it over."
    )
    how(
        "It asks Android's package manager to compile the app.",
        "cmd package compile -m speed -f com.example.app",
        "cmd package compile --reset com.example.app",
    )
}

fun Page.appLanguage() {
    val langs =
        listOf(
            "" to "Same as phone",
            "pt-BR" to "Português (Brasil)",
            "en-US" to "English",
            "es-419" to "Español",
            "fr-FR" to "Français",
            "it-IT" to "Italiano",
            "de-DE" to "Deutsch",
            "ja-JP" to "日本語",
            "ko-KR" to "한국어",
        )
    val picked = a.column()
    card(18) { addView(picked) }
    var now: String? = null
    var tag = ""
    fun show() {
        picked.removeAllViews()
        picked.addView(
            now?.let {
                appRow(
                    it,
                    if (tag.isEmpty()) "Same as the phone"
                    else java.util.Locale.forLanguageTag(tag).displayName,
                )
            } ?: a.text("Pick an app, then a language.", 15, 400, c.soft)
        )
        update()
    }
    show()
    button("Pick an app", R.drawable.ic_apps, Screen.Style.MAIN) {
        val m = tool.need.missing()
        if (m != null) ToolActions.needSheet(a, tool, m)
        else
            pickApps("Which app?", false) { l ->
                now = l.firstOrNull()
                now?.let { p ->
                    Work.load({
                        Regex("\\[(.*)]")
                            .find(Shell.run("cmd locale get-app-locales ${q(p)}").out)
                            ?.groupValues
                            ?.get(1)
                            .orEmpty()
                    }) {
                        tag = it
                        show()
                    }
                }
            }
    }
    fun set(to: String) {
        val p = now ?: return a.say("Pick an app first.")
        val was = tag
        io {
            val e = Ledger.all().firstOrNull { it.id == "lang/$p" }
            val r =
                if (to.isEmpty() && e != null && e.undo.first().endsWith("--locales ''"))
                    Ledger.restore(e)
                else
                    Ledger.run(
                        "lang",
                        "lang/$p",
                        "Language: ${Apps.label(p)}",
                        "cmd locale set-app-locales ${q(p)} --user 0 --locales ${q(to)}",
                        listOf("cmd locale set-app-locales ${q(p)} --user 0 --locales ${q(was)}"),
                    )
            if (r.ok) tag = to
            Bus.report(if (r.ok) Res(true, "Close and open the app to see it") else r)
            Work.ui { show() }
        }
    }
    chips("Language", langs, { if (now == null) null else tag }) { set(it ?: "") }
    val f = a.field("Another one, like nl-NL") { if (it.isNotBlank()) set(it.trim()) }
    add(f, 14)
    button("Use this code") { if (f.text.isNotBlank()) set(f.text.trim().toString()) }
    note(
        "Settings only offers this for apps that list their languages. This works for the others too, as long as the app has the language inside."
    )
    how(
        "Android keeps a language for each app.",
        "cmd locale set-app-locales com.example.app --locales pt-BR",
    )
}

fun Page.gameTuning() {
    val picked = a.column()
    card(18) { addView(picked) }
    var now: String? = cfg.str("app", "").ifEmpty { null }
    fun show() {
        picked.removeAllViews()
        picked.addView(
            now?.let { p ->
                appRow(p, if (Ledger.all().any { it.id == "game/$p" }) "Tuned" else "Normal")
            } ?: a.text("Pick a game.", 15, 400, c.soft)
        )
    }
    live { show() }
    button("Pick a game", R.drawable.ic_sports_esports, Screen.Style.MAIN) {
        pickApps("Which game?", false, games = true) {
            now = it.firstOrNull()
            cfg.set("app", now ?: "")
            update()
        }
    }
    pick(
        "Resolution",
        "scale",
        "0.75",
        listOf(
            "disable" to "Full",
            "0.9" to "90%",
            "0.75" to "75%",
            "0.6" to "60%",
            "0.5" to "Half",
        ),
    )
    pick(
        "Frames",
        "fps",
        "0",
        listOf("0" to "No limit", "30" to "30", "40" to "40", "60" to "60", "90" to "90"),
    )
    button("Apply", R.drawable.ic_check, top = 20) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        val p = now ?: return@button a.say("Pick a game first.")
        if (!Apps.isGame(p))
            return@button a.say(
                "${Apps.label(p)} doesn't call itself a game, so Android won't tune it."
            )
        io {
            Bus.report(
                Ledger.run(
                        "game",
                        "game/$p",
                        "Tuned: ${Apps.label(p)}",
                        "cmd game set --downscale ${cfg.str("scale", "0.75")} --fps ${cfg.str("fps", "0")} ${q(p)} && cmd game mode custom ${q(p)} && am force-stop ${q(p)}",
                        listOf(
                            "cmd game reset ${q(p)}; cmd game mode standard ${q(p)}; am force-stop ${q(p)}"
                        ),
                    )
                    .let { if (it.ok) Res(true, "Done. Open the game again.") else it }
            )
            Bus.changed()
        }
    }
    button("Back to normal", R.drawable.ic_undo, top = 10) {
        val e =
            Ledger.all().firstOrNull { it.id == "game/$now" }
                ?: return@button a.say("Nothing to undo.")
        io {
            Bus.report(Ledger.restore(e))
            Bus.changed()
        }
    }
    note(
        "Android only does this for apps that call themselves games. " +
            if (isSamsung) "Samsung also has Game Booster, and the two may argue." else ""
    )
    how(
        "Android's game service can shrink what a game draws and cap its frames.",
        "cmd game set --downscale 0.75 --fps 60 com.example.game",
    )
}

fun Page.floatingWindows() {
    button("Open an app in a window", R.drawable.ic_picture_in_picture, Screen.Style.MAIN) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        pickApps("Open which app?", false) { l ->
            val p = l.firstOrNull() ?: return@pickApps
            val i =
                a.packageManager.getLaunchIntentForPackage(p)?.component
                    ?: return@pickApps a.say("${Apps.label(p)} has no screen to open.")
            io {
                val r =
                    Shell.run(
                        "am start --windowingMode 5 -f 0x18000000 -n ${q(i.flattenToShortString())}"
                    )
                if (r.refused) Bus.say("Android refused: ${r.reason}")
            }
        }
    }
    note(
        "The switch above lets every app change size, even the ones that say no. Android reads it when the phone starts, so restart once after turning it on." +
            if (isSamsung)
                " On Samsung the button often works right away, because One UI has pop-up view built in."
            else ""
    )
    how(
        "Freeform mode is inside Android, but hidden on phones.",
        "settings put global enable_freeform_support 1",
        "settings put global force_resizable_activities 1",
        "am start --windowingMode 5 -n app/.Screen",
    )
}

fun Page.apkGrabber() {
    button("Pick an app", R.drawable.ic_apps, Screen.Style.MAIN) {
        pickApps("Save which app?", false) { l ->
            val p = l.firstOrNull() ?: return@pickApps
            a.say("Saving ${Apps.label(p)}...")
            Work.load({ grab(p) }) { r -> Bus.report(r) }
        }
    }
    note(
        "It goes to Downloads, in an Android Toolbox folder. Apps made of several parts are saved as one .apks file, which APK installer here can put on a phone."
    )
    note("Your data in the app isn't inside. Paid apps may still ask the store if you bought them.")
}

private fun grab(p: String): Res {
    val info = app.packageManager.getPackageInfo(p, PackageManager.MATCH_DISABLED_COMPONENTS)
    val parts =
        listOf(File(info.applicationInfo!!.sourceDir)) +
            info.applicationInfo!!.splitSourceDirs.orEmpty().map { File(it) }
    val one = parts.size == 1
    val name =
        Apps.label(p).replace(Regex("[^\\w .-]"), "").trim().ifEmpty { p } +
            " ${info.versionName ?: ""}".trimEnd() +
            if (one) ".apk" else ".apks"
    val cr = app.contentResolver
    val uri =
        cr.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(
                    MediaStore.Downloads.MIME_TYPE,
                    if (one) "application/vnd.android.package-archive"
                    else "application/octet-stream",
                )
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/Android Toolbox",
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            },
        ) ?: return Res.fail("Couldn't make a file in Downloads.")
    return try {
        cr.openOutputStream(uri)!!.use { out ->
            if (one) parts[0].inputStream().use { it.copyTo(out) }
            else
                ZipOutputStream(out).use { z ->
                    z.setLevel(0) // Already compressed inside.
                    for (f in parts) {
                        z.putNextEntry(ZipEntry(f.name))
                        f.inputStream().use { it.copyTo(z) }
                        z.closeEntry()
                    }
                }
        }
        cr.update(
            uri,
            ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
            null,
            null,
        )
        Res(true, "Saved $name in Downloads, Android Toolbox")
    } catch (e: java.io.IOException) {
        cr.delete(uri, null, null)
        Res.fail("Couldn't save it: ${e.message}")
    }
}

fun Page.secretScreens() {
    head("In Android")
    val known =
        listOf(
                "Phone and signal tests" to
                    Intent()
                        .setClassName("com.android.phone", "com.android.phone.settings.RadioInfo"),
                "Notification history" to Intent("android.settings.NOTIFICATION_HISTORY"),
                "WebView picker" to Intent("android.settings.WEBVIEW_SETTINGS"),
                "Developer options" to Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
                "Usage access" to Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
                "Battery exceptions" to
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                "Who can install apps" to Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
                "Physical keyboard" to Intent(Settings.ACTION_HARD_KEYBOARD_SETTINGS),
                "Regional preferences" to Intent("android.settings.REGIONAL_PREFERENCES_SETTINGS"),
                "Cast" to Intent(Settings.ACTION_CAST_SETTINGS),
                "Volume panel" to Intent(Settings.Panel.ACTION_VOLUME),
                "Internet panel" to Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY),
                "Radio certificates" to Intent(Settings.ACTION_SHOW_REGULATORY_INFO),
            )
            .filter { (_, i) ->
                a.packageManager.resolveActivity(i, 0)?.activityInfo?.exported == true
            }
    links(known.map { (n, i) -> Triple(n, null) { a.open(i) } })
    head("In your apps")
    val list = a.column()
    button("Pick an app", R.drawable.ic_apps, Screen.Style.MAIN, 10) {
        pickApps("Look inside which app?", false) { l ->
            val p = l.firstOrNull() ?: return@pickApps
            Work.load({
                a.packageManager
                    .getPackageInfo(p, PackageManager.GET_ACTIVITIES)
                    .activities
                    .orEmpty()
                    .filter { it.exported && it.enabled && it.permission == null }
                    .sortedBy { it.name }
            }) { acts ->
                list.removeAllViews()
                list.addView(
                    appRow(
                        p,
                        if (acts.isEmpty()) "No open screens"
                        else
                            "${acts.size} open ${if (acts.size == 1) "screen" else "screens"}. Hold one to put it on your home screen",
                    )
                )
                for (act in acts.take(150)) {
                    val short = act.name.substringAfterLast('.')
                    val i =
                        Intent(Intent.ACTION_MAIN)
                            .setClassName(p, act.name)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    list.wide(
                        a.column {
                            background = pressable(round(c.cardHigh, 16), c.ink, 16)
                            setPadding(dp(16), dp(10), dp(16), dp(10))
                            minimumHeight = dp(52)
                            addView(a.text(act.loadLabel(a.packageManager).toString(), 16, 600))
                            addView(a.text(short, 13, 400, c.soft))
                            setOnClickListener { a.open(i, "That screen didn't want to open.") }
                            setOnLongClickListener {
                                a.getSystemService(ShortcutManager::class.java)
                                    .requestPinShortcut(
                                        ShortcutInfo.Builder(a, act.name)
                                            .setShortLabel(act.loadLabel(a.packageManager))
                                            .setIntent(i)
                                            .setIcon(
                                                Icon.createWithResource(
                                                    a,
                                                    R.drawable.ic_shortcut_door,
                                                )
                                            )
                                            .build(),
                                        null,
                                    )
                                true
                            }
                        },
                        8,
                    )
                }
            }
        }
    }
    card {
        addView(list)
        list.addView(
            a.text(
                "Every app has screens that other apps may open. Many have no button anywhere.",
                15,
                400,
                c.soft,
            )
        )
    }
    note(
        "Some of these expect to be opened by their own app, and close or show nothing without it. That's normal."
    )
}
