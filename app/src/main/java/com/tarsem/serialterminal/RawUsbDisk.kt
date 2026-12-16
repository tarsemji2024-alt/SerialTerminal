package com.tarsem.serialterminal

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.IOException

/**
 * USB पेन ड्राइव से कच्चे सेक्टर (raw sectors) पढ़ता है, बिना फ़ाइल-सिस्टम के।
 * PC की mmc.exe का काम: \\.\PHYSICALDRIVE को सेक्टर-सेक्टर पढ़ना।
 * यहाँ USB Mass Storage (Bulk-Only, SCSI READ(10)) सीधे बोला जाता है।
 * सिर्फ़ पढ़ता है, ड्राइव पर कुछ नहीं लिखता।
 */
class RawUsbDisk(private val manager: UsbManager, val device: UsbDevice) {

    private var connection: UsbDeviceConnection? = null
    private var usbInterface: UsbInterface? = null
    private var epIn: UsbEndpoint? = null
    private var epOut: UsbEndpoint? = null
    private var tag = 1

    var blockSize: Int = 512
        private set
    var blocks: Long = 0L
        private set

    companion object {
        private const val CBW_SIGNATURE = 0x43425355
        private const val CSW_SIGNATURE = 0x53425355
        private const val TIMEOUT_MS = 10000
        private const val PIECE = 16384

        fun findInterface(device: UsbDevice): UsbInterface? {
            for (i in 0 until device.interfaceCount) {
                val f = device.getInterface(i)
                // class 8 = Mass Storage, protocol 0x50 = Bulk-Only
                if (f.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE && f.interfaceProtocol == 80) {
                    return f
                }
            }
            return null
        }

        fun isMassStorage(device: UsbDevice): Boolean = findInterface(device) != null

        private fun putLe32(b: ByteArray, off: Int, v: Int) {
            b[off] = (v and 0xFF).toByte()
            b[off + 1] = ((v shr 8) and 0xFF).toByte()
            b[off + 2] = ((v shr 16) and 0xFF).toByte()
            b[off + 3] = ((v shr 24) and 0xFF).toByte()
        }

        private fun le32(b: ByteArray, off: Int): Int =
            (b[off].toInt() and 0xFF) or
                ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or
                ((b[off + 3].toInt() and 0xFF) shl 24)

        private fun be32(b: ByteArray, off: Int): Long =
            ((b[off].toLong() and 0xFF) shl 24) or
                ((b[off + 1].toLong() and 0xFF) shl 16) or
                ((b[off + 2].toLong() and 0xFF) shl 8) or
                (b[off + 3].toLong() and 0xFF)
    }

    /** ड्राइव खोलता है, तैयार होने का इंतज़ार करता है और साइज़ पढ़ता है */
    @Throws(IOException::class)
    fun open() {
        val f = findInterface(device) ?: throw IOException("यह USB स्टोरेज ड्राइव नहीं है")
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null
        for (k in 0 until f.endpointCount) {
            val e = f.getEndpoint(k)
            if (e.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (e.direction == UsbConstants.USB_DIR_IN) inEp = e else outEp = e
            }
        }
        if (inEp == null || outEp == null) throw IOException("USB ड्राइव के endpoint नहीं मिले")
        val c = manager.openDevice(device) ?: throw IOException("USB ड्राइव नहीं खुली (permission दीजिए)")
        if (!c.claimInterface(f, true)) {
            c.close()
            throw IOException("USB ड्राइव किसी और ऐप के पास है")
        }
        connection = c
        usbInterface = f
        epIn = inEp
        epOut = outEp

        // TEST UNIT READY: ड्राइव तैयार होने तक 5 सेकंड तक कोशिश
        var ready = false
        for (n in 0 until 10) {
            if (command(ByteArray(6), 0, false, null, 0)) {
                ready = true
                break
            }
            Thread.sleep(500)
        }
        if (!ready) {
            close()
            throw IOException("ड्राइव तैयार नहीं हुई")
        }

        // READ CAPACITY(10)
        val cb = ByteArray(10)
        cb[0] = 0x25
        val cap = ByteArray(8)
        if (!command(cb, 8, true, cap, 0)) {
            close()
            throw IOException("ड्राइव की साइज़ नहीं पढ़ पाई")
        }
        val last = be32(cap, 0)
        val bs = be32(cap, 4).toInt()
        if (last == 0xFFFFFFFFL) {
            close()
            throw IOException("2 TB से बड़ी ड्राइव अभी समर्थित नहीं")
        }
        if (bs <= 0 || bs > 65536) {
            close()
            throw IOException("ड्राइव का सेक्टर साइज़ अजीब है: $bs")
        }
        blockSize = bs
        blocks = last + 1
    }

    /** lba से count सेक्टर आउटपुट बफर में पढ़ता है; सफल होने पर true */
    @Synchronized
    fun readSectors(lba: Long, count: Int, out: ByteArray, off: Int): Boolean {
        if (count <= 0 || count > 0xFFFF) return false
        if (lba < 0 || lba + count > 0xFFFFFFFFL) return false
        val cb = ByteArray(10)
        cb[0] = 0x28
        val l = lba.toInt()
        cb[2] = ((l shr 24) and 0xFF).toByte()
        cb[3] = ((l shr 16) and 0xFF).toByte()
        cb[4] = ((l shr 8) and 0xFF).toByte()
        cb[5] = (l and 0xFF).toByte()
        cb[7] = ((count shr 8) and 0xFF).toByte()
        cb[8] = (count and 0xFF).toByte()
        return try {
            command(cb, count * blockSize, true, out, off)
        } catch (e: Exception) {
            false
        }
    }

    fun close() {
        try {
            usbInterface?.let { connection?.releaseInterface(it) }
        } catch (e: Exception) {
        }
        try {
            connection?.close()
        } catch (e: Exception) {
        }
        connection = null
    }

    // ---------- Bulk-Only Transport ----------

    private fun command(cb: ByteArray, dataLen: Int, dirIn: Boolean, buf: ByteArray?, bufOff: Int): Boolean {
        val c = connection ?: return false
        val outEp = epOut ?: return false
        val inEp = epIn ?: return false

        val cbw = ByteArray(31)
        putLe32(cbw, 0, CBW_SIGNATURE)
        val t = tag++
        putLe32(cbw, 4, t)
        putLe32(cbw, 8, dataLen)
        cbw[12] = if (dirIn && dataLen > 0) 0x80.toByte() else 0
        cbw[13] = 0
        cbw[14] = cb.size.toByte()
        System.arraycopy(cb, 0, cbw, 15, cb.size)

        if (c.bulkTransfer(outEp, cbw, cbw.size, TIMEOUT_MS) != cbw.size) {
            recover()
            return false
        }

        var got = 0
        var stalled = false
        if (dataLen > 0 && buf != null) {
            while (got < dataLen) {
                val n = minOf(PIECE, dataLen - got)
                val r = c.bulkTransfer(inEp, buf, bufOff + got, n, TIMEOUT_MS)
                if (r <= 0) {
                    stalled = true
                    break
                }
                got += r
                if (r < n) break
            }
        }

        val csw = ByteArray(13)
        var haveCsw = false
        // कुछ ड्राइव गड़बड़ी पर डेटा की जगह सीधे CSW भेज देती हैं
        if (dataLen > 0 && buf != null && got == 13 && got < dataLen &&
            le32(buf, bufOff) == CSW_SIGNATURE
        ) {
            System.arraycopy(buf, bufOff, csw, 0, 13)
            haveCsw = true
        }
        if (!haveCsw) {
            if (stalled) clearHalt(inEp)
            var r = c.bulkTransfer(inEp, csw, csw.size, TIMEOUT_MS)
            if (r != csw.size) {
                clearHalt(inEp)
                r = c.bulkTransfer(inEp, csw, csw.size, TIMEOUT_MS)
            }
            if (r != csw.size) {
                recover()
                return false
            }
        }

        if (le32(csw, 0) != CSW_SIGNATURE || le32(csw, 4) != t) {
            recover()
            return false
        }
        val status = csw[12].toInt()
        if (status == 2) {
            recover()
            return false
        }
        return status == 0 && got == dataLen
    }

    private fun clearHalt(e: UsbEndpoint) {
        // standard CLEAR_FEATURE(ENDPOINT_HALT)
        connection?.controlTransfer(0x02, 0x01, 0, e.address, null, 0, 2000)
    }

    private fun recover() {
        val c = connection ?: return
        val f = usbInterface ?: return
        // Bulk-Only Mass Storage Reset
        c.controlTransfer(0x21, 0xFF, 0, f.id, null, 0, 2000)
        epIn?.let { clearHalt(it) }
        epOut?.let { clearHalt(it) }
    }
}
