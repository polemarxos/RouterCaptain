package com.polemarxos.routercaptain.core

object Wol {
    /** Any usual way to write a MAC: AA:BB:…, aa-bb-…, aabb.ccdd.eeff or without marks. */
    fun parseMac(s: String): String? {
        val t = s.trim()
        if (!t.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' || it in ":-. " }) return null
        val hex = t.filter { it !in ":-. " }.uppercase()
        if (hex.length != 12) return null
        return HostList.cleanMac(hex.chunked(2).joinToString(":"))
    }

    /** The "magic packet": six times FF, then the MAC sixteen times. */
    fun packet(mac: String): ByteArray {
        val m = mac.split(':').map { it.toInt(16).toByte() }.toByteArray()
        require(m.size == 6)
        return ByteArray(6) { -1 } + ByteArray(96) { m[it % 6] }
    }

    /** The address that reaches every device of this network. */
    fun broadcast(ip: String, prefix: Int): String? {
        val p = ip.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        if (p.size != 4 || prefix !in 1..30) return null
        val n = p.fold(0L) { a, b -> (a shl 8) or b.toLong() }
        val b = n or (0xFFFFFFFFL shr prefix)
        return listOf(24, 16, 8, 0).joinToString(".") { ((b shr it) and 255).toString() }
    }
}
