package com.tarsem.serialterminal

/**
 * MStar TV बोर्ड की eMMC पार्टिशन टेबल।
 * हर एंट्री 512 bytes की होती है, पहली एंट्री सेक्टर 1 (byte 512) पर:
 *   0..1   निशान "@X" (0x40 0x58)
 *   8..11  शुरू का सेक्टर (little-endian)
 *   12..15 कुल सेक्टर (little-endian)
 *   16..   नाम, 0 पर खत्म
 */
object MStarPartitionTable {

    const val SECTOR = 512

    data class Entry(val name: String, val startSector: Long, val sectors: Long)

    fun parse(data: ByteArray): List<Entry> {
        val result = mutableListOf<Entry>()
        var off = SECTOR
        while (off + SECTOR <= data.size && data[off] == 0x40.toByte() && data[off + 1] == 0x58.toByte()) {
            val start = u32(data, off + 8)
            val count = u32(data, off + 12)
            var end = off + 16
            while (end < off + 48 && data[end] != 0.toByte()) end++
            val name = String(data, off + 16, end - off - 16, Charsets.US_ASCII)
            val validName = name.isNotEmpty() && name.all { it.code in 33..126 }
            if (!validName || start == 0L || count == 0L) break
            result.add(Entry(name, start, count))
            off += SECTOR
        }
        return result
    }

    private fun u32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
        ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)
}
