package com.pluxy.onde

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

internal class AcousticCalibration(context: Context, private val stream: LiveStream) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val micSource = if (android.media.audiofx.AutomaticGainControl.isAvailable()) MediaRecorder.AudioSource.MIC
        else if (manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true")
        MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
    private val micDevice = manager
        .getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }

    enum class Kind { CAST, BLUETOOTH, PC }
    data class Target(val name: String, val kind: Kind, val id: String? = null,
                      val delayMs: Int = 0, val device: AudioDeviceInfo? = null)
    data class Reading(val target: Target, val latency: Int?, val correction: Int? = null)

    companion object {
        // Choose among the actual Cast buffer settings. For each one, bring
        // adjustable receivers to the earliest common reachable arrival time.
        fun compare(readings: List<Reading>, castStepMs: Int = 1024): List<Reading> {
            val valid = readings.filter { it.latency != null }
            if (valid.size < 2) return readings
            val arrivalsNow = valid.map { requireNotNull(it.latency) }
            if (arrivalsNow.max() - arrivalsNow.min() <= 10) return readings
            val cast = valid.firstOrNull { it.target.kind == Kind.CAST }
            val candidates = if (cast == null) 0..0 else 0..LiveStream.MAX_DELAY_SEGMENTS
            var best = readings
            var bestSpread = Int.MAX_VALUE
            var bestTime = Int.MAX_VALUE
            for (segments in candidates) {
                val castDelay = segments * castStepMs
                fun baseline(r: Reading) = requireNotNull(r.latency) - r.target.delayMs
                val time = valid.maxOf { baseline(it) + when (it.target.kind) {
                    Kind.CAST -> castDelay
                    Kind.PC -> -75
                    Kind.BLUETOOTH -> 0
                } }
                val arrivals = mutableListOf<Int>()
                val plan = readings.map { r ->
                    if (r.latency == null) return@map r
                    val desired = when (r.target.kind) {
                        Kind.CAST -> castDelay
                        Kind.BLUETOOTH -> 0
                        Kind.PC -> (time - baseline(r)).coerceIn(-75, 60000)
                    }
                    val change = abs(desired - r.target.delayMs) > 10
                    arrivals.add(if (change) baseline(r) + desired else r.latency)
                    r.copy(correction = desired.takeIf { change })
                }
                val spread = arrivals.max() - arrivals.min()
                if (spread < bestSpread || (spread == bestSpread && time < bestTime)) {
                    best = plan
                    bestSpread = spread
                    bestTime = time
                }
            }
            return best
        }
    }

    suspend fun measure(targets: List<Target>, status: (Target, Int) -> Unit, result: (Reading) -> Unit) =
        withContext(Dispatchers.IO) {
            CalibrationMic(micDevice, micSource).use { mic ->
                check(mic.ready()) { "Horloge du micro indisponible." }
                for (target in targets) {
                    status(target, 1)
                    val first = sample(mic, target)
                    delay(240)
                    status(target, 2)
                    val second = sample(mic, target)
                    android.util.Log.i("OndeCalibration", "${target.kind} measures=$first,$second ms")
                    val tolerance = if (target.kind == Kind.BLUETOOTH) 100 else 25
                    var average = confirmed(first, second, tolerance)
                    if (average == null && (first != null || second != null)) {
                        delay(240)
                        status(target, 3)
                        val third = sample(mic, target)
                        val nearest = listOfNotNull(first, second, third).sorted().zipWithNext().minByOrNull { it.second - it.first }
                        average = nearest?.let { confirmed(it.first, it.second, tolerance) }
                    }
                    result(Reading(target, average))
                }
            }
        }

    private fun confirmed(a: Int?, b: Int?, tolerance: Int) =
        if (a != null && b != null && abs(a - b) <= tolerance) (a + b) / 2 else null

    private suspend fun sample(mic: CalibrationMic, target: Target): Int? {
        return try {
            if (target.kind == Kind.BLUETOOTH) bluetooth(mic, target.device ?: return null)
            else {
                val emission = stream.requestTone(target.id)
                try {
                    val sent = withTimeoutOrNull(2500) { emission.sentAt.await() } ?: return null
                    val wait = if (target.kind == Kind.CAST) 25000L + target.delayMs else target.delayMs.coerceAtLeast(0) + 3600L
                    mic.measure(sent, wait)
                } finally { stream.cancelTone() }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            null
        }
    }

    private suspend fun bluetooth(mic: CalibrationMic, device: AudioDeviceInfo): Int? {
        val format = AudioFormat.Builder().setSampleRate(CalibrationTone.SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val leadFrames = CalibrationTone.SAMPLE_RATE
        val cue = ShortArray(leadFrames + CalibrationTone.samples.size)
        for (i in 0 until leadFrames) cue[i] = CalibrationTone.warmup(i)
        CalibrationTone.samples.copyInto(cue, leadFrames)
        val track = AudioTrack.Builder().setAudioFormat(format).setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(cue.size * 2)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build()).build()
        try {
            if (!track.setPreferredDevice(device) || track.write(cue, 0, cue.size) != cue.size) return null
            val sent = System.nanoTime() + 1000000000L
            track.play()
            delay(180)
            if (track.routedDevice?.id != device.id) return null
            return mic.measure(sent, 4200)
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }
}

@SuppressLint("MissingPermission")
private class CalibrationMic(micDevice: AudioDeviceInfo?, source: Int) : AutoCloseable {
    private val rate = CalibrationTone.MIC_RATE
    private val nanos = 1000000000L
    private val lock = Any()
    private val history = ShortArray(rate * 4)
    private var frame = 0L
    private var clock = 0L
    @Volatile private var running = true
    private val recorder = AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT, maxOf(4096, AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2))

    private val gainControl = if (source == MediaRecorder.AudioSource.MIC) runCatching {
        android.media.audiofx.AutomaticGainControl.create(recorder.audioSessionId)?.also { it.enabled = true }
    }.getOrNull() else null
    private val thread: Thread

    init {
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Micro indisponible." }
            if (micDevice != null) recorder.setPreferredDevice(micDevice)
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Micro indisponible." }
        } catch (error: Exception) {
            gainControl?.release()
            recorder.release()
            throw error
        }
        thread = Thread(::record, "Onde microphone").apply { start() }
    }

    private fun record() {
        val buffer = ShortArray(1024)
        val stamp = AudioTimestamp()
        while (running) {
            val count = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
            if (count < 0) break
            if (count == 0) continue
            val available = recorder.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
            synchronized(lock) {
                for (i in 0 until count) history[((frame + i) % history.size).toInt()] = buffer[i]
                frame += count
                if (available) clock = stamp.nanoTime - stamp.framePosition * nanos / rate
            }
        }
        running = false
    }

    suspend fun ready(): Boolean = withTimeoutOrNull(1600) {
        while (running && synchronized(lock) { clock == 0L }) delay(50)
        running
    } == true

    private data class Snapshot(val time: Long, val pcm: ShortArray)

    private fun snapshot(from: Long): Snapshot? = synchronized(lock) {
        val start = maxOf(0, frame - history.size, (from - clock) * rate / nanos)
        val count = minOf(frame - start, rate * 2L).toInt()
        if (count < rate * (CalibrationTone.LENGTH_MS + 110) / 1000) return@synchronized null
        Snapshot(clock + start * nanos / rate, ShortArray(count) { history[((start + it) % history.size).toInt()] })
    }

    suspend fun measure(sent: Long, timeout: Long): Int? = withTimeoutOrNull(timeout) {
        var from = sent
        var peak = 0
        try {
            while (running) {
                val section = snapshot(from)
                if (section != null) {
                    peak = maxOf(peak, section.pcm.maxOf { abs(it.toInt()) })
                    val index = CalibrationTone.detect(section.pcm)
                    if (index != null) {
                        val milliseconds = (section.time + index * nanos / rate - sent) / 1000000
                        if (milliseconds >= 0) return@withTimeoutOrNull milliseconds.toInt()
                    }
                    from = maxOf(from, section.time + section.pcm.size * nanos / rate - ((CalibrationTone.LENGTH_MS + 110) * 1000000L))
                }
                delay(175)
            }
            null
        } finally { android.util.Log.d("OndeCalibration", "Mic peak=$peak") }
    }

    override fun close() {
        running = false
        runCatching { recorder.stop() }
        thread.join(500)
        gainControl?.release()
        recorder.release()
    }
}
