package io.github.adrielggmotion.toolbox

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Only in test builds. Presses things from the shell: am broadcast -n <id>/.Poke --es set "place.at=1,2" --es on place */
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
                i.getStringExtra("refs")?.let { b.append(refs(it)) }
                i.getStringExtra("off")?.split(' ')?.forEach { b.append("off $it ${Plugs.of(it)!!.turn(false).let { r -> "${r.ok} ${r.msg ?: ""}" }}; ") }
                i.getStringExtra("on")?.split(' ')?.forEach { b.append("on $it ${Plugs.of(it)!!.turn(true).let { r -> "${r.ok} ${r.msg ?: ""}" }}; ") }
                i.getStringExtra("outlet")?.split(' ')?.forEach {
                    when (it) {
                        "cut" -> Outlet.cut(emptyList()).let { r -> b.append("cut ${r.ok} ${r.msg}; ") }
                        "power" -> Outlet.power().let { (r, ask) -> b.append("power ${r.ok} ${r.msg ?: ""} ask $ask; ") }
                        "mode" -> { Modes.flip(Modes.all().first { m -> m.id == "stars" }); Work.io { Log.i("POKE", "after mode ${Modes.active} sleeping=${Modes.sleeping} on=${Plugs.on().map { p -> p.id }} off=${Outlet.off()}") } }
                        "clear" -> Plugs.unplugAll().let { r -> b.append("clear ${r.ok} ${r.msg}; ") }
                        else -> {}
                    }
                    b.append("on=${Plugs.on().map { p -> p.id }} off=${Outlet.off()} plugged=${Plugs.plugged().map { p -> p.id }} ledger=${Ledger.all().map { e -> e.id }} mode=${Modes.active} sleeping=${Modes.sleeping}; ")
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
