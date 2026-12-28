package io.github.adrielggmotion.toolbox

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads and writes Android's three settings tables, straight when allowed and through Shizuku when
 * not.
 */
object Sys {
    const val SYSTEM = "system"
    const val SECURE = "secure"
    const val GLOBAL = "global"

    val canWriteSecure: Boolean
        get() =
            app.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
                PackageManager.PERMISSION_GRANTED

    val canWriteSystem: Boolean
        get() = Settings.System.canWrite(app)

    val canDraw: Boolean
        get() = Settings.canDrawOverlays(app)

    fun get(table: String, key: String): String? {
        val cr = app.contentResolver
        val direct =
            try {
                when (table) {
                    SYSTEM -> Settings.System.getString(cr, key)
                    SECURE -> Settings.Secure.getString(cr, key)
                    else -> Settings.Global.getString(cr, key)
                }
            } catch (_: SecurityException) {
                // Android hides some keys from apps, but not from the shell.
                return if (Shell.ready) shellGet(table, key) else null
            }
        return direct
    }

    private fun shellGet(table: String, key: String): String? =
        Shell.run("settings get $table ${q(key)}").out.trim().takeIf {
            it != "null" && it.isNotEmpty()
        }

    fun int(table: String, key: String, def: Int) = get(table, key)?.toFloatOrNull()?.toInt() ?: def

    fun float(table: String, key: String, def: Float) = get(table, key)?.toFloatOrNull() ?: def

    /** [value] null removes the key. */
    fun put(table: String, key: String, value: String?): Res {
        // Without Shizuku a key can only be emptied, not removed. Android reads both the same way.
        if ((value != null || !Shell.ready) && direct(table, key, value)) return Res.OK
        if (!Shell.ready) return Res.fail(if (table == SYSTEM) needSystem() else needSecure())
        val r =
            if (value == null) Shell.run("settings delete $table ${q(key)}")
            else Shell.run("settings put $table ${q(key)} ${q(value)}")
        if (r.refused) return Res.fail("Android refused: ${r.reason}")
        val now = shellGet(table, key)
        return if (now == value || value.isNullOrEmpty() && now == null) Res.OK
        else Res.fail("The phone didn't keep the change ($key is still ${now ?: "empty"}).")
    }

    private fun direct(table: String, key: String, value: String?): Boolean =
        try {
            val cr = app.contentResolver
            when (table) {
                SYSTEM -> canWriteSystem && Settings.System.putString(cr, key, value)
                SECURE -> canWriteSecure && Settings.Secure.putString(cr, key, value)
                else -> canWriteSecure && Settings.Global.putString(cr, key, value)
            }
        } catch (_: RuntimeException) {
            false // Private system keys can only be written by the shell.
        }

    private fun needSystem() = "Allow \"Modify system settings\" in Access, or start Shizuku."

    private fun needSecure() =
        if (Shell.state == Shell.State.READY) "Android refused."
        else "This needs settings access. Open Access and set it up once with Shizuku."
}

/**
 * Remembers how things were. Every change goes through here first, so "Unplug" can always put the
 * original value back, even days later.
 */
object Ledger {
    class Entry(
        val tool: String,
        val id: String,
        val label: String,
        val table: String?,
        val key: String?,
        val before: String?,
        val undo: List<String>,
        val boot: Int,
        val time: Long,
    )

    private val prefs by lazy { app.getSharedPreferences("ledger", Context.MODE_PRIVATE) }
    @Volatile private var cache: LinkedHashMap<String, Entry>? = null

    @Synchronized
    private fun map(): LinkedHashMap<String, Entry> =
        cache
            ?: LinkedHashMap<String, Entry>().also { m ->
                val a = JSONArray(prefs.getString("entries", "[]"))
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val undo = o.optJSONArray("undo")
                    val e =
                        Entry(
                            o.getString("tool"),
                            o.getString("id"),
                            o.getString("label"),
                            o.optString("table").ifEmpty { null },
                            o.optString("key").ifEmpty { null },
                            if (o.has("before")) o.getString("before") else null,
                            if (undo == null) emptyList()
                            else List(undo.length()) { undo.getString(it) },
                            o.optInt("boot", -1),
                            o.optLong("time"),
                        )
                    m[e.id] = e
                }
                cache = m
            }

    @Synchronized
    private fun save() {
        val a = JSONArray()
        for (e in map().values) a.put(
            JSONObject().apply {
                put("tool", e.tool)
                put("id", e.id)
                put("label", e.label)
                e.table?.let { put("table", it) }
                e.key?.let { put("key", it) }
                e.before?.let { put("before", it) }
                if (e.undo.isNotEmpty()) put("undo", JSONArray(e.undo))
                put("boot", e.boot)
                put("time", e.time)
            }
        )
        // commit, not apply: the note must be on disk before the phone changes.
        prefs.edit().putString("entries", a.toString()).commit()
    }

    @Synchronized fun all(): List<Entry> = map().values.toList()

    @Synchronized fun has(tool: String) = map().values.any { it.tool == tool }

    @Synchronized fun tools(): Set<String> = map().values.map { it.tool }.toSet()

    /** Changes one setting and remembers what it was. */
    fun put(tool: String, label: String, table: String, key: String, value: String?): Res {
        val id = "$table/$key"
        val known = synchronized(this) { map()[id] }
        val before = if (known != null) known.before else Sys.get(table, key)
        if (known == null) {
            if (before == value) return Res.OK
            synchronized(this) {
                map()[id] =
                    Entry(
                        tool,
                        id,
                        label,
                        table,
                        key,
                        before,
                        emptyList(),
                        -1,
                        System.currentTimeMillis(),
                    )
                save()
            }
        }
        val r = Sys.put(table, key, value)
        if (r.ok && before == value || !r.ok && known == null) forget(id)
        return r
    }

    /**
     * Runs a command and remembers how to undo it. [untilReboot] is for things that Android itself
     * drops when the phone restarts.
     */
    fun run(
        tool: String,
        id: String,
        label: String,
        cmd: String,
        undo: List<String>,
        untilReboot: Boolean = false,
    ): Res {
        val known = synchronized(this) { map().containsKey(id) }
        if (!known)
            synchronized(this) {
                map()[id] =
                    Entry(
                        tool,
                        id,
                        label,
                        null,
                        null,
                        null,
                        undo,
                        if (untilReboot) bootCount() else -1,
                        System.currentTimeMillis(),
                    )
                save()
            }
        val reachable = Shell.ready
        val r = Shell.run(cmd)
        if (!r.refused) return Res.OK
        // No answer isn't a no: the change may have happened, so the way back stays written down.
        if (!known && !(reachable && r.code == -1)) forget(id)
        return Res.fail(if (Shell.ready) "Android refused: ${r.reason}" else Shell.needText())
    }

    @Synchronized
    fun forget(id: String) {
        if (map().remove(id) != null) save()
    }

    @Synchronized
    fun forgetTool(tool: String) {
        if (map().values.removeIf { it.tool == tool }) save()
    }

    private val rest =
        mapOf(
            "font_weight_adjustment" to "0",
            "master_mono" to "0",
            "master_balance" to "0.0",
            "clock_seconds" to "0",
            "disable_window_blurs" to "0",
            "accessibility_display_daltonizer_enabled" to "0",
            "animator_duration_scale" to "1.0",
            "icon_blacklist" to "",
            "back_gesture_inset_scale_left" to "1.0",
            "back_gesture_inset_scale_right" to "1.0",
        )

    fun restore(e: Entry): Res {
        // Android doesn't notice when some settings disappear, so they rest at their normal value
        // first.
        if (e.before == null && e.key in rest && Sys.put(e.table!!, e.key!!, rest[e.key]).ok)
            Thread.sleep(300)
        val r =
            if (e.table != null && e.key != null) Sys.put(e.table, e.key, e.before)
            else {
                var bad: Out? = null
                for (c in e.undo) Shell.run(c).let { if (it.refused) bad = it }
                bad?.let {
                    Res.fail(
                        if (Shell.ready) "Couldn't undo ${e.label}: ${it.reason}"
                        else Shell.needText()
                    )
                } ?: Res.OK
            }
        if (r.ok) forget(e.id)
        return r
    }

    /** Puts back everything a tool changed, last change first. */
    fun restoreTool(tool: String): Res {
        var out = Res.OK
        for (e in all().filter { it.tool == tool }.reversed()) restore(e).let {
            if (!it.ok) out = it
        }
        return out
    }

    /** After a restart, forget the changes that the restart already undid. */
    fun dropStale() {
        val now = bootCount()
        all().filter { it.boot != -1 && it.boot != now }.forEach { forget(it.id) }
    }
}
