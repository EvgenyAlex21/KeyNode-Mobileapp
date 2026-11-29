package com.keynode.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypted, password-free index used only to present matching account labels before unlock. */
internal object AutofillIndexStore {
    data class Item(val id: Long, val title: String, val site: String, val username: String)

    @Synchronized
    fun replace(context: Context, profile: String, entries: List<Entry>) {
        val cleanProfile = ProfileAuth.normalizeProfile(profile)
        val json = JSONArray()
        entries.asSequence()
            .filter { it.type == EntryType.LOGIN && it.password.isNotEmpty() && it.id > 0L }
            .take(5_000)
            .forEach { entry ->
                json.put(JSONObject().apply {
                    put("id", entry.id)
                    put("title", entry.title.take(160))
                    put("site", entry.site.take(512))
                    put("username", entry.username.take(512))
                })
            }
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        try {
            val sealed = seal(context, indexAad(cleanProfile), bytes)
            try {
                check(
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString(indexKey(cleanProfile), Base64.encodeToString(sealed, Base64.NO_WRAP))
                        .commit()
                ) { "Could not persist the encrypted Autofill index" }
            } finally {
                sealed.fill(0)
            }
        } finally {
            bytes.fill(0)
        }
    }

    fun matching(context: Context, profile: String, webDomain: String?, packageName: String): List<Item> {
        val cleanProfile = ProfileAuth.normalizeProfile(profile)
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(indexKey(cleanProfile), null) ?: return emptyList()
        val sealed = runCatching { Base64.decode(encoded, Base64.NO_WRAP) }.getOrNull() ?: return emptyList()
        val plain = try {
            open(context, indexAad(cleanProfile), sealed)
        } catch (_: Exception) {
            sealed.fill(0)
            return emptyList()
        }
        sealed.fill(0)
        return try {
            val array = JSONArray(plain.toString(Charsets.UTF_8))
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val site = item.optString("site")
                    if (!CredentialMatcher.matches(site, webDomain, packageName.takeIf { webDomain.isNullOrBlank() })) continue
                    val id = item.optLong("id", 0L)
                    if (id > 0L) add(Item(id, item.optString("title"), site, item.optString("username")))
                }
            }.take(50)
        } finally {
            plain.fill(0)
        }
    }

    fun clear(context: Context, profile: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(indexKey(ProfileAuth.normalizeProfile(profile))).apply()
    }

    private fun indexKey(profile: String) = "index_${Vault.profileToken(profile)}"
    private fun indexAad(profile: String) = "keynode-autofill-index-v1:${Vault.profileToken(profile)}".toByteArray()
    private const val PREFS = "keynode_autofill_secure"
    private const val KEY_ALIAS = "KeyNodeAutofillIndexV1"

    internal fun seal(context: Context, aad: ByteArray, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(KEY_ALIAS))
        cipher.updateAAD(aad)
        return cipher.iv + cipher.doFinal(plaintext)
    }

    internal fun open(context: Context, aad: ByteArray, sealed: ByteArray): ByteArray {
        require(sealed.size > 12 + 16) { "Encrypted local Autofill data is truncated" }
        val iv = sealed.copyOfRange(0, 12)
        val ciphertext = sealed.copyOfRange(12, sealed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(KEY_ALIAS), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return try { cipher.doFinal(ciphertext) } finally { iv.fill(0); ciphertext.fill(0) }
    }

    internal fun key(alias: String): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }
}

/**
 * Saves accepted Android Autofill entries without forcing a PIN/biometric prompt.
 * If the vault is locked, entries are queued as AES-GCM ciphertext under Android Keystore
 * and merged into the vault after the next successful unlock.
 */
internal object PendingAutofillSaveStore {
    data class Pending(
        val profile: String,
        val title: String,
        val site: String,
        val username: String,
        val password: String,
        val sourcePackage: String,
        val sourceFingerprint: String
    )

    @Synchronized
    fun enqueue(context: Context, item: Pending) {
        val current = readAll(context).toMutableList()
        current += item.copy(profile = ProfileAuth.normalizeProfile(item.profile))
        require(current.size <= 100) { "Too many pending Autofill saves" }
        require(item.password.isNotEmpty() && item.password.length <= 4_096)
        require(item.title.length <= 160 && item.site.length <= 512 && item.username.length <= 512)
        writeAll(context, current)
    }

    @Synchronized
    fun flush(context: Context, profile: String, vault: Vault) {
        val normalized = ProfileAuth.normalizeProfile(profile)
        val all = readAll(context)
        if (all.isEmpty()) return
        val remaining = mutableListOf<Pending>()
        all.forEach { pending ->
            if (pending.profile != normalized) {
                remaining += pending
            } else {
                try {
                    val existing = vault.list().firstOrNull {
                        it.type == EntryType.LOGIN && CredentialMatcher.matches(it.site, CredentialMatcher.hostOf(pending.site), null) && it.username == pending.username
                    }
                    if (existing != null) {
                        if (existing.password != pending.password || existing.title != pending.title) {
                            vault.save(existing.copy(title = pending.title, password = pending.password))
                        }
                    } else {
                        vault.save(Entry(title = pending.title, site = pending.site, username = pending.username, password = pending.password))
                    }
                    val prefs = context.getSharedPreferences("keynode_profiles", Context.MODE_PRIVATE)
                    prefs.edit().putString(
                        "${Vault.profileToken(normalized)}.autofill_cert_${Vault.profileToken(pending.sourcePackage)}",
                        pending.sourceFingerprint
                    ).apply()
                } catch (_: Exception) {
                    remaining += pending
                }
            }
        }
        writeAll(context, remaining)
    }

    @Synchronized
    fun removeProfile(context: Context, profile: String) {
        val normalized = ProfileAuth.normalizeProfile(profile)
        try {
            val remaining = readAll(context).filterNot { it.profile == normalized }
            writeAll(context, remaining)
        } catch (_: Exception) {
            // A corrupted queue must not retain orphaned secrets after profile deletion.
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).commit()
        } finally {
            AutofillIndexStore.clear(context, normalized)
        }
    }

    @Synchronized
    private fun readAll(context: Context): List<Pending> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encoded = prefs.getString(KEY, null) ?: return emptyList()
        val sealed = try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (error: Exception) {
            throw IllegalStateException("Pending Autofill queue is corrupted", error)
        }
        val plain = try {
            AutofillIndexStore.open(context, AAD, sealed)
        } catch (error: Exception) {
            sealed.fill(0)
            throw IllegalStateException("Could not decrypt pending Autofill queue", error)
        }
        sealed.fill(0)
        return try {
            val array = JSONArray(plain.toString(Charsets.UTF_8))
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val password = obj.optString("password")
                    if (password.isEmpty() || password.length > 4_096) continue
                    add(Pending(
                        obj.optString("profile"), obj.optString("title"), obj.optString("site"),
                        obj.optString("username"), password, obj.optString("sourcePackage"),
                        obj.optString("sourceFingerprint")
                    ))
                }
            }
        } finally { plain.fill(0) }
    }

    @Synchronized
    private fun writeAll(context: Context, entries: List<Pending>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (entries.isEmpty()) {
            prefs.edit().remove(KEY).commit()
            return
        }
        val array = JSONArray()
        entries.forEach { item ->
            array.put(JSONObject().apply {
                put("profile", item.profile)
                put("title", item.title)
                put("site", item.site)
                put("username", item.username)
                put("password", item.password)
                put("sourcePackage", item.sourcePackage)
                put("sourceFingerprint", item.sourceFingerprint)
            })
        }
        val plain = array.toString().toByteArray(Charsets.UTF_8)
        try {
            val sealed = AutofillIndexStore.seal(context, AAD, plain)
            try {
                check(prefs.edit().putString(KEY, Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()) {
                    "Could not persist pending Autofill save"
                }
            } finally {
                sealed.fill(0)
            }
        } finally { plain.fill(0) }
    }

    private const val PREFS = "keynode_autofill_secure"
    private const val KEY = "pending_saves_v1"
    private val AAD = "keynode-autofill-pending-v1".toByteArray()
}
