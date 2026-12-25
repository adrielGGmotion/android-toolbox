package io.github.adrielggmotion.toolbox

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Only in test builds. Presses things from the shell: am broadcast -n <id>/.Poke --es set "place.at=1,2" --es on place */
private val kept = ArrayList<Any>()

class Poke : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val p = goAsync()
        Work.io {
            val t = System.nanoTime()
            val out = runCatching {
                i.getStringExtra("set")?.split(';')?.forEach {
                    val (k, v) = it.split('=', limit = 2)
                    app.getSharedPreferences("tool_" + k.substringBefore('.'), 0).edit().putString(k.substringAfter('.'), v).commit()
                }
                if (i.hasExtra("fresh")) home.edit().apply { listOf("area", "copy", "display", "hidden").forEach { remove("filter_$it") } }.commit()
                i.getStringExtra("way")?.let { ScreenLook.pick = it }
                i.getStringExtra("home")?.let { val (k, v) = it.split('='); home.edit().putBoolean(k, v == "1").commit() }
                i.getStringExtra("rules")?.let { home.edit().putString("rules", it).commit() }
                if (i.hasExtra("stuck")) Work.main.post { while (true) Thread.sleep(1000) }
                val b = StringBuilder()
                // Work that lands just as the idle helper closes: every round must answer, and fast.
                if (i.hasExtra("race")) repeat(4) {
                    val from = System.nanoTime(); Shell.close(); if (it % 2 == 1) Thread.sleep(30)
                    b.append("race ${Shell.run("echo hi").text.trim()} ${(System.nanoTime() - from) / 1_000_000}ms; "); Log.i("POKE", "$b")
                }
                i.getStringExtra("finger")?.let { Finger.fits = true; Finger.way = it; Held.resume(); b.append("finger ${Finger.on} ${Finger.at.toList()} ${Finger.source} seen ${Finger.seen} said ${Finger.said}; ") }
                i.getStringExtra("lock")?.let { b.append("lock ${Shell.finger(true, it == "1")}; ") }
                if (i.hasExtra("care")) Work.ui { b.append(if (i.getStringExtra("care") == "neck") Neck.show() else Breaks.show()) }
                if (i.hasExtra("hand")) {
                    // Numbers like a real sensor gives: in a hand, on a table, in bed.
                    val r = java.util.Random(4)
                    fun feel(x: Float, y: Float, z: Float, shake: Float) = Neck.Hand().also { h -> val n = { r.nextGaussian().toFloat() * shake }; repeat(60) { h.feel(x + n(), y + n(), z + n()) } }.let { "flat ${it.flat.toInt()} held ${it.held}" }
                    val op = "{[7] com.android.server.biometrics.sensors.fingerprint.aidl.FingerprintAuthenticationClient@1, proto=3, owner=bank}"
                    b.append(listOf("[Started] $op", "[Finishing] $op", "[Added] $op", "[Focus entering 1 com.samsung.android.biometrics.app.setting,reason=x]", "[Focus entering 1 com.bank/.Main,reason=Fingerprint]", "[Started] {[8] FaceAuthenticationClient}").joinToString(" ") { "${FingerWatch.means(it)}" } + "; ")
                    b.append("up ${feel(0f, 9.3f, 3f, .08f)}; low ${feel(.3f, 3f, 9.3f, .08f)}; side ${feel(9f, .4f, 3.6f, .08f)}; table ${feel(0f, .05f, 9.8f, .008f)}; bed ${feel(0f, 5f, -8.4f, .08f)}; ")
                }
                // 150 icons the way a phone like this has them: two pictures of 324 by 324 each. Kept whole, or the way the lists keep them.
                i.getStringExtra("icons")?.let { how ->
                    repeat(150) { n ->
                        fun part(k: Int) = android.graphics.drawable.BitmapDrawable(app.resources, android.graphics.Bitmap.createBitmap(324, 324, android.graphics.Bitmap.Config.ARGB_8888).also { it.eraseColor(n * 90_000 + k or 0xff000000.toInt()) })
                        val d = android.graphics.drawable.AdaptiveIconDrawable(part(1), part(9))
                        kept += if (how == "whole") d else Apps.small(d, dp(42))
                    }
                    System.gc(); b.append("kept ${kept.size} $how; ")
                }
                i.getStringExtra("refs")?.let { b.append(refs(it)) }
                i.getStringExtra("off")?.split(' ')?.forEach { b.append("off $it ${Plugs.of(it)!!.turn(false).let { r -> "${r.ok} ${r.msg ?: ""}" }}; ") }
                i.getStringExtra("on")?.split(' ')?.forEach { b.append("on $it ${Plugs.of(it)!!.turn(true).let { r -> "${r.ok} ${r.msg ?: ""}" }}; ") }
                i.getStringExtra("outlet")?.split(' ')?.forEach {
                    when (it) {
                        "cut" -> Outlet.cut(emptyList()).let { r -> b.append("cut ${r.ok} ${r.msg}; ") }
                        "power" -> Outlet.power().let { (r, ask) -> b.append("power ${r.ok} ${r.msg ?: ""} ask $ask; ") }
                        "mode" -> { Modes.flip(Modes.all().first { m -> m.id == "stars" }); Work.io { Log.i("POKE", "after mode ${Modes.active} sleeping=${Modes.sleeping} on=${Plugs.on().map { p -> p.id }} off=${Outlet.off()}") } }
                        in Plugs.list().map { p -> p.id } -> Outlet.pop(it).let { r -> b.append("pop $it ${r.ok} ${r.msg}; ") }
                        "clear" -> Plugs.unplugAll().let { r -> b.append("clear ${r.ok} ${r.msg}; ") }
                        else -> {}
                    }
                    b.append("on=${Plugs.on().map { p -> p.id }} off=${Outlet.off()} out=${Outlet.out()} plugged=${Plugs.plugged().map { p -> p.id }} ledger=${Ledger.all().map { e -> e.id }} mode=${Modes.active} sleeping=${Modes.sleeping}; ")
                }
                i.getStringExtra("act")?.let { b.append("act ${Tiles.actions[it]!!().let { r -> "${r.ok} ${r.msg ?: ""}" }}; ") }
                i.getStringExtra("say")?.split(' ')?.forEach { b.append("$it=${Plugs.of(it)!!.isOn()} ${Plugs.of(it)!!.status()}; ") }
                if (i.hasExtra("look")) b.append("how=${ScreenLook.how} log=${ScreenLook.log} hidden=${ScreenLook.verdict("hidden")} shots=${ScreenLook.shots("red")}; ")
                b.toString()
            }.getOrElse { "CRASH $it" }
            Log.i("POKE", "$out ${(System.nanoTime() - t) / 1000000} ms"); p.resultData = out; p.finish()
        }
    }

    /** Looks up every Android class, method and field the app uses, the way an app sees them. Hidden ones come back as missing. */
    private fun refs(list: String): String {
        val bad = ArrayList<String>()
        for (l in Shell.run("cat $list").out.lines()) {
            val (kind, cls, name, desc) = l.trim().split(' ').takeIf { it.size == 4 } ?: continue
            val found = try {
                var ok = false
                val todo = ArrayDeque<Class<*>>().apply { add(Class.forName(cls.replace('/', '.'), false, app.classLoader)) }
                while (!ok && todo.isNotEmpty()) {
                    val k = todo.removeFirst()
                    ok = if (kind == "F") k.declaredFields.any { it.name == name } else if (name == "<init>") k.declaredConstructors.any { d(it.parameterTypes) + "V" == desc }
                    else k.declaredMethods.any { it.name == name && d(it.parameterTypes) + d(it.returnType) == desc }
                    k.superclass?.let { todo.add(it) }; todo.addAll(k.interfaces)
                    if (k.isInterface) todo.add(Any::class.java)
                }
                ok
            } catch (e: ClassNotFoundException) { false }
            if (!found) bad += "$kind $cls.$name$desc"
        }
        bad.forEach { Log.i("REFS", it) }
        return "missing ${bad.size}; "
    }

    private fun d(p: Array<Class<*>>) = "(" + p.joinToString("") { d(it) } + ")"
    private fun d(c: Class<*>): String = when (c) {
        Void.TYPE -> "V"; Integer.TYPE -> "I"; java.lang.Long.TYPE -> "J"; java.lang.Float.TYPE -> "F"; java.lang.Double.TYPE -> "D"; java.lang.Boolean.TYPE -> "Z"
        java.lang.Byte.TYPE -> "B"; Character.TYPE -> "C"; java.lang.Short.TYPE -> "S"
        else -> if (c.isArray) "[" + d(c.componentType!!) else "L" + c.name.replace('.', '/') + ";"
    }
}
