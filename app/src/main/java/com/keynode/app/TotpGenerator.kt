package com.keynode.app

import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** RFC 6238 TOTP (HMAC-SHA1, six digits, 30-second period), evaluated entirely on-device. */
object TotpGenerator {
    data class Code(val value: String, val secondsRemaining: Int)

    fun current(input: String, epochMillis: Long = System.currentTimeMillis()): Code {
        val secret = decodeBase32(extractSecret(input))
        require(secret.isNotEmpty()) { "Секрет TOTP пуст" }
        var counter: ByteArray? = null
        var hash: ByteArray? = null
        try {
            val period = Math.floorDiv(epochMillis, 30_000L)
            counter = ByteBuffer.allocate(8).putLong(period).array()
            val mac = Mac.getInstance("HmacSHA1")
            mac.init(SecretKeySpec(secret, "HmacSHA1"))
            hash = mac.doFinal(counter)
            val offset = hash.last().toInt() and 0x0f
            val binary = ((hash[offset].toInt() and 0x7f) shl 24) or
                ((hash[offset + 1].toInt() and 0xff) shl 16) or
                ((hash[offset + 2].toInt() and 0xff) shl 8) or
                (hash[offset + 3].toInt() and 0xff)
            val code = (binary % 1_000_000).toString().padStart(6, '0')
            val remainder = 30 - Math.floorDiv(epochMillis, 1_000L).rem(30).toInt()
            return Code(code, remainder)
        } finally {
            secret.fill(0)
            hash?.fill(0)
            counter?.fill(0)
        }
    }

    /** Accepts a Base32 seed or a standard otpauth://totp URI. */
    fun extractSecret(input: String): String {
        val trimmed = input.trim()
        val raw = if (trimmed.startsWith("otpauth://", ignoreCase = true)) {
            val uri = URI(trimmed)
            require(uri.scheme.equals("otpauth", true) && uri.host.equals("totp", true)) {
                "Поддерживаются только ссылки otpauth://totp"
            }
            val params = uri.rawQuery.orEmpty().split('&').mapNotNull { part ->
                val split = part.split('=', limit = 2)
                if (split.size != 2) null else URLDecoder.decode(split[0], "UTF-8") to URLDecoder.decode(split[1], "UTF-8")
            }.toMap()
            require(params["algorithm"].orEmpty().let { it.isBlank() || it.equals("SHA1", true) }) { "Поддерживается TOTP с алгоритмом SHA1" }
            require(params["digits"].orEmpty().let { it.isBlank() || it == "6" }) { "Поддерживаются шестизначные коды TOTP" }
            require(params["period"].orEmpty().let { it.isBlank() || it == "30" }) { "Поддерживается период TOTP 30 секунд" }
            params["secret"] ?: throw IllegalArgumentException("В ссылке otpauth отсутствует параметр secret")
        } else trimmed
        val normalized = raw.uppercase(Locale.ROOT).replace(" ", "").replace("-", "").trimEnd('=')
        require(normalized.isNotEmpty() && normalized.all { it in 'A'..'Z' || it in '2'..'7' }) {
            "Секрет должен быть Base32 или ссылкой otpauth://totp"
        }
        return normalized
    }

    private fun decodeBase32(value: String): ByteArray {
        val output = ByteArray(value.length * 5 / 8)
        var buffer = 0
        var bitsLeft = 0
        var index = 0
        for (char in value) {
            val digit = when (char) {
                in 'A'..'Z' -> char.code - 'A'.code
                in '2'..'7' -> char.code - '2'.code + 26
                else -> error("Invalid Base32")
            }
            buffer = (buffer shl 5) or digit
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                output[index++] = (buffer shr bitsLeft).toByte()
            }
        }
        return if (index == output.size) output else output.copyOf(index)
    }
}
