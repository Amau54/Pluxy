package com.pluxy.onde

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.X509Certificate
import java.util.UUID
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Small Cast V2 platform channel. Only used for volume on endpoints provided
 * by the current Google Cast session and its discovered routes.
 */
internal object CastVolumeChannel {
    data class Endpoint(val address: InetAddress, val port: Int)

    private const val CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
    private const val HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
    const val MULTIZONE = "urn:x-cast:com.google.cast.multizone"
    const val RECEIVER = "urn:x-cast:com.google.cast.receiver"
    private const val MAX_FRAME = 128 * 1024

    // Cast V2 endpoints present appliance certificates rather than web-PKI
    // certificates. This socket factory is isolated to the Cast control channel.
    private val sockets by lazy {
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<X509TrustManager>(object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                    if (chain.isEmpty()) throw java.security.cert.CertificateException("Cast certificate missing")
                }
            }), null)
        }.socketFactory
    }

    fun request(endpoint: Endpoint, namespace: String, payload: JSONObject): JSONObject {
        val sender = "sender-${UUID.randomUUID()}"
        Socket().use { socket ->
            socket.connect(InetSocketAddress(endpoint.address, endpoint.port), 1600)
            socket.soTimeout = 1600
            (sockets.createSocket(socket, endpoint.address.hostAddress, endpoint.port, true) as SSLSocket).use { tls ->
                tls.soTimeout = 1600
                val out = DataOutputStream(tls.outputStream)
                val input = DataInputStream(tls.inputStream)
                send(out, sender, CONNECTION, JSONObject().put("type", "CONNECT"))
                send(out, sender, namespace, payload.put("requestId", 1))
                repeat(24) {
                    val size = input.readInt()
                    if (size !in 1..MAX_FRAME) throw IOException("Invalid Cast frame")
                    val data = ByteArray(size).also { input.readFully(it) }
                    val message = parse(data) ?: return@repeat
                    if (message.first == HEARTBEAT && message.second.optString("type") == "PING") {
                        send(out, sender, HEARTBEAT, JSONObject().put("type", "PONG"))
                    }
                    if (message.first == namespace && message.second.optInt("requestId") == 1) {
                        if (message.second.optString("type") == "INVALID_REQUEST") throw IOException("Cast request refused")
                        return message.second
                    }
                }
            }
        }
        throw IOException("No Cast volume response")
    }

    private fun send(out: DataOutputStream, sender: String, namespace: String, payload: JSONObject) {
        val bytes = ByteArrayOutputStream()
        bytes.write(8); bytes.write(0) // CASTV2_1_0
        bytes.string(2, sender)
        bytes.string(3, "receiver-0")
        bytes.string(4, namespace)
        bytes.write(40); bytes.write(0) // UTF-8 payload
        bytes.string(6, payload.toString())
        out.writeInt(bytes.size())
        bytes.writeTo(out)
        out.flush()
    }

    private fun ByteArrayOutputStream.string(field: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        write((field shl 3) or 2)
        var size = bytes.size
        while (size >= 128) {
            write((size and 127) or 128)
            size = size ushr 7
        }
        write(size)
        write(bytes)
    }

    private fun parse(data: ByteArray): Pair<String, JSONObject>? {
        var index = 0
        fun integer(): Int {
            var value = 0
            for (shift in 0..28 step 7) {
                val byte = data.getOrNull(index++)?.toInt()?.and(255) ?: throw IOException("Truncated Cast frame")
                value = value or ((byte and 127) shl shift)
                if (byte < 128) return value
            }
            throw IOException("Invalid Cast field")
        }
        var namespace = ""
        var payload: String? = null
        while (index < data.size) {
            val tag = integer()
            when (tag and 7) {
                0 -> integer()
                2 -> {
                    val size = integer()
                    if (size !in 0..(data.size - index)) throw IOException("Invalid Cast payload")
                    when (tag ushr 3) {
                        4 -> namespace = String(data, index, size, Charsets.UTF_8)
                        6 -> payload = String(data, index, size, Charsets.UTF_8)
                    }
                    index += size
                }
                else -> return null
            }
        }
        return payload?.let { namespace to JSONObject(it) }
    }
}