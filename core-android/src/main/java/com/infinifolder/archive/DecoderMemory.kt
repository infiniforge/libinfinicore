package com.infinifolder.archive

import java.io.InputStream
import org.apache.commons.compress.compressors.CompressorStreamFactory
import org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

/** Codec dictionaries are RAM, independently of the shared disposable disk cache. */
object DecoderMemory {
    // Allow common 64/96/128 MiB dictionaries within a quarter-heap budget.
    // Codec bookkeeping needs a separate bounded 1 MiB working reserve.
    internal fun limitKiBForHeap(heapBytes: Long): Int =
        (heapBytes / 4 / 1024).coerceIn(16 * 1024L, 128 * 1024L).toInt() + 1024
    val limitKiB get() = limitKiBForHeap(Runtime.getRuntime().maxMemory())
    fun xz(input: InputStream, concatenated: Boolean = true) = XZCompressorInputStream(input, concatenated, limitKiB)
    fun lzma(input: InputStream) = LZMACompressorInputStream(input, limitKiB)
    fun automatic(input: InputStream) = CompressorStreamFactory(true, limitKiB).createCompressorInputStream(input)
}
