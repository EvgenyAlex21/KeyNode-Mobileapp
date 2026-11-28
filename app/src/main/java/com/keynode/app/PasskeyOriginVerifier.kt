package com.keynode.app

import android.content.Context
import androidx.credentials.provider.CallingAppInfo
import org.json.JSONArray
import java.security.MessageDigest

internal object PasskeyOriginVerifier {
    private const val RELATION = "delegate_permission/common.get_login_creds"
    private const val MAX_ASSET_LINKS_BYTES = 64 * 1024

    data class VerifiedCaller(val packageName: String, val origin: String, val certificateFingerprint: String)

    fun verifyNativeCaller(context: Context, caller: CallingAppInfo, rpIdInput: String): VerifiedCaller {
        require(!caller.isOriginPopulated()) {
            "Запрос от браузера/привилегированного приложения отклонён: для него ещё не настроен проверенный allowlist origin."
        }
        val rpId = PasskeyProtocol.normalizeRpId(rpIdInput)
        val packageName = caller.packageName
        require(packageName.isNotBlank() && packageName.length <= 255)
        val signers = caller.signingInfo.apkContentsSigners
        require(signers.size == 1) { "Поддерживаются только приложения с одним активным сертификатом подписи" }
        val digest = MessageDigest.getInstance("SHA-256").digest(signers.single().toByteArray())
        val fingerprint = digest.joinToString(":") { "%02X".format(it) }
        require(isAssetLinkPresent(rpId, packageName, fingerprint)) {
            "Сайт $rpId не подтвердил связь с Android-приложением $packageName через Digital Asset Links"
        }
        return VerifiedCaller(packageName, "android:apk-key-hash:${PasskeyProtocol.encodeBase64Url(digest)}", fingerprint)
    }

    private fun isAssetLinkPresent(rpId: String, packageName: String, fingerprint: String): Boolean {
        val addresses = PinnedHttps.resolvePublicAddresses(rpId)
        require(addresses != null) {
            "RP ID указывает на локальный, частный или зарезервированный адрес"
        }
        val response = PinnedHttps.get(
            host = rpId,
            path = "/.well-known/assetlinks.json",
            pinnedAddresses = addresses,
            maxBytes = MAX_ASSET_LINKS_BYTES,
            accept = "application/json",
            userAgent = "KeyNode-Android-Passkey/1.0.0",
            timeoutMillis = 5_000
        ) ?: return false
        require(response.code == 200) { "Не удалось проверить Digital Asset Links для $rpId" }
        val statements = JSONArray(response.body.toString(Charsets.UTF_8))
        for (i in 0 until statements.length()) {
            val statement = statements.optJSONObject(i) ?: continue
            val relations = statement.optJSONArray("relation") ?: continue
            if ((0 until relations.length()).none { relations.optString(it) == RELATION }) continue
            val target = statement.optJSONObject("target") ?: continue
            if (target.optString("namespace") != "android_app" || target.optString("package_name") != packageName) continue
            val fingerprints = target.optJSONArray("sha256_cert_fingerprints") ?: continue
            if ((0 until fingerprints.length()).any { fingerprints.optString(it).equals(fingerprint, ignoreCase = true) }) return true
        }
        return false
    }
}
