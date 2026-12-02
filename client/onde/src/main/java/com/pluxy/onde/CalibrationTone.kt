package com.pluxy.onde

import kotlinx.coroutines.CompletableDeferred
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal object CalibrationTone {
    private const val LENGTH = 0.144
    const val SAMPLE_RATE = 48000
    const val MIC_RATE = 16000
    private const val STEP = 4
    private const val ANALYSIS_RATE = MIC_RATE / STEP
    val samples = ShortArray((LENGTH * SAMPLE_RATE).toInt()) { sample ->
        val t = sample.toDouble() / SAMPLE_RATE
        val envelope = 0.5 - 0.5 * cos(2 * PI * t / LENGTH)
        (6200 * envelope * sin(2 * PI * (480 * t + 620 * t * t / LENGTH))).roundToInt().toShort()
    }
    private val reference = FloatArray((LENGTH * ANALYSIS_RATE).toInt()) { index ->
        samples[index * (SAMPLE_RATE / ANALYSIS_RATE)].toFloat()
    }
    private val energy = reference.sumOf { (it * it).toDouble() }

    fun detect(pcm: ShortArray): Int? {
        val decimated = FloatArray(pcm.size / STEP) { index ->
            val at = index * STEP
            (pcm[at].toInt() + pcm[at + 1] + pcm[at + 2] + pcm[at + 3]) / STEP.toFloat()
        }
        if (decimated.size < reference.size) return null
        var maxScore = 0.0
        var best = 0
        for (start in 0..decimated.size - reference.size) {
            var dot = 0.0
            var signal = 0.0
            for (index in reference.indices) {
                val value = decimated[start + index]
                dot += reference[index] * value
                signal += value * value
            }
            if (signal < reference.size * 90.0 * 90.0) continue
            val score = abs(dot) / sqrt(signal * energy)
            if (score > maxScore) {
                maxScore = score
                best = start
            }
        }
        return (best * STEP).takeIf { maxScore >= 0.43 }
    }
}

internal class TestEmission(val pcId: String?) {
    val sentAt = CompletableDeferred<Long>()
    private var frame = 0

    @Synchronized
    fun fill(buffer: ByteBuffer, bytes: Int, time: Long): Boolean {
        if (frame == 0) sentAt.complete(time)
        for (offset in 0 until bytes - 3 step 4) {
            val sample = CalibrationTone.samples.getOrNull(frame++) ?: 0
            buffer.putShort(offset, sample)
            buffer.putShort(offset + 2, sample)
        }
        return frame >= CalibrationTone.samples.size
    }
}
