package com.tarsem.serialterminal

import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** ext2/3/4 इमेज पढ़ना, और मौजूद फाइल को उसकी पुरानी जगह में बदलना। इमेज का साइज नहीं बदलता। */
class Ext4Image(private val input: FileChannel, private val output: FileChannel?) {
    data class Item(val name: String, val inode: Long, val isDir: Boolean, val isFile: Boolean)

    private val sb = read(1024, 1024)
    private val bs: Int
    private val inodeSize: Int
    private val incompat: Int
    private val roCompat: Int

    init {
        require(u16(sb, 56) == 0xEF53) { "यह ext4 इमेज नहीं है" }
        bs = 1024 shl sb.getInt(24)
        inodeSize = u16(sb, 88)
        incompat = sb.getInt(96)
        roCompat = sb.getInt(100)
        require(incompat and 0x10 == 0) { "यह ext4 बनावट (meta_bg) अभी नहीं खुलती" }
    }

    private fun read(pos: Long, len: Int): ByteBuffer {
        val b = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN)
        while (b.hasRemaining()) require(input.read(b, pos + b.position()) > 0) { "इमेज अधूरी है" }
        return b
    }
    private fun write(pos: Long, data: ByteArray) {
        val b = ByteBuffer.wrap(data)
        while (b.hasRemaining()) output!!.write(b, pos + b.position())
    }
    private fun u16(b: ByteBuffer, o: Int) = b.getShort(o).toInt() and 0xFFFF
    private fun u32(b: ByteBuffer, o: Int) = b.getInt(o).toLong() and 0xFFFFFFFFL

    private fun inodePos(n: Long): Long {
        val perGroup = u32(sb, 40)
        val is64 = incompat and 0x80 != 0
        val descSize = if (is64) u16(sb, 254) else 32
        val table = (u32(sb, 20) + 1) * bs + (n - 1) / perGroup * descSize
        val d = read(table, descSize)
        val block = u32(d, 8) or (if (is64 && descSize >= 64) u32(d, 40) shl 32 else 0L)
        return block * bs + (n - 1) % perGroup * inodeSize
    }
    private fun inode(n: Long) = read(inodePos(n), inodeSize)
    private fun size(i: ByteBuffer) = u32(i, 4) or (u32(i, 108) shl 32)

    /** फाइल का ब्लॉक नंबर -> इमेज का ब्लॉक नंबर (खाली/uninitialised ब्लॉक शामिल नहीं) */
    private fun blocks(i: ByteBuffer): Map<Long, Long> {
        require(i.getInt(32) and 0x10000000 == 0) { "inline data वाली फाइल अभी नहीं खुलती" }
        val map = HashMap<Long, Long>()
        val count = (size(i) + bs - 1) / bs
        if (i.getInt(32) and 0x80000 != 0) {
            fun walk(b: ByteBuffer, base: Int) {
                require(u16(b, base) == 0xF30A) { "extent खराब है" }
                for (k in 0 until u16(b, base + 2)) {
                    val e = base + 12 + k * 12
                    if (u16(b, base + 6) == 0) {
                        val len = u16(b, e + 4)
                        val start = u32(b, e + 8) or (u16(b, e + 6).toLong() shl 32)
                        if (len <= 32768) for (x in 0 until len) map[u32(b, e) + x] = start + x
                    } else walk(read((u32(b, e + 4) or (u16(b, e + 8).toLong() shl 32)) * bs, bs), 0)
                }
            }
            walk(i, 40)
        } else {
            var logical = 0L
            fun add(block: Long, level: Int) {
                if (logical >= count) return
                if (level == 0) { if (block != 0L) map[logical] = block; logical++; return }
                if (block == 0L) { var n = 1L; repeat(level) { n *= bs / 4 }; logical += n; return }
                val t = read(block * bs, bs)
                for (k in 0 until bs / 4) add(u32(t, k * 4), level - 1)
            }
            for (k in 0 until 15) add(u32(i, 40 + k * 4), maxOf(0, k - 11))
        }
        return map
    }

    fun extract(n: Long, out: OutputStream) {
        val i = inode(n)
        val map = blocks(i)
        var left = size(i)
        var k = 0L
        while (left > 0) {
            val len = minOf(left, bs.toLong()).toInt()
            val block = map[k++]
            out.write(if (block == null) ByteArray(len) else read(block * bs, len).array())
            left -= len
        }
    }

    fun list(dir: Long): List<Item> {
        val data = java.io.ByteArrayOutputStream().also { extract(dir, it) }.toByteArray()
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val out = mutableListOf<Item>()
        var o = 0
        while (o + 8 <= data.size) {
            val n = u32(b, o)
            val rec = u16(b, o + 4)
            if (rec < 8) break
            val len = data[o + 6].toInt() and 0xFF
            if (n != 0L && len > 0) {
                val name = String(data, o + 8, len)
                if (name != "." && name != "..") {
                    val type = u16(inode(n), 0) and 0xF000
                    out.add(Item(name, n, type == 0x4000, type == 0x8000))
                }
            }
            o += rec
        }
        return out.sortedWith(compareBy({ !it.isDir }, { it.name }))
    }

    /** नई फाइल पुरानी की घेरी हुई जगह में ही आनी चाहिए। */
    fun capacity(n: Long): Long = (size(inode(n)) + bs - 1) / bs * bs

    fun replace(n: Long, source: InputStream) {
        checkNotNull(output) { "इमेज सिर्फ पढ़ने के लिए खुली है" }
        check(incompat and 0x4 == 0) { "इस इमेज का journal अधूरा है, इसमें लिखना सुरक्षित नहीं" }
        check(roCompat and 0x4000 == 0) { "इस इमेज में shared blocks हैं, इसमें लिखना सुरक्षित नहीं" }
        val cap = capacity(n)
        require(cap < 256L * 1024 * 1024) { "256 MB से बड़ी फाइल अभी नहीं बदल सकते" }
        val data = java.io.ByteArrayOutputStream()
        val buf = ByteArray(65536)
        while (true) {
            val r = source.read(buf)
            if (r < 0) break
            data.write(buf, 0, r)
            require(data.size() <= cap) { "नई फाइल बड़ी है। ज्यादा से ज्यादा $cap bytes" }
        }
        val bytes = data.toByteArray()
        val i = inode(n)
        val map = blocks(i)
        val count = cap / bs
        check((0 until count).all { map.containsKey(it) }) { "इस फाइल में खाली जगह (holes) है, बदल नहीं सकते" }
        for (k in 0 until count) {
            val block = ByteArray(bs)
            val from = k * bs
            if (from < bytes.size) bytes.copyInto(block, 0, from.toInt(), minOf(bytes.size.toLong(), from + bs).toInt())
            write(map.getValue(k) * bs, block)
        }
        // size और inode checksum अपडेट करें
        // फाइल के ब्लॉक खाली न करने पड़ें, इसलिए छोटी फाइल के आखिर में zero भरकर साइज रखें
        i.putInt(4, if (cap == 0L) 0 else maxOf(bytes.size.toLong(), cap - bs + 1).toInt())
        i.putInt(108, 0)
        if (roCompat and 0x400 != 0) {
            val hasHi = inodeSize > 128 && u16(i, 128) >= 4
            i.putShort(124, 0)
            if (hasHi) i.putShort(130, 0)
            var c = if (incompat and 0x2000 != 0) sb.getInt(624) else crc(-1, sb.array().copyOfRange(104, 120))
            c = crc(c, le(n.toInt()))
            c = crc(c, le(i.getInt(100)))
            c = crc(c, i.array())
            i.putShort(124, c.toShort())
            if (hasHi) i.putShort(130, (c ushr 16).toShort())
        }
        write(inodePos(n), i.array())
        output.force(true)
    }

    private fun le(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun crc(seed: Int, d: ByteArray): Int {
        var c = seed
        for (x in d) {
            c = c xor (x.toInt() and 0xFF)
            repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0x82F63B78.toInt() else c ushr 1 }
        }
        return c
    }
}
