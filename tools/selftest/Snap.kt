package io.github.adrielggmotion.toolbox

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import java.io.File

/**
 * Only in test builds. Saves a picture of whole pages, also the part below the screen: am start -n
 * <id>/.Snap -e ids "red dots"
 */
class Snap : Activity() {
    private lateinit var ids: ArrayDeque<String>

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ids = ArrayDeque(intent.getStringExtra("ids")!!.split(' '))
        val wait = intent.getStringExtra("wait")?.toLong() ?: 700
        application.registerActivityLifecycleCallbacks(
            object : android.app.Application.ActivityLifecycleCallbacks {
                    override fun onActivityResumed(a: Activity) {
                        if (a !is ToolActivity) return
                        val id = a.intent.getStringExtra(ToolActivity.ID)!!
                        a.window.decorView.postDelayed(
                            {
                                try {
                                    shoot(a, id)
                                } catch (e: Throwable) {
                                    Log.i("SNAP", "$id FAILED $e")
                                }
                                a.finish()
                            },
                            wait,
                        )
                    }

                    override fun onActivityCreated(a: Activity, b: Bundle?) {}

                    override fun onActivityStarted(a: Activity) {}

                    override fun onActivityPaused(a: Activity) {}

                    override fun onActivityStopped(a: Activity) {}

                    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}

                    override fun onActivityDestroyed(a: Activity) {}
                }
                .also { cb = it }
        )
    }

    override fun onResume() {
        super.onResume()
        val id = ids.removeFirstOrNull()
        if (id == null) {
            Log.i("SNAP", "END")
            application.unregisterActivityLifecycleCallbacks(cb)
            return finish()
        }
        startActivity(Intent(this, ToolActivity::class.java).putExtra(ToolActivity.ID, id))
    }

    private fun shoot(a: Activity, id: String) {
        val s = scroll(a.window.decorView)!!
        val v = s.getChildAt(0)
        val b = Bitmap.createBitmap(v.width / 2, minOf(v.height, 5200) / 2, Bitmap.Config.ARGB_8888)
        val g = Canvas(b)
        g.drawColor((a as Screen).c.bg)
        g.scale(.5f, .5f)
        v.draw(g)
        File(getExternalFilesDir(null), "$id.png").outputStream().use {
            b.compress(Bitmap.CompressFormat.PNG, 90, it)
        }
        Log.i("SNAP", "$id ${v.height}")
    }

    private fun scroll(v: View): ScrollView? =
        v as? ScrollView
            ?: (v as? ViewGroup)?.let { g ->
                (0 until g.childCount).firstNotNullOfOrNull { scroll(g.getChildAt(it)) }
            }

    companion object {
        private lateinit var cb: android.app.Application.ActivityLifecycleCallbacks
    }
}
