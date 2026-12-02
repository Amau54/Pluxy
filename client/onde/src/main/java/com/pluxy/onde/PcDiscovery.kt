package com.pluxy.onde

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.UUID

internal class PcDiscovery(context: Context) {
    data class Player(val id: String, val name: String, val address: InetAddress, val token: String, val signedOffers: Boolean = false)
    private val connections = context.getSystemService(ConnectivityManager::class.java)

    fun find(): List<Player> {
        val nonce = nonce()
        val found = linkedMapOf<String, Player>()
        val network = (listOfNotNull(connections.activeNetwork) + connections.allNetworks).firstOrNull {
            val caps = connections.getNetworkCapabilities(it) ?: return@firstOrNull false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
                connections.getLinkProperties(it)?.linkAddresses?.any { link -> link.address is Inet4Address } == true
        } ?: return emptyList()
        val links = connections.getLinkProperties(network)?.linkAddresses.orEmpty().filter {
            it.address is Inet4Address && it.prefixLength in 1..30
        }

        DatagramSocket().use { socket ->
            network.tryBind(socket)
            socket.broadcast = true
            val directedBroadcasts = links.map { link ->
                val bytes = link.address.address
                for (i in bytes.indices) {
                    val fixedBits = (link.prefixLength - i * 8).coerceIn(0, 8)
                    bytes[i] = (bytes[i].toInt() or (255 ushr fixedBits)).toByte()
                }
                InetAddress.getByAddress(bytes)
            }
            val targets = (directedBroadcasts + InetAddress.getByName("255.255.255.255")).distinct()
            val request = "ONDE_DISCOVER_1\t$nonce"
            var sent = false
            for (target in targets) {
                try {
                    socket.send(request, target)
                    sent = true
                    socket.send("ONDE_DISCOVER_2\t$nonce", target)
                } catch (_: IOException) {
                    // The other broadcast address can still be reachable.
                }
            }
            if (!sent) return emptyList()
            val deadline = SystemClock.elapsedRealtime() + 850
            while (true) {
                val packet = socket.receiveUntil(deadline) ?: break
                val fields = packet.text().split('\t')
                if (packet.port != PORT || fields.size != 5 || fields[0] !in setOf("ONDE_PC_1", "ONDE_PC_2") || fields[1] != nonce) continue
                val (id, token, name) = fields.drop(2)
                if (id.matches(Regex("[a-f0-9]{16}")) && token.matches(Regex("[a-f0-9]{32}")) && name.length in 1..60) {
                    val signed = fields[0] == "ONDE_PC_2"
                    if (signed || id !in found) found[id] = Player(id, name, packet.address, token, signed)
                }
            }
        }
        return found.values.sortedBy { it.name.lowercase() }
    }

    fun offer(player: Player, url: String): String {
        val nonce = nonce()
        val local = InetAddress.getByName(URI(url).host)
        DatagramSocket(InetSocketAddress(local, 0)).use { socket ->
            connections.allNetworks.firstOrNull { network ->
                connections.getLinkProperties(network)?.linkAddresses?.any { it.address == local } == true
            }?.tryBind(socket)
            socket.connect(player.address, PORT)
            val offer = if (player.signedOffers) PcIdentity.signedOffer(nonce, player.token, url)
                else "ONDE_OFFER_1\t$nonce\t${player.token}\t$url"
            socket.send(offer, player.address)
            val deadline = SystemClock.elapsedRealtime() + 1500
            while (true) {
                val packet = socket.receiveUntil(deadline) ?: return "Pas de réponse de ${player.name}"
                when (packet.text()) {
                    "ONDE_ACK_1\t$nonce\tplaying" -> return "Lecture lancée sur ${player.name}"
                    "ONDE_ACK_1\t$nonce\tpending" -> return "Demande envoyée à ${player.name}"
                    "ONDE_ACK_1\t$nonce\tbusy" -> return "Une demande est déjà ouverte sur ${player.name}"
                }
            }
        }
    }

    private fun Network.tryBind(socket: DatagramSocket) {
        try {
            bindSocket(socket)
        } catch (_: IOException) {
            // Android can deny explicit network selection while allowing LAN traffic on the default route.
        }
    }

    private fun DatagramSocket.send(message: String, address: InetAddress) {
        val bytes = message.toByteArray()
        send(DatagramPacket(bytes, bytes.size, address, PORT))
    }

    private fun DatagramSocket.receiveUntil(deadline: Long): DatagramPacket? {
        val remaining = deadline - SystemClock.elapsedRealtime()
        if (remaining <= 0) return null
        soTimeout = remaining.toInt()
        return try { DatagramPacket(ByteArray(1200), 1200).also { receive(it) } }
        catch (_: SocketTimeoutException) { null }
    }

    private fun DatagramPacket.text() = String(data, offset, length, Charsets.UTF_8)
    private fun nonce() = UUID.randomUUID().toString().replace("-", "")

    companion object { private const val PORT = 47832 }
}
