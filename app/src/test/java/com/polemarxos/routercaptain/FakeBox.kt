package com.polemarxos.routercaptain

import com.polemarxos.routercaptain.core.Digest

/** Behaves like a FRITZ!Box: checks the digest login for real, keeps state, asks for a button press if told to. */
class FakeBox(val user: String = "captain", val password: String = "κωδικός 1\"&", val udn: String = "uuid:box-1", val tls: String? = null) {
    val server by lazy { MiniHttp(tls) { handle(it) } }
    val port get() = server.port
    val log = ArrayList<String>()
    val woken = ArrayList<String>()
    val awake = HashSet<String>()
    val paused = HashSet<String>()
    var guestOn = false
    var requests = 0
    var lines = 1
    var newOs = ""
    var looked = false
    var eventLog = ""
    var pppUp = true
    var myFritz = true
    var homeOn = true
    var confirmFor: String? = null
    var confirmed = false
    var dropReboot = false
    var guestIndex = 3
    private val nonce = "ABC123"

    private val names = listOf(
        "DeviceInfo:1" to "deviceinfo", "UserInterface:1" to "userif", "Hosts:1" to "hosts", "LANConfigSecurity:1" to "lanconfigsecurity",
        "Layer3Forwarding:1" to "layer3forwarding", "WANPPPConnection:1" to "wanpppconn1", "WANIPConnection:1" to "wanipconnection1",
        "WANCommonInterfaceConfig:1" to "wancommonifconfig1", "WLANConfiguration:1" to "wlanconfig1", "WLANConfiguration:2" to "wlanconfig2",
        "WLANConfiguration:3" to "wlanconfig3", "X_AVM-DE_HostFilter:1" to "x_hostfilter", "DeviceConfig:1" to "deviceconfig", "X_AVM-DE_Auth:1" to "x_auth", "X_AVM-DE_MyFritz:1" to "x_myfritz", "X_AVM-DE_AppSetup:1" to "x_appsetup",
    )

    private fun reply(x: Exchange, code: Int, body: String) = x.reply(code, body)

    private fun fault(x: Exchange, code: Int, text: String) = reply(x, 500,
        """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail><UPnPError xmlns="urn:dslforum-org:control-1-0"><errorCode>$code</errorCode><errorDescription>$text</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>""")

    private fun authorized(x: Exchange): Boolean {
        val h = x.header("Authorization") ?: return false
        val p = Digest.parse(h) ?: return false
        if (p["username"] != user || p["nonce"] != nonce) return false
        val ha1 = Digest.md5("$user:F!Box SOAP-Auth:$password")
        val ha2 = Digest.md5("${x.method}:${x.uri}")
        return p["response"] == Digest.md5("$ha1:$nonce:${p["nc"]}:${p["cnonce"]}:auth:$ha2")
    }

    @Synchronized
    private fun handle(x: Exchange) {
        requests++
        // From the internet the box answers only under /tr064.
        if (tls != null && !x.uri.path.startsWith("/tr064/") && x.uri.path != "/devicehostlist.lua") return reply(x, 404, "")
        val path = if (tls != null) x.uri.path.removePrefix("/tr064") else x.uri.path
        val body = x.body
        // A real box wants the login for this file too when asked from the internet.
        if (path == "/tr64desc.xml" && tls != null && !authorized(x)) {
            x.extra.add("WWW-Authenticate: Digest realm=\"F!Box SOAP-Auth\",nonce=\"$nonce\",algorithm=MD5,qop=\"auth\"")
            return reply(x, 401, "")
        }
        if (path == "/tr64desc.xml") return reply(x, 200, """<?xml version="1.0"?><root xmlns="urn:dslforum-org:device-1-0"><device><friendlyName>FRITZ!Box 7590</friendlyName><modelName>FRITZ!Box 7590</modelName><UDN>$udn</UDN><serviceList>""" +
            names.joinToString("") { (n, u) -> "<service><serviceType>urn:dslforum-org:service:$n</serviceType><serviceId>x</serviceId><controlURL>/upnp/control/$u</controlURL></service>" } + "</serviceList></device></root>")
        // Seen on a real box: the list file is 404 from the internet.
        if (path == "/devicehostlist.lua" && tls != null) return reply(x, 404, "")
        if (path == "/devicehostlist.lua") return reply(x, 200, HOSTS.replace("@PAUSED@", if ("192.168.178.40" in paused) "1" else "0"))
        val name = names.firstOrNull { "/upnp/control/${it.second}" == path }?.first ?: return reply(x, 404, "")
        val action = x.header("SOAPACTION")!!.trim('"').substringAfter('#')
        if ((action != "X_AVM-DE_GetUserList" || tls != null) && !authorized(x)) {
            x.extra.add("WWW-Authenticate: Digest realm=\"F!Box SOAP-Auth\",nonce=\"$nonce\",algorithm=MD5,qop=\"auth\"")
            return reply(x, 401, "")
        }
        log += "$name#$action"
        fun arg(n: String) = Regex("<$n>(.*?)</$n>").find(body)?.groupValues?.get(1).orEmpty()
        if (action == confirmFor && !(confirmed && "TOKEN-1" in body)) return fault(x, 866, "second factor authentication required")
        val guest = name == "WLANConfiguration:$guestIndex"
        val out: Map<String, String> = when (action) {
            "X_AVM-DE_GetUserList" -> mapOf("NewX_AVM-DE_UserList" to "&lt;List&gt;&lt;Username last_user=\"0\"&gt;other&lt;/Username&gt;&lt;Username last_user=\"1\"&gt;$user&lt;/Username&gt;&lt;/List&gt;")
            "GetInfo" -> when {
                name.startsWith("DeviceInfo") -> mapOf("NewModelName" to "FRITZ!Box 7590", "NewSoftwareVersion" to "154.08.20", "NewUpTime" to "1040000")
                name.startsWith("X_AVM-DE_MyFritz") -> mapOf("NewEnabled" to if (myFritz) "1" else "0", "NewDynDNSName" to "AbC123.myfritz.net", "NewPort" to "49317")
                name.startsWith("UserInterface") -> mapOf("NewUpgradeAvailable" to if (newOs.isEmpty() || !looked) "0" else "1", "NewX_AVM-DE_Version" to if (looked) newOs else "", "NewX_AVM-DE_UpdateState" to if (!looked) "Stopped" else if (newOs.isEmpty()) "NoUpdate" else "UpdateAvailable")
                name.startsWith("WLAN") -> mapOf("NewEnable" to if (if (guest) guestOn else homeOn) "1" else "0", "NewSSID" to if (guest) "Cafe; Guests" else "Home", "NewBeaconType" to "11iandWPA3")
                name.startsWith("WANPPP") && !pppUp -> mapOf("NewConnectionStatus" to "Disconnected", "NewUptime" to "0", "NewExternalIPAddress" to "0.0.0.0")
                else -> mapOf("NewConnectionStatus" to "Connected", "NewUptime" to "93784", "NewExternalIPAddress" to "203.0.113.7")
            }
            "X_AVM-DE_CheckUpdate" -> { looked = true; emptyMap() }
            "X_AVM-DE_GetHostListPath" -> mapOf("NewX_AVM-DE_HostListPath" to "/devicehostlist.lua?sid=1")
            "X_AVM-DE_WakeOnLANByMACAddress" -> { woken += arg("NewMACAddress"); emptyMap() }
            "GetHostNumberOfEntries" -> mapOf("NewHostNumberOfEntries" to "4")
            "GetGenericHostEntry" -> when (arg("NewIndex")) {
                "0" -> mapOf("NewIPAddress" to "192.168.178.20", "NewMACAddress" to "02:00:5E:00:00:01", "NewActive" to "1", "NewHostName" to "desktop-office", "NewInterfaceType" to "Ethernet")
                "1" -> mapOf("NewIPAddress" to "192.168.178.40", "NewMACAddress" to "02:00:5E:00:00:02", "NewActive" to "1", "NewHostName" to "tv", "NewInterfaceType" to "802.11")
                "2" -> return fault(x, 713, "SpecifiedArrayIndexInvalid")
                else -> mapOf("NewIPAddress" to "", "NewMACAddress" to "02:00:5E:00:00:09", "NewActive" to "0", "NewHostName" to "new-one", "NewInterfaceType" to "")
            }
            "GetWANAccessByIP" -> mapOf("NewWANAccess" to "granted", "NewDisallow" to if (arg("NewIPv4Address") in paused) "1" else "0")
            "GetSpecificHostEntry" -> mapOf("NewIPAddress" to "192.168.178.40", "NewActive" to if (arg("NewMACAddress") in awake) "1" else "0")
            "GetDefaultConnectionService" -> mapOf("NewDefaultConnectionService" to "1.WANPPPConnection.1")
            "GetCommonLinkProperties" -> mapOf("NewWANAccessType" to "Ethernet", "NewLayer1DownstreamMaxBitRate" to "300000000", "NewLayer1UpstreamMaxBitRate" to "30000000")
            "X_AVM-DE_GetOnlineMonitor" -> if (arg("NewSyncGroupIndex") == "1") mapOf("NewTotalNumberSyncGroups" to "$lines", "NewSyncGroupName" to "sync_lte", "Newds_current_bps" to "7,0,1", "Newus_current_bps" to "5,0,0") else mapOf("NewTotalNumberSyncGroups" to "$lines", "NewSyncGroupName" to "sync_dsl", "Newds_current_bps" to "300, 200,100", "Newus_current_bps" to "30,20,10", "Newmax_ds" to "37500000", "Newmax_us" to "3750000")
            "GetDeviceLog" -> mapOf("NewDeviceLog" to eventLog)
            "GetTotalBytesReceived" -> mapOf("NewTotalBytesReceived" to "4000000000")
            "GetTotalBytesSent" -> mapOf("NewTotalBytesSent" to "77")
            "X_AVM-DE_GetWLANExtInfo" -> mapOf("NewX_AVM-DE_APType" to if (guest) "guest" else "normal", "NewX_AVM-DE_TimeoutActive" to "0")
            "GetConfig" -> mapOf("NewInternetRights" to "0")
            "GetSecurityKeys" -> mapOf("NewKeyPassphrase" to "pass:word;1")
            "SetEnable" -> { if (guest) guestOn = arg("NewEnable") == "1" else homeOn = arg("NewEnable") == "1"; emptyMap() }
            "DisallowWANAccessByIP" -> { arg("NewIPv4Address").let { if (arg("NewDisallow") == "1") paused += it else paused -= it }; emptyMap() }
            "SetConfig" -> mapOf("NewToken" to "TOKEN-1", "NewState" to "waitingforauth", "NewMethods" to "button,dtmf;*11234")
            "GetState" -> mapOf("NewState" to if (confirmed && "TOKEN-1" in body) "authenticated" else "waitingforauth")
            "Reboot", "ForceTermination" -> { if (dropReboot) { x.close(); return }; emptyMap() }
            else -> return fault(x, 401, "Invalid Action")
        }
        reply(x, 200, """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:${action}Response xmlns:u="urn:dslforum-org:service:$name">""" +
            out.entries.joinToString("") { "<${it.key}>${it.value.replace(Regex("&(?!lt;|gt;)"), "&amp;")}</${it.key}>" } + "</u:${action}Response></s:Body></s:Envelope>")
    }

    companion object {
        private fun item(ip: String, mac: String, name: String, active: Int, link: String, speed: Int, more: String = "") =
            "<Item><Index>1</Index><IPAddress>$ip</IPAddress><MACAddress>$mac</MACAddress><Active>$active</Active><HostName>$name</HostName><InterfaceType>$link</InterfaceType><X_AVM-DE_Speed>$speed</X_AVM-DE_Speed>$more</Item>"
        val HOSTS = "<?xml version=\"1.0\"?><List>" +
            item("192.168.178.20", "02:00:5E:00:00:01", "desktop-office", 0, "Ethernet", 0, "<X_AVM-DE_FriendlyName>Office PC</X_AVM-DE_FriendlyName>") +
            item("192.168.178.40", "02:00:5e:00:00:02", "tv-living &amp; kitchen", 1, "802.11", 433, "<X_AVM-DE_Disallow>@PAUSED@</X_AVM-DE_Disallow>") +
            item("192.168.178.2", "02:00:5E:00:00:03", "fritz.repeater", 1, "802.11", 1200, "<X_AVM-DE_HostFilterEditHide>1</X_AVM-DE_HostFilterEditHide>") +
            item("192.168.178.50", "02:00:5E:00:00:04", "phone", 1, "802.11", 1200, "<X_AVM-DE_RequestClient>1</X_AVM-DE_RequestClient>") +
            item("192.168.178.201", "", "vpn-user", 0, "", 0, "<X_AVM-DE_VPN>1</X_AVM-DE_VPN>") +
            item("192.168.178.9", "", "broken", 0, "", 0) + "</List>"
    }
}
