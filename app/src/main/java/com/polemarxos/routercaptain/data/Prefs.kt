package com.polemarxos.routercaptain.data

import android.content.Context
import android.content.SharedPreferences
import com.polemarxos.routercaptain.core.Cause
import com.polemarxos.routercaptain.core.FirebaseConfig
import com.polemarxos.routercaptain.core.Host
import com.polemarxos.routercaptain.core.LogReading
import com.polemarxos.routercaptain.core.Outage
import com.polemarxos.routercaptain.core.Outages
import com.polemarxos.routercaptain.net.Login
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class Settings(val theme: ThemeMode = ThemeMode.SYSTEM, val dynamicColor: Boolean = false, val autoUpdate: Boolean = true,
    /** Off = only Wake on LAN from the phone itself, inside the same Wi-Fi. */
    val fritz: Boolean = true)

/** A device the user wants to wake with one tap. */
data class Favourite(val mac: String, val name: String, val ip: String = "")

/** Times without internet, collected from the box's log. [gapFrom]..[gapTo]: the box had already forgotten this part. */
data class OutageLog(val list: List<Outage> = emptyList(), val from: Long = 0, val to: Long = 0, val gapFrom: Long = 0, val gapTo: Long = 0)

object Prefs {
    private var sp: SharedPreferences? = null
    private val settingsState = MutableStateFlow(Settings())
    private val favState = MutableStateFlow<List<Favourite>>(emptyList())
    private val pauseState = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val guestState = MutableStateFlow(0L)
    val settings: StateFlow<Settings> = settingsState
    val favourites: StateFlow<List<Favourite>> = favState
    /** MAC → when the internet comes back. */
    val pauses: StateFlow<Map<String, Long>> = pauseState
    /** When the guest Wi-Fi switches off, 0 = no timer. */
    val guestOff: StateFlow<Long> = guestState

    @Synchronized
    fun init(context: Context) {
        if (sp != null) return
        val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        sp = p
        settingsState.value = Settings(
            runCatching { ThemeMode.valueOf(p.getString("theme", "SYSTEM")!!) }.getOrDefault(ThemeMode.SYSTEM),
            p.getBoolean("dynamic", false), p.getBoolean("autoUpdate", true), p.getBoolean("fritz", true),
        )
        favState.value = readFavourites(p.getString("favourites", null))
        pauseState.value = runCatching { JSONObject(p.getString("pauses", "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } } }.getOrDefault(emptyMap())
        guestState.value = p.getLong("guestOff", 0)
        osState.value = p.getLong("osChecked", 0)
        firebaseState.value = FirebaseConfig.saved(p.getString("firebase", null))
        outageState.value = readOutages(p.getString("outages", null))
        wakeState.value = runCatching { JSONObject(p.getString("wakes", "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } } }.getOrDefault(emptyMap())
    }

    fun readFavourites(s: String?): List<Favourite> = runCatching {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Favourite(o.getString("mac"), o.getString("name"), o.optString("ip")) } }
    }.getOrDefault(emptyList())

    fun update(change: (Settings) -> Settings) {
        val s = change(settingsState.value)
        settingsState.value = s
        sp?.edit()?.putString("theme", s.theme.name)?.putBoolean("dynamic", s.dynamicColor)?.putBoolean("autoUpdate", s.autoUpdate)?.putBoolean("fritz", s.fritz)?.apply()
    }

    @Synchronized
    fun setFavourites(change: (List<Favourite>) -> List<Favourite>) {
        val l = change(favState.value).distinctBy { it.mac }
        favState.value = l
        sp?.edit()?.putString("favourites", JSONArray(l.map { JSONObject().put("mac", it.mac).put("name", it.name).put("ip", it.ip) }).toString())?.apply()
    }

    @Synchronized
    fun setPause(mac: String, until: Long?) {
        val m = if (until == null) pauseState.value - mac else pauseState.value + (mac to until)
        pauseState.value = m
        sp?.edit()?.putString("pauses", JSONObject(m).toString())?.apply()
    }

    /** How the last wake-up of a device that was off ended: MAC → time, negative when it did not come on. */
    private val wakeState = MutableStateFlow<Map<String, Long>>(emptyMap())
    val wakes: StateFlow<Map<String, Long>> = wakeState

    @Synchronized
    fun setWake(mac: String, time: Long, awake: Boolean) {
        val m = wakeState.value + (mac to if (awake) time else -time)
        wakeState.value = m
        sp?.edit()?.putString("wakes", JSONObject(m).toString())?.apply()
    }

    private val outageState = MutableStateFlow(OutageLog())
    val outages: StateFlow<OutageLog> = outageState

    /** When the user cut the connection from this app; the newest ten. */
    private val osState = MutableStateFlow(0L)
    /** When the box last gave a clear answer about new FRITZ!OS versions. */
    val osChecked: StateFlow<Long> = osState
    fun setOsChecked(t: Long) { osState.value = t; sp?.edit()?.putLong("osChecked", t)?.apply() }
    fun setOsTried(t: Long) { sp?.edit()?.putLong("osTried", t)?.apply() }
    fun osCheckDue(now: Long): Boolean = (sp?.getLong("osTried", 0) ?: 0).let { now - it >= 24 * 3_600_000L || now < it }

    fun ownCuts(): List<Long> = sp?.getString("ownCuts", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
    fun addOwnCut(t: Long) { sp?.edit()?.putString("ownCuts", (ownCuts() + t).takeLast(10).joinToString(","))?.apply() }

    @Synchronized
    fun addReading(r: LogReading) {
        if (r.events == 0) return
        val o = outageState.value
        val gap = o.to > 0 && r.from > o.to
        val n = OutageLog(
            Outages.merge(o.list, r), if (o.from > 0) minOf(o.from, r.from) else r.from, maxOf(o.to, r.to),
            if (gap) o.to else o.gapFrom, if (gap) r.from else o.gapTo,
        )
        outageState.value = n
        val a = JSONArray(n.list.map { JSONArray(listOf(it.start, it.end, it.cause.name)) })
        sp?.edit()?.putString("outages", JSONObject().put("l", a).put("f", n.from).put("t", n.to).put("gf", n.gapFrom).put("gt", n.gapTo).toString())?.apply()
    }

    private fun readOutages(s: String?): OutageLog = runCatching {
        val o = JSONObject(s!!)
        val a = o.getJSONArray("l")
        OutageLog((0 until a.length()).map { a.getJSONArray(it).run { Outage(getLong(0), getLong(1), Cause.valueOf(getString(2))) } }, o.getLong("f"), o.getLong("t"), o.getLong("gf"), o.getLong("gt"))
    }.getOrDefault(OutageLog())

    fun setGuestOff(at: Long) {
        guestState.value = at
        sp?.edit()?.putLong("guestOff", at)?.apply()
    }

    /** The last full device list from home, for the times when the box gives only parts of it. */
    fun hosts(): List<Host> = runCatching {
        val a = JSONArray(sp?.getString("hosts", "[]") ?: "[]")
        (0 until a.length()).map { i ->
            a.getJSONObject(i).run {
                Host(getString("m"), getString("i"), getString("n"), false, getString("l"), getInt("s"), getBoolean("g"), false, getBoolean("b"), getBoolean("f"), getBoolean("t"))
            }
        }
    }.getOrDefault(emptyList())

    fun setHosts(l: List<Host>) {
        // The devices to wake keep their present address, for the use without the FRITZ!Box.
        val ips = l.filter { it.ip.isNotBlank() }.associate { it.mac to it.ip }
        if (favState.value.any { f -> ips[f.mac].let { it != null && it != f.ip } }) setFavourites { a -> a.map { f -> f.copy(ip = ips[f.mac] ?: f.ip) } }
        val a = JSONArray(l.filter { it.mac.isNotEmpty() && !it.vpn }.map {
            JSONObject().put("m", it.mac).put("i", it.ip).put("n", it.name).put("l", it.link).put("s", it.speed).put("g", it.guest)
                .put("b", it.blocked).put("f", it.fixed).put("t", it.thisPhone)
        })
        sp?.edit()?.putString("hosts", a.toString())?.apply()
    }

    fun login(): Login? {
        val p = sp ?: return null
        val host = p.getString("host", null) ?: return null
        val pass = p.getString("secret", null)?.let { Vault.unlock(it) } ?: return null
        return Login(host, p.getString("user", "").orEmpty(), pass, p.getString("udn", "").orEmpty(),
            remote = p.getString("remote", "").orEmpty(), pins = p.getStringSet("pins", null)?.toSet().orEmpty())
    }

    fun setLogin(l: Login?) {
        val e = sp?.edit() ?: return
        if (l == null) e.remove("host").remove("user").remove("secret").remove("udn").remove("remote").remove("pins").remove("hosts").remove("outages").remove("ownCuts").remove("osChecked").remove("osTried").also { outageState.value = OutageLog(); osState.value = 0 }
        else e.putString("host", l.host).putString("user", l.user).putString("secret", Vault.lock(l.password)).putString("udn", l.udn)
            .putString("remote", l.remote).putStringSet("pins", l.pins)
        e.apply()
    }

    private val firebaseState = MutableStateFlow<FirebaseConfig?>(null)
    /** The user's own Firebase project for the alerts, or null. */
    val firebase: StateFlow<FirebaseConfig?> = firebaseState

    fun setFirebase(c: FirebaseConfig?) {
        firebaseState.value = c
        sp?.edit()?.putString("firebase", c?.json())?.apply()
    }

    /** The secret name of the notification channel for the server program; made once. */
    @Synchronized
    fun watchTopic(): String = sp?.getString("watchTopic", null) ?: run {
        val b = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        ("rc-" + b.joinToString("") { "%02x".format(it) }).also { sp?.edit()?.putString("watchTopic", it)?.apply() }
    }

    fun lastUpdateCheck(): Long = sp?.getLong("lastUpdateCheck", 0) ?: 0
    fun setLastUpdateCheck(t: Long) { sp?.edit()?.putLong("lastUpdateCheck", t)?.apply() }
}
