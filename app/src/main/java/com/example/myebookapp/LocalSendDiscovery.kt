package com.example.myebookapp

import android.content.Context
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketAddress
import java.net.SocketException
import java.util.LinkedHashSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Opens the UDP socket used for LocalSend multicast discovery. MulticastSocket()
 * binds an ephemeral port immediately, so binding 53317 afterwards throws
 * "Already bound"; create the socket unbound instead. If another LocalSend app
 * already holds 53317 without address reuse, fall back to a free port: outgoing
 * announcements still work and peers can register back over HTTP.
 */
internal fun openLocalSendDiscoverySocket(
    preferredPort: Int = LocalSendProtocol.DEFAULT_PORT
): MulticastSocket {
    fun attempt(port: Int): MulticastSocket {
        val ms = MulticastSocket(null as SocketAddress?)
        try {
            ms.reuseAddress = true
            ms.bind(InetSocketAddress(port))
            return ms
        } catch (e: Exception) {
            runCatching { ms.close() }
            throw e
        }
    }
    return try {
        attempt(preferredPort)
    } catch (preferred: Exception) {
        if (preferredPort == 0) throw preferred
        try {
            attempt(0)
        } catch (_: Exception) {
            throw preferred
        }
    }
}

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
    private val scanning = AtomicBoolean(false)
    @Volatile private var sockets: List<BoundSocket> = emptyList()
    @Volatile private var scanExecutor: java.util.concurrent.ExecutorService? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private data class BoundSocket(val socket: MulticastSocket, val thread: Thread)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("livrecat-localsend")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            val group = InetAddress.getByName(LocalSendProtocol.MULTICAST_GROUP)
            val bound = ArrayList<BoundSocket>()
            var joinedAny = false
            val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || !iface.supportsMulticast()) continue
                val hasIpv4 = iface.inetAddresses.toList().any { it is Inet4Address }
                if (!hasIpv4) continue
                val ms = runCatching { openLocalSendDiscoverySocket() }.getOrNull() ?: continue
                val joined = runCatching {
                    ms.joinGroup(InetSocketAddress(group, LocalSendProtocol.DEFAULT_PORT), iface)
                }.isSuccess
                if (!joined) {
                    runCatching { ms.close() }
                    continue
                }
                // A multicast socket sends on one interface only; pin it so
                // announcements actually leave through this Wi-Fi adapter.
                runCatching { ms.networkInterface = iface }
                runCatching { ms.timeToLive = 1 }
                val thread = Thread({ receiveLoop(ms) }, "localsend-discovery").apply {
                    isDaemon = true
                    start()
                }
                bound += BoundSocket(ms, thread)
                joinedAny = true
            }
            if (!joinedAny) {
                val ms = openLocalSendDiscoverySocket()
                runCatching { ms.joinGroup(group) }
                runCatching { ms.timeToLive = 1 }
                val thread = Thread({ receiveLoop(ms) }, "localsend-discovery").apply {
                    isDaemon = true
                    start()
                }
                bound += BoundSocket(ms, thread)
            }
            sockets = bound
        } catch (e: Exception) {
            running.set(false)
            closeSockets()
            runCatching { multicastLock?.release() }
            multicastLock = null
            throw e
        }
    }

    /** Sends the protocol's three-announcement burst on every local interface. */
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
                    val group = InetAddress.getByName(LocalSendProtocol.MULTICAST_GROUP)
                    for (item in sockets) {
                        val packet = DatagramPacket(
                            bytes, bytes.size, group, LocalSendProtocol.DEFAULT_PORT
                        )
                        runCatching { item.socket.send(packet) }
                    }
                }
            }
        }, "localsend-announce").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Probes the local /24 subnets with POST /api/localsend/v2/register, the
     * protocol's fallback for networks that do not pass UDP multicast. Those
     * requests also announce LivreCat to the other device, so the fallback
     * works for both sending and receiving.
     */
    fun scanSubnet() {
        if (!running.get() || !scanning.compareAndSet(false, true)) return
        val localIps = localIpv4Addresses()
        if (localIps.isEmpty()) {
            scanning.set(false)
            return
        }
        val localPort = portProvider()
        val executor = Executors.newFixedThreadPool(24) { runnable ->
            Thread(runnable, "localsend-scan").apply { isDaemon = true }
        }
        scanExecutor = executor
        Thread({
            try {
                val own = localIps.mapNotNull { it.hostAddress }.toSet()
                val found = ConcurrentHashMap.newKeySet<String>()
                val targets = LinkedHashSet<String>()
                for (address in localIps) {
                    val bytes = address.address
                    if (bytes.size != 4) continue
                    val prefix = "${bytes[0].toInt() and 0xFF}." +
                        "${bytes[1].toInt() and 0xFF}." +
                        "${bytes[2].toInt() and 0xFF}"
                    for (last in 1..254) {
                        val host = "$prefix.$last"
                        if (host !in own) targets += host
                    }
                }
                for (host in targets) {
                    if (!running.get()) break
                    val submitted = runCatching {
                        executor.execute {
                            if (!running.get()) return@execute
                            val device = LocalSendClient.discoverAt(
                                host = host,
                                port = LocalSendProtocol.DEFAULT_PORT,
                                protocol = "https",
                                identity = identity,
                                alias = alias,
                                deviceModel = deviceModel,
                                localPort = localPort
                            )
                            if (device != null && running.get() && found.add(device.fingerprint)) {
                                listener.onDevice(device)
                            }
                        }
                    }.isSuccess
                    if (!submitted) break
                }
                executor.shutdown()
                while (running.get() && !executor.awaitTermination(200, TimeUnit.MILLISECONDS)) {
                    // Wait for the probes to finish or the screen to close.
                }
                if (!running.get()) executor.shutdownNow()
            } catch (_: Exception) {
                runCatching { executor.shutdownNow() }
            } finally {
                scanning.set(false)
                if (scanExecutor === executor) scanExecutor = null
            }
        }, "localsend-scan-dispatcher").apply {
            isDaemon = true
            start()
        }
    }

    private fun localIpv4Addresses(): List<Inet4Address> {
        val result = LinkedHashSet<Inet4Address>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
            ?: return emptyList()
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val name = iface.name.lowercase()
            // Skip cellular/VPN adapters: only the local Wi-Fi/LAN subnet is useful.
            if (listOf("rmnet", "ccmni", "pdp", "tun", "dummy").any { name.startsWith(it) }) continue
            for (address in iface.inetAddresses.toList()) {
                if (address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress) {
                    result += address
                }
            }
        }
        return result.toList()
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

    private fun closeSockets() {
        val current = sockets
        sockets = emptyList()
        for (item in current) {
            runCatching { item.socket.close() }
            item.thread.interrupt()
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        closeSockets()
        scanExecutor?.shutdownNow()
        scanExecutor = null
        runCatching { multicastLock?.release() }
        multicastLock = null
    }
}
