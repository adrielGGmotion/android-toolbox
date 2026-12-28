package io.github.adrielggmotion.toolbox

/**
 * The main switch of the power strip. Off means that every tool stops and the phone gets its own
 * values back, but the tools stay plugged in, so the next press brings the same ones back with
 * their options.
 */
object Outlet {
    private const val OFF = "outlet_off"
    private const val WAIT = "outlet_wait"
    private const val OUT = "outlet_out"

    /** Where the switch is going while the tools follow one by one, or null when it rests. */
    @Volatile
    var going: Boolean? = null
        private set

    /**
     * Tools that hang in the strip without power, in the order they were in. A few may be on, when
     * a rule or a mode turned them on.
     */
    fun off(): List<String> =
        home.getString(OFF, "")!!.split(',').filter { it.isNotEmpty() && Plugs.of(it) != null }

    fun sleeps(id: String) = id in off() && Plugs.of(id)?.isOn() == false

    /**
     * Pulled out one by one with a tap. They hang under their socket, and the main switch leaves
     * them alone.
     */
    fun out(): Set<String> =
        home
            .getString(OUT, "")!!
            .split(',')
            .filter { it.isNotEmpty() }
            .toSet()
            .intersect(off().toSet())

    /** Runs on the io thread. Stops one tool and keeps its plug in the strip. */
    fun pop(id: String): Res {
        val p = Plugs.of(id) ?: return Res.OK
        store((off() + id).distinct())
        home.edit().putString(OUT, (out() + id).joinToString(",")).commit()
        val r = if (p.isOn()) p.turn(false) else Res.OK
        if (!r.ok) forget(id)
        Bus.changed()
        return r
    }

    // commit, not apply: the list must be on disk before the tools stop.
    private fun store(ids: List<String>) {
        home.edit().putString(OFF, ids.joinToString(",")).commit()
    }

    fun forget(id: String) {
        val out = out()
        if (id in out) home.edit().putString(OUT, (out - id).joinToString(",")).commit()
        off().let { if (id in it) store(it - id) }
    }

    fun clear() {
        home.edit().remove(OFF).remove(WAIT).remove(OUT).commit()
    }

    /** Runs on the io thread. [order] is how the strip shows them. */
    fun cut(order: List<String>): Res =
        go(false) {
            val rules = Held.isOn("rules")
            // Rules first, so what they turned on goes away and doesn't count as plugged in.
            if (rules) Held.turn("rules", false)
            val on =
                Plugs.on().map { it.id } - Held.firm + if (rules) listOf("rules") else emptyList()
            val all = (off() + on).distinct() - "doze" - "sleep"
            store(order.filter { it in all } + all.filter { it !in order })
            home.edit().remove(WAIT).commit()
            Held.drop(on.toSet())
            var bad: Res? = null
            for (id in on.reversed()) Plugs.of(id)!!.let { p ->
                if (p.isOn()) p.turn(false).let { if (!it.ok) bad = it }
            }
            bad ?: Res(true, "Everything is off, and stays plugged in")
        }

    /**
     * Runs on the io thread. The second part are tools that have to ask if the screen is still
     * readable.
     */
    fun power(): Pair<Res, List<String>> {
        // Plugs that hang out have no power to get. When nothing else is there, the switch means
        // them.
        val out = out()
        val all = off().filter { !Plugs.of(it)!!.isOn() }
        val (ask, rest) =
            all.filter { it !in out }.ifEmpty { all }.partition { it in Countdown.risky }
        val r = go(true) { wake(rest) }
        return r to ask
    }

    private fun go(to: Boolean, block: () -> Res): Res {
        going = to
        Bus.changed()
        return try {
            block()
        } finally {
            going = null
            Bus.changed()
        }
    }

    private fun wake(ids: List<String>): Res {
        val stuck = ArrayList<Pair<String, Res>>()
        // Rules last. They look at what is on before they change anything.
        for (id in ids.sortedBy { it == "rules" }) Plugs.of(id)!!.turn(true).let {
            if (it.ok) forget(id) else stuck += id to it
        }
        home
            .edit()
            .putString(
                WAIT,
                if (stuck.isEmpty()) ""
                else "${bootCount()}:" + stuck.joinToString(",") { it.first },
            )
            .commit()
        val (id, r) = stuck.firstOrNull() ?: return Res.OK
        val name = Toolbox.of(id)?.name ?: id
        return Res.fail(
            (if (r.msg?.startsWith(name) == true) r.msg else "$name: ${r.msg}") +
                if (stuck.size > 1) " ${stuck.size - 1} more can't start either." else ""
        )
    }

    /** Some couldn't start without Shizuku. Now it's there, so they get another try, in silence. */
    fun retry() {
        val w = home.getString(WAIT, "")!!
        if (w.isEmpty() || !Shell.ready) return
        home.edit().remove(WAIT).commit()
        if (w.substringBefore(':') != bootCount().toString()) return
        for (id in w.substringAfter(':').split(',')) if (
            id in off() && Plugs.of(id)!!.turn(true).ok
        )
            forget(id)
    }
}
