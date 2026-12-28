package io.github.adrielggmotion.toolbox

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.view.Gravity
import android.widget.LinearLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

// More pages of the Sound and light group.

private const val RATE = 48_000

private fun track(samples: Int, loop: Boolean): AudioTrack =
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
        .setTransferMode(if (loop) AudioTrack.MODE_STATIC else AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(samples * 2)
        .build()

/** Plays one clean tone. The pitch can move while it plays. */
class Tone {
    @Volatile var hz = 440f
    @Volatile var shape = "sine"
    @Volatile var level = .5f
    @Volatile private var on = false
    private var thread: Thread? = null
    val playing
        get() = on

    fun start() {
        if (on) return
        on = true
        thread =
            Thread {
                val t = track(RATE / 5, false)
                val b = ShortArray(960)
                var phase = 0.0
                var f = hz.toDouble()
                var v = 0f
                t.play()
                while (on || v > .002f) {
                    for (i in b.indices) {
                        f += (hz - f) * .002 // Slides instead of jumping, so nothing clicks.
                        v += ((if (on) level else 0f) - v) * .002f
                        phase = (phase + f / RATE) % 1.0
                        b[i] = (wave(shape, phase) * v * 30_000).toInt().toShort()
                    }
                    t.write(b, 0, b.size)
                }
                t.stop()
                t.release()
            }
                .apply { start() }
    }

    fun stop() {
        on = false
        thread?.join(400)
        thread = null
    }

    companion object {
        fun wave(shape: String, p: Double): Double =
            when (shape) {
                "square" -> if (p < .5) .5 else -.5
                "saw" -> (p * 2 - 1) * .6
                "triangle" -> 1 - 4 * abs(p - .5)
                else -> sin(p * 2 * PI)
            }
    }
}

/** The slider goes 0 to 200, the pitch goes 20 to 20,000 Hz. Each step sounds equally big. */
/** Quarter tones up from a low A, so 440 Hz is one of the steps. */
fun pitchOf(step: Int) = (27.5 * 2.0.pow(step / 24.0)).toFloat()

fun Page.toneMaker() {
    val tone = Tone()
    closing += { tone.stop() }
    val big =
        a.text("", 56, 800, c.main).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            fontFeatureSettings = "tnum"
        }
    val name = a.text("", 16, 500, c.soft).apply { gravity = Gravity.CENTER }
    card(18) {
        addView(big, LinearLayout.LayoutParams(FILL, WRAP))
        addView(name, LinearLayout.LayoutParams(FILL, WRAP))
    }
    val notes = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    live {
        val hz = pitchOf(cfg.int("step", 96))
        tone.hz = hz
        tone.shape = cfg.str("shape", "sine")
        tone.level = (cfg.int("level", 40) / 100f).pow(2)
        big.text = if (hz < 1000) "%.0f Hz".format(hz) else "%.2f kHz".format(hz / 1000)
        val n = Math.round(12 * Math.log(hz / 440.0) / Math.log(2.0)).toInt() + 69
        name.text = "Close to ${notes[Math.floorMod(n, 12)]}${n / 12 - 1}"
    }
    var job = 0
    lateinit var play: android.widget.TextView
    fun state() {
        play.text = if (tone.playing) "Stop" else "Play"
    }
    play =
        button("Play", R.drawable.ic_play_arrow, Screen.Style.MAIN) {
            job++
            if (tone.playing) tone.stop() else tone.start()
            state()
        }
    knob("Pitch", "step", 0, 229, 96, 1) { v ->
        pitchOf(v).let { if (it < 1000) "%.0f Hz".format(it) else "%.1f kHz".format(it / 1000) }
    }
    knob("Loudness", "level", 5, 100, 40, 5)
    pick(
        "Shape",
        "shape",
        "sine",
        listOf("sine" to "Smooth", "triangle" to "Soft", "square" to "Game", "saw" to "Buzzy"),
    )
    fun run(steps: Sequence<Int>, ms: Long, done: String) {
        val mine = ++job
        val i = steps.iterator()
        tone.start()
        state()
        big.post(
            object : Runnable {
                override fun run() {
                    if (job != mine || !tone.playing) return
                    if (i.hasNext()) {
                        cfg.set("step", i.next())
                        update()
                        big.postDelayed(this, ms)
                    } else {
                        tone.stop()
                        state()
                        a.say(done)
                    }
                }
            }
        )
        closing += { job++ }
    }
    head("Ready made")
    links(
        listOf(
            Triple("Push water out of the speaker", R.drawable.ic_water_drop) {
                cfg.set("level", 100)
                cfg.set("shape", "sine")
                run(
                    generateSequence(0) { it + 1 }.take(300).map { 61 + it % 3 },
                    100,
                    "Done. Shake it a little and try a song.",
                )
            },
            Triple("How high can you hear?", R.drawable.ic_hearing) {
                cfg.set("shape", "sine")
                run(
                    (196..229).asSequence(),
                    400,
                    "That was the top. Most adults stop hearing it near 15 kHz.",
                )
            },
            Triple("Whole range", R.drawable.ic_graphic_eq) {
                run((0..229).asSequence(), 70, "Done")
            },
        )
    )
    note(
        "Start quiet, above all with headphones. High notes can hurt before they sound loud.",
        R.drawable.ic_warning,
    )
}

/**
 * One bar is drawn once and the audio chip loops it, so it never drifts and the phone can sleep.
 */
object Metronome {
    private var t: AudioTrack? = null

    fun bar(bpm: Int, beats: Int, split: Int, kind: String): ShortArray {
        val beat = RATE * 60.0 / bpm
        val out = ShortArray((beat * beats).toInt())
        for (b in 0 until beats * split) {
            val at = (b * beat / split).toInt()
            val main = b % split == 0
            val f =
                (if (b == 0) 1.5 else if (main) 1.0 else .75) *
                    if (kind == "wood") 900 else if (kind == "deep") 320 else 1500
            val v = if (b == 0) 1.0 else if (main) .7 else .35
            for (i in 0 until minOf(RATE / 12, out.size - at)) {
                val s = i / RATE.toDouble()
                val x =
                    sin(2 * PI * f * s) * exp(-s * if (kind == "beep") 28.0 else 70.0) +
                        if (kind == "wood") sin(2 * PI * f * 2.7 * s) * exp(-s * 160) * .5 else 0.0
                out[at + i] = (x * v * 20_000).toInt().coerceIn(-32_000, 32_000).toShort()
            }
        }
        return out
    }

    @Synchronized
    fun set(on: Boolean) {
        t?.run {
            pause()
            release()
        }
        t = null
        if (!on) return
        val c = Cfg("metro")
        val pcm =
            bar(c.int("bpm", 100), c.int("beats", 4), c.int("split", 1), c.str("kind", "wood"))
        t =
            track(pcm.size, true).apply {
                write(pcm, 0, pcm.size)
                setLoopPoints(0, pcm.size, -1)
                play()
            }
    }
}

fun Page.metronome() {
    val big =
        a.text("", 84, 800, c.main).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            fontFeatureSettings = "tnum"
        }
    val name = a.text("", 16, 500, c.soft).apply { gravity = Gravity.CENTER }
    card(18) {
        addView(big, LinearLayout.LayoutParams(FILL, WRAP))
        addView(name, LinearLayout.LayoutParams(FILL, WRAP))
    }
    live {
        val b = cfg.int("bpm", 100)
        big.text = "$b"
        name.text =
            when {
                b < 60 -> "Largo, very slow"
                b < 76 -> "Adagio, slow"
                b < 108 -> "Andante, walking"
                b < 120 -> "Moderato"
                b < 168 -> "Allegro, quick"
                b < 200 -> "Presto, fast"
                else -> "Prestissimo"
            }
    }
    knob("Beats per minute", "bpm", 30, 260, 100, 1) { "$it" }
    val taps = ArrayList<Long>()
    button("Tap the beat", R.drawable.ic_touch_app) {
        val now = android.os.SystemClock.uptimeMillis()
        if (taps.isNotEmpty() && now - taps.last() > 2200) taps.clear()
        taps += now
        if (taps.size > 8) taps.removeAt(0)
        if (taps.size > 2)
            save(
                "bpm",
                (60_000.0 * (taps.size - 1) / (taps.last() - taps.first()))
                    .toInt()
                    .coerceIn(30, 260),
            )
    }
    chips("Beats in a bar", (1..7).map { it to "$it" }, { cfg.int("beats", 4) }) {
        save("beats", it)
    }
    chips(
        "Clicks in a beat",
        listOf(1 to "1", 2 to "2", 3 to "3", 4 to "4"),
        { cfg.int("split", 1) },
    ) {
        save("split", it)
    }
    pick("Sound", "kind", "wood", listOf("wood" to "Wood", "beep" to "Beep", "deep" to "Deep"))
    note("It keeps going with the screen off.")
}

object Morse {
    private val table =
        mapOf(
            'a' to ".-",
            'b' to "-...",
            'c' to "-.-.",
            'd' to "-..",
            'e' to ".",
            'f' to "..-.",
            'g' to "--.",
            'h' to "....",
            'i' to "..",
            'j' to ".---",
            'k' to "-.-",
            'l' to ".-..",
            'm' to "--",
            'n' to "-.",
            'o' to "---",
            'p' to ".--.",
            'q' to "--.-",
            'r' to ".-.",
            's' to "...",
            't' to "-",
            'u' to "..-",
            'v' to "...-",
            'w' to ".--",
            'x' to "-..-",
            'y' to "-.--",
            'z' to "--..",
            '0' to "-----",
            '1' to ".----",
            '2' to "..---",
            '3' to "...--",
            '4' to "....-",
            '5' to ".....",
            '6' to "-....",
            '7' to "--...",
            '8' to "---..",
            '9' to "----.",
            '.' to ".-.-.-",
            ',' to "--..--",
            '?' to "..--..",
            '!' to "-.-.--",
            '/' to "-..-.",
            '@' to ".--.-.",
            '-' to "-....-",
            ':' to "---...",
        )

    fun of(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .split(Regex("\\s+"))
            .map { w -> w.mapNotNull { table[it] }.joinToString(" ") }
            .filter { it.isNotEmpty() }
            .joinToString(" / ")
}

fun Page.morse() {
    val f = a.field("Say something", cfg.str("text", "hello")) {}
    add(f, 18)
    val code = a.text("", 24, 700, c.main).apply { letterSpacing = .08f }
    card(14) { addView(code) }
    fun draw() {
        code.text =
            Morse.of(f.text.toString()).replace('-', '–').replace('.', '·').ifEmpty { "..." }
    }
    f.addTextChangedListener(
        object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun afterTextChanged(s: android.text.Editable) {
                cfg.set("text", s.toString())
                draw()
            }
        }
    )
    draw()
    flag("Light", "With the flashlight.", "light", TorchLight.camera != null)
    flag("Sound", null, "sound", true)
    flag("Vibration", null, "buzz", false)
    knob("Speed", "speed", 60, 400, 160, 20) { "$it ms" }
    val tone =
        Tone().apply {
            hz = 700f
            level = 0f
        }
    val vib = a.getSystemService(android.os.VibratorManager::class.java).defaultVibrator
    var job = 0
    lateinit var send: android.widget.TextView
    fun signal(on: Boolean) {
        if (cfg.flag("sound", true)) tone.level = if (on) .35f else 0f
        if (cfg.flag("light", TorchLight.camera != null)) TorchLight.flash(on)
        if (cfg.flag("buzz", false))
            if (on) vib.vibrate(android.os.VibrationEffect.createOneShot(3000, 255))
            else vib.cancel()
    }
    fun stop() {
        job++
        signal(false)
        tone.stop()
        send.text = "Send"
    }
    send =
        button("Send", R.drawable.ic_play_arrow, Screen.Style.MAIN) {
            if (send.text == "Stop") return@button stop()
            val unit = cfg.int("speed", 160).toLong()
            val steps = ArrayList<Pair<Boolean, Long>>()
            for (ch in Morse.of(f.text.toString())) when (ch) {
                '.' -> {
                    steps += true to unit
                    steps += false to unit
                }
                '-' -> {
                    steps += true to unit * 3
                    steps += false to unit
                }
                ' ' -> steps += false to unit * 2
                '/' -> steps += false to unit * 2
            }
            if (steps.isEmpty()) return@button a.say("Type a word first.")
            val mine = ++job
            if (cfg.flag("sound", true)) {
                tone.level = 0f
                tone.start()
            }
            send.text = "Stop"
            var i = 0
            send.post(
                object : Runnable {
                    override fun run() {
                        if (job != mine) return
                        if (i >= steps.size) return stop()
                        val (on, ms) = steps[i++]
                        signal(on)
                        send.postDelayed(this, ms)
                    }
                }
            )
        }
    closing += { stop() }
    note("A long is three shorts. The slower it is, the easier to read for someone far away.")
}

/** Changes the sound of everything that plays, where the phone still allows it. */
object Equal {
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var loud: LoudnessEnhancer? = null
    var bands: List<Int> = emptyList()
        private set

    @Synchronized
    fun set(on: Boolean): Res {
        if (!on) {
            listOf(eq, bass, loud).forEach {
                try {
                    it?.release()
                } catch (_: Exception) {}
            }
            eq = null
            bass = null
            loud = null
            return Res.OK
        }
        val c = Cfg("eq")
        return try {
            val e = eq ?: Equalizer(1000, 0).also { eq = it }
            bands = List(e.numberOfBands.toInt()) { e.getCenterFreq(it.toShort()) / 1000 }
            val (low, high) = e.bandLevelRange.let { it[0] to it[1] }
            for (b in bands.indices) e.setBandLevel(
                b.toShort(),
                (c.int("b$b", 0) * 100).coerceIn(low.toInt(), high.toInt()).toShort(),
            )
            e.enabled = true
            if (!e.enabled) throw IllegalStateException("off")
            try {
                (bass ?: BassBoost(1000, 0).also { bass = it }).let {
                    it.setStrength((c.int("bass", 0) * 10).toShort())
                    it.enabled = c.int("bass", 0) > 0
                }
            } catch (_: RuntimeException) {}
            try {
                (loud ?: LoudnessEnhancer(0).also { loud = it }).let {
                    it.setTargetGain(c.int("loud", 0) * 100)
                    it.enabled = c.int("loud", 0) > 0
                }
            } catch (_: RuntimeException) {}
            Res.OK
        } catch (e: RuntimeException) {
            set(false)
            Res.fail("This phone doesn't let apps change the sound of other apps.")
        }
    }
}

fun Page.equalizer() {
    val names = Equal.bands.ifEmpty { listOf(60, 230, 910, 3600, 14_000) }
    chips(
        "Ready made",
        listOf(
            "0,0,0,0,0" to "Flat",
            "6,4,0,0,2" to "Bass",
            "-2,0,3,4,1" to "Voice",
            "4,2,-2,2,4" to "Loud",
            "-3,-1,0,3,5" to "Clear",
            "3,1,0,-2,-4" to "Soft night",
        ),
        { names.indices.joinToString(",") { cfg.int("b$it", 0).toString() } },
    ) { v ->
        v.split(',').forEachIndexed { i, n -> cfg.set("b$i", n) }
        save("b0", cfg.int("b0", 0))
    }
    val curve =
        CurveView(a, c, names.map { if (it < 1000) "$it" else "${(it / 1000f).trim()}k" }) { i, v ->
            save("b$i", v)
        }
    live { names.indices.forEach { curve.set(it, cfg.int("b$it", 0)) } }
    named("Shape", curve)
    knob("Extra bass", "bass", 0, 100, 0, 5)
    knob("Louder", "loud", 0, 12, 0, 1) { if (it == 0) "Off" else "+$it dB" }
    note(
        "Louder can crackle on small speakers, and can hurt in headphones. Go up slowly.",
        R.drawable.ic_warning,
    )
    note("Some music apps and some phones go around this. If you hear no difference, that's why.")
}

fun Page.quiet() {
    pick(
        "Let through",
        "level",
        "priority",
        listOf(
            "priority" to "Important only",
            "alarms" to "Alarms only",
            "none" to "Nothing at all",
        ),
    )
    note(
        "Do not disturb, but you choose how strict. With \"Nothing at all\", alarms stay silent too.",
        R.drawable.ic_warning,
    )
    how("One command.", "cmd notification set_dnd alarms")
}

fun Page.clicks() {
    head("Keep these")
    for ((k, n) in clickKeys) flag(n.first, null, k, false)
    note("Turn the switch on and it silences everything that you left off here.")
    how(
        "Android's small sounds, that sit on four different pages.",
        "settings put system sound_effects_enabled 0",
    )
}

/** Key, then name and table. */
val clickKeys =
    linkedMapOf(
        "sound_effects_enabled" to ("Touch sounds" to Sys.SYSTEM),
        "dtmf_tone" to ("Dial pad" to Sys.SYSTEM),
        "lockscreen_sounds_enabled" to ("Lock and unlock" to Sys.SYSTEM),
        "charging_sounds_enabled" to ("Charger plugged in" to Sys.SECURE),
        "haptic_feedback_enabled" to ("Touch vibration" to Sys.SYSTEM),
        "charging_vibration_enabled" to ("Charging vibration" to Sys.SECURE),
    )
