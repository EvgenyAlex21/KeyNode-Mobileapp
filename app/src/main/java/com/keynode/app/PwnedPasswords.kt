package com.keynode.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/**
 * Opt-in check against HIBP Pwned Passwords range API.
 * Only the first five hexadecimal SHA-1 characters leave this device (k-anonymity).
 * The password, full SHA-1, username and account URL are never sent.
 */
object PwnedPasswords {
    data class Result(val compromised: Boolean, val prevalence: Long, val checkedAtMillis: Long = System.currentTimeMillis())

    suspend fun check(password: CharArray): Result = withContext(Dispatchers.IO) {
        require(password.isNotEmpty()) { "Пароль пустой" }
        try {
            val sha1 = sha1Hex(password)
            val prefix = sha1.substring(0, 5)
            val suffix = sha1.substring(5)
            checkRange(prefix, suffix)
        } finally {
            // This API consumes the provided mutable buffer so callers can avoid retaining it.
            password.fill('\u0000')
        }
    }

    internal fun sha1Hex(password: CharArray): String {
        val encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password))
        val bytes = ByteArray(encoded.remaining())
        encoded.get(bytes)
        return try {
            MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02X".format(it) }
        } finally {
            bytes.fill(0)
            if (encoded.hasArray()) encoded.array().fill(0)
        }
    }

    internal fun parseRangeResponse(prefix: String, suffix: String, body: String): Result {
        require(prefix.matches(Regex("[0-9A-Fa-f]{5}"))) { "Неверный префикс SHA-1" }
        require(suffix.matches(Regex("[0-9A-Fa-f]{35}"))) { "Неверный суффикс SHA-1" }
        var prevalence = 0L
        var found = false
        body.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            val split = trimmed.split(':', limit = 2)
            require(split.size == 2 && split[0].matches(Regex("[0-9A-Fa-f]{35}"))) {
                "Сервер вернул некорректный формат ответа"
            }
            val count = split[1].toLongOrNull() ?: throw IllegalArgumentException("Некорректное число совпадений")
            require(count >= 0) { "Некорректное число совпадений" }
            // Add-Padding responses contain synthetic records with count 0; ignore them.
            if (count > 0 && split[0].equals(suffix, ignoreCase = true)) {
                found = true
                prevalence = count
            }
        }
        return Result(found, if (found) prevalence else 0L)
    }

    private fun checkRange(prefix: String, suffix: String): Result {
        val url = URL("https://api.pwnedpasswords.com/range/$prefix")
        val connection = (url.openConnection() as HttpsURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Add-Padding", "true")
            setRequestProperty("User-Agent", "KeyNode-Android/1.8.1")
            setRequestProperty("Accept", "text/plain")
        }
        try {
            val code = connection.responseCode
            require(code == HttpURLConnection.HTTP_OK) { "Сервис проверки паролей недоступен (HTTP $code)" }
            val body = connection.inputStream.use { input ->
                val output = StringBuilder()
                val reader = BufferedReader(InputStreamReader(input, StandardCharsets.US_ASCII))
                val buffer = CharArray(4_096)
                var total = 0
                while (true) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= MAX_RESPONSE_CHARS) { "Ответ сервиса слишком большой" }
                    output.append(buffer, 0, n)
                }
                output.toString()
            }
            return parseRangeResponse(prefix, suffix, body)
        } finally {
            connection.disconnect()
        }
    }

    private const val MAX_RESPONSE_CHARS = 2 * 1024 * 1024
}
