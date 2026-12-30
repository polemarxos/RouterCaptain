package com.polemarxos.routercaptain

import com.polemarxos.routercaptain.core.*
import com.polemarxos.routercaptain.net.*
import org.junit.Assert.*
import org.junit.Test

class BoxTests {
    private val fake = FakeBox()
    private fun box(user: String = fake.user, pass: String = fake.password) = Box(Login("127.0.0.1", user, pass, port = fake.port))

    @Test fun digestMatchesRfc2617() {
        val c = Digest.parse("Digest realm=\"testrealm@host.com\", qop=\"auth,auth-int\", nonce=\"dcd98b7102dd2f0e8b11d0f600bfb0c093\", opaque=\"5ccc069c403ebaf9f0171e9517f40e41\"")!!
        assertTrue("6629fae49393a05397450978507c4ef1" in Digest.header(c, "Mufasa", "Circle Of Life", "GET", "/dir/index.html", "0a4f113b"))
        assertNull(Digest.parse("Basic realm=\"x\""))
    }

    @Test fun loginRightWrongAndPasswordOnly() {
        assertEquals("FRITZ!Box 7590", box().firmware().model)
        assertThrows(LoginError::class.java) { box(pass = "no").firmware() }
        assertThrows(LoginError::class.java) { box(user = "nobody").firmware() }
        assertEquals("154.08.20", box(user = "").firmware().version) // the box names its own user
    }

    @Test fun hostList() {
        val h = box().hosts()
        assertEquals(5, h.size) // the one with neither a MAC nor VPN is dropped
        assertEquals("Office PC", h[0].name); assertTrue(h[0].wired); assertFalse(h[0].active)
        assertEquals("tv-living & kitchen", h[1].name); assertEquals("02:00:5E:00:00:02", h[1].mac); assertTrue(h[1].canPause)
        assertFalse(h[2].canPause); assertFalse(h[3].canPause); assertTrue(h[4].vpn)
    }

    @Test fun wakeAndPause() {
        val b = box()
        b.wake("02:00:5E:00:00:01"); assertEquals(listOf("02:00:5E:00:00:01"), fake.woken)
        assertFalse(b.isActive("02:00:5E:00:00:01")); fake.awake += "02:00:5E:00:00:01"; assertTrue(b.isActive("02:00:5E:00:00:01"))
        b.setPaused("192.168.178.40", true); assertTrue(b.hosts()[1].blocked)
        b.setPaused("192.168.178.40", false); assertFalse(b.hosts()[1].blocked)
    }

    @Test fun lineAndTraffic() {
        val l = box().line()
        assertTrue(l.connected); assertEquals("203.0.113.7", l.ip); assertEquals(300_000_000, l.downBps)
        assertTrue(l.portOnly)
        assertEquals(300, box().traffic().first.downNow); assertEquals(listOf(30L, 20L, 10L), box().traffic().first.up)
        fake.lines = 2 // a second line counts too
        assertEquals(listOf(307L, 200L, 101L), box().traffic().first.down); assertTrue("sync_lte" in box().traffic().second)
        assertEquals(4_000_000_000L to 77L, box().counters())
        fake.pppUp = false // the named connection is down, the other kind is in use
        assertTrue(box().line().connected); assertEquals("203.0.113.7", box().line().ip)
        assertEquals(1000L, Traffic.rate(5_000, 10_000, 5_000)); assertEquals(1000L, Traffic.rate(4_294_967_000, 4_704, 5_000))
        assertNull(Traffic.rate(4_000_000_000, 5, 100)); assertNull(Traffic.rate(4_000_000, 0, 1_000))
        assertEquals("1,5 MB/s", Text.bytes(1_500_000, true)); assertEquals("12 kB/s", Text.bytes(12_345))
    }

    @Test fun guestOnlyEverTouchesTheGuestNetwork() {
        val b = box()
        val g = b.guest()!!
        assertEquals("WLANConfiguration:3", g.service); assertFalse(g.on); assertEquals("pass:word;1", g.password)
        b.setGuest(g.service, true); assertTrue(fake.guestOn); assertTrue(fake.homeOn)
        assertThrows(BoxError::class.java) { b.setGuest("WLANConfiguration:1", false) }
        assertThrows(BoxError::class.java) { b.setGuest("WLANConfiguration:2", false) }
        assertTrue(fake.homeOn)
        fake.guestIndex = 9; assertNull(b.guest())
    }

    @Test fun rebootWithoutAnAnswerIsNotAFailure() {
        fake.dropReboot = true
        box().reboot(); box().reconnect()
        assertTrue("DeviceConfig:1#Reboot" in fake.log)
        assertThrows(LoginError::class.java) { box(pass = "no").reboot() }
        val dead = FakeBox().run { port.also { server.stop() } }
        assertThrows(Unreachable::class.java) { Box(Login("127.0.0.1", "a", "b", port = dead)).reboot() }
    }

    @Test fun confirmationAtTheBox() {
        fake.confirmFor = "Reboot"
        val b = box()
        val need = assertThrows(NeedsConfirm::class.java) { b.reboot() }
        assertFalse("DeviceConfig:1#Reboot" in fake.log.dropLast(1))
        val c = b.startConfirm()
        assertEquals("waitingforauth", b.confirmState(c.token)); assertEquals("button,dtmf;*11234", c.methods)
        fake.confirmed = true
        assertEquals("authenticated", b.confirmState(c.token))
        b.retry(need, c.token)
    }

    // ---- From the internet ----

    private fun outside(tls: String = "box", udn: String = "uuid:box-1") = FakeBox(udn = udn, tls = tls)
    private fun login(f: FakeBox, pins: Set<String>, pass: String = f.password) = Login("", f.user, pass, "uuid:box-1", remote = "localhost:${f.port}", pins = pins)
    private fun key(f: FakeBox) = Tls.read("127.0.0.1", f.port, javax.net.SocketFactory.getDefault())!!

    @Test fun outsideWorksWithTheKeySeenAtHome() {
        val f = outside()
        val pin = key(f)
        assertEquals(64, pin.length); assertEquals(0, f.requests) // looking at the certificate sends nothing
        val b = Route.outsideBox(login(f, setOf(pin)))
        assertTrue(b.outside)
        // No list file from outside: one by one, with the names and marks known from home.
        val home = box().hosts().map { if (it.mac.endsWith("02")) it.copy(blocked = true) else it }
        val h = b.hosts(home)
        assertTrue(b.slowList); assertEquals(listOf("Office PC", "tv-living & kitchen", "new-one"), h.map { it.name })
        assertTrue(h[0].active); assertFalse(h[1].blocked)
        f.paused += "192.168.178.40"; assertTrue(b.hosts(home)[1].blocked)
        assertEquals(1, f.log.count { it.endsWith("GetHostListPath") }) // the missing file is not tried again
        assertEquals("192.168.178.40", b.ipOf("02:00:5E:00:00:02"))
        b.wake("02:00:5E:00:00:01"); assertEquals(1, f.woken.size)
        b.setGuest(b.guest()!!.service, true); assertTrue(f.guestOn)
        assertTrue(b.line().connected)
    }

    @Test fun outsideRefusesUnknownCertificates() {
        val f = outside()
        assertThrows(Untrusted::class.java) { Route.outsideBox(login(f, emptySet())) }
        assertThrows(Untrusted::class.java) { Route.outsideBox(login(f, setOf(key(outside("other"))))) }
        assertEquals(0, f.requests) // not even one request reached it
    }

    @Test fun outsideRefusesAnotherBoxAndWrongLogin() {
        assertThrows(Untrusted::class.java) { Route.outsideBox(login(outside("other"), setOf(key(outside())))) }
        val f = outside()
        val e = assertThrows(LoginError::class.java) { Route.outsideBox(login(f, setOf(key(f)), "no")) }
        assertTrue(e.outside)
        val gone = f.port.also { f.server.stop() }
        assertFalse(assertThrows(Unreachable::class.java) { Route.outsideBox(login(f, setOf("x")).copy(remote = "localhost:$gone")) } is Untrusted)
    }

    @Test fun stepsTellWhereItStops() {
        val f = outside()
        val good = login(f, setOf(key(f)))
        assertEquals(Route.Step.DONE, Route.walk(good).first)
        assertEquals(Route.Step.LOGIN, Route.walk(good.copy(password = "no")).first)
        assertEquals(Route.Step.LOGIN, Route.walk(good.copy(user = "")).first) // no endless loop without a name
        assertEquals(Route.Step.CERTIFICATE, Route.walk(good.copy(pins = emptySet())).first)
        assertEquals(Route.Step.NAME, Route.walk(good.copy(remote = "nothing.invalid:443")).first)
        f.server.stop()
        assertEquals(Route.Step.PORT, Route.walk(good).first)
        val b = box(user = ""); b.firmware(); assertEquals(fake.user, b.userName)
        assertEquals(false, b.mayFromInternet())
    }

    @Test fun logHidesTheAddress() {
        assertEquals("connect *.myfritz.net/*.*.*.* via 192.168.178.1 *:* 1.1.0", com.polemarxos.routercaptain.data.DebugLog.clean("connect abC12.myfritz.net/203.0.113.7 via 192.168.178.1 2001:db8:1::7 1.1.0"))
    }

    private fun at(s: String) = java.text.SimpleDateFormat("dd.MM.yy HH:mm:ss").parse(s)!!.time

    @Test fun outagesFromTheEventLog() {
        fake.eventLog = """
            28.12.26 20:00:00 Internet connection cleared.
            27.12.26 09:00:40 Internet connection established successfully. IP address: 203.0.113.9, DNS server: 1.1.1.1 and 8.8.8.8, Gateway: 203.0.113.1
            27.12.26 09:00:05 PPPoE error: Timeout.
            27.12.26 09:00:00 Internet connection cleared.
            26.12.26 12:00:10 WireGuard connection "x" was cleared.
            26.12.26 12:00:05 Internet connection IPv6 was cleared, prefix no longer valid.
            26.12.26 12:00:00 Internet (telephony) connection cleared.
            25.12.26 03:10:00 Internet connection established successfully. IP address: 203.0.113.8
            25.12.26 03:09:50 DSL is available (DSL synchronization exists with 300000/30000 kbit/s).
            25.12.26 03:00:02 Internet connection cleared.
            25.12.26 03:00:00 DSL is not responding (no DSL synchronization). [2 messages since 25.12.26 02:59:00]
            24.12.26 08:00:30 DSL is available (DSL synchronization exists).
            24.12.26 08:00:00 DSL is not responding (no DSL synchronization).
            01.01.70 01:00:20 Internet connection cleared.
        """.trimIndent()
        val r = Outages.read(box().eventLog())
        assertEquals(listOf(
            Outage(at("24.12.26 08:00:00"), at("24.12.26 08:00:30"), Cause.LINE),
            Outage(at("25.12.26 03:00:00"), at("25.12.26 03:10:00"), Cause.LINE),
            Outage(at("27.12.26 09:00:00"), at("27.12.26 09:00:40"), Cause.PROVIDER),
            Outage(at("28.12.26 20:00:00"), 0, Cause.UNKNOWN),
        ), r.outages)
        assertEquals(13, r.events)
        assertEquals(Cause.OWN, Outages.read(fake.eventLog, listOf(at("27.12.26 08:59:50"))).outages[2].cause)
        val s = Outages.sum(r.outages, at("25.12.26 00:00:00")); assertEquals(3, s.count); assertEquals(640, s.seconds); assertEquals(600, s.longest)
        // German, and the XML form
        val de = Outages.read("08.11.23 09:52:24 Internetverbindung wurde erfolgreich hergestellt. IP-Adresse: 1.2.3.4\n08.11.23 09:50:24 Internetverbindung wurde getrennt.\n08.11.23 09:50:20 DSL antwortet nicht (Keine DSL-Synchronisierung).")
        assertEquals(124, de.outages.single().seconds); assertEquals(Cause.LINE, de.outages.single().cause)
        val x = Outages.read("<DeviceLog><Event><id>22</id><group>net</group><date>15.02.24</date><time>10:46:17</time><msg>Internet connection established successfully.</msg></Event><Event><id>23</id><group>net</group><date>15.02.24</date><time>10:46:07</time><msg>Internet connection cleared.</msg></Event></DeviceLog>")
        assertEquals(10, x.outages.single().seconds)
        // Same second: the order of the log decides
        assertEquals(1, Outages.read("08.11.23 09:50:24 Internet connection established successfully.\n08.11.23 09:50:24 Internet connection cleared.").outages.size)
        assertEquals(0, Outages.read("").events)
        assertEquals(1, Outages.read("08.11.23 09:50:24 Internet xyz abc.").sample.size)
    }

    @Test fun commandForTheServer() {
        val c = Text.watchCommand("abc.myfritz.net:49317", "rc-0a", "my-home-1", true, "QUJD")
        assertTrue(c.contains(" && echo QUJD | sudo python3 rcw.py install --address abc.myfritz.net:49317 --topic rc-0a --project my-home-1 --lang el --key - && ")); assertTrue(c.startsWith(" "))
    }

    @Test fun outagesAreKeptAndCorrected() {
        val old = listOf(Outage(100, 200, Cause.LINE), Outage(5_000, 0, Cause.UNKNOWN), Outage(7_000, 7_100, Cause.UNKNOWN))
        val new = LogReading(listOf(Outage(5_000, 5_500, Cause.LINE)), 4_000, 9_000, 10, 4)
        assertEquals(listOf(Outage(100, 200, Cause.LINE), Outage(5_000, 5_500, Cause.LINE)), Outages.merge(old, new))
        assertEquals(old, Outages.merge(old, new.copy(events = 0)))
    }

    @Test fun magicPacket() {
        listOf("aa:bb:cc:dd:ee:0f", "AA-BB-CC-DD-EE-0F", "aabb.ccdd.ee0f", " AABBCCDDEE0F ").forEach { assertEquals("AA:BB:CC:DD:EE:0F", Wol.parseMac(it)) }
        listOf("", "AA:BB:CC:DD:EE", "GG:BB:CC:DD:EE:FF", "00:00:00:00:00:00", "AABBCCDDEE0F1").forEach { assertNull(it, Wol.parseMac(it)) }
        val p = Wol.packet("AA:BB:CC:DD:EE:0F")
        assertEquals(102, p.size); assertTrue(p.take(6).all { it == (-1).toByte() })
        assertTrue((0 until 16).all { p.copyOfRange(6 + it * 6, 12 + it * 6).contentEquals(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0x0F)) })
        assertEquals("192.168.1.255", Wol.broadcast("192.168.1.90", 24)); assertEquals("10.0.3.255", Wol.broadcast("10.0.1.7", 22)); assertNull(Wol.broadcast("x", 24))
    }

    @Test fun aDeviceIsOnWhenItAnswersOrRefuses() {
        assertTrue(Local.answers(fake.port, "127.0.0.1", null))
        val closed = java.net.ServerSocket(0).run { localPort.also { close() } }
        assertTrue(Local.answers(closed, "127.0.0.1", javax.net.SocketFactory.getDefault()))
    }

    @Test fun internetAddress() {
        listOf("abc.myfritz.net:49317", " https://ABC.myfritz.net:49317/# ", "abc.myfritz.net:49317/#/home").forEach { assertEquals("abc.myfritz.net:49317", Text.outside(it)) }
        assertEquals("home.example.org:443", Text.outside("home.example.org"))
        listOf("", "http://abc.myfritz.net:49317", "abc.myfritz.net:x", "abc.myfritz.net:0", "abc.myfritz.net:70000", "192.168.178.1:443", "fritz.box", "localhost", "a b.net", "user@evil.net", "-a.net", "8.8.8.8").forEach { assertNull(it, Text.outside(it)) }
        assertEquals("abc123.myfritz.net:49317", box().myFritz())
        fake.myFritz = false; assertNull(box().myFritz())
    }

    @Test fun missingServiceAndBadXml() {
        assertThrows(BoxError::class.java) { box().call("Nothing:1", "GetInfo") }
        assertThrows(Exception::class.java) { Soap.parse("<!DOCTYPE x [<!ENTITY a SYSTEM \"file:///etc/passwd\">]><x>&a;</x>") }
        assertNull(Soap.fault("not xml"))
        assertEquals("a&lt;b&gt;&amp;&quot;", Soap.escape("a<b>&\""))
    }

    @Test fun onlyHomeAddresses() {
        listOf("fritz.box", "192.168.178.1", "10.0.0.1", "172.31.0.1", "169.254.1.1").forEach { assertTrue(it, Text.isHome(it)) }
        listOf("example.com", "8.8.8.8", "172.32.0.1", "192.169.1.1", "fritz.box.evil.com", "1.2.3", "", "192.168.1.1.evil.com", "192.168.1.300").forEach { assertFalse(it, Text.isHome(it)) }
        assertTrue(Text.sameNet("192.168.178.1", "192.168.178.77", 24)); assertFalse(Text.sameNet("192.168.1.1", "192.168.2.1", 24))
    }

    @Test fun texts() {
        assertEquals("300 Mbit/s", Text.bits(300_000_000)); assertEquals("1,2 Gbit/s", Text.bits(1_200_000_000, true)); assertEquals("12.3 Mbit/s", Text.bits(12_345_678)); assertEquals("0 kbit/s", Text.bits(0))
        assertEquals("WIFI:T:WPA;S:Cafe\\; Guests;P:pass\\:word\\;1;;", Text.wifiQr("Cafe; Guests", "pass:word;1"))
        assertEquals("WIFI:T:nopass;S:Open;;", Text.wifiQr("Open", ""))
        assertNull(HostList.cleanMac("00:00:00:00:00:00")); assertEquals("AA:BB:CC:DD:EE:FF", HostList.cleanMac("aa-bb-cc-dd-ee-ff"))
    }

    @Test fun newFritzOs() {
        val b = box()
        assertEquals(null to "Stopped", b.osUpdate())
        b.lookForOs(); assertEquals(null to "NoUpdate", b.osUpdate())
        fake.newOs = "154.08.21"; assertEquals("154.08.21" to "UpdateAvailable", b.osUpdate()); assertEquals("154.08.21", b.firmware().update)
        assertEquals("8.21", Text.osVersion("154.08.21")); assertEquals("8.21", Text.osVersion("8.21")); assertEquals("", Text.osVersion("")); assertEquals("10.02", Text.osVersion("154.10.02"))
        assertEquals(OsCheck.FOUND, OsCheck.verdict(true, "Stopped", 1)); assertNull(OsCheck.verdict(false, "NoUpdate", 1)); assertEquals(OsCheck.NEWEST, OsCheck.verdict(false, "NoUpdate", 2))
        assertNull(OsCheck.verdict(false, "Started", 9)); assertEquals(OsCheck.FAILED, OsCheck.verdict(false, "Error", 2)); assertNull(OsCheck.verdict(false, "", 9))
    }

    @Test fun newVersions() {
        val u = com.polemarxos.routercaptain.update.Updater
        for ((r, l) in listOf("1.5.1" to "1.5.0", "1.10.0" to "1.9.9", "v2.0" to "1.9")) { assertTrue(u.isNewer(r, l)); assertTrue(!u.isNewer(l, r)) }
        assertTrue(!u.isNewer("1.5.0", "1.5.0"))
        assertTrue(u.autoCheckDue(0, 50_000_000)); assertTrue(!u.autoCheckDue(10, 20)); assertTrue(u.autoCheckDue(20, 10))
    }
}
