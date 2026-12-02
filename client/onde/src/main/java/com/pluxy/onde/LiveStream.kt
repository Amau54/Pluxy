package com.pluxy.onde

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A short rolling HLS playlist for Cast and a continuous ADTS stream for browsers. */
internal class LiveStream(address: Inet4Address, private val page: ByteArray, private val levels: OutputLevels) : AutoCloseable {
    private val server = ServerSocket(0, 12, address)
    private val path = "/" + UUID.randomUUID().toString() + "/"
    val url = "http://${address.hostAddress}:${server.localPort}$path"
    data class Listener(val address: String, val kind: String)
    private val authorizedVolumeReceivers = ConcurrentHashMap.newKeySet<String>()

    fun allowVolume(id: String) {
        if (id.matches(pcIdPattern)) authorizedVolumeReceivers.add(id)
    }

    private val browsers = mutableMapOf<Socket, Listener>()

    fun listeners(): List<Listener> = synchronized(browsers) {
        browsers.values.distinct().sortedBy { it.address }
    }

    private val clients = mutableSetOf<Socket>()
    private val workers = ThreadPoolExecutor(0, 12, 15, TimeUnit.SECONDS, SynchronousQueue())
    private val lock = Object()
    private val pcmLock = Object()
    private val pcmSlots = Semaphore(5)
    private data class PcmBlock(val bytes: ByteArray, val time: Long)
    private val pcmHistory = arrayOfNulls<PcmBlock>(32)
    private val pcmReceivers = ConcurrentHashMap<Socket, String>()
    private val calibration = AtomicReference<TestEmission?>()

    val pcNames = ConcurrentHashMap<String, String>()

    fun activePcIds() = pcmReceivers.values.toSet()

    fun requestTone(pcId: String?): TestEmission =
        TestEmission(pcId).also { check(calibration.compareAndSet(null, it)) }

    fun cancelTone() { calibration.getAndSet(null)?.sentAt?.cancel() }

    fun castTone(buffer: ByteBuffer, bytes: Int, time: Long) {
        val current = calibration.get()?.takeIf { it.pcId == null } ?: return
        if (current.fill(buffer, bytes, time)) calibration.compareAndSet(current, null)
    }
    private var pcmSequence = 0L
    private data class Segment(val aac: ByteArray, val mp4: ByteArray)
    private val segments = LinkedHashMap<Long, Segment>()
    private var sequence = 0L
    private val radioLock = Object()
    private val radioFrames = arrayOfNulls<ByteArray>(64)
    private var trimGeneration = 0L
    private var discardUntil = 0L
    private var castReaders = 0

    fun trimCastQueue(milliseconds: Int): Boolean = synchronized(radioLock) {
        if (castReaders == 0 || milliseconds < 80) return@synchronized false
        discardUntil = radioSequence + milliseconds.coerceAtMost(2200) * 48 / 1024
        trimGeneration++
        true
    }

    private var radioSequence = 0L
    private val pending = ByteArrayOutputStream()
    private val frames = ArrayList<ByteArray>(48)
    @Volatile var ready = false
        private set

    fun start() = Thread({
        while (!server.isClosed) {
            val socket = try { server.accept() } catch (_: java.io.IOException) { break }
            synchronized(clients) {
                if (server.isClosed) socket.close() else {
                    clients.add(socket)
                    try {
                        workers.execute {
                            try { socket.use { handle(it) } } catch (_: java.io.IOException) {
                                // Receivers routinely close requests when seeking the live edge.
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                            } finally {
                                synchronized(browsers) { browsers.remove(socket) }
                                synchronized(clients) { clients.remove(socket) }
                            }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        clients.remove(socket)
                        socket.close()
                    }
                }
            }
        }
    }, "Onde HTTP").start()

    @Volatile var streamingSender: StreamingSender? = null
    fun append(payload: ByteArray) {
        streamingSender?.send(payload)
        val size = payload.size + 7
        // AAC-LC, 48 kHz (index 3), two channels, one raw data block.
        val adts = byteArrayOf(-1, 0xf1.toByte(), 0x4c, (0x80 or (size shr 11)).toByte(),
            (size shr 3).toByte(), ((size shl 5) or 31).toByte(), 0xfc.toByte()) + payload
        synchronized(radioLock) {
            radioFrames[(radioSequence++ % radioFrames.size).toInt()] = adts
            radioLock.notifyAll()
        }
        pending.write(adts)
        frames.add(payload)
        if (frames.size < 48) return
        val segment = Segment(pending.toByteArray(), FragmentedAudio.segment(sequence, frames))
        synchronized(lock) {
            segments[sequence++] = segment
            if (segments.size > 12 + MAX_DELAY_SEGMENTS) segments.remove(segments.keys.first())
            ready = sequence >= 3
            lock.notifyAll()
        }
        pending.reset()
        frames.clear()
    }

    fun appendPcm(buffer: ByteBuffer, count: Int, time: Long) {
        if (count < 4 || pcmSlots.availablePermits() == 5) return
        val samples = ByteArray(count - count % 4)
        val view = buffer.duplicate()
        view.position(0)
        view.get(samples)
        synchronized(pcmLock) {
            pcmHistory[(pcmSequence++ % pcmHistory.size).toInt()] = PcmBlock(samples, time)
            pcmLock.notifyAll()
        }
    }

    private fun continuousPcm(out: OutputStream, pcId: String?) {
        var next = synchronized(pcmLock) { pcmSequence }
        while (!server.isClosed) {
            val chunk = synchronized(pcmLock) {
                while (next >= pcmSequence && !server.isClosed) pcmLock.wait()
                if (server.isClosed) return
                if (next < pcmSequence - pcmHistory.size) next = pcmSequence - 1
                checkNotNull(pcmHistory[(next++ % pcmHistory.size).toInt()])
            }
            val current = calibration.get()?.takeIf { pcId != null && it.pcId == pcId }
            val audio = if (current == null) chunk.bytes else chunk.bytes.copyOf().also { copy ->
                val buffer = ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN)
                if (current.fill(buffer, copy.size, chunk.time)) calibration.compareAndSet(current, null)
            }
            out.write(audio)
            out.flush()
        }
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 4000
        val input = socket.getInputStream().buffered()
        val header = ByteArrayOutputStream()
        var suffix = 0
        while (header.size() < 8192) {
            val ch = input.read()
            if (ch < 0) return
            header.write(ch)
            suffix = (suffix shl 8) or ch
            if (suffix == 0x0d0a0d0a) break
        }
        if (suffix != 0x0d0a0d0a) return
        val raw = header.toString("US-ASCII")
        val request = raw.substringBefore("\r\n").split(' ')
        fun noteBrowser() {
            val agent = raw.lineSequence().firstOrNull { it.startsWith("User-Agent:", true) }.orEmpty().lowercase()
            val kind = when {
                "iphone" in agent || "android" in agent && "mobile" in agent -> "Téléphone"
                "ipad" in agent || "android" in agent -> "Tablette"
                "windows" in agent || "macintosh" in agent || "x11" in agent -> "Ordinateur"
                else -> "Appareil Wi-Fi"
            }
            synchronized(browsers) { browsers[socket] = Listener(socket.inetAddress.hostAddress.orEmpty(), kind) }
        }
        val method = request.firstOrNull()
        val requestTarget = request.getOrNull(1).orEmpty()
        val target = requestTarget.substringBefore('?')
        val delay = requestTarget.substringAfter("?delay=", "").toIntOrNull()?.coerceIn(0, MAX_DELAY_SEGMENTS) ?: 0
        val delayQuery = if (delay == 0) "" else "?delay=$delay"
        val out = socket.getOutputStream().buffered()
        fun reply(status: String, type: String, body: ByteArray = byteArrayOf(), continuous: Boolean = false) {
            val length = if (continuous) "" else "Content-Length: ${body.size}\r\n"
            out.write(("HTTP/1.1 $status\r\nContent-Type: $type\r\n${length}Connection: close\r\n" +
                "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Private-Network: true\r\n" +
                "Access-Control-Allow-Headers: Range, Content-Type\r\n" +
                "Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\nCache-Control: no-store\r\n\r\n").toByteArray())
            if (method != "HEAD") out.write(body)
            out.flush()
        }
        if (!target.startsWith(path)) { reply("404 Not Found", "text/plain"); return }
        if (method == "OPTIONS") { reply("204 No Content", "text/plain"); return }
        val resource = target.removePrefix(path)
        val control = resource.substringBefore('/')
        val pc = resource.substringAfter('/', "").takeIf {
            control in setOf("volume", "sync") && it.matches(pcIdPattern)
        }
        if (pc != null) {
            if (pc !in authorizedVolumeReceivers) {
                reply("404 Not Found", "text/plain")
                return
            }
            when (method) {
                "GET", "HEAD" -> {
                    val value = if (control == "volume") levels.get(pc) else levels.delay(pc)
                    if (value == null) reply("204 No Content", "text/plain")
                    else reply("200 OK", "text/plain", value.toString().toByteArray())
                }
                "POST" -> {
                    val origin = raw.lineSequence().firstOrNull { it.startsWith("Origin:", true) }
                        ?.substringAfter(':')?.trim()
                    if (origin != url.removeSuffix(path)) {
                        reply("403 Forbidden", "text/plain")
                        return
                    }
                    val value = requestTarget.substringAfter("?value=", "").toIntOrNull()
                    val limits = if (control == "volume") 0..100 else -75..60000
                    if (value == null || value !in limits) reply("400 Bad Request", "text/plain")
                    else {
                        if (control == "volume") levels.set(pc, value) else levels.setDelay(pc, value)
                        reply("204 No Content", "text/plain")
                    }
                }
                else -> reply("405 Method Not Allowed", "text/plain")
            }
            return
        }
        if (method !in setOf("GET", "HEAD")) { reply("405 Method Not Allowed", "text/plain"); return }
        when (resource) {
            "" -> reply("200 OK", "text/html; charset=utf-8", page)
            "live.pcm" -> {
                if (method == "HEAD") {
                    reply("200 OK", "application/octet-stream", continuous = true)
                } else if (!pcmSlots.tryAcquire()) {
                    reply("503 Service Unavailable", "text/plain")
                } else {
                    try {
                        socket.tcpNoDelay = true
                        reply("200 OK", "application/octet-stream", continuous = true)
                        noteBrowser()
                        val pcId = requestTarget.substringAfter("?pc=", "").takeIf { it in authorizedVolumeReceivers }
                        if (pcId != null) pcmReceivers[socket] = pcId
                        continuousPcm(out, pcId)
                    } finally {
                        pcmReceivers.remove(socket)
                        pcmSlots.release()
                    }
                }
            }
            "live.aac", "cast-live.aac" -> {
                reply("200 OK", "audio/aac", continuous = true)
                if (method == "GET") {
                    val cast = resource == "cast-live.aac"
                    if (!cast) noteBrowser()
                    synchronized(radioLock) { if (cast) castReaders++ }
                    try { continuousAudio(out, cast) } finally { synchronized(radioLock) { if (cast) castReaders-- } }
                }
            }
            "cast.m3u8" -> reply("200 OK", PLAYLIST_TYPE,
                ("#EXTM3U\n#EXT-X-VERSION:7\n" +
                    "#EXT-X-STREAM-INF:BANDWIDTH=220000,CODECS=\"mp4a.40.2\"\ncast-audio.m3u8$delayQuery\n").toByteArray())
            "init.mp4" -> reply("200 OK", "audio/mp4", FragmentedAudio.initialization)
            "live.m3u8", "cast-audio.m3u8" -> {
                val fragmented = resource == "cast-audio.m3u8"
                val extension = if (fragmented) "m4s" else "aac"
                val playlist = synchronized(lock) {
                    val availableDelay = minOf(delay, (segments.size - 3).coerceAtLeast(0))
                    val ids = segments.keys.toList().dropLast(availableDelay).takeLast(6)
                    buildString {
                        append("#EXTM3U\n#EXT-X-VERSION:${if (fragmented) 7 else 3}\n#EXT-X-TARGETDURATION:1\n")
                        append("#EXT-X-MEDIA-SEQUENCE:${ids.firstOrNull() ?: 0}\n")
                        if (fragmented) append("#EXT-X-MAP:URI=\"init.mp4\"\n")
                        for (id in ids) append("#EXTINF:1.024,\n$id.$extension\n")
                    }
                }
                reply("200 OK", PLAYLIST_TYPE, playlist.toByteArray())
            }
            else -> {
                val id = resource.substringBefore('.').toLongOrNull()
                val segment = synchronized(lock) { segments[id] }
                when {
                    id == null || segment == null -> reply("404 Not Found", "text/plain")
                    resource == "$id.aac" -> reply("200 OK", "audio/aac", timestampTag(id) + segment.aac)
                    resource == "$id.m4s" -> reply("200 OK", "audio/mp4", segment.mp4)
                    else -> reply("404 Not Found", "text/plain")
                }
            }
        }
    }

    private fun continuousAudio(out: OutputStream, cast: Boolean) {
        var generation = synchronized(radioLock) { trimGeneration }
        var next = synchronized(radioLock) { radioSequence }
        while (!server.isClosed) {
            val bytes = synchronized(radioLock) {
                if (cast && generation != trimGeneration) {
                    generation = trimGeneration
                    next = maxOf(next, discardUntil)
                }
                while (next >= radioSequence && !server.isClosed) radioLock.wait()
                if (server.isClosed) return
                next = maxOf(next, radioSequence - radioFrames.size)
                requireNotNull(radioFrames[(next++ % radioFrames.size).toInt()])
            }
            out.write(bytes)
            out.flush()
        }
    }

    // HLS packed audio carries a 33-bit MPEG timestamp in an ID3 PRIV frame.
    private fun timestampTag(id: Long): ByteArray {
        val owner = "com.apple.streaming.transportStreamTimestamp".toByteArray()
        val size = owner.size + 9
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeBytes("ID3"); it.write(byteArrayOf(3, 0, 0, 0, 0, 0, (size + 10).toByte()))
            it.writeBytes("PRIV"); it.writeInt(size); it.writeShort(0)
            it.write(owner); it.writeByte(0); it.writeLong((id * 92160L) and 0x1ffffffffL)
        }
        return bytes.toByteArray()
    }

    override fun close() {
        cancelTone()
        server.close()
        synchronized(radioLock) { radioLock.notifyAll() }
        synchronized(lock) { lock.notifyAll() }
        synchronized(pcmLock) { pcmLock.notifyAll() }
        synchronized(clients) { clients.forEach { runCatching { it.close() } } }
        workers.shutdownNow()
    }

    companion object {
        private val pcIdPattern = Regex("[a-f0-9]{16}")
        const val MAX_DELAY_SEGMENTS = 8
        const val PLAYLIST_TYPE = "application/vnd.apple.mpegurl"
    }
}
