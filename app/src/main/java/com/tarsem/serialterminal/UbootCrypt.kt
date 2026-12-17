package com.tarsem.serialterminal

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * MStar UBOOT (boot/recovery) images AES key से encrypt/decrypt करना।
 *
 * ⚠ अनिश्चित: MStarBinTool-GUI का मैनुअल सिर्फ़ इतना बताता है कि एक AES key चाहिए,
 * पर mode (ECB/CBC), IV, और कितना हिस्सा encrypted है — यह नहीं लिखा। यहाँ
 * AES-128-ECB, पूरी फाइल (16 bytes के गुणक तक) माना गया है, जो इस तरह के टूल में
 * आम है। गलत निकले तो output में साफ़ MStar header (पहले bytes में कुछ पहचान)
 * ढूँढकर पुष्टि करें।
 */
object UbootCrypt {

    fun process(key: ByteArray, data: ByteArray, encrypt: Boolean): ByteArray {
        require(key.size == 16) { "AES key ठीक 16 bytes की होनी चाहिए (मिली: ${key.size})" }
        val whole = data.size - data.size % 16
        require(whole > 0) { "फाइल बहुत छोटी है" }
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        val out = data.copyOf()
        val done = cipher.doFinal(data, 0, whole)
        done.copyInto(out, 0)
        return out // आखिरी 0-15 bytes (अगर हों) बिना बदले रहते हैं
    }

    /** डिक्रिप्ट किए गए uboot image में आम तौर पर यह निशान दिखता है, तो key सही थी। */
    fun looksDecrypted(data: ByteArray): Boolean {
        val head = String(data, 0, minOf(32, data.size), Charsets.ISO_8859_1)
        return head.contains("MStar", true) || data.size > 8 && data[0] == 0x27.toByte() &&
            data[1] == 0x05.toByte() && data[2] == 0x19.toByte() && data[3] == 0x56.toByte()
    }
}
