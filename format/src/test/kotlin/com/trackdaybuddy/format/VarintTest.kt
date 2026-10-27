package com.trackdaybuddy.format

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class VarintTest {

    @Test
    fun `round trips across the boundaries where the encoded width changes`() {
        val values = listOf(
            0, 1, 2, 126, 127, 128, 129,
            16_383, 16_384, 16_385,
            2_097_151, 2_097_152,
            LogFormat.MAX_FRAME_BYTES,
            Int.MAX_VALUE,
        )
        for (v in values) {
            val out = ByteArrayOutputStream()
            Varint.write(out, v)
            val encoded = out.toByteArray()
            assertEquals(Varint.encodedSize(v), encoded.size, "encodedSize disagreed for $v")
            assertEquals(v, Varint.read(ByteArrayInputStream(encoded)), "round trip failed for $v")
        }
    }

    @Test
    fun `a clean end of stream is distinguishable from a zero`() {
        assertEquals(-1, Varint.read(ByteArrayInputStream(ByteArray(0))))
        assertEquals(0, Varint.read(ByteArrayInputStream(byteArrayOf(0))))
    }
}
