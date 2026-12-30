package com.polemarxos.routercaptain

import android.annotation.SuppressLint
import android.content.Context
import com.polemarxos.routercaptain.core.*
import com.polemarxos.routercaptain.data.DebugLog
import com.polemarxos.routercaptain.data.Prefs
import com.polemarxos.routercaptain.net.*
import com.polemarxos.routercaptain.widget.WakeWidget
import com.polemarxos.routercaptain.work.Timers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Link { LOGGED_OUT, CONNECTING, OK, AWAY, BAD_LOGIN, NO_RIGHTS, NO_OUTSIDE, UNTRUSTED }

enum class WakeStep { SENDING, WAITING, AWAKE, SENT, NO_ANSWER, FAILED }

data class State(
    val link: Link = Link.LOGGED_OUT,
    val hosts: List<Host> = emptyList(),
    val line: Line? = null,
    val traffic: Traffic? = null,
    val guest: Guest? = null,
    val guestKnown: Boolean = false,
    val firmware: Firmware? = null,
    val osCheck: OsCheck = OsCheck.NONE,
    val waking: Map<String, WakeStep> = emptyMap(),
    /** Things being changed now: a MAC, "guest", "reboot"… */
    val busy: Set<String> = emptySet(),
    val vpn: Boolean = false,
    val restartingUntil: Long = 0,
    /** Connected over the internet address now. */
    val outside: Boolean = false,
    /** The internet address the box itself reports, offered while none is set. */
    val offered: String? = null,
    /** false = [hosts] is the list from last time; who is connected now is not known yet. */
    val hostsFresh: Boolean = false,
    /** Without the FRITZ!Box: the devices whose state the phone could check by itself. */
    val local: List<Host> = emptyList(),
    /** The box's log speaks about the internet in words that the app does not know. */
    val logUnread: Boolean = false,
    val localWifi: Boolean = true,
)

/** The one place that talks to the box, for the screens, the widget, the tile and the timers. */
@SuppressLint("StaticFieldLeak") // application context only
object Captain {
    private lateinit var app: Context
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val s = MutableStateFlow(State())
    val state: StateFlow<State> = s

    fun init(context: Context) {
        app = context.applicationContext
        s.value = State(link = if (Prefs.login() != null) Link.CONNECTING else Link.LOGGED_OUT)
    }

    private fun box(): Box = Route.box(app, Prefs.login() ?: throw LoginError())

    /** Runs [f] with the box; one second try over a fresh route, because the phone may have changed network. */
    private suspend fun <T> use(retry: Boolean, f: (Box) -> T): T = withContext(Dispatchers.IO) {
        try {
            f(box())
        } catch (e: Unreachable) {
            Route.forget()
            if (!retry) throw e
            f(box())
        }
    }

    private fun failed(e: Exception) {
        val link = when {
            e is LoginError -> if (e.outside) Link.NO_OUTSIDE else Link.BAD_LOGIN
            e is BoxError && e.code == 606 -> Link.NO_RIGHTS
            e is Untrusted -> Link.UNTRUSTED
            e is Unreachable -> Link.AWAY
            else -> null
        }
        // Old numbers must not look like current ones.
        if (link != null) s.update { it.copy(link = link, vpn = Route.vpnActive(app), line = null, traffic = null, hostsFresh = false) }
        if (e !is Unreachable) DebugLog.error("box", e)
    }

    suspend fun login(host: String, user: String, password: String) {
        withContext(Dispatchers.IO) {
            Route.forget()
            val remote = if (Text.isHome(host)) "" else Text.outside(host) ?: throw Unreachable(null)
            val first = Login(if (remote.isEmpty()) host.trim() else "", user.trim(), password, remote = remote)
            val b = Route.box(app, first)
            if (b.service("Hosts:1") == null) throw BoxError(0, "not a FRITZ!Box")
            b.prove() // proves the login and the rights
            Prefs.setLogin(first.copy(user = b.userName, udn = b.info().udn))
            Route.forget()
        }
        s.value = State(link = Link.CONNECTING)
        DebugLog.log("logged in to the box")
    }

    /** [missingRight]: the box itself says that this user may not sign in from the internet. */
    data class Outside(val step: Route.Step, val detail: String = "", val missingRight: Boolean = false)

    private var learned = false

    /** At home: keeps the box's certificate keys and the real user name up to date for the way over the internet. */
    private fun learn(b: Box) {
        val l = Prefs.login() ?: return
        if (learned || b.outside || l.remote.isEmpty()) return
        learned = true
        val pins = Route.pins(app, b, l.remote).ifEmpty { l.pins }
        val new = l.copy(user = l.user.ifBlank { b.userName }, pins = pins)
        if (new != l) { Prefs.setLogin(new); Route.forget(); DebugLog.log("learned at home: ${pins.size} keys") }
    }

    /**
     * Saves the internet address (empty = remove it) and tries it. From the home Wi-Fi the try can fail
     * although it works outside, so the address is kept.
     */
    suspend fun setOutside(address: String): Outside = withContext(Dispatchers.IO) {
        val old = Prefs.login() ?: throw LoginError()
        if (address.isEmpty()) {
            Prefs.setLogin(old.copy(remote = "", pins = emptySet()))
            Route.forget()
            return@withContext Outside(Route.Step.DONE)
        }
        val home = runCatching { Route.box(app, old.copy(remote = "")) }.getOrNull()
        val pins = home?.let { Route.pins(app, it, address) }.orEmpty().ifEmpty { if (old.remote == address) old.pins else emptySet() }
        // One call first, so that the box has told the user name if none was typed.
        val may = home?.let { b -> runCatching { b.firmware() }; b.mayFromInternet() }
        val new = old.copy(user = old.user.ifBlank { home?.userName.orEmpty() }, remote = address, pins = pins)
        Prefs.setLogin(new)
        Route.forget()
        s.update { it.copy(offered = null) }
        val (step, why) = Route.walk(new)
        DebugLog.log("internet address: $step $why, keys ${pins.size}, right $may, at home ${home != null}")
        Outside(step, why, may == false)
    }

    fun logout() {
        Timers.cancelAll(app)
        Prefs.setLogin(null)
        Prefs.setFavourites { emptyList() }
        Route.forget()
        s.value = State()
        WakeWidget.refresh(app)
    }

    private val withBox get() = Prefs.settings.value.fritz

    /** Without the FRITZ!Box: asks each device with a known address whether it is on. */
    suspend fun refreshLocal() {
        val wifi = Local.onWifi(app)
        val l = if (!wifi) emptyList() else kotlinx.coroutines.coroutineScope {
            Prefs.favourites.value.filter { it.ip.isNotEmpty() }
                .map { f -> async { Host(f.mac, f.ip, f.name, Local.isOn(app, f.ip)) } }.awaitAll()
        }
        s.update { it.copy(local = l, localWifi = wifi) }
    }

    suspend fun refresh() {
        if (!withBox) { refreshLocal(); return }
        if (Prefs.login() == null) { s.value = State(); return }
        if (s.value.link != Link.OK) s.update { it.copy(link = Link.CONNECTING) }
        try {
            val first = use(true) { b ->
                b.prove()
                // From outside the list can take a while, so first the devices to wake.
                if (b.outside) quick(b) else b.hosts().also { Prefs.setHosts(it) }
            }
            val outside = use(true) { it.outside }
            s.update { it.copy(link = Link.OK, hosts = first, hostsFresh = !outside || it.hostsFresh, vpn = false, restartingUntil = 0, outside = outside) }
            // Everything else is extra: one part that this model lacks must not hide the rest.
            part { b -> val v = b.line(); s.update { it.copy(line = v) } }
            part { b -> val v = b.firmware(); s.update { it.copy(firmware = v) } }
            part { b -> val v = b.guest(); s.update { it.copy(guest = v, guestKnown = true) }
                // Switched off somewhere else: the timer must not cut off a later visit.
                if (v?.on == false && Prefs.guestOff.value > 0) { Prefs.setGuestOff(0); Timers.guestOffAt(app, 0) }
            }
            part { b ->
                val r = Outages.read(b.eventLog(), Prefs.ownCuts())
                Prefs.addReading(r)
                s.update { it.copy(logUnread = r.sample.isNotEmpty()) }
                DebugLog.log("event log: ${r.events} events, ${r.known} about the line, ${r.outages.size} outages" + if (r.sample.isEmpty()) "" else ", not understood: ${r.sample}")
            }
            part { learn(it) }
            if (Prefs.login()?.remote?.isEmpty() == true) part { b -> val v = b.myFritz(); s.update { it.copy(offered = v) } }
            if (outside) {
                val all = use(true) { b -> b.hosts(Prefs.hosts()) }
                Prefs.setHosts(all)
                s.update { it.copy(hosts = all, hostsFresh = true) }
            }
            Timers.runOverdue(app)
            if (s.value.firmware?.update == null && Prefs.osCheckDue(System.currentTimeMillis())) scope.launch { checkOs(false) }
        } catch (e: Exception) {
            failed(e)
        }
    }

    /** Lets the box look for a new FRITZ!OS. Without [asked] only a clear answer is shown. */
    suspend fun checkOs(asked: Boolean) {
        if (s.value.osCheck == OsCheck.RUNNING) return
        s.update { it.copy(osCheck = OsCheck.RUNNING) }
        Prefs.setOsTried(System.currentTimeMillis())
        var result = OsCheck.UNSURE
        var word = ""
        try {
            use(true) { it.lookForOs() }
            for (round in 1..15) {
                delay(3_000)
                val (version, state) = use(true) { it.osUpdate() }
                word = state
                result = OsCheck.verdict(version != null, state, round) ?: continue
                if (version != null) s.update { it.copy(firmware = it.firmware?.copy(update = version)) }
                break
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            word = e.message ?: e.javaClass.simpleName
            result = if (e is Unreachable) OsCheck.FAILED else OsCheck.UNSURE
        } finally {
            val clear = result == OsCheck.FOUND || result == OsCheck.NEWEST
            if (clear) Prefs.setOsChecked(System.currentTimeMillis())
            s.update { it.copy(osCheck = if (clear || asked) result else OsCheck.NONE) }
        }
        DebugLog.log("FRITZ!OS check: $result ($word)")
    }

    private suspend fun part(f: (Box) -> Unit) {
        try {
            use(false, f)
        } catch (e: BoxError) {
            DebugLog.log("part: ${e.message}")
        } catch (e: NeedsConfirm) {
            DebugLog.log("part: confirm ${e.action}")
        }
    }

    /** The last known list, with the present state of the devices on the Wake screen only. */
    private fun quick(b: Box): List<Host> {
        val favs = Prefs.favourites.value.map { it.mac }
        val base = s.value.hosts.ifEmpty { Prefs.hosts() }
        val missing = Prefs.favourites.value.filter { f -> base.none { it.mac == f.mac } }.map { Host(it.mac, "", it.name, false) }
        return (base + missing).map { h ->
            if (h.mac !in favs) h else h.copy(active = try { b.isActive(h.mac) } catch (e: BoxError) { false })
        }
    }

    suspend fun refreshHosts(all: Boolean = true) = quiet {
        val (v, outside) = use(true) { b ->
            (if (b.outside && !all) quick(b) else b.hosts(Prefs.hosts()).also { Prefs.setHosts(it) }) to b.outside
        }
        s.update { it.copy(hosts = v, link = Link.OK, outside = outside, hostsFresh = it.hostsFresh || !outside || all) }
    }

    private var counted: Triple<Long, Long, Long>? = null
    private var measured = emptyList<Pair<Long, Long>>()
    private var rounds = 0

    /**
     * The box's own online monitor, checked against its byte counters. Boxes that leave the monitor empty
     * are measured with the counters alone.
     */
    suspend fun refreshTraffic() = quiet {
        val (monitor, names) = use(true) { it.traffic() }
        val c = try { use(true) { it.counters() } } catch (e: BoxError) { null }
        val t = android.os.SystemClock.elapsedRealtime()
        var down: Long? = null
        var up: Long? = null
        counted?.let { (at, rx, tx) ->
            if (c != null && t - at < 30_000) { down = Traffic.rate(rx, c.first, t - at); up = Traffic.rate(tx, c.second, t - at) } else measured = emptyList()
        }
        counted = c?.let { Triple(t, it.first, it.second) }
        if (down != null && up != null) measured = (listOf(down!! to up!!) + measured).take(20)
        if (rounds++ % 6 == 1) DebugLog.log("traffic bytes/s down/up: monitor $names; counters $down/$up")
        val dead = monitor.down.all { it == 0L } && monitor.up.all { it == 0L }
        val v = if (dead && measured.any { it.first > 0 || it.second > 0 }) Traffic(measured.map { it.first }, measured.map { it.second }) else monitor
        s.update { it.copy(traffic = v) }
    }

    private suspend fun quiet(f: suspend () -> Unit) {
        try { f() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failed(e) }
    }

    private fun step(mac: String, w: WakeStep?) = s.update { it.copy(waking = if (w == null) it.waking - mac else it.waking + (mac to w)) }

    /** Sends the wake-up. Used by the app, the widget and the tile. True = the box took it. */
    suspend fun sendWake(mac: String): Boolean =
        if (withBox) sendOverBox(mac) else Local.wake(app, mac, ipFor(mac))

    private fun ipFor(mac: String) = Prefs.favourites.value.firstOrNull { it.mac == mac }?.ip.orEmpty()

    private suspend fun sendOverBox(mac: String): Boolean = try {
        use(true) { it.wake(mac) }
        DebugLog.log("wake sent")
        true
    } catch (e: Exception) {
        failed(e)
        if (e is Unreachable) DebugLog.log("wake: box not reachable")
        false
    }

    /** Sends the wake-up and watches the box's list until the device appears. */
    fun wake(mac: String) {
        if (s.value.waking[mac] in listOf(WakeStep.SENDING, WakeStep.WAITING)) return
        step(mac, WakeStep.SENDING)
        scope.launch {
            val box = withBox
            val ip = ipFor(mac)
            // Fresh, not from the screen: a wake-up of a device that is on says nothing about its Wake on LAN.
            val wasOn = if (box) s.value.hosts.firstOrNull { it.mac == mac }?.active == true else ip.isNotEmpty() && Local.isOn(app, ip)
            if (!sendWake(mac)) step(mac, WakeStep.FAILED)
            else if (wasOn || (!box && ip.isEmpty())) step(mac, WakeStep.SENT) // the box still lists it as on (it does for some minutes after sleep)
            else {
                step(mac, WakeStep.WAITING)
                val end = System.currentTimeMillis() + 120_000
                var on = false
                while (!on && System.currentTimeMillis() < end) {
                    delay(3_000)
                    on = try { if (box) use(false) { it.isActive(mac) } else Local.isOn(app, ip) } catch (e: Exception) { false }
                }
                Prefs.setWake(mac, System.currentTimeMillis(), on)
                step(mac, if (on) WakeStep.AWAKE else WakeStep.NO_ANSWER)
                if (on) { if (box) refreshHosts(false) else refreshLocal() }
            }
            delay(8_000)
            step(mac, null)
        }
    }

    private suspend fun busy(key: String, f: suspend () -> Unit) {
        s.update { it.copy(busy = it.busy + key) }
        try { f() } finally { s.update { it.copy(busy = it.busy - key) } }
    }

    /** [until] 0 = until the user brings it back. */
    suspend fun pause(h: Host, until: Long) = busy(h.mac) {
        use(true) { it.setPaused(h.ip, true) }
        Prefs.setPause(h.mac, until.takeIf { it > 0 })
        Timers.resumeAt(app, h.mac, until)
        s.update { st -> st.copy(hosts = st.hosts.map { if (it.mac == h.mac) it.copy(blocked = true) else it }) }
        Prefs.setHosts(s.value.hosts)
    }

    suspend fun resume(mac: String) = busy(mac) {
        use(true) { b ->
            // The address may have changed since the pause, so ask for the current one.
            b.setPaused(b.ipOf(mac) ?: throw BoxError(714, "device not in the list"), false)
        }
        Prefs.setPause(mac, null)
        Timers.resumeAt(app, mac, 0)
        s.update { st -> st.copy(hosts = st.hosts.map { if (it.mac == mac) it.copy(blocked = false) else it }) }
        Prefs.setHosts(s.value.hosts)
    }

    suspend fun setGuest(on: Boolean, offAt: Long) = busy("guest") {
        val change = { b: Box ->
            val g = b.guest() ?: throw BoxError(0, "no guest Wi-Fi")
            if (g.on != on) b.setGuest(g.service, on)
            g
        }
        val g = try {
            use(false, change)
        } catch (e: Unreachable) {
            // Some boxes restart all their Wi-Fi for a moment; wait for it to come back and look again.
            delay(10_000)
            use(true, change)
        }
        Prefs.setGuestOff(if (on) offAt else 0)
        Timers.guestOffAt(app, if (on) offAt else 0)
        s.update { it.copy(guest = g.copy(on = on, boxTimer = on && g.boxTimer), guestKnown = true) }
    }

    suspend fun reboot() = busy("reboot") {
        Prefs.addOwnCut(System.currentTimeMillis())
        use(false) { it.reboot() }
        rebootStarted()
    }

    fun rebootStarted() {
        Route.forget()
        s.update { it.copy(restartingUntil = System.currentTimeMillis() + 240_000, traffic = null, line = null) }
    }

    /** true = online with a new address, false = online with the same one, null = not back yet. */
    suspend fun reconnect(): Boolean? {
        val before = s.value.line?.ip.orEmpty()
        reconnectNow()
        val l = s.value.line
        return if (l == null || !l.connected || l.ip.isEmpty()) null else l.ip != before
    }

    private suspend fun reconnectNow() = busy("reconnect") {
        Prefs.addOwnCut(System.currentTimeMillis())
        use(false) { it.reconnect() }
        s.update { it.copy(line = it.line?.copy(connected = false, ip = "")) }
        delay(12_000)
        try {
            part { b -> val v = b.line(); s.update { it.copy(line = v) } }
        } catch (e: Unreachable) {
            // From outside the name needs a few minutes to follow the new address.
            DebugLog.log("reconnect: not back yet")
            Route.forget()
        }
    }

    /** Waits for the button on the box and then repeats the command. Null = done, else the end state. */
    suspend fun confirm(n: NeedsConfirm, onMethods: (String) -> Unit): String? {
        val c = use(true) { it.startConfirm() }
        onMethods(c.methods)
        try {
            val end = System.currentTimeMillis() + 120_000
            var state = c.state
            while (state == "waitingforauth" && System.currentTimeMillis() < end) {
                delay(2_000)
                state = use(false) { it.confirmState(c.token) }
            }
            if (state != "authenticated") return state
            use(false) { it.retry(n, c.token) }
            return null
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) { runCatching { use(false) { it.stopConfirm(c.token) } } }
        }
    }

    fun setForTest(v: State) { s.value = v }
}
