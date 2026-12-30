package com.polemarxos.routercaptain.core

/** A device in the FRITZ!Box's own list (also the ones that are switched off now). */
data class Host(
    val mac: String,
    val ip: String,
    val name: String,
    val active: Boolean,
    /** Ethernet, 802.11, HomePlug or empty. */
    val link: String = "",
    val speed: Int = 0,
    val guest: Boolean = false,
    val vpn: Boolean = false,
    val blocked: Boolean = false,
    /** The box does not let anyone block this one (its own repeaters etc.). */
    val fixed: Boolean = false,
    val thisPhone: Boolean = false,
    /** Not paused by hand, but the box keeps it offline (access profile, time used up). */
    val denied: Boolean = false,
) {
    val wired get() = link.equals("Ethernet", true)
    val wifi get() = link.contains("802.11")
    val canPause get() = !fixed && !thisPhone && !vpn && ip.isNotBlank()
}

object HostList {
    fun parse(xml: String): List<Host> = Soap.elements(Soap.parse(xml)).filter { Soap.local(it) == "Item" }.mapNotNull { item ->
        val f = Soap.elements(item).associate { Soap.local(it).removePrefix("X_AVM-DE_") to it.textContent.trim() }
        val mac = cleanMac(f["MACAddress"])
        val ip = f["IPAddress"].orEmpty()
        val vpn = f["VPN"] == "1"
        if (mac == null && !vpn) return@mapNotNull null
        Host(
            mac = mac.orEmpty(), ip = ip,
            name = f["FriendlyName"]?.ifBlank { null } ?: f["HostName"]?.ifBlank { null } ?: ip.ifBlank { mac.orEmpty() },
            active = f["Active"] == "1",
            link = f["InterfaceType"].orEmpty(),
            speed = f["Speed"]?.toIntOrNull() ?: 0,
            guest = f["Guest"] == "1", vpn = vpn,
            blocked = f["Disallow"] == "1",
            fixed = f["HostFilterEditHide"] == "1",
            thisPhone = f["RequestClient"] == "1",
            denied = f["WANAccess"] == "denied" && f["Disallow"] != "1",
        )
    }

    private val macRx = Regex("^([0-9A-F]{2}[:-]){5}[0-9A-F]{2}$")

    fun cleanMac(s: String?): String? = s?.trim()?.uppercase()?.takeIf { macRx.matches(it) }?.replace('-', ':')
        ?.takeIf { it != "00:00:00:00:00:00" }
}

data class Traffic(val down: List<Long> = emptyList(), val up: List<Long> = emptyList(), val maxDown: Long = 0, val maxUp: Long = 0) {
    /** Bytes per second right now. The box lists the newest value first. */
    val downNow get() = down.firstOrNull() ?: 0
    val upNow get() = up.firstOrNull() ?: 0

    companion object {
        fun parse(v: Map<String, String>) = Traffic(
            numbers(v["Newds_current_bps"]), numbers(v["Newus_current_bps"]),
            v["Newmax_ds"]?.toLongOrNull() ?: 0, v["Newmax_us"]?.toLongOrNull() ?: 0,
        )

        /** Several lines (e.g. DSL and mobile fallback) add up. */
        fun sum(all: List<Traffic>): Traffic {
            fun add(l: List<List<Long>>) = List(l.maxOfOrNull { it.size } ?: 0) { i -> l.sumOf { it.getOrElse(i) { 0L } } }
            return Traffic(add(all.map { it.down }), add(all.map { it.up }), all.sumOf { it.maxDown }, all.sumOf { it.maxUp })
        }

        /** Bytes per second between two readings of a counter that starts again after 4 GB. null = not usable. */
        fun rate(before: Long, after: Long, ms: Long): Long? {
            if (ms < 500) return null
            val d = if (after >= before) after - before else after + 4_294_967_296L - before
            return (d * 1000 / ms).takeIf { it < 1_250_000_000 } // more than 10 Gbit/s = the counter was reset
        }

        private fun numbers(s: String?) = s.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
    }
}

data class Line(
    val connected: Boolean,
    val state: String = "",
    val uptime: Long = 0,
    val ip: String = "",
    val downBps: Long = 0,
    val upBps: Long = 0,
    /** The speed is only that of the socket to another modem, not of the line. */
    val portOnly: Boolean = false,
)

data class Guest(
    val service: String,
    val on: Boolean,
    val ssid: String,
    val password: String = "",
    val open: Boolean = false,
    /** The box has its own switch-off timer running. */
    val boxTimer: Boolean = false,
    /** Switched on, but the box's Wi-Fi as a whole is off (button, night). */
    val radioOff: Boolean = false,
)

/** What a search for a new FRITZ!OS came to. UNSURE = the box gave no clear answer. */
enum class OsCheck {
    NONE, RUNNING, FOUND, NEWEST, FAILED, UNSURE;

    companion object {
        /** null = ask again. An early "no update" can still be the answer to the last search. */
        fun verdict(available: Boolean, state: String, round: Int): OsCheck? = when {
            available -> FOUND
            state.contains("error", true) -> if (round >= 2) FAILED else null
            state.equals("NoUpdate", true) -> if (round >= 2) NEWEST else null
            else -> null
        }
    }
}

data class Firmware(val model: String, val version: String, val uptime: Long, val update: String? = null)

object Text {
    /** "154.08.20" → "8.20": the first number is the model's. */
    fun osVersion(v: String): String = v.split('.').let { p -> (if (p.size >= 3) p.drop(1) else p).joinToString(".").let { if (p.size >= 2) it.removePrefix("0") else it } }

    /** 12_345_678 bit/s → "12.3 Mbit/s" (router speeds are given in bits). */
    fun bits(bps: Long, comma: Boolean = false): String {
        val s = when {
            bps >= 1_000_000_000 -> one(bps / 1e9) + " Gbit/s"
            bps >= 1_000_000 -> (if (bps >= 100_000_000) "${Math.round(bps / 1e6)}" else one(bps / 1e6)) + " Mbit/s"
            else -> "${Math.round(bps / 1e3)} kbit/s"
        }
        return if (comma) s.replace('.', ',') else s
    }

    /** 1_234_567 bytes/s → "1.2 MB/s", as download programs show it. */
    fun bytes(b: Long, comma: Boolean = false): String {
        val s = if (b >= 1_000_000) one(b / 1e6) + " MB/s" else "${Math.round(b / 1e3)} kB/s"
        return if (comma) s.replace('.', ',') else s
    }

    private fun one(d: Double) = String.format(java.util.Locale.US, "%.1f", d).removeSuffix(".0")

    /** Text of a Wi-Fi QR code that phones understand. */
    fun wifiQr(ssid: String, password: String): String {
        fun esc(s: String) = s.replace(Regex("""([\\;,":])"""), """\\$1""")
        return if (password.isEmpty()) "WIFI:T:nopass;S:${esc(ssid)};;" else "WIFI:T:WPA;S:${esc(ssid)};P:${esc(password)};;"
    }

    /** Only addresses inside a home network (or fritz.box): the login never goes out to the internet. */
    fun isHome(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h == "fritz.box" || h.endsWith(".fritz.box")) return true
        val p = h.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return false }
        if (p.size != 4) return false
        return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168) || (p[0] == 169 && p[1] == 254) || p[0] == 127
    }

    /**
     * The box's own internet address as people copy it: "https://abc.myfritz.net:49317/#" → "abc.myfritz.net:49317".
     * null when it is not a name on the internet. Always used with https.
     */
    fun outside(text: String): String? {
        val t = text.trim().lowercase()
        if (t.startsWith("http://")) return null
        val s = t.removePrefix("https://").substringBefore('/').substringBefore('#').substringBefore('?')
        val host = s.substringBefore(':')
        val port = if (':' in s) s.substringAfter(':').toIntOrNull() ?: return null else 443
        val label = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?")
        val parts = host.split('.')
        if (port !in 1..65535 || parts.size < 2 || !parts.all { label.matches(it) } || parts.last().all { it.isDigit() } || isHome(host)) return null
        return "$host:$port"
    }

    /** The one line that installs the server program (server/ in the repository). */
    /** One paste installs the program and sends a test. The space in front keeps it out of the shell's history. */
    fun watchCommand(remote: String, topic: String, project: String, greek: Boolean, key: String): String =
        " curl -fsSLo rcw.py https://raw.githubusercontent.com/polemarxos/RouterCaptain/main/server/routercaptain-watch.py" +
            " && echo $key | sudo python3 rcw.py install --address $remote --topic $topic --project $project --lang ${if (greek) "el" else "en"} --key -" +
            " && sudo routercaptain-watch test; rm -f rcw.py"

    fun sameNet(a: String, b: String, prefix: Int): Boolean {
        fun n(s: String): Long? {
            val p = s.split('.').map { it.toLongOrNull() ?: return null }
            return if (p.size == 4) (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3] else null
        }
        val mask = if (prefix <= 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        return (n(a) ?: return false) and mask == (n(b) ?: return false) and mask
    }
}
