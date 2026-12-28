package io.github.adrielggmotion.toolbox

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.view.WindowManager
import android.widget.LinearLayout
import java.net.InetAddress

// More pages of the Network group.

/** Cuts single apps off the internet with a firewall that Android keeps for phone makers. */
object FirePlug : Plug("fire") {
    fun picked(): List<String> =
        cfg.str("apps", "").split(',').filter { it.isNotEmpty() && Apps.installed(it) }

    override fun isOn() = Ledger.has(id)

    override fun status() =
        if (isOn()) Ledger.all().count { it.tool == id && it.id != CHAIN }.let { "$it offline" }
        else "Off"

    override fun plug(): Res {
        val apps = picked()
        if (apps.isEmpty()) return Res.fail("Pick the apps first.")
        Ledger.all()
            .filter { it.tool == id && it.id != CHAIN && it.id.removePrefix("fire/") !in apps }
            .forEach { Ledger.restore(it) }
        val chain =
            Ledger.run(
                id,
                CHAIN,
                "Firewall",
                "cmd connectivity set-chain3-enabled true",
                listOf("cmd connectivity set-chain3-enabled false"),
                untilReboot = true,
            )
        if (!chain.ok)
            return Res.fail("This phone doesn't have that firewall. It came with Android 14.")
        var bad: Res? = null
        for (p in apps) Ledger.run(
                id,
                "fire/$p",
                "Offline: ${Apps.label(p)}",
                "cmd connectivity set-package-networking-enabled false ${q(p)}",
                listOf("cmd connectivity set-package-networking-enabled true ${q(p)}"),
                untilReboot = true,
            )
            .let { if (!it.ok) bad = Res.fail("${Apps.label(p)}: ${it.msg}") }
        if (Ledger.all().none { it.tool == id && it.id != CHAIN }) Ledger.restoreTool(id)
        return bad ?: Res.OK
    }

    override fun unplug() = Ledger.restoreTool(id)

    private const val CHAIN = "fire-chain"
}

fun Page.firewall() {
    val list = a.column()
    button("Pick apps", R.drawable.ic_apps, Screen.Style.MAIN, 18) {
        pickApps("Which ones go offline?", true, FirePlug.picked(), true) {
            save("apps", it.joinToString(","))
        }
    }
    card(14) { addView(list) }
    live {
        list.removeAllViews()
        val apps = FirePlug.picked()
        if (apps.isEmpty())
            list.addView(
                a.text(
                    "No apps picked yet. Good ones: games full of ads, keyboards, galleries.",
                    15,
                    400,
                    c.soft,
                )
            )
        val cut = Ledger.all().map { it.id }.toSet()
        for (p in apps) list.addView(appRow(p, if ("fire/$p" in cut) "Offline" else "Online"))
    }
    note(
        "They lose Wi-Fi and mobile data at once, with no VPN running. After a restart everyone is back online, so turn it on again."
    )
    how(
        "Android has a firewall list that phone makers can use. Shizuku may put apps on it.",
        "cmd connectivity set-chain3-enabled true",
        "cmd connectivity set-package-networking-enabled false com.example.app",
    )
}

private class Link(val uid: Int, val ip: String, val port: Int)

/** Reads the kernel's list of open connections. */
private fun links(): List<Link> =
    Shell.run("cat /proc/net/tcp /proc/net/tcp6").out.lines().mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+"))
        if (f.size < 8 || f[3] != "01") return@mapNotNull null // 01 is a connection that is up.
        val hex = f[2].substringBefore(':')
        val port = f[2].substringAfter(':', "").toIntOrNull(16) ?: return@mapNotNull null
        if (hex.length != 8 && hex.length != 32) return@mapNotNull null
        val raw =
            hex.chunked(8)
                .flatMap { w -> w.chunked(2).reversed() }
                .map { it.toInt(16).toByte() }
                .toByteArray()
        val ip = InetAddress.getByAddress(raw)
        if (ip.isLoopbackAddress) null
        else
            Link(
                f[7].toIntOrNull() ?: return@mapNotNull null,
                ip.hostAddress ?: return@mapNotNull null,
                port,
            )
    }

fun Page.liveConnections() {
    val sum = a.text("Looking...", 15, 500, c.soft)
    val list = a.column()
    val box =
        card(18) {
            addView(sum)
            wide(list, 6)
        }
    var open = true
    closing += { open = false }
    fun load() {
        if (!open) return
        if (waits(box)) return
        Work.load({ links().groupBy { it.uid } }) { all ->
            if (!open) return@load
            sum.text =
                if (all.isEmpty()) "Nobody is connected right now"
                else
                    "${all.size} ${if (all.size == 1) "app is" else "apps are"} connected right now"
            list.removeAllViews()
            for ((uid, l) in all.entries.sortedByDescending { it.value.size }) {
                val who = Apps.owner(uid)
                val places =
                    l.map { "${it.ip}${if (it.port == 443) "" else ":${it.port}"}" }.distinct()
                val line =
                    places.take(3).joinToString(", ") +
                        if (places.size > 3) " and ${places.size - 3} more" else ""
                if (who != null)
                    list.addView(
                        appRow(who.first, if (who.second) "In another profile. $line" else line) {
                            a.sheet { _ ->
                                addView(a.text(Apps.label(who.first), 22, 700))
                                wide(
                                    a.text(places.joinToString("\n"), 15).apply {
                                        setTextIsSelectable(true)
                                    },
                                    10,
                                )
                            }
                        }
                    )
                else list.addView(partRow(uid, line))
            }
            list.postDelayed({ load() }, 3000)
        }
    }
    load()
    note(
        "The numbers are addresses on the internet. An app that is connected while you don't use it is waiting for messages, or sending something."
    )
    how(
        "The kernel keeps a list of open connections, with the owner of each.",
        "cat /proc/net/tcp6",
    )
}

fun Page.connection() {
    val now = card(18) {}
    val cm = a.getSystemService(ConnectivityManager::class.java)
    val wm = a.applicationContext.getSystemService(WifiManager::class.java)
    val signal = WaveView(a, c.main)
    val seen = ArrayDeque<Float>()
    val tick =
        object : Runnable {
            @Suppress("DEPRECATION")
            override fun run() {
                now.removeAllViews()
                val net = cm.activeNetwork
                val cap = net?.let { cm.getNetworkCapabilities(it) }
                val link = net?.let { cm.getLinkProperties(it) }
                if (cap == null || link == null) now.addView(a.text("Not connected", 17, 600))
                else {
                    val kind =
                        listOf(
                                NetworkCapabilities.TRANSPORT_WIFI to "Wi-Fi",
                                NetworkCapabilities.TRANSPORT_CELLULAR to "Mobile data",
                                NetworkCapabilities.TRANSPORT_ETHERNET to "Cable",
                            )
                            .firstOrNull { cap.hasTransport(it.first) }
                            ?.second ?: "Other"
                    fact(
                        now,
                        "Connected by",
                        kind +
                            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
                                ", through a VPN"
                            else "",
                    )
                    fact(
                        now,
                        "Internet works",
                        if (cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "Yes"
                        else "No",
                    )
                    link.linkAddresses
                        .filter { !it.address.isLinkLocalAddress }
                        .take(3)
                        .forEach {
                            fact(
                                now,
                                if (it.address.address.size == 4) "Your address"
                                else "IPv6 address",
                                it.address.hostAddress ?: "",
                            )
                        }
                    link.routes
                        .firstOrNull { it.isDefaultRoute && it.gateway?.isAnyLocalAddress == false }
                        ?.gateway
                        ?.hostAddress
                        ?.let { fact(now, "Router", it) }
                    fact(
                        now,
                        "DNS",
                        link.dnsServers
                            .joinToString("\n") { it.hostAddress ?: "" }
                            .ifEmpty { "None" },
                    )
                    fact(
                        now,
                        "Private DNS",
                        if (link.isPrivateDnsActive) link.privateDnsServerName ?: "On" else "Off",
                    )
                    if (link.mtu > 0) fact(now, "Packet size", "${link.mtu}")
                    fact(
                        now,
                        "Counts as limited data",
                        if (cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) "No"
                        else "Yes",
                    )
                    if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                        wm?.connectionInfo?.let { w ->
                            fact(now, "Signal", "${w.rssi} dBm")
                            fact(
                                now,
                                "Speed to the router",
                                "${w.txLinkSpeedMbps} up, ${w.rxLinkSpeedMbps} down Mbps",
                            )
                            fact(
                                now,
                                "Channel",
                                "${w.frequency} MHz" +
                                    when (w.frequency) {
                                        in 2400..2500 -> ", 2.4 GHz"
                                        in 4900..5900 -> ", 5 GHz"
                                        in 5925..7200 -> ", 6 GHz"
                                        else -> ""
                                    },
                            )
                            seen.addLast(((w.rssi + 95) / 60f).coerceIn(.05f, 1f))
                            while (seen.size > 40) seen.removeFirst()
                            signal.levels =
                                FloatArray(40) { n -> seen.getOrNull(n - (40 - seen.size)) ?: 0f }
                            signal.visibility = android.view.View.VISIBLE
                        }
                }
                now.postDelayed(this, 1500)
            }
        }
    signal.visibility = android.view.View.GONE
    add(signal, 14)
    signal.layoutParams = signal.layoutParams.apply { height = dp(70) }
    tick.run()
    closing += { now.removeCallbacks(tick) }
    note(
        "On Wi-Fi, walk around and watch the bars to find the dead corners at home. Closer to -30 is great, below -75 is weak."
    )
}

fun Page.savedWifi() {
    a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    val list = a.column()
    val state = a.text("", 15, 500, c.soft)
    val box =
        card(18) {
            addView(state)
            addView(list)
        }
    fun load() {
        if (waits(box)) return
        state.text = "Reading..."
        Work.load({ Shell.wifi() }) { all ->
            list.removeAllViews()
            state.text =
                if (all == null) "This phone didn't share them."
                else if (all.isEmpty()) "No saved networks" else "${all.size} saved. Tap one."
            for (w in all.orEmpty().sortedBy { it.name.lowercase() }) list.wide(
                a.row {
                    minimumHeight = dp(56)
                    background = pressable(null, c.ink, 16)
                    addView(
                        a.icon(
                            if (w.key.isEmpty()) R.drawable.ic_wifi
                            else R.drawable.ic_wifi_password,
                            c.main,
                        )
                    )
                    gap(14)
                    addView(
                        a.column {
                            addView(a.text(w.name, 16, 600))
                            addView(a.text(w.kind, 14, 400, c.soft))
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f),
                    )
                    role("android.widget.Button")
                    setOnClickListener { show(w) }
                },
                2,
            )
        }
    }
    load()
    note("Only you see this. Nothing is saved or sent, and this page can't be screenshotted.")
    how(
        "The Wi-Fi service tells the saved networks to the shell user. Android's own page asks for your PIN first, so don't hand an unlocked phone with Shizuku to strangers."
    )
}

private fun Page.show(w: SavedWifi) {
    val d = a.sheet { _ ->
        addView(a.text(w.name, 24, 700))
        addView(
            a.text(if (w.key.isEmpty()) "No password" else w.key, 20, 600, c.main).apply {
                setTextIsSelectable(true)
            }
        )
        fun esc(s: String) = s.replace(Regex("([\\\\;,:\"])"), "\\\\$1")
        val t =
            if (w.key.isEmpty()) "nopass"
            else if (w.kind.contains("WPA3") && !w.kind.contains("WPA2")) "SAE" else "WPA"
        val v = QrView(a)
        v.set(
            "WIFI:T:$t;S:${esc(w.name)};" +
                (if (w.key.isEmpty()) "" else "P:${esc(w.key)};") +
                (if (w.hidden) "H:true;" else "") +
                ";"
        )
        wide(v, 16)
        wide(a.text("Point another phone's camera at it to join.", 15, 400, c.soft), 12)
    }
    d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

class SavedWifi(val name: String, val kind: String, val key: String, val hidden: Boolean)

fun Page.qrMaker() {
    val v = QrView(a)
    val f = a.field("Text or link", cfg.str("text", "https://f-droid.org")) {}
    with(a) { f.manyLines(8) }
    add(f, 18)
    add(v, 16)
    val long = words("", 10)
    fun draw() {
        val ok = v.set(f.text.toString())
        long.text = if (ok) "" else "That's too long for a code that a camera can read."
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
    note(
        "It's made on your phone. Many websites that make QR codes add a tracker in the middle, this one goes straight to what you type."
    )
}

fun Page.serverRace() {
    val racers =
        listOf(
            "AdGuard" to "dns.adguard-dns.com",
            "Mullvad" to "base.dns.mullvad.net",
            "Quad9" to "dns.quad9.net",
            "Cloudflare" to "one.one.one.one",
            "Google" to "dns.google",
        )
    val list = a.column()
    card(18) {
        addView(list)
        list.addView(
            a.text(
                "Which DNS server answers you first? It asks each one five times.",
                15,
                400,
                c.soft,
            )
        )
    }
    val f = a.field("One more, like example.com", cfg.str("extra", "")) {}
    button("Start the race", R.drawable.ic_speed, Screen.Style.MAIN) {
        val m = tool.need.missing()
        if (m != null) return@button ToolActions.needSheet(a, tool, m)
        val extra = f.text.toString().trim()
        if (extra.isNotEmpty() && !Regex("[A-Za-z0-9.:-]+").matches(extra))
            return@button a.say("That doesn't look like a server name.")
        cfg.set("extra", extra)
        list.removeAllViews()
        list.addView(a.text("Racing...", 17, 600))
        val all = racers + if (extra.isEmpty()) emptyList() else listOf(extra to extra)
        Work.load({
            val out =
                Shell.run(
                        all.withIndex().joinToString(" ") { (i, r) ->
                            "(ping -c 5 -i 0.3 -W 2 ${r.second} 2>/dev/null | sed -n 's|.*= [0-9.]*/\\([0-9.]*\\)/.*|$i \\1|p') &"
                        } + " wait",
                        15_000,
                    )
                    .out
            all.withIndex()
                .map { (i, r) ->
                    r.first to
                        out.lines()
                            .firstOrNull { it.startsWith("$i ") }
                            ?.substringAfter(' ')
                            ?.toFloatOrNull()
                }
                .sortedBy { it.second ?: 9999f }
        }) { res ->
            list.removeAllViews()
            val top = res.mapNotNull { it.second }.maxOrNull() ?: 1f
            for ((n, ms) in res) list.wide(
                a.column {
                    addView(
                        a.row {
                            addView(a.text(n, 16, 600), LinearLayout.LayoutParams(0, WRAP, 1f))
                            addView(
                                a.text(
                                        if (ms == null) "No answer" else "%.0f ms".format(ms),
                                        16,
                                        700,
                                        if (ms == null) c.soft else c.main,
                                    )
                                    .apply { fontFeatureSettings = "tnum" }
                            )
                        }
                    )
                    wide(BarView(a, ms?.let { it / top } ?: 0f, c.main, c.cardHigh), 6)
                },
                10,
            )
            if (res.all { it.second == null })
                list.wide(
                    a.text(
                        "Nobody answered. Some networks block this kind of question.",
                        15,
                        400,
                        c.soft,
                    ),
                    10,
                )
        }
    }
    add(f, 14)
    note(
        "Under 20 ms you won't feel a difference, so pick by what they block instead. Private DNS has the switch."
    )
    how(
        "Small ping messages, sent through Shizuku. Android Toolbox itself has no internet access.",
        "ping -c 5 dns.quad9.net",
    )
}

/** One bar, from 0 to 1. */
/** A bar that belongs to the row above it: under the text, with air below. */
fun LinearLayout.barUnder(b: BarView) =
    addView(
        b,
        LinearLayout.LayoutParams(FILL, WRAP).apply {
            topMargin = -dp(2)
            bottomMargin = dp(14)
            marginStart = dp(54)
        },
    )

class BarView(c: Context, private var part: Float, private val color: Int, private val rest: Int) :
    android.view.View(c) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    fun set(v: Float) {
        part = v
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(10))

    override fun onDraw(g: android.graphics.Canvas) {
        val r = height / 2f
        p.color = rest
        g.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        if (part <= 0) return
        p.color = color
        g.drawRoundRect(
            0f,
            0f,
            maxOf(height.toFloat(), width * part.coerceIn(0f, 1f)),
            height.toFloat(),
            r,
            r,
            p,
        )
    }
}

fun Page.hiddenScanning() {
    flag("Wi-Fi", "Looks for networks even when Wi-Fi is off, for location.", "wifi", true)
    flag("Bluetooth", "The same with Bluetooth.", "ble", true)
    flag("Wi-Fi turning on by itself", "Near places you know.", "wake", true)
    flag("\"Networks available\" messages", null, "tell", true)
    note(
        "While the switch above is on, the ones picked here are stopped. Finding your place indoors gets a little slower."
    )
    how(
        "Four settings that Android spreads over three pages.",
        "settings put global wifi_scan_always_enabled 0",
        "settings put global ble_scan_always_enabled 0",
        "settings put global wifi_wakeup_enabled 0",
    )
}
