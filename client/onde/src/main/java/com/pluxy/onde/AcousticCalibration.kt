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
import kotlin.math.roundToInt

internal class AcousticCalibration(context: Context, private val stream: LiveStream) {
    private val micDevice = context.getSystemService(AudioManager::class.java)
        .getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }

    enum class Kind { CAST, BLUETOOTH, PC }
    data class Target(val name: String, val kind: Kind, val id: String? = null,
                      val delayMs: Int = 0, val device: AudioDeviceInfo? = null)
    data class Reading(val target: Target, val latency: Int?, val correction: Int? = null)

    suspend fun measure(targets: List<Target>, status: (Int, Int, String) -> Unit): List<Reading> =
        withContext(Dispatchers.IO) {
            CalibrationMic(micDevice).use { mic ->
                check(mic.ready()) { "Horloge du micro indisponible." }
                val readings = targets.mapIndexed { index, target ->
                    status(index, 1, target.name)
                    val first = sample(mic, target)
                    delay(240)
                    status(index, 2, target.name)
                    val second = if (first == null) null else sample(mic, target)
                    val average = if (first != null && second != null && abs(first - second) <= 100)
                        (first + second) / 2 else null
                    Reading(target, average)
                }
                // Priority comes from the order shown in the calibration panel.
                val reference = readings.firstOrNull { it.latency != null } ?: return@withContext readings
                readings.map { reading ->
                    if (reading === reference || reading.target.kind != Kind.PC || reading.latency == null) reading
                    else {
                        val proposed = reading.target.delayMs + reference.latency!! - reading.latency
                        val stepped = (proposed / 25.0).roundToInt() * 25
                        if (stepped in -75..60000) reading.copy(correction = stepped) else reading
                    }
                }
            }
        }

    private suspend fun sample(mic: CalibrationMic, target: Target): Int? {
        return try {
            if (target.kind == Kind.BLUETOOTH) bluetooth(mic, target.device ?: return null)
            else {
                val emission = stream.requestTone(target.id)
                try {
                    val sent = withTimeoutOrNull(2500) { emission.sentAt.await() } ?: return null
                    val wait = if (target.kind == Kind.CAST) 17000L else target.delayMs.coerceAtLeast(0) + 3600L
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
        val track = AudioTrack.Builder().setAudioFormat(format).setTransferMode(AudioTrack.MODE_STREAM)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build()).build()
        try {
            if (!track.setPreferredDevice(device)) return null
            val silence = ShortArray(1024)
            track.play()
            track.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
            repeat(8) {
                if (track.routedDevice?.id != device.id) {
                    track.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
                    delay(45)
                }
            }
            if (track.routedDevice?.id != device.id) return null
            val sent = System.nanoTime()
            val tone = CalibrationTone.samples
            if (track.write(tone, 0, tone.size, AudioTrack.WRITE_BLOCKING) != tone.size) return null
            return mic.measure(sent, 3000)
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }
}

@SuppressLint("MissingPermission")
private class CalibrationMic(micDevice: AudioDeviceInfo?) : AutoCloseable {
    private val rate = CalibrationTone.MIC_RATE
    private val nanos = 1000000000L
    private val lock = Any()
    private val history = ShortArray(rate * 4)
    private var frame = 0L
    private var clock = 0L
    @Volatile private var running = true
    private val recorder = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT, maxOf(4096, AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2))

    private val thread: Thread

    init {
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Micro indisponible." }
            if (micDevice != null) recorder.setPreferredDevice(micDevice)
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Micro indisponible." }
        } catch (error: Exception) {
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
        val count = minOf(frame - start, rate.toLong()).toInt()
        if (count < rate / 6) return@synchronized null
        Snapshot(clock + start * nanos / rate, ShortArray(count) { history[((start + it) % history.size).toInt()] })
    }

    suspend fun measure(sent: Long, timeout: Long): Int? = withTimeoutOrNull(timeout) {
        var from = sent
        while (running) {
            val section = snapshot(from)
            if (section != null) {
                val index = CalibrationTone.detect(section.pcm)
                if (index != null) {
                    val milliseconds = (section.time + index * nanos / rate - sent) / 1000000
                    if (milliseconds >= 0) return@withTimeoutOrNull milliseconds.toInt()
                }
                from = maxOf(from, section.time + section.pcm.size * nanos / rate - 160000000)
            }
            delay(175)
        }
        null
    }

    override fun close() {
        running = false
        runCatching { recorder.stop() }
        thread.join(500)
        recorder.release()
    }
}
