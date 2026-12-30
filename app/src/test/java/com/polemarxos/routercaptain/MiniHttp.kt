package com.polemarxos.routercaptain

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import kotlin.concurrent.thread

/** One request per connection; enough for the tests. */
class Exchange(private val s: Socket, val method: String, val uri: URI, private val head: Map<String, String>, val body: String) {
    val extra = ArrayList<String>()
    fun header(n: String) = head[n.lowercase()]
    fun close() = s.close()
    fun reply(code: Int, text: String) {
        val b = text.toByteArray()
        val h = "HTTP/1.1 $code X\r\nContent-Length: ${b.size}\r\nConnection: close\r\n" + extra.joinToString("") { "$it\r\n" } + "\r\n"
        s.getOutputStream().run { write(h.toByteArray() + b); flush() }
        s.close()
    }
}

/** The test certificates box.p12 and other.p12: self-signed, as in a real box. */
fun testTls(name: String): javax.net.ssl.SSLContext {
    val ks = java.security.KeyStore.getInstance("PKCS12").apply { load(MiniHttp::class.java.getResourceAsStream("/$name.p12"), "testtest".toCharArray()) }
    val k = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, "testtest".toCharArray()) }
    return javax.net.ssl.SSLContext.getInstance("TLS").apply { init(k.keyManagers, null, null) }
}

class MiniHttp(tls: String? = null, private val handle: (Exchange) -> Unit) {
    private val server = InetAddress.getByName("127.0.0.1").let { a -> if (tls == null) ServerSocket(0, 50, a) else testTls(tls).serverSocketFactory.createServerSocket(0, 50, a) }
    val port get() = server.localPort
    fun stop() { server.close(); Thread.sleep(300) } // the waiting accept ends a moment later

    init {
        thread(isDaemon = true) { while (!server.isClosed) runCatching { val s = server.accept(); thread(isDaemon = true) { runCatching { serve(s) }.onFailure { s.close() } } } }
    }

    private fun serve(s: Socket) {
        val i = s.getInputStream()
        fun line(): String { val b = StringBuilder(); while (true) { val c = i.read(); if (c < 0 || c == 10) break; if (c != 13) b.append(c.toChar()) }; return b.toString() }
        val (m, u) = line().split(' ')
        val head = generateSequence { line().ifEmpty { null } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val raw = ByteArray(head["content-length"]?.toInt() ?: 0)
        var got = 0
        while (got < raw.size) got += i.read(raw, got, raw.size - got).also { check(it > 0) }
        val body = raw.toString(Charsets.UTF_8)
        handle(Exchange(s, m, URI(u), head, body))
    }
}
