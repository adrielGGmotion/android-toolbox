package io.github.adrielggmotion.toolbox

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.pow

/**
 * Only in test builds. Shows seven plain colors, turns each filter on in each way, and compares the
 * real pixels with the numbers the filter should give. adb shell am start -n <id>/.FilterTest -e
 * ways "area copy" -e ids "red dots"
 */
class FilterTest : Activity() {
    private val colors =
        intArrayOf(
            -1,
            Color.rgb(128, 128, 128),
            Color.RED,
            Color.GREEN,
            Color.BLUE,
            Color.rgb(135, 206, 235),
            Color.rgb(40, 40, 40),
        )
    private val views = ArrayList<View>()
    @Volatile private var taps = 0
    private var clean = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                colors.forEach { c ->
                    addView(
                        View(context).also {
                            it.setBackgroundColor(c)
                            it.setOnClickListener { taps++ }
                            views += it
                        },
                        LinearLayout.LayoutParams(-1, 0, 1f),
                    )
                }
            }
        )
        val ways = intent.getStringExtra("ways")!!.split(' ')
        val ids = intent.getStringExtra("ids")!!.split(' ')
        Thread {
            Thread.sleep(1500)
            Work.io { Held.clear() }
            Shell.run(
                "settings put secure accessibility_display_daltonizer_enabled 0; cmd color_display set-saturation 100"
            )
            Thread.sleep(2500)
            val old = ScreenLook.pick
            // Pixels are read from screenshots, so the filters have to show in them. With "-e clean
            // true" they must not.
            val wasClean = ScreenLook.clean
            clean = intent.getStringExtra("clean") == "true"
            ScreenLook.clean = clean
            val base = look(1f, 0f, 0f)
            Log.i(T, "base ${text(base)}")
            for (w in ways) {
                // "fresh" knows nothing about the phone yet, "noarea" acts like a phone that keeps
                // its screen area to itself.
                ScreenLook.pick = if (w == "fresh" || w == "noarea") "auto" else w
                if (w == "fresh") home.edit().remove("filter_area").remove("filter_copy").commit()
                if (w == "noarea") {
                    home.edit().remove("filter_copy").commit()
                    ScreenLook.verdict("area", ScreenEngine.BAD)
                }
                for (id in ids) one(w, id)
            }
            ScreenLook.pick = old
            ScreenLook.clean = wasClean
            home.edit().remove("filter_area").remove("filter_copy").commit()
            Log.i(T, "END")
            finishAndRemoveTask()
        }
            .start()
    }

    private fun one(way: String, id: String) {
        val r = Held.turn(id, true)
        Thread.sleep(900)
        val got =
            if (id == "shrink") {
                val s = ScreenLook.size()
                val z = Cfg("shrink").int("size", 75) / 100f
                look(
                    z,
                    s.x * (1 - z) * Cfg("shrink").int("x", 50) / 100f,
                    s.y * (1 - z) * Cfg("shrink").int("y", 100) / 100f,
                )
            } else look(1f, 0f, 0f)
        val m = ScreenLook.matrix(setOf(id))
        val want =
            IntArray(7) {
                if (id == "dots" || id == "shrink" || clean) colors[it] else exact(m, colors[it])
            }
        taps = 0
        tap(0)
        Thread.sleep(700)
        val touch = taps
        val how = ScreenLook.how[id]
        val off = (0..6).maxOf { far(got[it], want[it]) }
        Held.turn(id, false)
        Thread.sleep(500)
        val left = look(1f, 0f, 0f).let { l -> (0..6).maxOf { far(l[it], colors[it]) } }
        val seen =
            "area=${ScreenLook.verdict("area")} copy=${ScreenLook.verdict("copy")} hidden=${ScreenLook.verdict("hidden")}"
        Log.i(
            T,
            "$way $id $seen ok=${r.ok} how=$how worst=$off touch=$touch left=$left ${r.msg ?: ""}",
        )
        if (off > 6) {
            Log.i(T, "   got  ${text(got)}")
            Log.i(T, "   want ${text(want)}")
        }
        if (!r.ok || how == null) Log.i(T, "   log ${ScreenLook.log}")
    }

    private fun exact(m: FloatArray, c: Int): Int {
        fun lin(v: Int) =
            (v / 255.0).let { if (it <= .04045) it / 12.92 else ((it + .055) / 1.055).pow(2.4) }
        val i = doubleArrayOf(lin(Color.red(c)), lin(Color.green(c)), lin(Color.blue(c)))
        fun ch(r: Int) =
            (m[r] * i[0] + m[3 + r] * i[1] + m[6 + r] * i[2] + m[9 + r])
                .coerceIn(0.0, 1.0)
                .let { if (it <= .0031308) it * 12.92 else 1.055 * it.pow(1 / 2.4) - .055 }
                .let { (it * 255 + .5).toInt() }
        return Color.rgb(ch(0), ch(1), ch(2))
    }

    private fun far(a: Int, b: Int) =
        maxOf(
            abs(Color.red(a) - Color.red(b)),
            abs(Color.green(a) - Color.green(b)),
            abs(Color.blue(a) - Color.blue(b)),
        )

    private fun text(a: IntArray) = a.joinToString(" ") { "%06x".format(it and 0xffffff) }

    private fun middle(i: Int) =
        IntArray(2)
            .also { views[i].getLocationOnScreen(it) }
            .let { intArrayOf(it[0] + views[i].width / 2, it[1] + views[i].height / 2) }

    private fun tap(i: Int) = middle(i).let { Shell.run("input tap ${it[0]} ${it[1]}") }

    /** The average of 4 x 2 real pixels in the middle of each color. */
    private fun look(z: Float, dx: Float, dy: Float): IntArray {
        val w = ScreenLook.size().x
        val f = "/data/local/tmp/ft.raw"
        val reads =
            (0..6).joinToString("; ") { i ->
                val (x, y) = middle(i).let { (it[0] * z + dx).toInt() to (it[1] * z + dy).toInt() }
                "od -An -v -tu1 -j ${16 + (y * w + x) * 4} -N 16 $f; od -An -v -tu1 -j ${16 + ((y + 1) * w + x) * 4} -N 16 $f; echo ="
            }
        val out = Shell.run("screencap $f; $reads; rm $f").out.split("=").take(7)
        return IntArray(7) { i ->
            val n = out[i].trim().split(Regex("\\s+")).map { it.toInt() }
            fun avg(c: Int) = (0 until 8).sumOf { n[it * 4 + c] } / 8
            Color.rgb(avg(0), avg(1), avg(2))
        }
    }

    companion object {
        const val T = "FILTERTEST"
    }
}
