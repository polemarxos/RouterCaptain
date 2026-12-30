package com.polemarxos.routercaptain.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.polemarxos.routercaptain.core.BoxError
import com.polemarxos.routercaptain.core.Text
import com.polemarxos.routercaptain.data.DebugLog
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.security.cert.CertificateException
import javax.net.SocketFactory
import javax.net.ssl.SSLException

/**
 * Finds the way to the box: straight over the Wi-Fi (also under a VPN on the phone), or the phone's normal
 * route (a VPN into the home), or the box's own internet address (MyFRITZ!, https). The box's own identity is checked before any login is used,
 * so another router with the same address, e.g. in a café, is never asked.
 */
object Route {
    data class Wifi(val network: Network, val ip: String, val prefix: Int, val gateway: String?)

    private var cached: Pair<Login, Box>? = null
    private var since = 0L

    @Suppress("DEPRECATION")
    fun vpnActive(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
    }

    @Suppress("DEPRECATION")
    fun wifi(context: Context): Wifi? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        for (n in cm.allNetworks) {
            val c = cm.getNetworkCapabilities(n) ?: continue
            // A VPN reports the Wi-Fi transport too; its address is the tunnel's.
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            if (!c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            val lp = cm.getLinkProperties(n) ?: continue
            val a = lp.linkAddresses.firstOrNull { it.address is Inet4Address } ?: continue
            val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress?.takeIf { it != "0.0.0.0" }
            return Wifi(n, a.address.hostAddress ?: continue, a.prefixLength, gw)
        }
        return null
    }

    /**
     * "fritz.box" is also a real address on the internet, and a phone that uses an outside DNS server gets that one.
     * So a name counts only when it leads to a home address; on the Wi-Fi the router itself is the fallback.
     */
    fun address(host: String, w: Wifi?): String? {
        if (host.first().isDigit()) return host.takeIf { Text.isHome(it) }
        val all = runCatching { (w?.network?.getAllByName(host) ?: java.net.InetAddress.getAllByName(host)).toList() }.getOrDefault(emptyList())
        return all.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.firstOrNull { Text.isHome(it) }
            ?: w?.gateway?.takeIf { Text.isHome(it) }
    }

    @Synchronized
    fun forget() { cached = null }

    private class Way(val name: String, val login: Login, val outside: Boolean, val open: (URL) -> HttpURLConnection)

    private fun ways(login: Login, w: Wifi?): List<Way> {
        val out = ArrayList<Way>()
        val plain = { u: URL -> u.openConnection() as HttpURLConnection }
        // After a login over the internet address the home address is not known: at home it is the Wi-Fi's router,
        // but only if its identity can be checked first.
        val home = login.host.ifEmpty { if (login.udn.isNotEmpty()) w?.gateway.orEmpty() else "" }
        if (w != null && home.isNotEmpty() && (home == "fritz.box" || home == w.gateway || Text.sameNet(home, w.ip, w.prefix))) {
            address(home, w)?.let { ip -> out += Way("wifi", login.copy(host = ip), false) { u -> w.network.openConnection(u) as HttpURLConnection } }
        }
        if (login.remote.isNotEmpty()) out += Way("internet", login, true, plain)
        if (login.host.isNotEmpty()) address(login.host, null)?.let { ip -> out += Way("default", login.copy(host = ip), false, plain) }
        return out
    }

    /** One way: checks who answers before any login is used. */
    private fun attempt(way: Way): Box {
        fun check(b: Box): Box {
            val udn = b.info().udn
            // Outside, the certificate has already proved whose box it is.
            if (!way.outside && way.login.udn.isNotEmpty() && udn != way.login.udn) {
                DebugLog.log("route ${way.name}: another box answers at this address")
                throw Unreachable(null)
            }
            return b
        }
        return try {
            check(Box(way.login, way.outside, way.open))
        } catch (e: Unreachable) {
            if (!way.outside || generateSequence<Throwable>(e) { it.cause }.none { it is SSLException || it is CertificateException }) throw e
            // Not a certificate that Android knows: only the key seen at home counts.
            if (way.login.pins.isEmpty()) throw Untrusted(e)
            try {
                check(Box(way.login, true) { u -> Tls.openPinned(u, way.login.pins) })
            } catch (e2: Unreachable) {
                throw if (generateSequence<Throwable>(e2) { it.cause }.any { it is SSLException || it is CertificateException }) Untrusted(e2) else e2
            }
        }
    }

    @Synchronized
    fun box(context: Context, login: Login, now: Long = System.currentTimeMillis()): Box {
        cached?.let { (l, b) -> if (l == login && now - since < 60_000 && now >= since) return b }
        cached = null
        var last: Unreachable? = null
        for (way in ways(login, wifi(context))) {
            try {
                val b = attempt(way)
                cached = login to b
                since = now
                return b
            } catch (e: Unreachable) {
                DebugLog.log("route ${way.name}: ${e.javaClass.simpleName} ${e.cause?.javaClass?.simpleName} ${e.cause?.message}")
                if (last !is Untrusted) last = e
            } catch (e: BoxError) {
                DebugLog.log("route ${way.name}: ${e.message}")
                if (last == null) last = Unreachable(e)
            }
        }
        throw last ?: Unreachable(null)
    }

    enum class Step { NAME, PORT, CERTIFICATE, LOGIN, COMMANDS, DONE }

    /** Goes the way over the internet one step at a time. The step it got stuck at, and the technical reason. */
    fun walk(login: Login): Pair<Step, String> {
        fun why(e: Throwable) = generateSequence(e) { it.cause }.last().let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
        val host = login.remote.substringBefore(':')
        val port = login.remote.substringAfter(':').toInt()
        val all = try {
            java.net.InetAddress.getAllByName(host).toList()
        } catch (e: Exception) {
            return Step.NAME to why(e)
        }
        val open = all.map { a ->
            runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress(a, port), 6_000) } }.exceptionOrNull()
        }
        val kinds = all.joinToString("+") { if (it is Inet4Address) "IPv4" else "IPv6" }
        if (open.none { it == null }) return Step.PORT to "$kinds, ${why(open.first()!!)}"
        return try {
            val b = outsideBox(login)
            try {
                b.prove()
                Step.DONE to ""
            } catch (e: LoginError) {
                Step.LOGIN to "401"
            } catch (e: Exception) {
                Step.COMMANDS to why(e)
            }
        } catch (e: Untrusted) {
            Step.CERTIFICATE to "${login.pins.size}, ${why(e)}"
        } catch (e: LoginError) {
            Step.LOGIN to "401"
        } catch (e: Exception) {
            Step.COMMANDS to why(e)
        }
    }

    /** Tries only the internet address, also while at home. */
    fun outsideBox(login: Login): Box = attempt(Way("internet", login, true) { it.openConnection() as HttpURLConnection })

    /** The keys of the box's certificates, read inside the home network from the box that [box] has just checked. */
    fun pins(context: Context, box: Box, remote: String): Set<String> {
        if (box.outside || !Text.isHome(box.login.host)) return emptySet()
        val w = wifi(context)?.takeIf { Text.sameNet(box.login.host, it.ip, it.prefix) }
        // A VPN on the phone can refuse the direct way over the Wi-Fi; then the normal one.
        val ways = listOfNotNull(w?.network?.socketFactory, SocketFactory.getDefault())
        return setOf(remote.substringAfter(':').toInt(), 49443)
            .mapNotNull { port -> ways.firstNotNullOfOrNull { Tls.read(box.login.host, port, it) } }.toSet()
    }
}
