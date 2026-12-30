package com.polemarxos.routercaptain.net

import android.content.Context
import com.polemarxos.routercaptain.core.Text
import com.polemarxos.routercaptain.core.Wol
import com.polemarxos.routercaptain.data.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Wake on LAN straight from the phone, without a FRITZ!Box. Works only inside the same network. */
object Local {
    fun onWifi(context: Context) = Route.wifi(context) != null

    /** True = the packet left the phone. Nobody answers a wake-up, so more cannot be known here. */
    suspend fun wake(context: Context, mac: String, ip: String): Boolean = withContext(Dispatchers.IO) {
        val w = Route.wifi(context) ?: return@withContext false
        val data = Wol.packet(mac)
        val to = listOfNotNull(Wol.broadcast(w.ip, w.prefix), "255.255.255.255", ip.takeIf { Text.isHome(it) && it.first().isDigit() }).distinct()
        var sent = 0
        var why: Exception? = null
        runCatching {
            DatagramSocket().use { s ->
                s.broadcast = true
                // A VPN on the phone may refuse this; then the packet goes the normal way.
                val bound = runCatching { w.network.bindSocket(s) }.isSuccess
                repeat(3) {
                    for (a in to) for (port in listOf(9, 7)) try {
                        s.send(DatagramPacket(data, data.size, InetAddress.getByName(a), port)); sent++
                    } catch (e: Exception) { why = e }
                    Thread.sleep(100)
                }
                DebugLog.log("local wake: $sent packets, over the Wi-Fi directly: $bound" + (why?.let { ", ${it.message}" } ?: ""))
            }
        }.onFailure { DebugLog.error("local wake", it) }
        sent > 0
    }

    private val ports = listOf(445, 135, 3389, 22, 80, 443, 139, 8080)

    /** Does anything answer at this address? A refused connection is an answer too. */
    suspend fun isOn(context: Context, ip: String): Boolean = withContext(Dispatchers.IO) {
        val factory = Route.wifi(context)?.network?.socketFactory
        if (runCatching { InetAddress.getByName(ip).isReachable(700) }.getOrDefault(false)) return@withContext true
        ports.map { p -> async { answers(p, ip, factory) } }.awaitAll().any { it }
    }

    fun answers(port: Int, ip: String, factory: javax.net.SocketFactory?): Boolean {
        fun once(make: () -> Socket): Boolean? = try {
            make().use { it.connect(InetSocketAddress(ip, port), 1_000) }
            true
        } catch (e: java.net.SocketTimeoutException) {
            false
        } catch (e: Exception) {
            if (generateSequence<Throwable>(e) { it.cause }.any { it.message.orEmpty().contains("refused", true) }) true
            else if (e.message.orEmpty().contains("EPERM")) null else false
        }
        return factory?.let { f -> once { f.createSocket() } } ?: once { Socket() } ?: false
    }
}
