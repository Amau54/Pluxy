package com.pluxy.onde

import com.google.android.gms.cast.framework.CastSession
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class StreamingSender(private val session: CastSession) : AutoCloseable {
    private val random = SecureRandom()
    private val key = ByteArray(16).also(random::nextBytes)
    private val mask = ByteArray(16).also(random::nextBytes)
    private val ssrc = random.nextInt(Int.MAX_VALUE - 1) + 1
    private val request = random.nextInt(Int.MAX_VALUE)
    private val namespace = "urn:x-cast:com.google.cast.webrtc"
    @Volatile private var port = 0
    @Volatile private var closed = false
    @Volatile var status = "Négociation Cast Streaming…"
        private set
    @Volatile private var lastFeedbackMs = 0L
    private var socket: DatagramSocket? = null
    private val address = session.castDevice?.inetAddress
    private val receiverName = session.castDevice?.friendlyName ?: "Cast"
    private var frame = 0
    private var sequence = random.nextInt(65536)
    private var packetCount = 0
    private var octets = 0
    @Volatile var delayMs = MIN_DELAY_MS

    companion object {
        const val MIN_DELAY_MS = 100
        const val STEP_MS = 25
    }
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    fun start() {
        session.setMessageReceivedCallbacks(namespace) { _, _, message ->
            val response = runCatching { JSONObject(message) }.getOrNull()
            if (response?.optString("type") == "ANSWER" && response.optInt("seqNum") == request && !closed) {
                val answer = response.optJSONObject("answer")
                val next = answer?.optInt("udpPort") ?: 0
                if (next in 1..65535 && answer?.optJSONArray("sendIndexes")?.optInt(0, -1) == 0) port = next
                else status = "Offre Cast Streaming refusée"
                android.util.Log.i("OndeStreaming", "ANSWER result=${response.optString("result")} accepted=${port != 0}")
            }
        }
        val audio = JSONObject().put("index", 0).put("type", "audio_source").put("codecName", "aac")
            .put("rtpProfile", "cast").put("rtpPayloadType", 97).put("ssrc", ssrc)
            .put("targetDelay", delayMs).put("channels", 2).put("bitRate", 160000)
            .put("timeBase", "1/48000").put("aesKey", hex(key)).put("aesIvMask", hex(mask))
        val offer = JSONObject().put("castMode", "mirroring").put("supportedStreams", JSONArray().put(audio))
        val message = JSONObject().put("type", "OFFER").put("seqNum", request).put("offer", offer).toString()
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        for (retryAfter in listOf(0L, 500L, 1500L)) {
            main.postDelayed({
                if (!closed && port == 0) {
                    android.util.Log.i("OndeStreaming", "Sending OFFER at +$retryAfter ms")
                    runCatching { session.sendMessage(namespace, message).setResultCallback { result ->
                        android.util.Log.i("OndeStreaming", "OFFER status=${result.statusCode}")
                        if (!result.isSuccess) status = "Offre Cast refusée (${result.statusCode})"
                    } }.onFailure { android.util.Log.w("OndeStreaming", "Cast offer failed", it) }
                }
            }, retryAfter)
        }
    }

    private val negotiationStarted = android.os.SystemClock.elapsedRealtime()
    fun negotiationTimedOut() = port == 0 && android.os.SystemClock.elapsedRealtime() - negotiationStarted >= 2500

    private fun openSocket(): DatagramSocket {
        val udp = DatagramSocket()
        socket = udp
        udp.connect(address, port)
        Thread({
            val report = DatagramPacket(ByteArray(2048), 2048)
            try {
                while (!closed) {
                    report.length = report.data.size
                    udp.receive(report)
                    val bytes = ByteBuffer.wrap(report.data, 0, report.length)
                    while (bytes.remaining() >= 4) {
                        val start = bytes.position()
                        val flags = bytes.get().toInt() and 255
                        val type = bytes.get().toInt() and 255
                        val length = ((bytes.short.toInt() and 65535) + 1) * 4
                        if (flags ushr 6 != 2 || length > report.length - start) break
                        // A report block or CAST feedback identifies our media SSRC.
                        if (length >= 12 && (type == 201 && flags and 31 > 0 || type == 206) &&
                            bytes.getInt(start + 8) == ssrc) {
                            if (lastFeedbackMs == 0L) android.util.Log.i("OndeStreaming", "Retour RTCP du récepteur")
                            lastFeedbackMs = android.os.SystemClock.elapsedRealtime()
                        }
                        bytes.position(start + length)
                    }
                }
            } catch (error: java.io.IOException) {
                if (!closed) android.util.Log.w("OndeStreaming", "Réception RTCP interrompue", error)
            }
        }, "Onde RTCP").apply { isDaemon = true; start() }
        return udp
    }

    @Synchronized fun send(aac: ByteArray) {
        if (closed || port == 0 || address == null) return
        try {
            val udp = socket ?: openSocket()
            fun emit(bytes: ByteArray) = udp.send(DatagramPacket(bytes, bytes.size))
            val timestamp = frame * 1024
            if (frame % 16 == 0) {
                val now = System.currentTimeMillis()
                emit(ByteBuffer.allocate(28).put(0x80.toByte()).put(200.toByte()).putShort(6)
                    .putInt(ssrc).putInt((now / 1000 + 2208988800L).toInt())
                    .putInt(((now % 1000 shl 32) / 1000).toInt()).putInt(timestamp)
                    .putInt(packetCount).putInt(octets).array())
            }
            val nonce = mask.copyOf()
            for (i in 0..3) nonce[8+i] = (nonce[8+i].toInt() xor (frame ushr (24-i*8))).toByte()
            val cipher = Cipher.getInstance("AES/CTR/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(nonce))
            val data = cipher.doFinal(aac)
            val last = (data.size - 1) / 1150
            for (part in 0..last) {
                val offset = part * 1150
                val count = minOf(1150, data.size - offset)
                val packet = ByteBuffer.allocate(19 + count + if (part == 0) 4 else 0)
                    .put(0x80.toByte()).put((97 or if (part == last) 128 else 0).toByte())
                    .putShort(sequence++.toShort()).putInt(timestamp).putInt(ssrc)
                    .put((if (part == 0) 0xc1 else 0xc0).toByte()).put(frame.toByte())
                    .putShort(part.toShort()).putShort(last.toShort()).put(frame.toByte())
                if (part == 0) packet.putShort(0x402).putShort(delayMs.toShort())
                emit(packet.put(data, offset, count).array())
                packetCount++
                octets += count
            }
            if (frame++ == 0) {
                android.util.Log.i("OndeStreaming", "Première trame UDP envoyée")
            }
            status = when {
                lastFeedbackMs == 0L -> "En attente du retour Cast"
                android.os.SystemClock.elapsedRealtime() - lastFeedbackMs > 5000 -> "Retour Cast interrompu"
                else -> "Lecture sur $receiverName"
            }
        } catch (error: Exception) {
            port = 0
            status = "Transport Cast Streaming interrompu"
            android.util.Log.w("OndeStreaming", status, error)
        }
    }

    @Synchronized override fun close() {
        closed = true
        socket?.close()
        runCatching { session.removeMessageReceivedCallbacks(namespace) }
    }
}
