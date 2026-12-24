package com.infinifolder.storage

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File
import java.io.InterruptedIOException
import java.lang.reflect.Proxy
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class DiskCacheProgressTest {
    private fun withCache(test: (DiskCache) -> Unit) {
        val directory = Files.createTempDirectory("cache-progress").toFile()
        try {
            val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
                arrayOf(SharedPreferences::class.java)) { _, method, args ->
                when (method.name) { "getLong" -> args!![1]; else -> null }
            } as SharedPreferences
            val context = object : ContextWrapper(null) {
                override fun getApplicationContext(): Context = this
                override fun getCacheDir(): File = directory
                override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
            }
            val constructor = DiskCache::class.java.getDeclaredConstructor(Context::class.java)
            constructor.isAccessible = true
            test(constructor.newInstance(context))
        } finally { directory.deleteRecursively() }
    }

    @Test fun reportsKnownAndUnknownLengthsAndSkipsCacheHits() = withCache { cache ->
        val bytes = ByteArray(256 * 1024) { it.toByte() }
        val events = mutableListOf<Pair<Long, Long?>>()
        DiskCache.withStagingProgress({ _, done, total -> events += done to total }) {
            cache.stage("archive.bin", bytes.size.toLong(), "source-key") { bytes.inputStream() }.use {
                assertArrayEquals(bytes, it.file.readBytes())
            }
            assertEquals(0L to bytes.size.toLong(), events.first())
            assertEquals(bytes.size.toLong() to bytes.size.toLong(), events.last())
            events.clear()
            cache.stage("archive.bin", bytes.size.toLong(), "source-key") {
                error("A cache hit must not reopen the source")
            }.close()
            assertTrue(events.isEmpty())
            cache.stage("unknown.bin") { bytes.inputStream() }.close()
            assertEquals(0L to null, events.first())
            assertEquals(bytes.size.toLong() to null, events.last())
        }
    }

    @Test fun cancellationRemovesPartialLeaseAndRestoresOuterObserver() = withCache { cache ->
        val names = mutableListOf<String>()
        DiskCache.withStagingProgress({ name, _, _ -> names += name }) {
            try {
                DiskCache.withStagingProgress({ _, done, _ ->
                    if (done > 0) throw InterruptedIOException("Cancelled")
                }) { cache.stage("cancel.bin", 3L) { byteArrayOf(1, 2, 3).inputStream() } }
                fail("Expected cancellation")
            } catch (_: InterruptedIOException) { }
            assertTrue(cache.directory.listFiles().orEmpty().isEmpty())
            cache.stage("next.bin", 1L) { byteArrayOf(1).inputStream() }.close()
        }
        assertTrue(names.size >= 2)
        assertTrue(names.all { it == "next.bin" })
        names.clear()
        cache.stage("outside.bin", 1L) { byteArrayOf(1).inputStream() }.close()
        assertTrue(names.isEmpty())
    }

    @Test fun foregroundObserverDoesNotLeakIntoBackgroundReaders() = withCache { cache ->
        val events = mutableListOf<String>()
        DiskCache.withStagingProgress({ name, _, _ -> events += name }) {
            var failure: Throwable? = null
            val thread = Thread {
                try { cache.stage("background.bin", 1L) { byteArrayOf(1).inputStream() }.close() }
                catch (error: Throwable) { failure = error }
            }
            thread.start()
            thread.join()
            failure?.let { throw it }
        }
        assertTrue(events.isEmpty())
    }
}
