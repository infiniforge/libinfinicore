package com.infinifolder.archive

import java.io.InputStream
import org.apache.commons.compress.compressors.CompressorStreamFactory
import org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

/** Codec dictionaries are RAM, independently of the shared disposable disk cache. */
object DecoderMemory {
    // Codec limits include bookkeeping: a 64 MiB LZMA2 dictionary needs
    // 65570 KiB with XZ 1.10. Retain the dictionary budget plus 1 MiB working RAM.
    internal fun limitKiBForHeap(heapBytes: Long): Int =
        (heapBytes / 8 / 1024).coerceIn(16 * 1024L, 64 * 1024L).toInt() + 1024
    val limitKiB get() = limitKiBForHeap(Runtime.getRuntime().maxMemory())
    fun xz(input: InputStream, concatenated: Boolean = true) = XZCompressorInputStream(input, concatenated, limitKiB)
    fun lzma(input: InputStream) = LZMACompressorInputStream(input, limitKiB)
    fun automatic(input: InputStream) = CompressorStreamFactory(true, limitKiB).createCompressorInputStream(input)
}
