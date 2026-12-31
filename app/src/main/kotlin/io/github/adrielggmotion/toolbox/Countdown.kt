package io.github.adrielggmotion.toolbox

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.atomic.AtomicLong

/**
 * For changes that could leave the screen hard to use. The change goes back by itself unless the
 * person says to keep it. A copy of the timer runs outside the app, in case the app is gone.
 */
object Countdown {
    val risky = setOf("size", "density", "shrink")
    const val SECONDS = 12

    /** [then] are tools that get their own countdown after this one. */
    fun start(a: Screen, plug: Plug, then: List<String> = emptyList()) =
        a.startActivity(
            Intent(a, CountdownActivity::class.java)
                .putExtra(ToolActivity.ID, plug.id)
                .putExtra(THEN, then.toTypedArray())
        )

    const val THEN = "then"

    /** Keep-flag path and saved undo commands captured before the change runs. */
    class Armed(val flag: String, val undo: List<String>)

    private val seq = AtomicLong()

    /** Runs on the io thread, before the change. */
    fun arm(tool: String): Armed {
        if (tool == "shrink") return Armed("", emptyList()) // It can't outlive the app anyway.
        val flag =
            "/data/local/tmp/.toolbox_keep_${System.currentTimeMillis()}_${seq.incrementAndGet()}"
        home.edit().putString("unsure", tool).commit()
        val undo =
            Ledger.all().firstOrNull { it.tool == "size" }?.undo ?: SizeInfo.wayBack().toList()
        val job =
            "sleep ${SECONDS + 6}; [ -e $flag ] || { ${undo.joinToString("; ")}; }; rm -f $flag"
        Shell.run("setsid sh -c ${q(job)} >/dev/null 2>&1 </dev/null &")
        return Armed(flag, undo)
    }

    /** Runs saved undo commands on the io thread; true only if none were refused. */
    fun restore(undo: List<String>): Boolean {
        var ok = true
        for (cmd in undo) if (Shell.run(cmd).refused) ok = false
        return ok
    }

    fun keep(flag: String) {
        if (flag.isNotEmpty()) Shell.run("touch $flag")
        home.edit().remove("unsure").apply()
    }

    fun settled() = home.edit().remove("unsure").apply()

    /**
     * The app died in the middle of a countdown. The copy outside puts things back, and this makes
     * sure of it.
     */
    fun afterCrash() {
        val tool = home.getString("unsure", null) ?: return
        if (Ledger.restoreTool(tool).ok) settled()
    }
}

class CountdownActivity : Screen() {
    private lateinit var plug: Plug
    private lateinit var number: TextView
    private lateinit var box: LinearLayout
    private var left = Countdown.SECONDS
    private var kept = false
    @Volatile private var armed = Countdown.Armed("", emptyList())
    @Volatile private var done = false

    private val tick =
        object : Runnable {
            override fun run() {
                if (done) return
                number.text = left.toString()
                if (left-- <= 0) return finishWith(false)
                number.postDelayed(this, 1000)
            }
        }

    override fun onDestroy() {
        if (now === this) now = null
        super.onDestroy()
    }

    companion object {
        var now: CountdownActivity? = null
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        now = this
        plug = Plugs.of(intent.getStringExtra(ToolActivity.ID) ?: "") ?: return finish()
        number =
            text("", 110, 800, c.main).apply {
                gravity = Gravity.CENTER
                fontFeatureSettings = "tnum"
                includeFontPadding = false
            }
        box = column {
            gravity = Gravity.CENTER
            setPadding(dp(28), 0, dp(28), 0)
            addView(
                text("Can you read this?", 30, 800).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(FILL, WRAP),
            )
            wide(
                text("If not, just wait. It goes back by itself.", 17, 400, c.soft).apply {
                    gravity = Gravity.CENTER
                },
                8,
            )
            wide(number, 20)
            wide(button("Keep it", R.drawable.ic_check, Style.MAIN) { finishWith(true) }, 24)
            wide(button("Go back now", R.drawable.ic_undo) { finishWith(false) }, 10)
        }
        root.addView(box, FrameLayout.LayoutParams(FILL, FILL))
        box.visibility = View.INVISIBLE
        Work.io {
            val myArmed = Countdown.arm(plug.id)
            armed = myArmed
            if (done) {
                Countdown.keep(myArmed.flag)
                return@io
            }
            val r = plug.turn(true)
            if (!r.ok) {
                done = true
                rollback(myArmed)
                Work.ui {
                    Bus.report(r)
                    box.postDelayed({ finish() }, 2600)
                }
                return@io
            }
            Work.ui {
                if (done) return@ui
                box.visibility = View.VISIBLE
                tick.run()
            }
        }
    }

    override fun onConfigurationChanged(n: Configuration) {
        super.onConfigurationChanged(n)
        box.requestLayout()
    }

    internal fun finishWith(keep: Boolean) {
        if (done) return
        done = true
        kept = keep
        val myArmed = armed
        Work.io {
            if (keep) {
                Countdown.keep(myArmed.flag)
                Outlet.forget(plug.id)
                Bus.changed()
            } else {
                rollback(myArmed)
            }
        }
        intent
            .getStringArrayExtra(Countdown.THEN)
            ?.toList()
            ?.takeIf { it.isNotEmpty() && !isFinishing && awake }
            ?.let { next -> Countdown.start(this, Plugs.of(next[0])!!, next.drop(1)) }
        finish()
    }

    private fun rollback(myArmed: Countdown.Armed) {
        val toolOk = plug.turn(false).ok
        val stateOk = Countdown.restore(myArmed.undo)
        if (toolOk && stateOk) Countdown.keep(myArmed.flag) else Countdown.settled()
    }

    private var awake = true

    override fun onStop() {
        super.onStop()
        awake = false
        if (!isChangingConfigurations) finishWith(false)
    }

    @Deprecated("Deprecated in Java") override fun onBackPressed() = finishWith(false)
}
