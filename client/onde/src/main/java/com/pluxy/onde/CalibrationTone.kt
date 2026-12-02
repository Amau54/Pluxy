package com.pluxy.onde

import kotlinx.coroutines.CompletableDeferred
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal object CalibrationTone {
    const val SAMPLE_RATE = 48000
    const val MIC_RATE = 16000
    private val notes = intArrayOf(800, 1400, 1000, 1700, 1100, 1500)
    private const val NOTE_MS = 140
    const val LENGTH_MS = NOTE_MS * 6
    private const val NOTE_FRAMES = SAMPLE_RATE * NOTE_MS / 1000
    fun warmup(frame: Int): Short =
        (900 * minOf(frame / 2400.0, 1.0) * sin(2 * PI * 320 * frame / SAMPLE_RATE)).roundToInt().toShort()
    val samples = ShortArray(notes.size * NOTE_FRAMES) { index ->
        val position = index % NOTE_FRAMES
        val edge = minOf(position, NOTE_FRAMES - 1 - position, SAMPLE_RATE / 200)
        val envelope = 0.5 - 0.5 * cos(PI * edge / (SAMPLE_RATE / 200))
        (10500 * envelope * sin(2 * PI * notes[index / NOTE_FRAMES] * position / SAMPLE_RATE)).roundToInt().toShort()
    }

    // Match the order of six pitches. Room reflections and Bluetooth codecs can
    // change the phase of a note without changing which pitch is dominant.
    private const val WINDOW = MIC_RATE / 10
    private const val HOP = MIC_RATE / 200
    private val coefficients = notes.map { 2 * cos(2 * PI * it / MIC_RATE) }

    fun detect(pcm: ShortArray): Int? {
        val windows = (pcm.size - WINDOW) / HOP + 1
        val stride = MIC_RATE * NOTE_MS / 1000 / HOP
        if (windows < stride * notes.size) return null
        val scores = Array(windows) { frame ->
            val start = frame * HOP
            var energy = 0.0
            for (i in start until start + WINDOW) energy += pcm[i].toDouble() * pcm[i]
            val bins = DoubleArray(notes.size) { note ->
                if (energy < WINDOW) return@DoubleArray 0.0
                var prev = 0.0
                var older = 0.0
                val coefficient = coefficients[note]
                for (i in start until start + WINDOW) {
                    val value = pcm[i] + coefficient * prev - older
                    older = prev
                    prev = value
                }
                2 * (prev * prev + older * older - coefficient * prev * older) / (energy * WINDOW)
            }
            // Compare against the other five frequency bands, so distant tones
            // remain visible even with louder speech or low-frequency room noise.
            val total = bins.sum()
            DoubleArray(notes.size) { note -> bins[note] / (0.00005 + total) }
        }
        var best = 0.0
        var position: Int? = null
        for (start in 0..windows - stride * notes.size) {
            var sum = 0.0
            var matches = 0
            for (note in notes.indices) {
                val at = start + note * stride
                val strength = (scores[at + 1][note] + scores[at + 6][note]) / 2
                if (strength >= 0.40) matches++
                sum += strength
            }
            if (matches >= 5 && sum >= notes.size * 0.57 && sum > best) {
                best = sum
                position = start * HOP
            }
        }
        return position
    }
}

internal class TestEmission(val pcId: String?) {
    val sentAt = CompletableDeferred<Long>()
    private val lead = if (pcId == null) CalibrationTone.SAMPLE_RATE else 0
    private var frame = -lead

    @Synchronized
    fun fill(buffer: ByteBuffer, bytes: Int, time: Long): Boolean {
        for (offset in 0 until bytes - 3 step 4) {
            if (frame == 0) sentAt.complete(time + offset / 4 * 1000000000L / CalibrationTone.SAMPLE_RATE)
            val sample = if (frame < 0) CalibrationTone.warmup(frame + lead) else CalibrationTone.samples.getOrNull(frame) ?: 0
            frame++
            buffer.putShort(offset, sample)
            buffer.putShort(offset + 2, sample)
        }
        return frame >= CalibrationTone.samples.size
    }
}
