package com.bimmerpulse.data.drive

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * The compressed stored form of the samples of ONE signal: time deltas and raw bytes, deflated. Times are kept to
 * 10 ms (rounded down); everything else is kept exactly. The number of data bytes may differ between samples.
 *
 * Layout before compression: sample count, the time differences (in 10 ms units), the data lengths, then the data
 * column by column (all first bytes, all second bytes, ...), which compresses much better than sample by sample.
 */
object SampleCodec {
    private const val TIME_UNIT_MS = 10L

    /** [samples] of one signal, in time order. */
    fun encode(samples: List<DriveSample>): ByteArray {
        if (samples.isEmpty()) return ByteArray(0)
        val plain = ByteArrayOutputStream()
        plain.writeNumber(samples.size.toLong())
        var previous = 0L
        for (sample in samples) {
            val time = Math.floorDiv(sample.timeMs, TIME_UNIT_MS)
            plain.writeNumber(time - previous) // signed: the phone's clock may be set back
            previous = time
        }
        samples.forEach { plain.writeNumber(it.data.size.toLong()) }
        for (column in 0 until samples.maxOf { it.data.size }) {
            samples.forEach { if (column < it.data.size) plain.write(it.data[column]) }
        }

        val compressed = ByteArrayOutputStream()
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        DeflaterOutputStream(compressed, deflater).use { plain.writeTo(it) }
        deflater.end()
        return compressed.toByteArray()
    }

    /** Reads [encode]d bytes of [signal]. */
    fun decode(signal: String, bytes: ByteArray): List<DriveSample> {
        if (bytes.isEmpty()) return emptyList()
        val inflater = Inflater(true)
        val plain = ByteArrayInputStream(
            InflaterInputStream(ByteArrayInputStream(bytes), inflater).use { it.readBytes() }
        )
        inflater.end()

        val count = plain.readNumber().toInt()
        var time = 0L
        val times = LongArray(count) {
            time += plain.readNumber()
            time * TIME_UNIT_MS
        }
        val data = List(count) { IntArray(plain.readNumber().toInt()) }
        for (column in 0 until data.maxOf { it.size }) {
            data.forEach { if (column < it.size) it[column] = plain.read() }
        }
        return List(count) { DriveSample(times[it], signal, data[it].toList()) }
    }

    /** Zigzag + 7 bits per byte: small differences take one byte. */
    private fun ByteArrayOutputStream.writeNumber(value: Long) {
        var rest = (value shl 1) xor (value shr 63)
        while (rest and 0x7FL.inv() != 0L) {
            write((rest and 0x7F).toInt() or 0x80)
            rest = rest ushr 7
        }
        write(rest.toInt())
    }

    private fun ByteArrayInputStream.readNumber(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val byte = read()
            require(byte >= 0) { "Truncated sample data" }
            result = result or ((byte and 0x7F).toLong() shl shift)
            if (byte and 0x80 == 0) break
            shift += 7
        }
        return (result ushr 1) xor -(result and 1)
    }
}
