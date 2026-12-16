package com.tarsem.serialterminal

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.TreeMap

/** फाइल के bytes और बिना सेव किए बदलाव। फाइल का साइज कभी नहीं बदलता। */
class HexDoc(private val channel: FileChannel) {
    val size: Long = channel.size()
    private val edits = TreeMap<Long, Byte>()
    private val history = ArrayList<Map<Long, Byte?>>()
    val changed: Boolean get() = edits.isNotEmpty()

    fun read(pos: Long, len: Int): ByteArray {
        val n = minOf(len.toLong(), size - pos).toInt().coerceAtLeast(0)
        val b = ByteBuffer.allocate(n)
        while (b.hasRemaining()) if (channel.read(b, pos + b.position()) < 0) break
        val a = b.array()
        for ((k, v) in edits.subMap(pos, pos + n)) a[(k - pos).toInt()] = v
        return a
    }
    fun isEdited(pos: Long) = edits.containsKey(pos)

    fun put(pos: Long, data: ByteArray) {
        require(pos >= 0 && pos + data.size <= size) { "फाइल के बाहर नहीं लिख सकते" }
        history.add(data.indices.associate { (pos + it) to edits[pos + it] })
        data.forEachIndexed { i, v -> edits[pos + i] = v }
    }
    fun undo() {
        if (history.isEmpty()) return
        for ((k, v) in history.removeAt(history.lastIndex)) if (v == null) edits.remove(k) else edits[k] = v
    }

    fun find(what: ByteArray, from: Long): Long {
        require(what.isNotEmpty()) { "खोजने के लिए कुछ लिखें" }
        var pos = from
        while (pos + what.size <= size) {
            val block = read(pos, (1 shl 20) + what.size - 1)
            var i = 0
            while (i + what.size <= block.size) {
                var k = 0
                while (k < what.size && block[i + k] == what[k]) k++
                if (k == what.size) return pos + i
                i++
            }
            pos += 1 shl 20
        }
        return -1
    }

    fun copyTo(out: OutputStream, start: Long, length: Long) {
        var pos = start
        while (pos < start + length) {
            val block = read(pos, minOf(1L shl 20, start + length - pos).toInt())
            if (block.isEmpty()) break
            out.write(block)
            pos += block.size
        }
    }

    fun saveInto(target: FileChannel) {
        for ((k, v) in edits) target.write(ByteBuffer.wrap(byteArrayOf(v)), k)
        target.force(true)
        edits.clear()
        history.clear()
    }
}
