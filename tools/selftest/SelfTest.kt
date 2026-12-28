package io.github.adrielggmotion.toolbox

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.TextView

/**
 * Only in test builds (TEST=1 tools/build.sh). Turns every tool on and off again and compares every
 * Android setting before, during and after. adb shell am start -n <id>/.SelfTest -e ids "red dots"
 * -e set "dots.pattern=4"
 */
class SelfTest : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val label =
            TextView(this).apply {
                text = "Self test"
                textSize = 30f
                setPadding(60, 200, 60, 60)
                setBackgroundColor(-1)
            }
        setContentView(label)
        val ids =
            intent.getStringExtra("ids")?.split(' ')?.filter { it.isNotEmpty() }
                ?: Plugs.list().map { it.id }
        intent.getStringExtra("set")?.split(' ')?.forEach {
            val (k, v) = it.split('=', limit = 2)
            val (t, n) = k.split('.', limit = 2)
            app.getSharedPreferences("tool_$t", 0).edit().putString(n, v).commit()
        }
        val hold = intent.getStringExtra("hold")?.toLong() ?: 0
        if (busy) return
        busy = true
        Thread {
            Thread.sleep(800)
            if (!Shell.ready) {
                Log.i(T, "Shizuku isn't ready")
                return@Thread
            }
            var a = snap()
            for (id in ids) {
                val p = Plugs.of(id) ?: continue.also { Log.i(T, "$id UNKNOWN") }
                val on = runCatching { p.turn(true) }.getOrElse { Res.fail("CRASH $it") }
                Thread.sleep(700 + hold)
                val b = snap()
                val isOn = p.isOn()
                val said = p.status()
                val off = runCatching { p.turn(false) }.getOrElse { Res.fail("CRASH $it") }
                Thread.sleep(700)
                val c = snap()
                Log.i(T, "$id on=${on.ok}/$isOn \"$said\" ${on.msg ?: ""} | ${diff(a, b)}")
                Log.i(
                    T,
                    "   off=${off.ok}/${!p.isOn()} ${if (off.ok) "" else off.msg ?: ""} LEFT: ${diff(a, c)}",
                )
                a = c
                runOnUiThread { label.text = "Self test\n$id" }
            }
            Log.i(T, "END")
        }
            .start()
    }

    private fun snap(): Map<String, String> {
        val parts =
            listOf(
                "settings list system | sed s/^/system./",
                "settings list secure | sed s/^/secure./",
                "settings list global | sed s/^/global./",
                "echo wm=\$(wm size; wm density)",
                "echo night=\$(cmd uimode night)",
                "echo netsave=\$(cmd netpolicy get restrict-background)",
                "echo saver=\$(settings get global low_power)",
                "echo battery=\$(dumpsys battery | grep -E 'level|AC|UPDATES')",
                "echo props=\$(getprop | grep -E 'debug\\.(layout|hwui|egl|sf)')",
                "echo wins=\$(dumpsys window windows | grep -E 'Window #.*toolbox' | grep -vc Activity)",
                "echo svc=\$(dumpsys activity services io.github.adrielggmotion.toolbox | grep -c 'ServiceRecord.*Hold')",
                "echo locks=\$(dumpsys power | grep -E 'WAKE_LOCK.*toolbox')",
                "echo frozen=\$(pm list packages -d)",
            )
        val cmd = parts.joinToString(" ") { "(x=\"\$($it)\"; echo \"\$x\") &" } + " wait"
        return Shell.run(cmd)
            .out
            .lines()
            .filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=').trim() }
    }

    private fun diff(a: Map<String, String>, b: Map<String, String>) =
        (a.keys + b.keys)
            .filter { a[it] != b[it] && noise.none { n -> n in it } }
            .joinToString("; ") { "$it: ${a[it]} -> ${b[it]}" }
            .take(600)
            .ifEmpty { "nothing" }

    private val noise =
        listOf("netstats", "brightness_float", "boot_count", "wifi_scan", "battery_saver_c")

    companion object {
        const val T = "SELFTEST"
        var busy = false
    }
}
