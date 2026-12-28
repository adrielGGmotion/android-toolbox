package io.github.adrielggmotion.toolbox

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.TrafficStats
import android.os.BatteryManager
import android.view.Gravity
import android.view.MotionEvent
import android.widget.TextView
import java.util.Random

/** Battery numbers straight from Android. */
object Battery {
    fun intent(): Intent? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    fun temp(i: Intent? = intent()) =
        (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f

    /** Milliamps, plus when charging. Most phones answer in microamps, Samsung in milliamps. */
    fun current(): Int? {
        val raw =
            app.getSystemService(BatteryManager::class.java)
                .getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (raw == Long.MIN_VALUE || raw == 0L) return null
        return (if (Math.abs(raw) < 20_000) raw else raw / 1000).toInt()
    }
}

/** A small pill with live numbers. It asks once per tick and stops while the screen is off. */
@SuppressLint(
    "StaticFieldLeak",
    "ClickableViewAccessibility",
) // Application context; it only drags.
object Meter {
    val inks =
        mapOf(
            "white" to Color.WHITE,
            "green" to Color.rgb(110, 255, 140),
            "amber" to Color.rgb(255, 190, 80),
            "pink" to Color.rgb(255, 150, 200),
        )
    val parts =
        listOf(
            "time" to "Clock with seconds",
            "bat" to "Battery level",
            "hz" to "Refresh rate",
            "net" to "Network speed",
            "ma" to "Battery current",
            "temp" to "Battery heat",
            "ram" to "Free memory",
        )

    private var view: TextView? = null
    private var rx = 0L
    private var tx = 0L
    private var at = 0L

    private val tick =
        object : Runnable {
            override fun run() {
                val v = view ?: return
                v.text = read()
                v.postDelayed(this, Cfg("meter").int("every", 1) * 1000L)
            }
        }

    fun set(on: Boolean): Res {
        if (on && !Sys.canDraw) return Res.fail("Allow drawing over apps in Access first.")
        onUi {
            view?.let {
                it.removeCallbacks(tick)
                Windows.wm.removeView(it)
            }
            view = null
            if (on) show()
        }
        return Res.OK
    }

    fun pause(off: Boolean) {
        val v = view ?: return
        v.removeCallbacks(tick)
        if (!off) {
            rx = 0
            v.post(tick)
        }
    }

    private fun show() {
        val c = Cfg("meter")
        val d = app.resources.displayMetrics.density
        val size = c.int("size", 13)
        val v =
            TextView(app).apply {
                textSize = size.toFloat()
                setTextColor(inks[c.str("ink", "white")] ?: Color.WHITE)
                typeface = Fonts.of(600)
                fontFeatureSettings = "tnum"
                setPadding((10 * d).toInt(), (4 * d).toInt(), (10 * d).toInt(), (4 * d).toInt())
                background =
                    GradientDrawable().apply {
                        cornerRadius = 99 * d
                        setColor(Color.argb(c.int("back", 75) * 255 / 100, 0, 0, 0))
                    }
            }
        val lp =
            Windows.params(-2, -2).apply {
                gravity = Gravity.TOP or Gravity.START
                x = c.int("x", (16 * d).toInt())
                y = c.int("y", (48 * d).toInt())
            }
        var dx = 0f
        var dy = 0f
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = lp.x - e.rawX
                    dy = lp.y - e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (e.rawX + dx).toInt()
                    lp.y = (e.rawY + dy).toInt()
                    Windows.wm.updateViewLayout(v, lp)
                }
                MotionEvent.ACTION_UP -> {
                    c.set("x", lp.x)
                    c.set("y", lp.y)
                }
            }
            true
        }
        Windows.wm.addView(v, lp)
        view = v
        rx = 0
        tick.run()
    }

    fun read(): String {
        val c = Cfg("meter")
        val now = System.nanoTime()
        val r = TrafficStats.getTotalRxBytes()
        val t = TrafficStats.getTotalTxBytes()
        val secs = (now - at) / 1e9
        val out = ArrayList<String>()
        if (c.flag("time", false))
            out +=
                java.text
                    .SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT)
                    .format(java.util.Date())
        if (c.flag("bat", false))
            out += "${Battery.intent()?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: "?"}%"
        if (c.flag("hz", true)) out += "${Math.round(ScreenLook.screen.refreshRate)} Hz"
        if (c.flag("net", true))
            out +=
                if (rx == 0L || secs <= 0) "↓0"
                else "↓${speed((r - rx) / secs)} ↑${speed((t - tx) / secs)}"
        if (c.flag("ma", false)) out += Battery.current()?.let { "$it mA" } ?: "? mA"
        if (c.flag("temp", true)) out += "${Battery.temp()}°"
        if (c.flag("ram", false))
            out +=
                ActivityManager.MemoryInfo().let {
                    app.getSystemService(ActivityManager::class.java).getMemoryInfo(it)
                    "%.1f GB".format(it.availMem / 1e9)
                }
        rx = r
        tx = t
        at = now
        return if (out.isEmpty()) "Pick a number to show" else out.joinToString("  ")
    }

    private fun speed(b: Double) =
        when {
            b < 1000 -> "0K"
            b < 1e6 -> "${(b / 1000).toInt()}K"
            else -> "%.1fM".format(b / 1e6)
        }
}

/**
 * Noise made here, not downloaded. Ten seconds are computed once and the audio chip loops them, so
 * the processor can sleep.
 */
object Noise {
    val kinds =
        listOf(
            "white" to "White",
            "pink" to "Pink",
            "brown" to "Brown",
            "rain" to "Rain",
            "sea" to "Sea",
            "wind" to "Wind",
            "fan" to "Fan",
            "fire" to "Fireplace",
        )

    private const val RATE = 44_100
    private var track: AudioTrack? = null
    private var playing = ""
    private val stop = Runnable {
        Work.io {
            Held.turn("noise", false)
            Bus.changed()
        }
    }

    @Synchronized
    fun set(on: Boolean) {
        val c = Cfg("noise")
        Work.main.removeCallbacks(stop)
        if (!on) {
            track?.run {
                pause()
                release()
            }
            track = null
            playing = ""
            return
        }
        val kind = c.str("kind", "brown")
        if (kind != playing) {
            track?.release()
            val pcm = make(kind)
            track =
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                    .apply {
                        write(pcm, 0, pcm.size)
                        setLoopPoints(0, pcm.size, -1)
                    }
            playing = kind
        }
        track?.setVolume(c.int("volume", 60) / 100f)
        track?.play()
        val minutes = c.int("minutes", 60)
        if (minutes > 0) Work.main.postDelayed(stop, minutes * 60_000L)
    }

    fun make(kind: String, seconds: Int = 10): ShortArray {
        val n = RATE * seconds
        val fade = RATE / 2
        val rnd = Random(7)
        val raw = FloatArray(n + fade)
        var brown = 0f
        val p = FloatArray(3)
        var drop = 0f
        var pitch = 0f
        for (i in raw.indices) {
            val w = rnd.nextFloat() * 2 - 1
            raw[i] =
                when (kind) {
                    "white" -> w * .5f
                    "fan" -> {
                        brown = (brown + .05f * w) / 1.05f
                        val t = i / RATE.toDouble()
                        brown * 1.5f +
                            (Math.sin(t * 2 * Math.PI * 118) * .05 +
                                    Math.sin(t * 2 * Math.PI * 236) * .025)
                                .toFloat() +
                            w * .02f
                    }
                    "fire" -> {
                        brown = (brown + .02f * w) / 1.02f
                        if (rnd.nextInt(5200) == 0) {
                            drop = .3f + rnd.nextFloat() * .6f
                            pitch = .9930f + rnd.nextFloat() * .005f
                        }
                        drop *= pitch
                        brown * 1.6f + drop * w * .8f
                    }
                    "wind" -> {
                        // Two slow waves that fit in ten seconds, so the loop stays smooth.
                        val t = i / RATE.toDouble() / 10 * 2 * Math.PI
                        val gust = (.55 + .3 * Math.sin(t) + .15 * Math.sin(t * 3 + 1)).toFloat()
                        p[0] += (.012f + .05f * gust) * (w - p[0])
                        p[1] += (.02f + .05f * gust) * (p[0] - p[1])
                        p[1] * gust * 6f
                    }
                    "pink",
                    "rain",
                    "sea" -> {
                        // Paul Kellet's short filter: each step down in pitch keeps the same
                        // energy.
                        p[0] = .99765f * p[0] + w * .0990460f
                        p[1] = .96300f * p[1] + w * .2965164f
                        p[2] = .57000f * p[2] + w * 1.0526913f
                        val pink = (p[0] + p[1] + p[2] + w * .1848f) * .16f
                        if (kind == "pink") pink
                        else if (kind == "sea") {
                            val swell =
                                Math.pow(
                                        .5 +
                                            .5 *
                                                Math.sin(
                                                    i / RATE.toDouble() / 10 * 2 * Math.PI * 2
                                                ),
                                        1.7,
                                    )
                                    .toFloat()
                            p[2] * .035f * swell + pink * (.18f + .85f * swell)
                        } else {
                            if (rnd.nextInt(900) == 0) {
                                drop = .25f + rnd.nextFloat() * .35f
                                pitch = .08f + rnd.nextFloat() * .25f
                            }
                            drop *= .993f
                            pink * .8f + drop * Math.sin((i * pitch).toDouble()).toFloat() * .5f
                        }
                    }
                    else -> {
                        brown = (brown + .02f * w) / 1.02f
                        brown * 3.2f
                    }
                }
        }
        // The end melts into the start, so the loop has no click.
        return ShortArray(n) { i ->
            val v = if (i < fade) raw[i] * i / fade + raw[n + i] * (fade - i) / fade else raw[i]
            (v.coerceIn(-1f, 1f) * 32_000).toInt().toShort()
        }
    }
}
