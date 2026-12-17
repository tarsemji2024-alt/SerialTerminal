import com.tarsem.serialterminal.PartitionTableReader
fun main() {
    val f = java.io.RandomAccessFile("/mnt/user-data/uploads/Untitled1", "r")
    val r = PartitionTableReader.detect(f.channel, f.length())
    println(r.size)
    println(r.first())
}
