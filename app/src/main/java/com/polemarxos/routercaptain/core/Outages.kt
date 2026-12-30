package com.polemarxos.routercaptain.core

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale

enum class Cause { LINE, PROVIDER, OWN, UNKNOWN }

/** One time without internet. [end] 0 = the log does not say when it came back. */
data class Outage(val start: Long, val end: Long, val cause: Cause) {
    val seconds get() = if (end > 0) (end - start) / 1000 else 0
}

/** [from]..[to] = what the box's log covers. */
data class LogReading(val outages: List<Outage>, val from: Long, val to: Long, val events: Int, val known: Int, val sample: List<String> = emptyList())

/** Reads the times without internet from the event log that the FRITZ!Box keeps by itself. */
object Outages {
    private data class Event(val time: Long, val text: String)
    private enum class Kind { UP, DOWN, SYNC_LOST, SYNC_BACK, PROVIDER }

    private val head = Regex("""^(\d{2}\.\d{2}\.\d{2,4})\s+(\d{2}:\d{2}:\d{2})\s+(.*)$""")

    private fun time(date: String, clock: String): Long? {
        val f = SimpleDateFormat(if (date.length > 8) "dd.MM.yyyy HH:mm:ss" else "dd.MM.yy HH:mm:ss", Locale.US).apply { isLenient = false }
        // Before the box has asked for the time after a start, it writes 1970.
        return f.parse("$date $clock", ParsePosition(0))?.time?.takeIf { it > 1_577_836_800_000 && !date.endsWith("70") }
    }

    /** The log comes as lines of text or, on some versions, as XML. */
    private fun events(log: String): List<Event> {
        val t = log.trim()
        if (t.startsWith("<")) return runCatching {
            Soap.elements(Soap.parse(t)).mapNotNull { e ->
                val f = Soap.elements(e).associate { Soap.local(it) to it.textContent.trim() }
                time(f["date"].orEmpty(), f["time"].orEmpty())?.let { Event(it, f["msg"].orEmpty()) }
            }
        }.getOrDefault(emptyList())
        return t.lines().mapNotNull { l -> head.find(l.trim())?.let { m -> time(m.groupValues[1], m.groupValues[2])?.let { Event(it, m.groupValues[3]) } } }
    }

    /** English and German, plus the other languages a FRITZ!Box offers as far as their words are unmistakable. */
    private fun kind(message: String): Kind? {
        val s = message.lowercase()
        fun has(vararg w: String) = w.any { it in s }
        if (has("ipv6", "telephon", "telefon", "wireguard", "vpn", "teléfon", "téléphon")) return null
        val internet = has("internet connection", "internetverbindung", "connessione internet", "connessione a internet", "conexión a internet", "conexión de internet", "connexion internet", "connexion à internet", "internetverbinding", "połączenie internetowe", "połączenie z internetem")
        return when {
            internet && has("could not", "failed", "konnte nicht", "fehlgeschlagen", "nicht hergestellt") -> Kind.PROVIDER
            internet && has("established", "hergestellt", "stabilita", "establecid", "établie", "tot stand", "nawiązan") -> Kind.UP
            internet && has("cleared", "disconnected", "terminated", "interrupted", "getrennt", "unterbrochen", "interrotta", "terminata", "interrumpid", "finalizad", "interrompue", "coupée", "verbroken", "przerwan", "rozłączon") -> Kind.DOWN
            has("dsl is not responding", "dsl not responding", "no dsl synchronization", "dsl antwortet nicht", "keine dsl-synchronisierung") -> Kind.SYNC_LOST
            has("fiber", "fibre", "glasfaser") && has("interrupted", "no signal", "not available", "unterbrochen", "kein signal", "getrennt", "lost") -> Kind.SYNC_LOST
            has("dsl is available", "dsl available", "dsl ist verfügbar") -> Kind.SYNC_BACK
            has("pppoe error", "pppoe-fehler", "ppp negotiation", "ppp-aushandlung", "ppp authentication", "ppp-authentifizierung", "lcp echo", "remote site does not respond", "gegenstelle antwortet nicht") -> Kind.PROVIDER
            else -> null
        }
    }

    /** [own] = when the user pressed "New IP" or "Restart" in this app. */
    fun read(log: String, own: List<Long> = emptyList()): LogReading {
        // The box lists the newest first; within one second its order is the only clue.
        val raw = events(log)
        val all = (if (raw.size > 1 && raw.first().time >= raw.last().time) raw.reversed() else raw).sortedBy { it.time }
        val out = ArrayList<Outage>()
        var start = 0L
        var line = false
        var provider = false
        var down = false
        var known = 0
        fun close(end: Long) {
            val cause = when {
                own.any { start - it in -20_000..240_000 } -> Cause.OWN
                line -> Cause.LINE
                provider -> Cause.PROVIDER
                else -> Cause.UNKNOWN
            }
            out += Outage(start, end, cause)
            start = 0; line = false; provider = false; down = false
        }
        for (e in all) {
            val k = kind(e.text) ?: continue
            known++
            when (k) {
                Kind.DOWN -> { if (start == 0L) start = e.time; down = true }
                Kind.SYNC_LOST -> { if (start == 0L) start = e.time; line = true }
                // The line was gone only so briefly that the connection survived.
                Kind.SYNC_BACK -> if (start > 0 && !down) close(e.time)
                Kind.PROVIDER -> if (start > 0) provider = true
                Kind.UP -> if (start > 0) close(e.time)
            }
        }
        if (start > 0) close(0)
        val sample = if (known > 0) emptyList() else all.map { it.text }.filter { "internet" in it.lowercase() }.distinct().take(3)
        return LogReading(out, all.firstOrNull()?.time ?: 0, all.lastOrNull()?.time ?: 0, all.size, known, sample)
    }

    /** Keeps what the box has forgotten meanwhile; for the time that its log still covers, the log counts. */
    fun merge(old: List<Outage>, new: LogReading): List<Outage> =
        if (new.events == 0) old else (old.filter { o -> o.start < new.from && new.outages.none { it.start == o.start } } + new.outages).sortedBy { it.start }.takeLast(500)

    data class Sum(val count: Int, val seconds: Long, val longest: Long)

    fun sum(l: List<Outage>, since: Long): Sum = l.filter { it.start >= since && it.cause != Cause.OWN }.let { x -> Sum(x.size, x.sumOf { it.seconds }, x.maxOfOrNull { it.seconds } ?: 0) }
}
