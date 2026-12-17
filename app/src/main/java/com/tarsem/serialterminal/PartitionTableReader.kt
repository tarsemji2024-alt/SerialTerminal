package com.tarsem.serialterminal

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.Charset

/**
 * MStar, MBR और GPT पार्टिशन टेबल पढ़ने का साझा कोड।
 * Partition Cutter और Firmware Pack दोनों यहीं से इस्तेमाल करते हैं,
 * ताकि दोनों जगह एक जैसी टेबल पहचानी जाए।
 */
object PartitionTableReader {

    data class Partition(
        val name: String,
        val type: String,
        val startLba: Long,
        val sectors: Long,
        val sectorSize: Int
    ) {
        val offsetBytes: Long get() = startLba * sectorSize
        val sizeBytes: Long get() = sectors * sectorSize
    }

    fun detect(channel: FileChannel, fileSize: Long): List<Partition> {
        if (fileSize < 512) throw IllegalArgumentException("इमेज 512 bytes से छोटी है")
        val first = readAt(channel, 0, minOf(16 * 1024 * 1024L, fileSize).toInt())

        val mstar = MStarPartitionTable.parse(first)
        if (mstar.isNotEmpty()) {
            return mstar.map { Partition(it.name, "MStar", it.startSector, it.sectors, MStarPartitionTable.SECTOR) }
        }

        if (u16(first, 510) == 0xAA55) {
            val protective = (0 until 4).any { (first[446 + it * 16 + 4].toInt() and 0xFF) == 0xEE }
            if (protective && fileSize >= 1024) {
                val gpt = parseGpt(channel, fileSize)
                if (gpt.isNotEmpty()) return gpt
            }
            val mbr = parseMbr(first, fileSize)
            if (mbr.isNotEmpty() && !protective) return mbr
        }

        val byName = NamePartitionDetector.detect(first)
        if (byName.isNotEmpty()) {
            return byName.map {
                Partition(it.name, "नाम से पहचाना (जाँच लें)", it.startSector, it.sectors, MStarPartitionTable.SECTOR)
            }
        }
        throw IllegalArgumentException("पार्टिशन टेबल नहीं मिली")
    }

    private fun parseGpt(channel: FileChannel, fileSize: Long): List<Partition> {
        val header = readAt(channel, 512, 512)
        if (String(header, 0, 8, Charsets.US_ASCII) != "EFI PART") return emptyList()
        val entryLba = i64(header, 72)
        val entryCount = u32(header, 80).coerceAtMost(4096L).toInt()
        val entrySize = u32(header, 84).coerceIn(128L, 4096L).toInt()
        if (entryCount <= 0 || entryLba < 2) return emptyList()
        val tableOffset = entryLba * 512L
        val tableBytes = entryCount.toLong() * entrySize
        if (tableOffset < 0 || tableOffset + tableBytes > fileSize) return emptyList()
        val table = readAt(channel, tableOffset, tableBytes.toInt())
        val result = mutableListOf<Partition>()
        for (i in 0 until entryCount) {
            val off = i * entrySize
            if (off + 128 > table.size) break
            val typeGuid = table.copyOfRange(off, off + 16)
            if (typeGuid.all { it == 0.toByte() }) continue
            val firstLba = i64(table, off + 32)
            val lastLba = i64(table, off + 40)
            if (firstLba < 0 || lastLba < firstLba) continue
            val nameBytes = table.copyOfRange(off + 56, off + minOf(entrySize, 128))
            val name = String(nameBytes, Charset.forName("UTF-16LE")).trimEnd('\u0000').ifBlank { "GPT_${i + 1}" }
            val type = "GPT " + guidString(typeGuid)
            result.add(Partition(name, type, firstLba, lastLba - firstLba + 1, 512))
        }
        return result
    }

    private fun parseMbr(data: ByteArray, fileSize: Long): List<Partition> {
        val result = mutableListOf<Partition>()
        val names = mapOf(0x07 to "NTFS/exFAT", 0x0B to "FAT32", 0x0C to "FAT32 LBA",
            0x83 to "Linux", 0x82 to "Linux swap", 0xEF to "EFI", 0x27 to "Recovery")
        for (i in 0 until 4) {
            val off = 446 + i * 16
            val type = data[off + 4].toInt() and 0xFF
            val start = u32(data, off + 8)
            val sectors = u32(data, off + 12)
            if (type == 0 || sectors == 0L) continue
            val byteEnd = (start + sectors) * 512L
            if (start < 0 || byteEnd > fileSize) continue
            result.add(Partition("Partition ${i + 1}", "MBR 0x%02X (%s)".format(type, names[type] ?: "Unknown"),
                start, sectors, 512))
        }
        return result
    }

    fun readAt(channel: FileChannel, offset: Long, length: Int): ByteArray {
        val buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
        var position = offset
        while (buffer.hasRemaining()) {
            val n = channel.read(buffer, position)
            if (n <= 0) throw IllegalArgumentException("Partition table अधूरा है")
            position += n
        }
        return buffer.array()
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun u32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
        ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)
    private fun i64(b: ByteArray, o: Int): Long = ByteBuffer.wrap(b, o, 8).order(ByteOrder.LITTLE_ENDIAN).long
    private fun guidString(b: ByteArray): String = b.take(4).reversed().joinToString("") { "%02X".format(it) } + "-" +
        b.slice(4..5).reversed().joinToString("") { "%02X".format(it) } + "-" +
        b.slice(6..7).reversed().joinToString("") { "%02X".format(it) } + "-" +
        b.slice(8..9).joinToString("") { "%02X".format(it) } + "-" +
        b.slice(10..15).joinToString("") { "%02X".format(it) }
}
