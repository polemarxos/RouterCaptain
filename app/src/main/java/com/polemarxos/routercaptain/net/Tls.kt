package com.polemarxos.routercaptain.net

import android.annotation.SuppressLint
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.SocketFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * A FRITZ!Box often signs its certificate itself, so Android cannot check it. The app then accepts exactly
 * the key that it saw inside the home network, and nothing else.
 */
@SuppressLint("CustomX509TrustManager")
object Tls {
    fun pin(c: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(c.publicKey.encoded).joinToString("") { "%02x".format(it) }

    /** Accepts only a certificate with one of these keys. */
    class OnlyThese(private val pins: Set<String>) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("client")
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val c = chain?.firstOrNull() ?: throw CertificateException("empty")
            if (pin(c) !in pins) throw CertificateException("another key")
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    fun openPinned(url: URL, pins: Set<String>): HttpURLConnection = (url.openConnection() as HttpsURLConnection).apply {
        sslSocketFactory = SSLContext.getInstance("TLS").apply { init(null, arrayOf(OnlyThese(pins)), null) }.socketFactory
        // The key itself was checked above; a self-made certificate rarely carries the MyFRITZ name.
        setHostnameVerifier { _, session -> runCatching { pin(session.peerCertificates[0] as X509Certificate) in pins }.getOrDefault(false) }
    }

    /** Reads the key of the certificate at a home address. Always breaks the connection off: nothing is sent over it. */
    fun read(host: String, port: Int, sockets: SocketFactory): String? {
        var seen: String? = null
        val look = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("client")
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                seen = chain?.firstOrNull()?.let { pin(it) }
                throw CertificateException("only looking")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        runCatching {
            val plain: Socket = sockets.createSocket()
            plain.use {
                it.connect(InetSocketAddress(host, port), 3_000)
                it.soTimeout = 4_000
                val f = SSLContext.getInstance("TLS").apply { init(null, arrayOf(look), null) }.socketFactory
                (f.createSocket(it, host, port, true) as SSLSocket).startHandshake()
            }
        }
        return seen
    }
}
