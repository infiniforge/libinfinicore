package com.infinifolder.archive

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

class DecoderMemoryTest {
    @Test fun heapBudgetIncludesBoundedCodecWorkingSpace() {
        assertEquals(33 * 1024, DecoderMemory.limitKiBForHeap(128L * 1024 * 1024))
        assertEquals(65 * 1024, DecoderMemory.limitKiBForHeap(256L * 1024 * 1024))
        assertEquals(129 * 1024, DecoderMemory.limitKiBForHeap(512L * 1024 * 1024))
        assertEquals(129 * 1024, DecoderMemory.limitKiBForHeap(Long.MAX_VALUE))
        assertEquals(17 * 1024, DecoderMemory.limitKiBForHeap(64L * 1024 * 1024))
    }

    @Test fun commonDictionariesFitButLargerDictionaryStaysBounded() {
        val payload = "Generated archive decoder regression fixture".toByteArray()
        // Encode with a small dictionary, then enlarge the header declaration.
        // The tiny generated payload has no references outside that dictionary.
        fun fixture(dictionary: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val options = LZMA2Options().apply {
                dictSize = 4096
            }
            XZOutputStream(out, options).use { it.write(payload) }
            val bytes = out.toByteArray()
            val headerSize = ((bytes[12].toInt() and 255) + 1) * 4
            check(bytes[13].toInt() == 0 && bytes[14].toInt() == 0x21 && bytes[15].toInt() == 1)
            bytes[16] = (when(dictionary / (1024 * 1024)) {64->28;96->29;128->30;256->32;else->error("Unexpected fixture dictionary")}).toByte()
            val crc = java.util.zip.CRC32().apply { update(bytes, 12, headerSize - 4) }.value
            for (i in 0..3) bytes[12 + headerSize - 4 + i] = (crc ushr (8 * i)).toByte()
            return bytes
        }
        val limit = DecoderMemory.limitKiBForHeap(512L * 1024 * 1024)
        val normal = fixture(64 * 1024 * 1024)
        assertThrows(org.apache.commons.compress.MemoryLimitException::class.java) {
            XZCompressorInputStream(ByteArrayInputStream(normal), true, 64 * 1024).use { it.readBytes() }
        }
        assertThrows(org.apache.commons.compress.MemoryLimitException::class.java) {
            XZCompressorInputStream(ByteArrayInputStream(fixture(96 * 1024 * 1024)), true, 65 * 1024).use { it.readBytes() }
        }
        for(dictionary in listOf(64,96,128)) {
            XZCompressorInputStream(ByteArrayInputStream(fixture(dictionary * 1024 * 1024)), true, limit).use {
                assertArrayEquals(payload, it.readBytes())
            }
        }
        assertThrows(org.apache.commons.compress.MemoryLimitException::class.java) {
            XZCompressorInputStream(ByteArrayInputStream(fixture(256 * 1024 * 1024)), true, limit).use { it.readBytes() }
        }
    }
}
