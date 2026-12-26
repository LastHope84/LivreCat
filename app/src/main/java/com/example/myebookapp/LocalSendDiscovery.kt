package com.example.myebookapp

import android.content.Context
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LocalSend multicast discovery (224.0.0.167:53317). Only runs while a
 * LocalSend screen is open; it sends announcements and listens for nearby
 * LocalSend devices. No background operation.
 */
internal class LocalSendDiscovery(
    context: Context,
    private val identity: LocalSendIdentity,
    private val alias: String,
    private val deviceModel: String?,
    private val portProvider: () -> Int,
    private val listener: Listener
) {
    interface Listener {
        fun onDevice(device: LocalSendProtocol.LocalSendDevice)
        fun onAnnouncement(device: LocalSendProtocol.LocalSendDevice)
    }

    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    @Volatile private var socket: MulticastSocket? = null
    private var receiveThread: Thread? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("livrecat-localsend")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            val group = InetAddress.getByName(LocalSendProtocol.MULTICAST_GROUP)
            val ms = MulticastSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(LocalSendProtocol.DEFAULT_PORT))
                runCatching { timeToLive = 1 }
            }
            var joined = false
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || !iface.supportsMulticast()) continue
                val hasIpv4 = iface.inetAddresses.toList().any { it is Inet4Address }
                if (!hasIpv4) continue
                val ok = runCatching {
                    ms.joinGroup(InetSocketAddress(group, LocalSendProtocol.DEFAULT_PORT), iface)
                }.isSuccess
                if (ok) joined = true
            }
            if (!joined) runCatching { ms.joinGroup(group) }
            socket = ms
            receiveThread = Thread({ receiveLoop(ms) }, "localsend-discovery").apply {
                isDaemon = true
                start()
            }
        } catch (e: Exception) {
            running.set(false)
            runCatching { socket?.close() }
            socket = null
            runCatching { multicastLock?.release() }
            multicastLock = null
            throw e
        }
    }

    /** Sends the protocol's three-announcement burst so peers register with our server. */
    fun announce() {
        if (!running.get()) return
        Thread({
            val delays = longArrayOf(0L, 400L, 1500L)
            for (delay in delays) {
                if (!running.get()) return@Thread
                if (delay > 0) runCatching { Thread.sleep(delay) }
                if (!running.get()) return@Thread
                runCatching {
                    val port = portProvider()
                    val json = LocalSendProtocol.multicastAnnouncementJson(
                        alias, deviceModel, identity.fingerprint, port
                    )
                    val bytes = json.toByteArray(Charsets.UTF_8)
                    val packet = DatagramPacket(
                        bytes,
                        bytes.size,
                        InetAddress.getByName(LocalSendProtocol.MULTICAST_GROUP),
                        LocalSendProtocol.DEFAULT_PORT
                    )
                    socket?.send(packet)
                }
            }
        }, "localsend-announce").apply {
            isDaemon = true
            start()
        }
    }

    private fun receiveLoop(ms: MulticastSocket) {
        val buffer = ByteArray(65536)
        while (running.get()) {
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                ms.receive(packet)
                val json = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                val senderIp = packet.address?.hostAddress?.substringBefore('%') ?: continue
                val message = LocalSendProtocol.parseMulticast(json, senderIp) ?: continue
                val device = message.device
                if (device.fingerprint.equals(identity.fingerprint, ignoreCase = true)) continue
                listener.onDevice(device)
                if (message.announce) listener.onAnnouncement(device)
            } catch (e: SocketException) {
                if (!running.get()) break
            } catch (_: Exception) {
                // A malformed or unrelated datagram should not stop discovery.
            }
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { socket?.close() }
        socket = null
        receiveThread?.interrupt()
        receiveThread = null
        runCatching { multicastLock?.release() }
        multicastLock = null
    }
}
