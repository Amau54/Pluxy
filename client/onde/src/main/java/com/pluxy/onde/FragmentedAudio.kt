package com.pluxy.onde

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** AAC-LC in fragmented MP4. Each HLS segment starts at its own decode timestamp. */
internal object FragmentedAudio {
    private const val TRACK = 1
    private const val SAMPLE_RATE = 48000
    private const val SAMPLES_PER_FRAME = 1024
    private val matrix = intArrayOf(65536, 0, 0, 0, 65536, 0, 0, 0, 1 shl 30)

    val initialization = box("ftyp") {
        writeBytes("iso6"); writeInt(0); writeBytes("iso6mp41")
    } + box("moov") {
        write(full("mvhd") {
            ints(0, 0, SAMPLE_RATE, 0, 65536)
            writeShort(256); write(ByteArray(10)); ints(*matrix)
            write(ByteArray(24)); writeInt(2)
        })
        write(box("trak") {
            write(full("tkhd", 7) {
                ints(0, 0, TRACK, 0, 0, 0, 0)
                writeShort(0); writeShort(0); writeShort(256); writeShort(0)
                ints(*matrix); ints(0, 0)
            })
            write(box("mdia") {
                write(full("mdhd") { ints(0, 0, SAMPLE_RATE, 0); writeShort(0x55c4); writeShort(0) })
                write(full("hdlr") { writeInt(0); writeBytes("soun"); write(ByteArray(13)) })
                write(box("minf") {
                    write(full("smhd") { writeInt(0) })
                    write(box("dinf") { write(full("dref") { writeInt(1); write(full("url ", 1)) }) })
                    write(box("stbl") {
                        write(full("stsd") { writeInt(1); write(sampleEntry()) })
                        for (type in listOf("stts", "stsc", "stco")) write(full(type) { writeInt(0) })
                        write(full("stsz") { ints(0, 0) })
                    })
                })
            })
        })
        write(box("mvex") { write(full("trex") { ints(TRACK, 1, SAMPLES_PER_FRAME, 0, 0) }) })
    }

    private fun sampleEntry() = box("mp4a") {
        write(ByteArray(6)); writeShort(1)
        writeLong(0); writeShort(2); writeShort(16); writeInt(0); writeInt(SAMPLE_RATE shl 16)
        write(full("esds") {
            // ES descriptor, AAC decoder config, AudioSpecificConfig (48 kHz stereo), SL config.
            write(byteArrayOf(3, 25, 0, 1, 0, 4, 17, 0x40, 0x15, 0, 0, 0))
            ints(160000, 160000)
            write(byteArrayOf(5, 2, 0x11, 0x90.toByte(), 6, 1, 2))
        })
    }

    fun segment(id: Long, frames: List<ByteArray>): ByteArray {
        fun header(dataOffset: Int) = box("moof") {
            write(full("mfhd") { writeInt((id + 1).toInt()) })
            write(box("traf") {
                write(full("tfhd", 0x020000) { writeInt(TRACK) })
                write(full("tfdt", 0x01000000) { writeLong(id * frames.size * SAMPLES_PER_FRAME) })
                write(full("trun", 0x000201) {
                    ints(frames.size, dataOffset)
                    for (frame in frames) writeInt(frame.size)
                })
            })
        }
        val offset = header(0).size + 8
        return header(offset) + box("mdat") { for (frame in frames) write(frame) }
    }

    private fun DataOutputStream.ints(vararg values: Int) { values.forEach { writeInt(it) } }
    private fun full(type: String, versionFlags: Int = 0, body: DataOutputStream.() -> Unit = {}) =
        box(type) { writeInt(versionFlags); body() }

    private fun box(type: String, body: DataOutputStream.() -> Unit): ByteArray {
        val payload = ByteArrayOutputStream()
        DataOutputStream(payload).use { it.body() }
        val bytes = ByteArrayOutputStream(payload.size() + 8)
        DataOutputStream(bytes).use { it.writeInt(payload.size() + 8); it.writeBytes(type); payload.writeTo(it) }
        return bytes.toByteArray()
    }
}