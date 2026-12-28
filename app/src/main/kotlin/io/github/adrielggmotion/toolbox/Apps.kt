package io.github.adrielggmotion.toolbox

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

class AppItem(
    val pkg: String,
    val label: String,
    val system: Boolean,
    val opens: Boolean,
    val game: Boolean,
)

object Apps {
    /**
     * Drawn once at the size they show, 6 MB of them at most. As they come from the apps, each can
     * take a whole megabyte.
     */
    private val icons =
        object : LruCache<String, Bitmap>(6 shl 20) {
            override fun sizeOf(key: String, b: Bitmap) = b.allocationByteCount
        }

    fun forgetIcons() = icons.evictAll()

    fun small(d: Drawable, px: Int) =
        Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also {
            d.setBounds(0, 0, px, px)
            d.draw(Canvas(it))
        }

    fun list(): List<AppItem> {
        val pm = app.packageManager
        val open =
            pm.queryIntentActivities(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                    PackageManager.MATCH_DISABLED_COMPONENTS,
                )
                .map { it.activityInfo.packageName }
                .toSet()
        return pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
            .filter { it.packageName != app.packageName }
            .map {
                AppItem(
                    it.packageName,
                    pm.getApplicationLabel(it).toString(),
                    it.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    it.packageName in open,
                    isGame(it),
                )
            }
            .sortedBy { it.label.lowercase() }
            .also { Work.tidySoon() }
    }

    /** Only the names Android uses. Much lighter than [list], which has to open every app. */
    fun packages(): Set<String> =
        app.packageManager
            .getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
            .map { it.packageName }
            .toSet()

    /**
     * An app by its number, and if it's the copy in another profile. Android doesn't say who that
     * is, but the last five digits are the same for both.
     */
    fun owner(uid: Int): Pair<String, Boolean>? {
        fun ask(u: Int) =
            try {
                app.packageManager.getPackagesForUid(u)?.firstOrNull()
            } catch (_: SecurityException) {
                null
            }
        if (uid % 100_000 < 10_000) return null
        val mine = android.os.Process.myUid() / 100_000
        return if (uid / 100_000 == mine) ask(uid)?.let { it to false }
        else ask(mine * 100_000 + uid % 100_000)?.let { it to true }
    }

    /** What to call a number that is no app of this profile. */
    fun ownerless(uid: Int) =
        when {
            uid == 0 -> "Android's core"
            uid == 2000 -> "Shizuku or adb"
            uid % 100_000 !in 10_000..19_999 -> "Android"
            uid >= 100_000 -> "An app in another profile"
            else -> "An app that is gone"
        }

    @Suppress("DEPRECATION")
    private fun isGame(i: ApplicationInfo) =
        i.category == ApplicationInfo.CATEGORY_GAME || i.flags and ApplicationInfo.FLAG_IS_GAME != 0

    fun isGame(pkg: String) =
        try {
            isGame(app.packageManager.getApplicationInfo(pkg, 0))
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

    fun label(pkg: String): String =
        try {
            app.packageManager.let {
                it.getApplicationLabel(
                        it.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
                    )
                    .toString()
            }
        } catch (_: PackageManager.NameNotFoundException) {
            pkg
        }

    fun installed(pkg: String) =
        try {
            app.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

    fun icon(pkg: String, into: ImageView, size: Int = 42) {
        val key = "$pkg/$size"
        into.tag = key
        icons.get(key)?.let {
            return into.setImageBitmap(it)
        }
        into.setImageDrawable(null)
        Work.load({
            val d =
                try {
                    app.packageManager.getApplicationIcon(pkg)
                } catch (_: PackageManager.NameNotFoundException) {
                    app.packageManager.defaultActivityIcon
                }
            d to
                try {
                    small(d, dp(size))
                } catch (_: IllegalArgumentException) {
                    null
                } // A picture that only the graphics chip can read.
        }) { (d, b) ->
            if (b != null) icons.put(key, b)
            Work.tidySoon()
            if (into.tag == key) if (b != null) into.setImageBitmap(b) else into.setImageDrawable(d)
        }
    }

    /** Freezing or limiting these can lock you out of the phone. */
    fun untouchable(pkg: String): String? {
        val pm = app.packageManager
        val launcher =
            pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                ?.activityInfo
                ?.packageName
        val keyboard =
            android.provider.Settings.Secure.getString(app.contentResolver, "default_input_method")
                ?.substringBefore('/')
        return when (pkg) {
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.phone",
            "com.android.shell",
            "com.google.android.gms",
            "com.android.providers.settings",
            "com.samsung.android.app.telephonyui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller" -> "The phone can't run without it"
            launcher -> "It's your home screen"
            keyboard -> "It's your keyboard"
            "moe.shizuku.privileged.api",
            app.packageName -> "Then nothing could bring it back"
            else -> {
                val i =
                    try {
                        pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
                    } catch (_: PackageManager.NameNotFoundException) {
                        return null
                    }
                val core =
                    i.uid % 100000 < 10000 ||
                        i.flags and ApplicationInfo.FLAG_PERSISTENT != 0 ||
                        i.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                            Regex("provider|webview|overlay|networkstack|packageinstaller")
                                .containsMatchIn(pkg)
                if (core) "The phone can't run without it" else null
            }
        }
    }
}

/** Pick one app or several, with search. Gives the package names back. */
class PickAppActivity : Screen() {
    private var all: List<AppItem> = emptyList()
    private var shown: List<AppItem> = emptyList()
    private val picked = LinkedHashSet<String>()
    private var many = false
    private var guard = false
    private var query = ""
    private var which = "mine"
    private lateinit var list: ListView
    private lateinit var done: TextView
    private lateinit var top: LinearLayout
    private lateinit var empty: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        many = intent.getBooleanExtra(MANY, false)
        guard = intent.getBooleanExtra(GUARD, false)
        picked += (state?.getStringArray(PICKED) ?: intent.getStringArrayExtra(PICKED)).orEmpty()
        val chips = Flow(this)
        val games = intent.getBooleanExtra(GAMES, false)
        which = intent.getStringExtra(FIRST) ?: if (games) "games" else "mine"
        val kinds =
            (if (games) listOf("games" to "Games") else emptyList()) +
                listOf("mine" to "Your apps", "system" to "System", "all" to "All")
        fun paint() {
            chips.removeAllViews()
            kinds.forEach { (k, n) ->
                chips.addView(
                    Chip(this, c, n) {
                            which = k
                            paint()
                            filter()
                        }
                        .apply { isSelected = k == which }
                )
            }
        }
        paint()
        val f = field("Search apps") {}
        f.addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                override fun afterTextChanged(s: android.text.Editable) {
                    query = s.toString()
                    filter()
                }
            }
        )
        top = column {
            addView(
                row {
                    addView(
                        iconButton(R.drawable.ic_close, "Close", Color.TRANSPARENT) { finish() }
                    )
                    addView(
                        text(intent.getStringExtra(TITLE) ?: "Pick an app", 22, 700),
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(6) },
                    )
                }
            )
            wide(f, 8)
            wide(chips, 10)
        }
        list =
            ListView(this).apply {
                divider = null
                clipToPadding = false
                isVerticalScrollBarEnabled = false
                isFastScrollEnabled = true
                selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                adapter = rows
                setOnItemClickListener { _, _, i, _ -> tap(shown[i]) }
            }
        empty =
            text("Loading apps...", 16, 500, c.soft).apply { gravity = android.view.Gravity.CENTER }
        root.addView(
            column {
                addView(this@PickAppActivity.top)
                addView(
                    FrameLayout(context).apply {
                        addView(list)
                        addView(empty, FrameLayout.LayoutParams(FILL, FILL))
                    },
                    LinearLayout.LayoutParams(FILL, 0, 1f),
                )
            },
            FrameLayout.LayoutParams(FILL, FILL),
        )
        done = button("Done", R.drawable.ic_check, Style.MAIN) { give(picked.toList()) }
        done.visibility = if (many) View.VISIBLE else View.GONE
        root.addView(done, FrameLayout.LayoutParams(FILL, WRAP, android.view.Gravity.BOTTOM))
        Work.load({ Apps.list() }) {
            all = it
            filter()
        }
        count()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putStringArray(PICKED, picked.toTypedArray())
    }

    override fun onInsets() {
        top.setPadding(dp(14), insetTop + dp(8), dp(20), dp(8))
        list.setPadding(0, 0, 0, insetBottom + dp(if (many) 90 else 20))
        (done.layoutParams as FrameLayout.LayoutParams).setMargins(
            dp(20),
            0,
            dp(20),
            insetBottom + dp(16),
        )
        done.requestLayout()
    }

    private fun filter() {
        val q = query.trim().lowercase()
        shown =
            all.filter {
                    (if (which == "games" && q.isEmpty()) it.game
                    else
                        which == "all" ||
                            q.isNotEmpty() ||
                            (which == "system") == it.system && (!it.system || it.opens)) &&
                        (q.isEmpty() || q in it.label.lowercase() || q in it.pkg)
                }
                .sortedByDescending { it.pkg in picked && many }
        empty.text =
            if (all.isEmpty()) "Loading apps..."
            else if (which == "games" && q.isEmpty()) "No app here calls itself a game"
            else "No app like that"
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        rows.notifyDataSetChanged()
    }

    private fun count() {
        done.text = if (picked.isEmpty()) "Done" else "Done, ${picked.size} picked"
    }

    private fun tap(i: AppItem) {
        if (guard)
            Apps.untouchable(i.pkg)?.let {
                return say("${i.label} has to stay. $it.")
            }
        if (!many) return give(listOf(i.pkg))
        if (!picked.remove(i.pkg)) picked += i.pkg
        list.tick()
        count()
        rows.notifyDataSetChanged()
    }

    private fun give(l: List<String>) {
        setResult(RESULT_OK, Intent().putExtra(PICKED, l.toTypedArray()))
        finish()
    }

    private inner class Holder(
        val icon: ImageView,
        val name: TextView,
        val pkg: TextView,
        val check: ImageView,
    )

    private val rows =
        object : BaseAdapter() {
            override fun getCount() = shown.size

            override fun getItem(i: Int) = shown[i]

            override fun getItemId(i: Int) = shown[i].pkg.hashCode().toLong()

            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val v =
                    old
                        ?: row {
                            setPadding(dp(20), dp(8), dp(20), dp(8))
                            minimumHeight = dp(64)
                            val icon = ImageView(context)
                            addView(icon, LinearLayout.LayoutParams(dp(42), dp(42)))
                            gap(16)
                            val name =
                                text("", 16, 600).apply {
                                    maxLines = 1
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                }
                            val pkg =
                                text("", 13, 400, c.soft).apply {
                                    maxLines = 1
                                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                                }
                            addView(
                                column {
                                    addView(name)
                                    addView(pkg)
                                },
                                LinearLayout.LayoutParams(0, WRAP, 1f),
                            )
                            val check =
                                icon(R.drawable.ic_check, c.onMain, 22).apply {
                                    setPadding(dp(4), dp(4), dp(4), dp(4))
                                }
                            addView(
                                check,
                                LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                                    marginStart = dp(10)
                                },
                            )
                            tag = Holder(icon, name, pkg, check)
                        }
                val h = v.tag as Holder
                val item = shown[i]
                val on = item.pkg in picked
                h.name.text = item.label
                h.pkg.text = item.pkg
                Apps.icon(item.pkg, h.icon)
                h.check.visibility = if (many) View.VISIBLE else View.GONE
                h.check.background = round(if (on) c.main else c.cardHigh, 15)
                h.check.imageAlpha = if (on) 255 else 0
                v.contentDescription = item.label + if (on) ", picked" else ""
                return v
            }
        }

    companion object {
        const val MANY = "many"
        const val PICKED = "picked"
        const val TITLE = "title"
        const val GUARD = "guard"
        const val GAMES = "games"
        const val FIRST = "first"
    }
}

fun Page.pickApps(
    title: String,
    many: Boolean,
    before: Collection<String> = emptyList(),
    guard: Boolean = false,
    games: Boolean = false,
    first: String? = null,
    got: (List<String>) -> Unit,
) {
    a.onResult = { r, d ->
        if (r == android.app.Activity.RESULT_OK)
            got(d?.getStringArrayExtra(PickAppActivity.PICKED).orEmpty().toList())
    }
    @Suppress("DEPRECATION")
    a.startActivityForResult(
        Intent(a, PickAppActivity::class.java)
            .putExtra(PickAppActivity.TITLE, title)
            .putExtra(PickAppActivity.MANY, many)
            .putExtra(PickAppActivity.PICKED, before.toTypedArray())
            .putExtra(PickAppActivity.GUARD, guard)
            .putExtra(PickAppActivity.GAMES, games)
            .putExtra(PickAppActivity.FIRST, first),
        1,
    )
}

/** An app with its icon, one line and maybe a button at the end. */
fun Page.appRow(pkg: String, line: String?, end: View? = null, click: (() -> Unit)? = null): View =
    a.row {
        setPadding(0, dp(6), 0, dp(6))
        minimumHeight = dp(56)
        val i = ImageView(a)
        addView(i, LinearLayout.LayoutParams(dp(40), dp(40)))
        Apps.icon(pkg, i)
        gap(14)
        addView(
            a.column {
                addView(
                    a.text(Apps.label(pkg), 16, 600).apply {
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                )
                if (line != null) addView(a.text(line, 14, 400, c.soft))
            },
            LinearLayout.LayoutParams(0, WRAP, 1f),
        )
        end?.let { addView(it) }
        click?.let { f ->
            background = pressable(null, c.ink, 16)
            setOnClickListener { f() }
        }
    }

/** The same row for a part of the phone that isn't an app. */
fun Page.partRow(uid: Int, line: String): View = a.row {
    setPadding(0, dp(6), 0, dp(6))
    minimumHeight = dp(56)
    addView(
        a.icon(R.drawable.ic_adb, c.soft, 40).apply {
            background = round(c.cardHigh, 12)
            setPadding(dp(9), dp(9), dp(9), dp(9))
        }
    )
    gap(14)
    addView(
        a.column {
            addView(a.text(Apps.ownerless(uid), 16, 600))
            addView(a.text(line, 14, 400, c.soft))
        },
        LinearLayout.LayoutParams(0, WRAP, 1f),
    )
}

/** Freezes the picked apps, and thaws them on the way back. */
object FreezePlug : Plug("freeze") {
    fun picked(): List<String> =
        cfg.str("apps", "").split(',').filter { it.isNotEmpty() && Apps.installed(it) }

    private fun hard() = cfg.str("how", "suspend") == "disable"

    override fun isOn() = Ledger.has(id)

    override fun status() =
        if (isOn()) Ledger.all().count { it.tool == id }.let { "$it frozen" } else "Off"

    override fun plug(): Res {
        val apps = picked()
        if (apps.isEmpty()) return Res.fail("Pick the apps to freeze first.")
        // Apps that were taken off the list wake up again.
        Ledger.all()
            .filter { it.tool == id && it.id.removePrefix("freeze/") !in apps }
            .forEach { Ledger.restore(it) }
        var bad: Res? = null
        for (p in apps) freeze(p).let { if (!it.ok) bad = Res.fail("${Apps.label(p)}: ${it.msg}") }
        return bad ?: Res.OK
    }

    override fun unplug() = Ledger.restoreTool(id)

    private fun freeze(p: String): Res {
        Apps.untouchable(p)?.let {
            return Res.fail(it)
        }
        // Both undo steps, so it also works when the way of freezing was changed in between.
        return Ledger.run(
            id,
            "freeze/$p",
            "Frozen: ${Apps.label(p)}",
            if (hard()) "pm disable-user --user 0 ${q(p)}"
            else "am force-stop ${q(p)}; pm suspend --user 0 ${q(p)}",
            listOf("pm unsuspend --user 0 ${q(p)}; pm enable --user 0 ${q(p)}"),
        )
    }

    fun thaw(p: String): Res =
        Ledger.all().firstOrNull { it.id == "freeze/$p" }?.let { Ledger.restore(it) } ?: Res.OK
}

object Sweeper {
    /** Runs on the io thread. */
    fun run(): Res {
        if (!Shell.ready) return Res.fail(Shell.needText())
        val am = app.getSystemService(android.app.ActivityManager::class.java)
        fun memory() =
            android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem
        fun disk() = android.os.StatFs(app.dataDir.path).availableBytes
        val m = memory()
        val d = disk()
        val r =
            Shell.run(
                (if (Cfg("sweep").flag("kill", true)) "am kill-all; " else "") +
                    if (Cfg("sweep").flag("cache", true)) "pm trim-caches 99999G" else "true",
                60_000,
            )
        if (r.refused) return Res.fail("Android refused: ${r.reason}")
        Thread.sleep(800)
        val freedM = (memory() - m) / 1_000_000
        val freedD = (disk() - d) / 1_000_000
        val parts = ArrayList<String>()
        if (freedM > 5) parts += "$freedM MB of memory"
        if (freedD > 1) parts += "$freedD MB of storage"
        return Res(
            true,
            if (parts.isEmpty()) "Done. There was almost nothing to clean."
            else "Freed ${parts.joinToString(" and ")}",
        )
    }
}
