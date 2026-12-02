package com.pluxy.onde

import android.annotation.SuppressLint
import android.media.*
import android.media.projection.MediaProjection
import kotlin.math.abs

internal object PlaybackCapture {
    @SuppressLint("MissingPermission")
    fun run(
        projection: MediaProjection,
        stream: LiveStream,
        running: () -> Boolean,
        gainPercent: () -> Int,
        level: (Float) -> Unit,
    ) {
        val capture = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
        val format = AudioFormat.Builder().setSampleRate(48000)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        val minimum = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val recorder = AudioRecord.Builder().setAudioFormat(format)
            .setAudioPlaybackCaptureConfig(capture).setBufferSizeInBytes(maxOf(minimum * 2, 16384)).build()
        try {
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            try {
                val encoded = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48000, 2)
                encoded.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                encoded.setInteger(MediaFormat.KEY_BIT_RATE, 160000)
                encoder.configure(encoded, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                recorder.startRecording()
                check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                val info = MediaCodec.BufferInfo()
                var samples = 0L
                while (running()) {
                    val slot = encoder.dequeueInputBuffer(10000)
                    if (slot >= 0) {
                        val buffer = checkNotNull(encoder.getInputBuffer(slot))
                        buffer.clear()
                        val count = recorder.read(buffer, minOf(4096, buffer.capacity()), AudioRecord.READ_BLOCKING)
                        check(count >= 0) { "Capture audio interrompue" }
                        buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        val gain = gainPercent()
                        var peak = 0
                        for (offset in 0 until count - 1 step 2) {
                            val sample = buffer.getShort(offset).toInt()
                            peak = maxOf(peak, abs(sample))
                            if (gain != 100) buffer.putShort(offset, (sample * gain / 100).toShort())
                        }
                        level(peak / 32768f)
                        val capturedAt = System.nanoTime()
                        stream.appendPcm(buffer, count, capturedAt)
                        if (count > 0) stream.castTone(buffer, count, capturedAt)
                        encoder.queueInputBuffer(slot, 0, count, samples * 1000000 / 48000, 0)
                        samples += count / 4
                    }
                    var index = encoder.dequeueOutputBuffer(info, 0)
                    while (index >= 0 || index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (index >= 0) {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                val data = checkNotNull(encoder.getOutputBuffer(index))
                                data.position(info.offset)
                                val frame = ByteArray(info.size)
                                data.get(frame)
                                stream.append(frame)
                            }
                            encoder.releaseOutputBuffer(index, false)
                        }
                        index = encoder.dequeueOutputBuffer(info, 0)
                    }
                }
            } finally { encoder.release() }
        } finally { recorder.release() }
    }
}
