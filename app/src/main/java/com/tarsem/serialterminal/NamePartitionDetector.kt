package com.tarsem.serialterminal

/**
 * जब टेबल की बनावट पहचान में न आए, तब पार्टिशन के नाम से टेबल ढूँढता है।
 * नाम के आस-पास के अलग-अलग स्थानों से start/size पढ़कर वही बनावट चुनी जाती है
 * जिसमें हर पार्टिशन ठीक वहीं से शुरू हो जहाँ पिछला खत्म होता है।
 * ऐसी कड़ी न बने तो कुछ नहीं लौटाता (अंदाज़े से फाइल नहीं काटता)।
 */
object NamePartitionDetector {

    private val KNOWN = listOf(
        "MBOOT", "MPOOL", "misc", "recovery", "boot", "tee", "RTPM", "system", "userdata",
        "usersdcard", "cache", "tvservice", "tvconfig", "tvdatabase", "tvcustomer", "factory",
        "vendor", "tvcertificate", "optee", "armfw", "dtb", "vbmeta", "logo", "param"
    )
    private val NAME_CHARS = Regex("[A-Za-z0-9_.-]{2,31}")

    fun detect(data: ByteArray): List<MStarPartitionTable.Entry> {
        val anchors = KNOWN.flatMap { find(data, it) }
        // जाने-पहचाने नामों के आस-पास के बाकी नाम भी लें, ताकि अनजान पार्टिशन न छूटें
        val candidates = nearbyNames(data, anchors)
        var best = emptyList<Pair<Int, MStarPartitionTable.Entry>>()
        var bestLayout: IntArray? = null
        for (width in intArrayOf(4, 8)) {
            var rel = -32
            while (rel <= 64) {
                for (sizeRel in intArrayOf(rel + width, rel - width)) {
                    val layout = intArrayOf(rel, sizeRel, width)
                    val chain = longestChain(candidates.mapNotNull { read(data, it, layout) })
                    if (chain.size > best.size) { best = chain; bestLayout = layout }
                }
                rel += 4
            }
        }
        if (bestLayout == null || best.size < 4) return fromCmdline(data)
        return toSectors(best.map { it.second })
    }

    private fun nearbyNames(d: ByteArray, anchors: List<Int>): List<Int> {
        val out = LinkedHashSet(anchors)
        var scanned = 0
        for (a in anchors.sorted()) {
            var i = maxOf(scanned, a - 4096, 0)
            val to = minOf(a + 4096, d.size)
            while (i < to && out.size < 6000) {
                if (isNameChar(d[i]) && (i == 0 || !isNameChar(d[i - 1]))) {
                    var e = i
                    while (e < d.size && e - i < 32 && isNameChar(d[e])) e++
                    if (e < d.size && e - i in 2..31 && d[e] == 0.toByte()) out.add(i)
                }
                i++
            }
            scanned = maxOf(scanned, to)
        }
        return out.toList()
    }

    private fun isNameChar(b: Byte): Boolean {
        val c = b.toInt().toChar()
        return c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-' || c == '.'
    }

    private fun find(data: ByteArray, name: String): List<Int> {
        val n = name.toByteArray(Charsets.US_ASCII)
        val out = mutableListOf<Int>()
        var i = 0
        while (i + n.size < data.size && out.size < 200) {
            if (data[i] == n[0] && data[i + n.size] == 0.toByte() &&
                n.indices.all { data[i + it] == n[it] }) out.add(i)
            i++
        }
        return out
    }

    private fun read(d: ByteArray, pos: Int, layout: IntArray): Pair<Int, MStarPartitionTable.Entry>? {
        var end = pos
        while (end < d.size && end < pos + 32 && d[end] != 0.toByte()) end++
        if (end >= d.size || d[end] != 0.toByte()) return null
        val name = String(d, pos, end - pos, Charsets.US_ASCII)
        if (!NAME_CHARS.matches(name)) return null
        val start = number(d, pos + layout[0], layout[2]) ?: return null
        val size = number(d, pos + layout[1], layout[2]) ?: return null
        if (start <= 0 || size <= 0) return null
        return pos to MStarPartitionTable.Entry(name, start, size)
    }

    private fun number(d: ByteArray, o: Int, width: Int): Long? {
        if (o < 0 || o + width > d.size) return null
        var v = 0L
        for (i in width - 1 downTo 0) v = (v shl 8) or (d[o + i].toLong() and 0xFF)
        return if (v in 0..0x4000000000L) v else null
    }

    private fun longestChain(list: List<Pair<Int, MStarPartitionTable.Entry>>): List<Pair<Int, MStarPartitionTable.Entry>> {
        val byStart = list.associateBy { it.second.startSector }
        var best = emptyList<Pair<Int, MStarPartitionTable.Entry>>()
        for (first in byStart.values) {
            val chain = mutableListOf(first)
            var next = byStart[first.second.startSector + first.second.sectors]
            while (next != null && chain.size < 128) {
                chain.add(next)
                next = byStart[next.second.startSector + next.second.sectors]
            }
            // हर नाम एक ही बार, और कम से कम 3 जाने-पहचाने नाम होने चाहिए
            val names = chain.map { it.second.name }
            if (chain.size > best.size && names.toSet().size == chain.size && names.count { it in KNOWN } >= 3) best = chain
        }
        return best
    }

    /** टेबल bytes में हो तो सेक्टर में बदलें (TV eMMC में इतना बड़ा सेक्टर नंबर नहीं होता)। */
    private fun toSectors(list: List<MStarPartitionTable.Entry>): List<MStarPartitionTable.Entry> {
        if (list.maxOf { it.sectors } < 0x4000000L) return list
        if (list.any { it.startSector % 512 != 0L || it.sectors % 512 != 0L }) return emptyList()
        return list.map { it.copy(startSector = it.startSector / 512, sectors = it.sectors / 512) }
    }

    /** बूट सेटिंग में लिखी सूची: blkdevparts=mmcblk0:3M(MBOOT),2M(MPOOL),... */
    private fun fromCmdline(data: ByteArray): List<MStarPartitionTable.Entry> {
        val text = String(data, Charsets.ISO_8859_1)
        val list = Regex("blkdevparts=mmcblk0:([0-9A-Za-z_@(),.-]+)").find(text)?.groupValues?.get(1)
            ?: return emptyList()
        val item = Regex("(\\d+)([kKmMgG]?)(?:@(\\d+)([kKmMgG]?))?\\(([^)]+)\\)")
        fun bytes(n: String, unit: String) = n.toLong() * when (unit.lowercase()) {
            "k" -> 1024L; "m" -> 1048576L; "g" -> 1073741824L; else -> 1L
        }
        val out = mutableListOf<MStarPartitionTable.Entry>()
        var offset = 0L
        for (part in list.split(",")) {
            val m = item.matchEntire(part) ?: break
            val (n, u, at, atUnit, name) = m.destructured
            if (at.isNotEmpty()) offset = bytes(at, atUnit)
            val size = bytes(n, u)
            out.add(MStarPartitionTable.Entry(name, offset / 512, size / 512))
            offset += size
        }
        return out
    }
}
