package com.keynode.app

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.IDN
import java.security.KeyPair
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.util.Locale
import java.util.Base64
import java.security.spec.PKCS8EncodedKeySpec
import java.security.KeyFactory

/** Minimal WebAuthn Level 2 ES256 platform-authenticator response builder.
 * Unsupported extensions/algorithms are rejected rather than silently misrepresented.
 */
internal object PasskeyProtocol {
    private val random = SecureRandom()
    private const val ES256 = -7

    data class CreateOptions(
        val rpId: String,
        val rpName: String,
        val challenge: String,
        val userHandle: String,
        val userName: String,
        val displayName: String,
        val excludeCredentialIds: Set<String>
    )

    data class GetOptions(
        val rpId: String,
        val challenge: String,
        val allowedCredentialIds: Set<String>,
        val userVerification: String
    )

    fun parseCreateOptions(json: String): CreateOptions {
        require(json.length in 2..128_000) { "Некорректный размер WebAuthn-запроса" }
        val root = JSONObject(json)
        val rp = root.getJSONObject("rp")
        val user = root.getJSONObject("user")
        val rpId = normalizeRpId(rp.getString("id"))
        val rpName = rp.optString("name", rpId).take(128)
        val challenge = root.getString("challenge")
        val challengeBytes = decodeBase64Url(challenge)
        require(challengeBytes.size in 16..1024) { "Challenge WebAuthn должен содержать 16–1024 байта" }
        val userHandleBytes = decodeBase64Url(user.getString("id"))
        require(userHandleBytes.size in 1..64) { "User ID должен содержать 1–64 байта" }
        val userHandle = encodeBase64Url(userHandleBytes)
        userHandleBytes.fill(0)
        challengeBytes.fill(0)
        val attachment = root.optJSONObject("authenticatorSelection")?.optString("authenticatorAttachment", "") ?: ""
        require(attachment.isBlank() || attachment == "platform") { "KeyNode поддерживает только platform-authenticator Passkeys" }
        val attestation = root.optString("attestation", "none")
        require(attestation == "none") { "KeyNode пока поддерживает только attestation=none" }
        val userName = user.getString("name").take(256)
        val displayName = user.optString("displayName", userName).take(256)
        require(userName.isNotBlank() && displayName.isNotBlank()) { "Не задано имя пользователя" }
        val params = root.getJSONArray("pubKeyCredParams")
        val supportsEs256 = (0 until params.length()).any { i ->
            val p = params.getJSONObject(i)
            p.optString("type") == "public-key" && p.optInt("alg", Int.MIN_VALUE) == ES256
        }
        require(supportsEs256) { "KeyNode поддерживает только ES256 (ECDSA P-256) для Passkeys" }
        val excluded = linkedSetOf<String>()
        val excludeCredentials = root.optJSONArray("excludeCredentials")
        if (excludeCredentials != null) {
            for (i in 0 until excludeCredentials.length()) {
                val item = excludeCredentials.getJSONObject(i)
                if (item.optString("type") == "public-key") {
                    val idBytes = decodeBase64Url(item.getString("id"))
                    require(idBytes.size in 1..1024) { "Некорректный credential ID в excludeCredentials" }
                    excluded += encodeBase64Url(idBytes)
                    idBytes.fill(0)
                }
            }
        }
        return CreateOptions(rpId, rpName, challenge, userHandle, userName, displayName, excluded)
    }

    fun parseGetOptions(json: String): GetOptions {
        require(json.length in 2..128_000) { "Некорректный размер WebAuthn-запроса" }
        val root = JSONObject(json)
        val rpId = normalizeRpId(root.getString("rpId"))
        val challenge = root.getString("challenge")
        require(decodeBase64Url(challenge).size in 16..1024) { "Challenge WebAuthn должен содержать 16–1024 байта" }
        val allowed = linkedSetOf<String>()
        val allowCredentials = root.optJSONArray("allowCredentials")
        if (allowCredentials != null) {
            for (i in 0 until allowCredentials.length()) {
                val item = allowCredentials.getJSONObject(i)
                if (item.optString("type") != "public-key") continue
                val idBytes = decodeBase64Url(item.getString("id"))
                require(idBytes.size in 1..1024) { "Некорректный credential ID в allowCredentials" }
                allowed += encodeBase64Url(idBytes)
                idBytes.fill(0)
            }
        }
        val uv = root.optString("userVerification", "preferred")
        require(uv in setOf("required", "preferred", "discouraged")) { "Некорректный userVerification" }
        return GetOptions(rpId, challenge, allowed, uv)
    }

    fun normalizeRpId(raw: String): String {
        val value = raw.trim().trimEnd('.').lowercase(Locale.ROOT)
        require(value.isNotBlank() && value.length <= 253 && !value.contains('/') && !value.contains('@')) { "Некорректный RP ID" }
        val ascii = IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        require(ascii.contains('.') && !ascii.matches(Regex("[0-9.]+")) && ascii != "localhost" && !ascii.endsWith(".localhost")) {
            "RP ID должен быть публичным доменным именем"
        }
        require(ascii.split('.').all { it.isNotBlank() && it.length <= 63 }) { "Некорректный RP ID" }
        return ascii
    }

    fun newCredentialId(): ByteArray = ByteArray(32).also(random::nextBytes)

    fun registrationResponse(options: CreateOptions, origin: String, credentialId: ByteArray, keyPair: KeyPair): String {
        val clientData = JSONObject()
            .put("type", "webauthn.create")
            .put("challenge", options.challenge)
            .put("origin", origin)
            .put("crossOrigin", false)
            .toString().toByteArray(Charsets.UTF_8)
        val authData = registrationAuthenticatorData(options.rpId, credentialId, keyPair.public as ECPublicKey)
        val attestation = Cbor.map(
            "fmt" to Cbor.text("none"),
            "attStmt" to Cbor.map(),
            "authData" to Cbor.bytes(authData)
        ).bytes
        val id = encodeBase64Url(credentialId)
        return JSONObject()
            .put("id", id)
            .put("rawId", id)
            .put("type", "public-key")
            .put("authenticatorAttachment", "platform")
            .put("response", JSONObject()
                .put("clientDataJSON", encodeBase64Url(clientData))
                .put("attestationObject", encodeBase64Url(attestation))
                .put("transports", org.json.JSONArray().put("internal")))
            .put("clientExtensionResults", JSONObject())
            .toString()
    }

    fun assertionResponse(
        passkey: PasskeyCredential,
        options: GetOptions,
        origin: String,
        signCount: Long
    ): String {
        require(passkey.rpId.equals(options.rpId, ignoreCase = true)) { "RP ID не совпадает с сохранённым Passkey" }
        val credentialId = decodeBase64Url(passkey.credentialId)
        if (options.allowedCredentialIds.isNotEmpty()) {
            require(passkey.credentialId in options.allowedCredentialIds) { "Passkey не входит в allowCredentials запроса" }
        }
        val clientData = JSONObject()
            .put("type", "webauthn.get")
            .put("challenge", options.challenge)
            .put("origin", origin)
            .put("crossOrigin", false)
            .toString().toByteArray(Charsets.UTF_8)
        val authData = authenticatorData(options.rpId, 0x05, signCount) // UP + UV
        val clientHash = MessageDigest.getInstance("SHA-256").digest(clientData)
        val signed = authData + clientHash
        val privateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(passkey.privateKeyPkcs8))
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey)
            update(signed)
            sign()
        }
        val id = encodeBase64Url(credentialId)
        return JSONObject()
            .put("id", id)
            .put("rawId", id)
            .put("type", "public-key")
            .put("authenticatorAttachment", "platform")
            .put("response", JSONObject()
                .put("clientDataJSON", encodeBase64Url(clientData))
                .put("authenticatorData", encodeBase64Url(authData))
                .put("signature", encodeBase64Url(signature))
                .put("userHandle", passkey.userHandle))
            .put("clientExtensionResults", JSONObject())
            .toString()
    }

    fun encodeBase64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun decodeBase64Url(value: String): ByteArray {
        require(value.length <= 4096 && value.matches(Regex("[A-Za-z0-9_-]*={0,2}"))) { "Некорректное base64url значение" }
        return try { Base64.getUrlDecoder().decode(value) } catch (_: Exception) { throw IllegalArgumentException("Некорректное base64url значение") }
    }

    private fun registrationAuthenticatorData(rpId: String, credentialId: ByteArray, publicKey: ECPublicKey): ByteArray {
        val cose = cosePublicKey(publicKey)
        val base = authenticatorData(rpId, 0x45, 0L) // UP + UV + AT
        return base + ByteArray(16) + byteArrayOf((credentialId.size shr 8).toByte(), credentialId.size.toByte()) + credentialId + cose
    }

    private fun authenticatorData(rpId: String, flags: Int, counter: Long): ByteArray {
        val rpHash = MessageDigest.getInstance("SHA-256").digest(rpId.toByteArray(Charsets.UTF_8))
        val count = byteArrayOf((counter ushr 24).toByte(), (counter ushr 16).toByte(), (counter ushr 8).toByte(), counter.toByte())
        return rpHash + byteArrayOf(flags.toByte()) + count
    }

    private fun cosePublicKey(publicKey: ECPublicKey): ByteArray {
        val x = publicKey.w.affineX.toFixed32()
        val y = publicKey.w.affineY.toFixed32()
        return Cbor.map(
            "1" to Cbor.integer(2),
            "3" to Cbor.integer(-7),
            "-1" to Cbor.integer(1),
            "-2" to Cbor.bytes(x),
            "-3" to Cbor.bytes(y)
        ).bytes
    }

    private fun java.math.BigInteger.toFixed32(): ByteArray {
        val raw = toByteArray()
        val unsigned = if (raw.size > 32) raw.copyOfRange(raw.size - 32, raw.size) else raw
        return ByteArray(32).also { unsigned.copyInto(it, 32 - unsigned.size) }
    }

    /** Small definite-length CBOR writer for the WebAuthn none attestation + COSE EC2 key. */
    private object Cbor {
        fun map(vararg entries: Pair<String, Any>): CborValue {
            val out = ByteArrayOutputStream()
            head(out, 5, entries.size.toLong())
            entries.forEach { (key, value) ->
                when (key) {
                    "1", "3", "-1", "-2", "-3" -> integer(out, key.toLong())
                    else -> text(out, key)
                }
                when (value) {
                    is ByteArray -> bytes(out, value)
                    is Int -> integer(out, value.toLong())
                    is Long -> integer(out, value)
                    is String -> text(out, value)
                    is CborValue -> out.write(value.bytes)
                    else -> error("Unsupported CBOR value")
                }
            }
            return CborValue(out.toByteArray())
        }
        fun map(): CborValue = CborValue(byteArrayOf(0xA0.toByte()))
        fun text(value: String) = CborValue(ByteArrayOutputStream().also { text(it, value) }.toByteArray())
        fun bytes(value: ByteArray) = CborValue(ByteArrayOutputStream().also { bytes(it, value) }.toByteArray())
        fun integer(value: Long) = CborValue(ByteArrayOutputStream().also { integer(it, value) }.toByteArray())
        private fun text(out: ByteArrayOutputStream, value: String) { val b = value.toByteArray(Charsets.UTF_8); head(out, 3, b.size.toLong()); out.write(b) }
        private fun bytes(out: ByteArrayOutputStream, value: ByteArray) { head(out, 2, value.size.toLong()); out.write(value) }
        private fun integer(out: ByteArrayOutputStream, value: Long) {
            if (value >= 0) head(out, 0, value) else head(out, 1, -1L - value)
        }
        private fun head(out: ByteArrayOutputStream, major: Int, value: Long) {
            require(value >= 0)
            when {
                value < 24 -> out.write((major shl 5) or value.toInt())
                value <= 0xff -> { out.write((major shl 5) or 24); out.write(value.toInt()) }
                value <= 0xffff -> { out.write((major shl 5) or 25); out.write((value ushr 8).toInt()); out.write(value.toInt()) }
                value <= 0xffffffffL -> { out.write((major shl 5) or 26); for (shift in 24 downTo 0 step 8) out.write((value ushr shift).toInt()) }
                else -> { out.write((major shl 5) or 27); for (shift in 56 downTo 0 step 8) out.write((value ushr shift).toInt()) }
            }
        }
        data class CborValue(val bytes: ByteArray)
    }
}
