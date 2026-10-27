package com.trackdaybuddy.format

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/** Unsigned LEB128. Frame lengths are small, so this costs 1-3 bytes per record. */
internal object Varint {
    fun write(out: OutputStream, value: Int) {
        require(value >= 0) { "varint must be non-negative, was $value" }
        var v = value
        while (true) {
            if (v and 0x7F.inv() == 0) {
                out.write(v)
                return
            }
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
    }

    fun encodedSize(value: Int): Int {
        var v = value
        var n = 1
        while (v and 0x7F.inv() != 0) {
            n++
            v = v ushr 7
        }
        return n
    }

    /** Returns -1 on a clean end of stream, throws [EOFException] on a truncated varint. */
    fun read(input: InputStream): Int {
        var shift = 0
        var result = 0
        var first = true
        while (shift < 32) {
            val b = input.read()
            if (b < 0) {
                if (first) return -1
                throw EOFException("truncated varint")
            }
            first = false
            result = result or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
        throw IllegalStateException("varint longer than 32 bits")
    }
}
