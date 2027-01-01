package com.infinifolder.archive

import java.nio.ByteBuffer
import java.util.Locale

/** Shared filename and bounded content hints for Macintosh containers. */
object MacArchiveFormats {
    private const val MAC_ROMAN = "\u00c4\u00c5\u00c7\u00c9\u00d1\u00d6\u00dc\u00e1\u00e0\u00e2\u00e4\u00e3\u00e5\u00e7\u00e9\u00e8\u00ea\u00eb\u00ed\u00ec\u00ee\u00ef\u00f1\u00f3\u00f2\u00f4\u00f6\u00f5\u00fa\u00f9\u00fb\u00fc\u2020\u00b0\u00a2\u00a3\u00a7\u2022\u00b6\u00df\u00ae\u00a9\u2122\u00b4\u00a8\u2260\u00c6\u00d8\u221e\u00b1\u2264\u2265\u00a5\u00b5\u2202\u2211\u220f\u03c0\u222b\u00aa\u00ba\u03a9\u00e6\u00f8\u00bf\u00a1\u00ac\u221a\u0192\u2248\u2206\u00ab\u00bb\u2026\u00a0\u00c0\u00c3\u00d5\u0152\u0153\u2013\u2014\u201c\u201d\u2018\u2019\u00f7\u25ca\u00ff\u0178\u2044\u20ac\u2039\u203a\ufb01\ufb02\u2021\u00b7\u201a\u201e\u2030\u00c2\u00ca\u00c1\u00cb\u00c8\u00cd\u00ce\u00cf\u00cc\u00d3\u00d4\uf8ff\u00d2\u00da\u00db\u00d9\u0131\u02c6\u02dc\u00af\u02d8\u02d9\u02da\u00b8\u02dd\u02db\u02c7"
    fun decodeMacRoman(bytes: ByteArray, start: Int = 0, length: Int = bytes.size - start): String =
        buildString {
            for (i in start until start + length) {
                val value = bytes[i].toInt() and 255
                append(if (value < 128) value.toChar() else MAC_ROMAN[value - 128])
            }
        }
    val legacyExtensions = setOf("sit", "sitx", "sea", "hqx", "hcx", "macbin", "macbinary", "cpt", "pit", "applesingle", "appledouble")
    val imageExtensions = setOf("dmg", "sparseimage", "dc42", "diskcopy", "image", "hfv", "toast", "apfs")
    val legacyMimes = setOf("application/x-stuffit", "application/x-stuffitx", "application/mac-binhex40",
        "application/x-macbinary", "application/x-compactpro", "application/x-packit", "application/applefile",
        "application/x-mac-self-extracting")
    val imageMimes = setOf("application/x-apple-diskimage")
    fun isLegacy(name: String, mime: String = "") =
        name.substringAfterLast('.', "").lowercase(Locale.ROOT) in legacyExtensions ||
            mime.lowercase(Locale.ROOT) in legacyMimes

    fun detect(header: ByteArray, footer: ByteArray?, length: Long?): Pair<String, String>? {
        fun starts(value: String, at: Int = 0) = at >= 0 && header.size >= at + value.length &&
            value.indices.all { header[at + it] == value[it].code.toByte() }
        fun bytes(at: Int) = header[at].toInt() and 255
        fun u32(at: Int) = ByteBuffer.wrap(header, at, 4).int.toLong() and 0xffffffffL
        if (footer != null && footer.size >= 4 && footer.copyOfRange(0, 4).contentEquals("koly".toByteArray()))
            return "application/x-apple-diskimage" to "Apple UDIF disk image"
        if (starts("NXSB", 32)) return "application/x-raw-disk-image" to "APFS container"
        if (starts("sprs")) return "application/x-apple-diskimage" to "Apple sparse disk image"
        if (starts("xar!")) return "application/x-xar" to "XAR archive"
        if ((starts("SIT!") || starts("ST46")) && starts("rLau", 10) || starts("StuffIt (c)1997"))
            return "application/x-stuffit" to "StuffIt archive"
        if (starts("StuffIt!") || starts("StuffIt?")) return "application/x-stuffitx" to "StuffIt X archive"
        if (header.size >= 4 && u32(0) in setOf(0x00051600L, 0x00051607L))
            return "application/applefile" to "AppleSingle/AppleDouble"
        if (starts("PMag") || starts("PMa4") || starts("PMa5")) return "application/x-packit" to "PackIt archive"
        if (String(header, 0, minOf(header.size, 512), Charsets.US_ASCII).contains("BinHex 4.0", ignoreCase = true))
            return "application/mac-binhex40" to "BinHex 4.0"
        if (header.size >= 128 && bytes(0) == 0 && bytes(1) in 1..63 && bytes(74) == 0 && bytes(82) == 0) {
            val data = u32(83)
            val resource = u32(87)
            val required = 128L + ((data + 127) and -128L) + resource
            val knownVersion = starts("mBIN", 102) || bytes(122) in 129..130
            val classic = length != null && length >= required && length - required < 128 &&
                data + resource > 0 && (2 until 2 + bytes(1)).all { bytes(it) != 0 }
            if (knownVersion || classic) return "application/x-macbinary" to "MacBinary file"
        }
        // Disk Copy 4.2 stores the data and tag byte counts in its 84-byte header.
        if (header.size >= 84 && length != null && bytes(0) in 1..63 && bytes(82) == 1 && bytes(83) == 0) {
            val data = u32(64)
            val tags = u32(68)
            if (data > 0 && data % 512 == 0L && 84L + data + tags == length)
                return "application/x-apple-diskimage" to "Disk Copy 4.2 image"
        }
        return null
    }
}
