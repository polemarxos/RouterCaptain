package com.polemarxos.routercaptain.net

import com.polemarxos.routercaptain.core.*
import com.polemarxos.routercaptain.data.DebugLog
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

/** [outside]: refused over the internet address, where the user needs a right of its own. */
class LoginError(val outside: Boolean = false) : Exception("login")

/** The user must press a button on the FRITZ!Box (or dial a code) before it carries this out. */
class NeedsConfirm(val service: Service, val action: String, val args: List<Pair<String, String>>) : Exception("confirm")

/** The box is not reachable from here. */
open class Unreachable(cause: Throwable?) : IOException("unreachable", cause)

/** Something answers at the internet address, but nothing proves that it is the user's box. */
class Untrusted(cause: Throwable?) : Unreachable(cause)

data class Login(val host: String, val user: String, val password: String, val udn: String = "", val port: Int = 49000,
    /** The box's address on the internet, "abc.myfritz.net:49317", or empty. */
    val remote: String = "",
    /** SHA-256 of the box's own certificate keys, read at home. */
    val pins: Set<String> = emptySet(),
)

/**
 * Talks to one FRITZ!Box over its official app interface (TR-064). Blocking: call from Dispatchers.IO.
 * [open] makes the connection, so that it can be tied to the Wi-Fi under a VPN.
 */
class Box(
    val login: Login,
    /** Over the internet address: https, and every path starts with /tr064. */
    val outside: Boolean = false,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {

    private var info: BoxInfo? = null
    private var challenge: Map<String, String>? = null
    private var count = 0
    private var user = login.user
    private val random = SecureRandom()

    private data class Reply(val code: Int, val body: String, val auth: String?)

    private val prefix = if (outside) "/tr064" else ""

    private fun url(path: String) = if (outside) URL("https://${login.remote}$path") else URL("http://${login.host}:${login.port}$path")

    private fun send(path: String, body: String?, headers: Map<String, String>, timeout: Int): Reply {
        val c = open(url(path))
        try {
            c.connectTimeout = if (outside) 7_000 else 4_000
            c.readTimeout = timeout
            c.instanceFollowRedirects = false
            c.useCaches = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val text = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            // Read to the end and not disconnected: the next command can use the same connection, which matters over https.
            return Reply(code, text, c.getHeaderField("WWW-Authenticate"))
        } catch (e: IOException) {
            c.disconnect()
            throw Unreachable(e)
        }
    }

    /** What the box is and what it can do. Needs no login. */
    @Synchronized
    fun info(): BoxInfo = info ?: run {
        // At home the box hands this out freely; from the internet it wants the login here already.
        val r = if (outside) authed("$prefix/tr64desc.xml", null, emptyMap(), 10_000) else send("$prefix/tr64desc.xml", null, emptyMap(), 6_000)
        if (r.code != 200) throw BoxError(r.code, "tr64desc")
        val d = runCatching { Soap.describe(r.body) }.getOrNull() ?: throw BoxError(0, "tr64desc")
        d.also { info = it }
    }

    fun service(name: String): Service? = info().find(name)

    /** The name that really signs in, also when the user left it empty. */
    val userName: String get() = user

    /** Sends with the login, answering the box's challenge once. */
    private fun authed(path: String, body: String?, head: Map<String, String>, timeout: Int): Reply {
        val method = if (body == null) "GET" else "POST"
        val r = send(path, body, head + authorization(method, path), timeout)
        if (r.code != 401) return r
        val ch = Digest.parse(r.auth) ?: throw LoginError(outside)
        if (user.isBlank()) user = offeredUser() ?: ""
        challenge = ch
        count = 0
        val again = send(path, body, head + authorization(method, path), timeout)
        if (again.code == 401) {
            challenge = null
            throw LoginError(outside)
        }
        return again
    }

    private fun authorization(method: String, path: String): Map<String, String> {
        val ch = challenge ?: return emptyMap()
        val cnonce = ByteArray(8).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        return mapOf("Authorization" to Digest.header(ch, user, login.password, method, path, cnonce, ++count))
    }

    @Synchronized
    fun call(service: Service, action: String, args: List<Pair<String, String>> = emptyList(), token: String? = null, timeout: Int = 10_000): Map<String, String> {
        val body = Soap.request(service.type, action, args, token)
        val head = mapOf("Content-Type" to "text/xml; charset=\"utf-8\"", "SOAPACTION" to "\"${service.type}#$action\"")
        val r = authed(prefix + service.control, body, head, timeout)
        if (r.code == 200) return Soap.values(r.body)
        val e = Soap.fault(r.body) ?: BoxError(r.code, "HTTP")
        if (e.code == 866) throw NeedsConfirm(service, action, args)
        throw e
    }

    fun call(service: String, action: String, vararg args: Pair<String, String>): Map<String, String> =
        call(service(service) ?: throw BoxError(401, "no $service"), action, args.toList())

    /** Boxes set to "password only" still have one user inside; the box tells its name without a login. */
    private fun offeredUser(): String? = runCatching {
        val s = Service("urn:dslforum-org:service:LANConfigSecurity:1", "/upnp/control/lanconfigsecurity")
        val body = Soap.request(s.type, "X_AVM-DE_GetUserList", emptyList())
        val r = send(prefix + s.control, body, mapOf("Content-Type" to "text/xml; charset=\"utf-8\"", "SOAPACTION" to "\"${s.type}#X_AVM-DE_GetUserList\""), 6_000)
        if (r.code == 200) Soap.values(r.body)["NewX_AVM-DE_UserList"]?.let { Soap.defaultUser(it) } else null
    }.getOrNull()

    // ---- What the app needs ----

    fun firmware(): Firmware {
        val v = call("DeviceInfo:1", "GetInfo")
        val u = runCatching { call("UserInterface:1", "GetInfo") }.getOrNull()
        val new = u?.takeIf { it["NewUpgradeAvailable"] == "1" }?.let { it["NewX_AVM-DE_Version"].orEmpty() }
        return Firmware(v["NewModelName"] ?: info().model, v["NewSoftwareVersion"].orEmpty(), v["NewUpTime"]?.toLongOrNull() ?: 0, new)
    }

    /** Makes the box itself ask its maker for a new version. The answer comes later in [osUpdate]. */
    fun lookForOs() { call("UserInterface:1", "X_AVM-DE_CheckUpdate") }

    /** The new version, or null, and the box's own word for how the search stands. */
    fun osUpdate(): Pair<String?, String> {
        val u = call("UserInterface:1", "GetInfo")
        return u["NewX_AVM-DE_Version"].orEmpty().takeIf { u["NewUpgradeAvailable"] == "1" } to u["NewX_AVM-DE_UpdateState"].orEmpty()
    }

    /** The box did not hand out its list file, so the devices are asked one by one. */
    var slowList = false
        private set

    /** Proves the login and the rights without loading everything. */
    fun prove() { call("Hosts:1", "X_AVM-DE_GetHostListPath") }

    /** [known] = the last full list from home: names and details that the single answers leave out. */
    fun hosts(known: List<Host> = emptyList()): List<Host> {
        if (!slowList) {
            val path = call("Hosts:1", "X_AVM-DE_GetHostListPath")["NewX_AVM-DE_HostListPath"]
                ?.takeIf { it.startsWith("/") } ?: throw BoxError(0, "host list")
            val codes = ArrayList<Int>()
            for (p in listOf(path, prefix + path).distinct()) {
                val r = send(p, null, emptyMap(), 12_000)
                codes += r.code
                if (r.code == 200) runCatching { HostList.parse(r.body) }.getOrNull()?.let { return it }
            }
            DebugLog.log("host list file: $codes ${path.substringBefore('?')}, asking one by one")
            slowList = true
        }
        return hostsOneByOne(known)
    }

    private fun hostsOneByOne(known: List<Host>): List<Host> {
        val n = call("Hosts:1", "GetHostNumberOfEntries")["NewHostNumberOfEntries"]?.toIntOrNull() ?: 0
        val byMac = known.filter { it.mac.isNotEmpty() }.associateBy { it.mac }
        val out = ArrayList<Host>()
        for (i in 0 until n.coerceAtMost(500)) {
            val v = try { call("Hosts:1", "GetGenericHostEntry", "NewIndex" to "$i") } catch (e: BoxError) { continue }
            val mac = HostList.cleanMac(v["NewMACAddress"]) ?: continue
            val k = byMac[mac]
            val ip = v["NewIPAddress"].orEmpty()
            var h = Host(
                mac, ip, k?.name ?: v["NewHostName"]?.ifBlank { null } ?: ip.ifBlank { mac }, v["NewActive"] == "1", v["NewInterfaceType"].orEmpty(),
                0, k?.guest ?: false, false, k?.blocked ?: false, k?.fixed ?: false, k?.thisPhone ?: false,
            )
            // Asked for every connected one: it may have been paused somewhere else meanwhile.
            if ((h.blocked || h.active) && ip.isNotEmpty() && !h.fixed) access(ip)?.let { (paused, denied) -> h = h.copy(blocked = paused, denied = denied) }
            out += h
        }
        return out
    }

    /** Paused by hand, and kept offline for another reason. */
    private fun access(ip: String): Pair<Boolean, Boolean>? =
        runCatching { call("X_AVM-DE_HostFilter:1", "GetWANAccessByIP", "NewIPv4Address" to ip) }.getOrNull()
            ?.let { v -> (v["NewDisallow"] == "1").let { it to (!it && v["NewWANAccess"] == "denied") } }

    /** The address a device has now, or null when the box does not know it. */
    fun ipOf(mac: String): String? = try {
        call("Hosts:1", "GetSpecificHostEntry", "NewMACAddress" to mac)["NewIPAddress"]?.ifBlank { null }
    } catch (e: BoxError) { null }

    /** May this login be used from the internet? null when the box does not say. */
    fun mayFromInternet(): Boolean? = runCatching { call("X_AVM-DE_AppSetup:1", "GetConfig")["NewInternetRights"] }.getOrNull()?.let { it == "1" }

    /** The address under which the box itself is reached from the internet, or null when that is off. */
    fun myFritz(): String? {
        val v = call("X_AVM-DE_MyFritz:1", "GetInfo")
        if (v["NewEnabled"] != "1") return null
        return Text.outside("${v["NewDynDNSName"].orEmpty()}:${v["NewPort"].orEmpty()}")
    }

    fun isActive(mac: String): Boolean = call("Hosts:1", "GetSpecificHostEntry", "NewMACAddress" to mac)["NewActive"] == "1"

    fun wake(mac: String) { call("Hosts:1", "X_AVM-DE_WakeOnLANByMACAddress", "NewMACAddress" to mac) }

    /** PPP (DSL with login) or IP (cable, fibre, another router): the box says which one it uses. */
    private fun wan(): Service {
        val d = runCatching { call("Layer3Forwarding:1", "GetDefaultConnectionService")["NewDefaultConnectionService"] }.getOrNull().orEmpty()
        val ppp = service("WANPPPConnection:1")
        val ip = service("WANIPConnection:1")
        return (if (d.contains("IPConnection")) ip ?: ppp else ppp ?: ip) ?: throw BoxError(401, "no WAN service")
    }

    fun line(): Line {
        var v = call(wan(), "GetInfo")
        if (v["NewConnectionStatus"] != "Connected") {
            // The box may use the other kind of connection than the one it names.
            for (n in listOf("WANIPConnection:1", "WANPPPConnection:1")) {
                val o = service(n)?.let { runCatching { call(it, "GetInfo") }.getOrNull() } ?: continue
                if (o["NewConnectionStatus"] == "Connected") { v = o; break }
            }
        }
        val p = runCatching { call("WANCommonInterfaceConfig:1", "GetCommonLinkProperties") }.getOrNull().orEmpty()
        val state = v["NewConnectionStatus"].orEmpty()
        return Line(
            connected = state == "Connected", state = state,
            uptime = v["NewUptime"]?.toLongOrNull() ?: 0,
            ip = v["NewExternalIPAddress"].orEmpty().takeIf { it != "0.0.0.0" }.orEmpty(),
            downBps = p["NewLayer1DownstreamMaxBitRate"]?.toLongOrNull() ?: 0,
            upBps = p["NewLayer1UpstreamMaxBitRate"]?.toLongOrNull() ?: 0,
            portOnly = p["NewWANAccessType"] == "Ethernet",
        )
    }

    /** What the box measured on each of its lines (names for the log), newest value first, one every five seconds. */
    fun traffic(): Pair<Traffic, String> {
        fun group(i: Int) = call("WANCommonInterfaceConfig:1", "X_AVM-DE_GetOnlineMonitor", "NewSyncGroupIndex" to "$i")
        val first = group(0)
        val n = (first["NewTotalNumberSyncGroups"]?.toIntOrNull() ?: 1).coerceIn(1, 4)
        val all = listOf(first) + (1 until n).mapNotNull { i -> try { group(i) } catch (e: BoxError) { null } }
        val parsed = all.map { Traffic.parse(it) }
        val names = all.zip(parsed).joinToString(", ") { (v, t) -> "${v["NewSyncGroupName"]}/${v["NewSyncGroupMode"]} ${t.downNow}/${t.upNow}" }
        return Traffic.sum(parsed) to names
    }

    /** The event log that the box keeps by itself. A command, not a file, so it works from outside too. */
    fun eventLog(): String = call("DeviceInfo:1", "GetDeviceLog")["NewDeviceLog"].orEmpty()

    /** Bytes received and sent so far. */
    fun counters(): Pair<Long, Long> {
        fun one(n: String) = call("WANCommonInterfaceConfig:1", "GetTotalBytes$n")["NewTotalBytes$n"]?.toLongOrNull() ?: 0
        return one("Received") to one("Sent")
    }

    /** null when this box has no guest Wi-Fi. */
    fun guest(): Guest? {
        val all = (2..5).mapNotNull { service("WLANConfiguration:$it") }
        var found: Pair<Service, Map<String, String>>? = null
        for (s in all) {
            val x = try { call(s, "X_AVM-DE_GetWLANExtInfo") } catch (e: BoxError) { continue }
            if (x["NewX_AVM-DE_APType"] == "guest") { found = s to x; break }
        }
        val (s, ext) = found ?: return null
        val i = call(s, "GetInfo")
        val open = i["NewBeaconType"].orEmpty().let { it == "None" || it == "Basic" || it.startsWith("OWE") }
        val key = if (open) "" else runCatching { call(s, "GetSecurityKeys")["NewKeyPassphrase"] }.getOrNull().orEmpty()
        return Guest(s.type.substringAfter(":service:"), i["NewEnable"] == "1", i["NewSSID"].orEmpty(), key, open, ext["NewX_AVM-DE_TimeoutActive"] == "1",
            radioOff = i["NewEnable"] == "1" && i["NewStatus"] == "Disabled")
    }

    fun setGuest(service: String, on: Boolean) {
        // Never touch a home network by mistake, even if the box's numbering changed after an update.
        val s = service(service) ?: throw BoxError(401, "no $service")
        if (call(s, "X_AVM-DE_GetWLANExtInfo")["NewX_AVM-DE_APType"] != "guest") throw BoxError(0, "not the guest network")
        call(s, "SetEnable", listOf("NewEnable" to if (on) "1" else "0"), timeout = 25_000)
    }

    fun setPaused(ip: String, paused: Boolean) {
        call("X_AVM-DE_HostFilter:1", "DisallowWANAccessByIP", "NewIPv4Address" to ip, "NewDisallow" to if (paused) "1" else "0")
    }

    fun reboot() = cutOff { call("DeviceConfig:1", "Reboot") }

    /** Hangs up; the box dials in again by itself and usually gets a new address. */
    fun reconnect() = cutOff { call(wan(), "ForceTermination") }

    /** These two cut the connection themselves, so a missing answer after sending is not a failure. */
    private fun cutOff(f: () -> Unit) {
        info()
        call("DeviceInfo:1", "GetInfo") // proves that the box and the login are fine before the real command
        try {
            f()
        } catch (e: Unreachable) {
            if (generateSequence<Throwable>(e) { it.cause }.any { it is java.net.ConnectException }) throw e
        } catch (e: BoxError) {
            if (e.code != 707) throw e // 707 = already disconnecting
        }
    }

    // ---- Confirmation at the box (second factor) ----

    data class Confirm(val token: String, val state: String, val methods: String)

    fun startConfirm(): Confirm {
        val v = call("X_AVM-DE_Auth:1", "SetConfig", "NewAction" to "start")
        return Confirm(v["NewToken"].orEmpty(), v["NewState"].orEmpty(), v["NewMethods"].orEmpty())
    }

    fun confirmState(token: String): String =
        call(service("X_AVM-DE_Auth:1") ?: throw BoxError(401, "auth"), "GetState", token = token)["NewState"].orEmpty()

    fun stopConfirm(token: String) {
        runCatching { call(service("X_AVM-DE_Auth:1")!!, "SetConfig", listOf("NewAction" to "stop"), token) }
    }

    fun retry(n: NeedsConfirm, token: String) { call(n.service, n.action, n.args, token) }
}
