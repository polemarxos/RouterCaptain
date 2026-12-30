package com.polemarxos.routercaptain.core

import java.security.MessageDigest

/** HTTP digest login (RFC 2617, MD5) as the FRITZ!Box asks for it. The password itself is never sent. */
object Digest {
    fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private val part = Regex("""(\w+)\s*=\s*(?:"([^"]*)"|([^\s,]+))""")

    /** The parameters of a `WWW-Authenticate: Digest …` header, or null when it is something else. */
    fun parse(header: String?): Map<String, String>? {
        if (header == null || !header.trim().startsWith("Digest", true)) return null
        val m = part.findAll(header.trim().substring(6)).associate { it.groupValues[1].lowercase() to (it.groupValues[2].ifEmpty { it.groupValues[3] }) }
        return m.takeIf { it.containsKey("nonce") && it.containsKey("realm") }
    }

    fun header(challenge: Map<String, String>, user: String, password: String, method: String, uri: String, cnonce: String, count: Int = 1): String {
        val realm = challenge.getValue("realm")
        val nonce = challenge.getValue("nonce")
        val ha1 = md5("$user:$realm:$password")
        val ha2 = md5("$method:$uri")
        val qop = challenge["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
        val nc = "%08x".format(count)
        val response = if (qop != null) md5("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else md5("$ha1:$nonce:$ha2")
        return buildString {
            append("Digest username=\"").append(user.replace("\\", "\\\\").replace("\"", "\\\"")).append("\", realm=\"").append(realm)
            append("\", nonce=\"").append(nonce).append("\", uri=\"").append(uri).append("\", response=\"").append(response).append("\", algorithm=MD5")
            if (qop != null) append(", qop=auth, nc=").append(nc).append(", cnonce=\"").append(cnonce).append('"')
            challenge["opaque"]?.let { append(", opaque=\"").append(it).append('"') }
        }
    }
}
