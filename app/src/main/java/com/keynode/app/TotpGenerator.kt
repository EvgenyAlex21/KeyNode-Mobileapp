package com.keynode.app

import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object TotpGenerator {
    data class Code(val value: String, val secondsRemaining: Int)

    data class Provisioning(
        val secret: String,
        val issuer: String = "",
        val account: String = "",
        val algorithm: String = "SHA1",
        val digits: Int = 6,
        val period: Int = 30
    )

    fun current(input: String, epochMillis: Long = System.currentTimeMillis()): Code {
        val provisioning = parse(input)
        val secret = decodeBase32(provisioning.secret)
        require(secret.isNotEmpty()) { "Секрет TOTP пуст" }
        var counter: ByteArray? = null
        var hash: ByteArray? = null
        try {
            val periodMillis = provisioning.period.toLong() * 1_000L
            val timeStep = Math.floorDiv(epochMillis, periodMillis)
            counter = ByteBuffer.allocate(8).putLong(timeStep).array()
            val mac = Mac.getInstance("Hmac${provisioning.algorithm}")
            mac.init(SecretKeySpec(secret, mac.algorithm))
            hash = mac.doFinal(counter)
            val offset = hash.last().toInt() and 0x0f
            val binary = ((hash[offset].toInt() and 0x7f) shl 24) or
                ((hash[offset + 1].toInt() and 0xff) shl 16) or
                ((hash[offset + 2].toInt() and 0xff) shl 8) or
                (hash[offset + 3].toInt() and 0xff)
            val modulus = if (provisioning.digits == 8) 100_000_000L else 1_000_000L
            val code = (binary.toLong() % modulus).toString().padStart(provisioning.digits, '0')
            val secondsInStep = Math.floorMod(Math.floorDiv(epochMillis, 1_000L), provisioning.period.toLong())
            val remainder = (provisioning.period - secondsInStep).toInt()
            return Code(code, remainder)
        } finally {
            secret.fill(0)
            hash?.fill(0)
            counter?.fill(0)
        }
    }

    fun parse(input: String): Provisioning {
        val trimmed = input.trim()
        require(trimmed.isNotEmpty()) { "Введите секрет Base32 или ссылку otpauth://totp" }

        if (!trimmed.startsWith("otpauth://", ignoreCase = true)) {
            return Provisioning(secret = normalizeBase32(trimmed))
        }

        val uri = try {
            URI(trimmed)
        } catch (error: Exception) {
            throw IllegalArgumentException("Некорректная ссылка otpauth", error)
        }
        require(uri.scheme.equals("otpauth", ignoreCase = true)) { "Поддерживается формат otpauth://totp" }
        require(uri.host.equals("totp", ignoreCase = true)) {
            if (uri.host.equals("hotp", ignoreCase = true)) "HOTP использует счётчик; пока поддерживаются временные TOTP-коды"
            else "Поддерживается только тип otpauth://totp"
        }

        val params = linkedMapOf<String, String>()
        uri.rawQuery.orEmpty().split('&').filter { it.isNotBlank() }.forEach { part ->
            val split = part.split('=', limit = 2)
            if (split.size == 2) {
                val key = decodeQueryComponent(split[0]).lowercase(Locale.ROOT)
                val value = decodeQueryComponent(split[1])
                params[key] = value
            }
        }

        val secret = normalizeBase32(params["secret"].orEmpty())
        val label = decodePath(uri.rawPath.orEmpty()).trimStart('/')
        val colon = label.indexOf(':')
        val labelIssuer = if (colon >= 0) label.substring(0, colon).trim() else ""
        val account = if (colon >= 0) label.substring(colon + 1).trim() else label.trim()
        val issuer = params["issuer"]?.trim().orEmpty().ifBlank { labelIssuer }
        if (params["issuer"].orEmpty().isNotBlank() && labelIssuer.isNotBlank()) {
            require(params["issuer"].orEmpty().trim().equals(labelIssuer, ignoreCase = true)) {
                "Issuer в ссылке не совпадает с названием в метке"
            }
        }

        val algorithm = params["algorithm"].orEmpty().ifBlank { "SHA1" }.uppercase(Locale.ROOT)
        require(algorithm in setOf("SHA1", "SHA256", "SHA512")) { "Поддерживаются алгоритмы SHA1, SHA256 и SHA512" }
        val digits = params["digits"]?.let {
            it.toIntOrNull() ?: throw IllegalArgumentException("Некорректное количество цифр TOTP")
        } ?: 6
        require(digits == 6 || digits == 8) { "Количество цифр TOTP должно быть 6 или 8" }
        val period = params["period"]?.let {
            it.toIntOrNull() ?: throw IllegalArgumentException("Некорректный период TOTP")
        } ?: 30
        require(period in 1..86_400) { "Период TOTP должен быть от 1 до 86400 секунд" }

        return Provisioning(
            secret = secret,
            issuer = issuer,
            account = account,
            algorithm = algorithm,
            digits = digits,
            period = period
        )
    }

    fun normalizeForStorage(input: String): String {
        val trimmed = input.trim()
        return if (trimmed.startsWith("otpauth://", ignoreCase = true)) {
            parse(trimmed)
            trimmed
        } else {
            normalizeBase32(trimmed)
        }
    }

    fun extractSecret(input: String): String = parse(input).secret

    private fun normalizeBase32(value: String): String {
        val clean = value.uppercase(Locale.ROOT).filterNot { it.isWhitespace() || it == '-' }
        val paddingStart = clean.indexOf('=')
        val normalized = if (paddingStart >= 0) {
            require(clean.substring(paddingStart).all { it == '=' }) { "Некорректное заполнение Base32" }
            val paddingLength = clean.length - paddingStart
            require(clean.length % 8 == 0 && paddingLength in 1..6) { "Некорректное заполнение Base32" }
            val unpaddedLength = paddingStart
            val expectedPadding = (8 - unpaddedLength % 8) % 8
            require(paddingLength == expectedPadding) { "Некорректное заполнение Base32" }
            clean.substring(0, paddingStart)
        } else clean
        require(normalized.isNotEmpty() && normalized.all { it in 'A'..'Z' || it in '2'..'7' }) {
            "Секрет должен быть Base32 или ссылкой otpauth://totp"
        }
        require(normalized.length % 8 !in setOf(1, 3, 6)) { "Некорректная длина Base32-секрета" }
        val decoded = decodeBase32(normalized)
        try {
            require(decoded.isNotEmpty()) { "Секрет Base32 слишком короткий" }
        } finally {
            decoded.fill(0)
        }
        return normalized
    }

    private fun decodeQueryComponent(value: String): String =
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())

    private fun decodePath(value: String): String =
        URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())

    private fun decodeBase32(value: String): ByteArray {
        val output = ByteArray(value.length * 5 / 8)
        var buffer = 0
        var bitsLeft = 0
        var index = 0
        for (char in value) {
            val digit = when (char) {
                in 'A'..'Z' -> char.code - 'A'.code
                in '2'..'7' -> char.code - '2'.code + 26
                else -> throw IllegalArgumentException("Некорректный символ Base32")
            }
            buffer = (buffer shl 5) or digit
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                output[index++] = (buffer shr bitsLeft).toByte()
            }
        }
        require(bitsLeft == 0 || (buffer and ((1 shl bitsLeft) - 1)) == 0) {
            "Некорректные остаточные биты Base32"
        }
        return if (index == output.size) output else output.copyOf(index)
    }
}
