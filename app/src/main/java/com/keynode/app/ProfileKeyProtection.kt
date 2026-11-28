package com.keynode.app

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

object ProfileKeyProtection {
    private const val PREFS = "keynode_profiles"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val IV_BYTES = 12
    private const val ITERATIONS = VaultKeyCrypto.DEFAULT_ITERATIONS
    private const val KEYED_VERIFIER_VERSION = "2"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun prefix(profile: String) = "${Vault.profileToken(profile)}."
    private fun aad(profile: String, purpose: String) = "KeyNode:${Vault.profileToken(profile)}:$purpose:v1".toByteArray(Charsets.UTF_8)
    private fun bioAlias(profile: String) = "KeyNodeBio_${Vault.profileToken(profile)}"
    private fun verifierAlias(profile: String) = "KeyNodeVerifier_${Vault.profileToken(profile)}"

    fun hasPinWrap(context: Context, profile: String): Boolean =
        prefs(context).contains(prefix(profile) + "vault_pin_wrap")

    fun hasBiometricWrap(context: Context, profile: String): Boolean =
        prefs(context).contains(prefix(profile) + "vault_bio_wrap")

    fun createProfileKey(
        context: Context,
        profile: String,
        pin: String,
        recoveryCode: String,
        allowLegacyShortPin: Boolean = false
    ): ByteArray {
        val allowedPinLength = if (allowLegacyShortPin) pin.length in 4..8 else pin.length in 6..8
        require(allowedPinLength && pin.all(Char::isDigit)) { "PIN must contain 6–8 digits" }
        require(recoveryCode.length >= 8) { "Recovery code must contain at least 8 characters" }
        val dataKey = VaultKeyCrypto.randomDataKey()
        try {
            val pinSalt = VaultKeyCrypto.randomSalt()
            val recoverySalt = VaultKeyCrypto.randomSalt()
            val pinWrapped = VaultKeyCrypto.wrapWithPasscode(dataKey, pin.toCharArray(), pinSalt, ITERATIONS, aad(profile, "pin"))
            val recoveryWrapped = VaultKeyCrypto.wrapWithPasscode(dataKey, recoveryCode.toCharArray(), recoverySalt, ITERATIONS, aad(profile, "recovery"))
            val pinSealed: ByteArray
            val recoverySealed: ByteArray
            try {
                pinSealed = sealForDevice(context, profile, "pin", pinWrapped)
                recoverySealed = sealForDevice(context, profile, "recovery", recoveryWrapped)
            } finally {
                pinWrapped.fill(0)
                recoveryWrapped.fill(0)
            }
            val p = prefix(profile)
            val pinVerifier = createKeyedVerifier(profile, "pin", pin)
            val recoveryVerifier = createKeyedVerifier(profile, "recovery", recoveryCode)
            prefs(context).edit()
                .putString(p + "pin_salt", pinVerifier.salt)
                .putString(p + "pin_hash", pinVerifier.hash)
                .putString(p + "pin_iterations", pinVerifier.iterations.toString())
                .putString(p + "pin_verifier_version", KEYED_VERIFIER_VERSION)
                .putString(p + "recovery_salt", recoveryVerifier.salt)
                .putString(p + "recovery_hash", recoveryVerifier.hash)
                .putString(p + "recovery_iterations", recoveryVerifier.iterations.toString())
                .putString(p + "recovery_verifier_version", KEYED_VERIFIER_VERSION)
                .putString(p + "vault_pin_salt", Base64.encodeToString(pinSalt, Base64.NO_WRAP))
                .putString(p + "vault_pin_wrap", Base64.encodeToString(pinSealed, Base64.NO_WRAP))
                .putString(p + "vault_pin_iterations", ITERATIONS.toString())
                .putString(p + "vault_recovery_salt", Base64.encodeToString(recoverySalt, Base64.NO_WRAP))
                .putString(p + "vault_recovery_wrap", Base64.encodeToString(recoverySealed, Base64.NO_WRAP))
                .putString(p + "vault_recovery_iterations", ITERATIONS.toString())
                .putBoolean(p + "biometric", false)
                .commit()
                .also { check(it) { "Не удалось сохранить параметры ключа хранилища" } }
            return dataKey
        } catch (t: Throwable) {
            dataKey.fill(0)
            throw t
        }
    }

    fun migrateLegacyVault(context: Context, profile: String, pin: String, recoveryCode: String): ByteArray {
        val legacyVault = Vault(context, profile)
        val entries = try { legacyVault.list() } finally { legacyVault.close() }
        val p = prefix(profile)
        val oldPrefs = prefs(context)
        val oldPinSalt = oldPrefs.getString(p + "pin_salt", null)
        val oldPinHash = oldPrefs.getString(p + "pin_hash", null)
        val oldPinIterations = oldPrefs.getString(p + "pin_iterations", null)
        val oldPinVerifierVersion = oldPrefs.getString(p + "pin_verifier_version", null)
        val oldRecoverySalt = oldPrefs.getString(p + "recovery_salt", null)
        val oldRecoveryHash = oldPrefs.getString(p + "recovery_hash", null)
        val oldRecoveryIterations = oldPrefs.getString(p + "recovery_iterations", null)
        val oldRecoveryVerifierVersion = oldPrefs.getString(p + "recovery_verifier_version", null)
        val dataKey = createProfileKey(context, profile, pin, recoveryCode, allowLegacyShortPin = true)
        var committed = false
        try {
            val upgraded = Vault(context, profile, dataKey)
            try {
                upgraded.replaceAll(entries)
                committed = true
            } finally {
                upgraded.closeAndClear()
            }
            if (!committed) error("Не удалось записать новое зашифрованное хранилище")
            runCatching {
                KeyStore.getInstance(KEYSTORE).apply {
                    load(null)
                    deleteEntry("KeyNodeVault_${Vault.profileToken(profile)}")
                    deleteEntry("KeyNodeVault")
                }
            }
            context.applicationContext.deleteDatabase("keynode.db")
            return dataKey
        } catch (t: Throwable) {
            if (!committed) {
                val editor = prefs(context).edit()
                    .remove(p + "vault_pin_salt").remove(p + "vault_pin_wrap").remove(p + "vault_pin_iterations")
                    .remove(p + "vault_recovery_salt").remove(p + "vault_recovery_wrap").remove(p + "vault_recovery_iterations")
                if (oldPinSalt == null) editor.remove(p + "pin_salt") else editor.putString(p + "pin_salt", oldPinSalt)
                if (oldPinHash == null) editor.remove(p + "pin_hash") else editor.putString(p + "pin_hash", oldPinHash)
                if (oldPinIterations == null) editor.remove(p + "pin_iterations") else editor.putString(p + "pin_iterations", oldPinIterations)
                if (oldPinVerifierVersion == null) editor.remove(p + "pin_verifier_version") else editor.putString(p + "pin_verifier_version", oldPinVerifierVersion)
                if (oldRecoverySalt == null) editor.remove(p + "recovery_salt") else editor.putString(p + "recovery_salt", oldRecoverySalt)
                if (oldRecoveryHash == null) editor.remove(p + "recovery_hash") else editor.putString(p + "recovery_hash", oldRecoveryHash)
                if (oldRecoveryIterations == null) editor.remove(p + "recovery_iterations") else editor.putString(p + "recovery_iterations", oldRecoveryIterations)
                if (oldRecoveryVerifierVersion == null) editor.remove(p + "recovery_verifier_version") else editor.putString(p + "recovery_verifier_version", oldRecoveryVerifierVersion)
                editor.commit()
            }
            dataKey.fill(0)
            throw t
        }
    }

    fun unlockWithPin(context: Context, profile: String, pin: String): ByteArray =
        unwrap(context, profile, pin, "vault_pin_salt", "vault_pin_wrap", "vault_pin_iterations", "pin")

    fun unlockWithRecovery(context: Context, profile: String, recoveryCode: String): ByteArray =
        unwrap(context, profile, recoveryCode, "vault_recovery_salt", "vault_recovery_wrap", "vault_recovery_iterations", "recovery")

    private fun unwrap(
        context: Context, profile: String, passcode: String,
        saltName: String, wrappedName: String, iterationName: String, purpose: String
    ): ByteArray {
        val p = prefix(profile)
        val preferences = prefs(context)
        val salt = Base64.decode(preferences.getString(p + saltName, null) ?: error("Хранилище ещё не защищено новым ключом"), Base64.NO_WRAP)
        val sealed = Base64.decode(preferences.getString(p + wrappedName, null) ?: error("Обёртка ключа отсутствует"), Base64.NO_WRAP)
        return try {
            val wrapped = unsealForDevice(context, profile, purpose, sealed)
            try {
                val iterations = preferences.getString(p + iterationName, ITERATIONS.toString())?.toIntOrNull() ?: ITERATIONS
                VaultKeyCrypto.unwrapWithPasscode(wrapped, passcode.toCharArray(), salt, iterations, aad(profile, purpose))
            } finally { wrapped.fill(0) }
        } finally {
            salt.fill(0)
            sealed.fill(0)
        }
    }

    data class CredentialVerifier(val salt: String, val hash: String, val iterations: Int)

    fun matchesPinCredential(context: Context, profile: String, candidate: String): Boolean =
        matchesCredential(context, profile, "pin", candidate)

    fun matchesRecoveryCredential(context: Context, profile: String, candidate: String): Boolean =
        matchesCredential(context, profile, "recovery", candidate)

    fun needsPinVerifierUpgrade(context: Context, profile: String): Boolean =
        prefs(context).getString(prefix(profile) + "pin_verifier_version", null) != KEYED_VERIFIER_VERSION

    fun needsRecoveryVerifierUpgrade(context: Context, profile: String): Boolean =
        prefs(context).getString(prefix(profile) + "recovery_verifier_version", null) != KEYED_VERIFIER_VERSION

    fun upgradePinVerifier(context: Context, profile: String, pin: String) =
        saveKeyedVerifier(context, profile, "pin", pin)

    fun upgradeRecoveryVerifier(context: Context, profile: String, recoveryCode: String) =
        saveKeyedVerifier(context, profile, "recovery", recoveryCode)

    private fun matchesCredential(context: Context, profile: String, purpose: String, candidate: String): Boolean {
        val p = prefix(profile)
        val preferences = prefs(context)
        val salt = preferences.getString(p + "${purpose}_salt", "").orEmpty()
        val expected = preferences.getString(p + "${purpose}_hash", "").orEmpty()
        val iterations = preferences.getString(p + "${purpose}_iterations", "210000")?.toIntOrNull() ?: 210000
        if (salt.isBlank() || expected.isBlank()) return false
        if (preferences.getString(p + "${purpose}_verifier_version", null) != KEYED_VERIFIER_VERSION) {
            return ProfileAuth.matches(candidate, salt, expected, iterations)
        }
        val derived = ProfileAuth.deriveSecretBytes(candidate, salt, iterations)
        return try {
            val actual = calculateKeyedVerifier(profile, purpose, derived)
            val expectedBytes = Base64.decode(expected, Base64.DEFAULT)
            try { MessageDigest.isEqual(actual, expectedBytes) }
            finally {
                actual.fill(0)
                expectedBytes.fill(0)
            }
        } finally {
            derived.fill(0)
        }
    }

    private fun createKeyedVerifier(profile: String, purpose: String, secret: String): CredentialVerifier {
        getOrCreateVerifierKey(profile)
        val salt = ProfileAuth.newSalt()
        val iterations = ProfileAuth.CURRENT_ITERATIONS
        val derived = ProfileAuth.deriveSecretBytes(secret, salt, iterations)
        return try {
            val verifier = calculateKeyedVerifier(profile, purpose, derived)
            try {
                CredentialVerifier(salt, Base64.encodeToString(verifier, Base64.NO_WRAP), iterations)
            } finally { verifier.fill(0) }
        } finally { derived.fill(0) }
    }

    private fun calculateKeyedVerifier(profile: String, purpose: String, derived: ByteArray): ByteArray {
        val key = getVerifierKey(profile)
        return Mac.getInstance("HmacSHA256").run {
            init(key)
            update(aad(profile, "credential-verifier:$purpose:v2"))
            doFinal(derived)
        }
    }

    private fun saveKeyedVerifier(context: Context, profile: String, purpose: String, secret: String) {
        val verifier = createKeyedVerifier(profile, purpose, secret)
        val p = prefix(profile)
        val committed = prefs(context).edit()
            .putString(p + "${purpose}_salt", verifier.salt)
            .putString(p + "${purpose}_hash", verifier.hash)
            .putString(p + "${purpose}_iterations", verifier.iterations.toString())
            .putString(p + "${purpose}_verifier_version", KEYED_VERIFIER_VERSION)
            .commit()
        check(committed) { "Не удалось обновить защищённый verifier учётных данных" }
    }

    fun updatePinCredential(context: Context, profile: String, dataKey: ByteArray, newPin: String): CredentialVerifier {
        require(newPin.length in 6..8 && newPin.all(Char::isDigit)) { "PIN must contain 6–8 digits" }
        val verifier = createKeyedVerifier(profile, "pin", newPin)
        val wrapSalt = VaultKeyCrypto.randomSalt()
        val wrapped = VaultKeyCrypto.wrapWithPasscode(dataKey, newPin.toCharArray(), wrapSalt, ITERATIONS, aad(profile, "pin"))
        val sealed = try { sealForDevice(context, profile, "pin", wrapped) } finally { wrapped.fill(0) }
        try {
            val p = prefix(profile)
            val committed = prefs(context).edit()
                .putString(p + "pin_salt", verifier.salt)
                .putString(p + "pin_hash", verifier.hash)
                .putString(p + "pin_iterations", verifier.iterations.toString())
                .putString(p + "pin_verifier_version", KEYED_VERIFIER_VERSION)
                .putString(p + "vault_pin_salt", Base64.encodeToString(wrapSalt, Base64.NO_WRAP))
                .putString(p + "vault_pin_wrap", Base64.encodeToString(sealed, Base64.NO_WRAP))
                .putString(p + "vault_pin_iterations", ITERATIONS.toString())
                .commit()
            check(committed) { "Не удалось атомарно обновить PIN и ключ хранилища" }
            return verifier
        } finally { sealed.fill(0) }
    }

    fun updateRecoveryCredential(context: Context, profile: String, dataKey: ByteArray, newRecovery: String): CredentialVerifier {
        require(newRecovery.length >= 8) { "Recovery code must contain at least 8 characters" }
        val verifier = createKeyedVerifier(profile, "recovery", newRecovery)
        val wrapSalt = VaultKeyCrypto.randomSalt()
        val wrapped = VaultKeyCrypto.wrapWithPasscode(dataKey, newRecovery.toCharArray(), wrapSalt, ITERATIONS, aad(profile, "recovery"))
        val sealed = try { sealForDevice(context, profile, "recovery", wrapped) } finally { wrapped.fill(0) }
        try {
            val p = prefix(profile)
            val committed = prefs(context).edit()
                .putString(p + "recovery_salt", verifier.salt)
                .putString(p + "recovery_hash", verifier.hash)
                .putString(p + "recovery_iterations", verifier.iterations.toString())
                .putString(p + "recovery_verifier_version", KEYED_VERIFIER_VERSION)
                .putString(p + "vault_recovery_salt", Base64.encodeToString(wrapSalt, Base64.NO_WRAP))
                .putString(p + "vault_recovery_wrap", Base64.encodeToString(sealed, Base64.NO_WRAP))
                .putString(p + "vault_recovery_iterations", ITERATIONS.toString())
                .commit()
            check(committed) { "Не удалось атомарно обновить секретный код и ключ хранилища" }
            return verifier
        } finally { sealed.fill(0) }
    }

    fun prepareBiometricEncrypt(context: Context, profile: String): Cipher {
        val key = createOrGetBiometricKey(profile, replace = !hasBiometricWrap(context, profile))
        return Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
    }

    fun prepareBiometricDecrypt(context: Context, profile: String): Cipher {
        check(hasBiometricWrap(context, profile)) { "Биометрический ключ не настроен" }
        val p = prefix(profile)
        val wrapped = Base64.decode(prefs(context).getString(p + "vault_bio_wrap", null) ?: error("Biometric wrapper missing"), Base64.NO_WRAP)
        require(wrapped.size > IV_BYTES + 16) { "Biometric wrapper is damaged" }
        val iv = wrapped.copyOfRange(0, IV_BYTES)
        val ciphertext = wrapped.copyOfRange(IV_BYTES, wrapped.size)
        val key = getBiometricKey(profile)
        return Cipher.getInstance(CIPHER).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cachedBiometricCiphertext.put(profile, ciphertext)?.fill(0)
        }
    }

    fun finishBiometricEncrypt(context: Context, profile: String, authenticatedCipher: Cipher, dataKey: ByteArray) {
        authenticatedCipher.updateAAD(aad(profile, "biometric"))
        val encrypted = authenticatedCipher.iv + authenticatedCipher.doFinal(dataKey)
        try {
            val p = prefix(profile)
            val committed = prefs(context).edit()
                .putString(p + "vault_bio_wrap", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putBoolean(p + "biometric", true)
                .commit()
            check(committed) { "Не удалось сохранить биометрическую обёртку ключа" }
        } finally { encrypted.fill(0) }
    }

    fun finishBiometricDecrypt(profile: String, authenticatedCipher: Cipher): ByteArray {
        val ciphertext = cachedBiometricCiphertext.remove(profile) ?: error("Biometric operation expired")
        try {
            authenticatedCipher.updateAAD(aad(profile, "biometric"))
            val dataKey = authenticatedCipher.doFinal(ciphertext)
            if (dataKey.size != 32) {
                dataKey.fill(0)
                error("Invalid DEK")
            }
            return dataKey
        } finally { ciphertext.fill(0) }
    }

    fun cancelPendingBiometric(profile: String) { cachedBiometricCiphertext.remove(profile)?.fill(0) }

    fun removeBiometric(context: Context, profile: String) {
        val p = prefix(profile)
        prefs(context).edit().remove(p + "vault_bio_wrap").putBoolean(p + "biometric", false).commit()
        runCatching {
            KeyStore.getInstance(KEYSTORE).apply { load(null); deleteEntry(bioAlias(profile)) }
        }
        cancelPendingBiometric(profile)
    }

    fun clearInvalidBiometric(context: Context, profile: String) = removeBiometric(context, profile)

    fun wipeProfile(context: Context, profile: String) {
        val normalized = ProfileAuth.normalizeProfile(profile)
        val p = prefix(normalized)
        val editor = prefs(context).edit()
        listOf(
            "vault_pin_wrap", "vault_pin_iterations",
            "vault_recovery_wrap", "vault_recovery_iterations",
            "vault_bio_wrap", "biometric",
            "recovery_salt", "recovery_hash", "recovery_iterations"
        ).forEach { editor.remove(p + it) }
        prefs(context).all.keys.filter { it.startsWith(p) }.forEach { editor.remove(it) }
        editor.commit()
        removeBiometric(context, normalized)
        runCatching {
            val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            listOf(
                "KeyNodeVault_${Vault.profileToken(normalized)}",
                "KeyNodeSeal_${Vault.profileToken(normalized)}",
                bioAlias(normalized),
                verifierAlias(normalized)
            ).forEach { alias ->
                if (store.containsAlias(alias)) store.deleteEntry(alias)
            }
        }
        cancelPendingBiometric(normalized)
    }

    private fun sealForDevice(context: Context, profile: String, purpose: String, bytes: ByteArray): ByteArray {
        val key = getOrCreateDeviceSealKey(profile)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad(profile, "device-seal:$purpose"))
        return cipher.iv + cipher.doFinal(bytes)
    }

    private fun unsealForDevice(context: Context, profile: String, purpose: String, sealed: ByteArray): ByteArray {
        require(sealed.size > IV_BYTES + 16) { "Device-sealed wrapper is truncated" }
        val key = getDeviceSealKey(profile)
        val iv = sealed.copyOfRange(0, IV_BYTES)
        val payload = sealed.copyOfRange(IV_BYTES, sealed.size)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad(profile, "device-seal:$purpose"))
        return cipher.doFinal(payload)
    }

    private fun getDeviceSealKey(profile: String): SecretKey {
        val alias = "KeyNodeSeal_${Vault.profileToken(profile)}"
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val key = store.getKey(alias, null) as? SecretKey
            ?: error("Ключ устройства утрачен; локальная резервная копия требуется для восстановления")
        requireHardwareBacked(key)
        return key
    }

    private fun getOrCreateDeviceSealKey(profile: String): SecretKey {
        val alias = "KeyNodeSeal_${Vault.profileToken(profile)}"
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let {
            requireHardwareBacked(it)
            return it
        }
        return generateKeystoreAesKey(alias, requireAuthentication = false)
    }

    private fun getOrCreateVerifierKey(profile: String): SecretKey {
        val alias = verifierAlias(profile)
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let {
            requireHardwareBacked(it)
            return it
        }

        fun generate(useStrongBox: Boolean): SecretKey {
            val builder = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            ).setDigests(KeyProperties.DIGEST_SHA256)
            if (useStrongBox && Build.VERSION.SDK_INT >= 28) builder.setIsStrongBoxBacked(true)
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE)
            generator.init(builder.build())
            return generator.generateKey().also(::requireHardwareBacked)
        }

        if (Build.VERSION.SDK_INT >= 28) {
            try {
                return generate(useStrongBox = true)
            } catch (_: Exception) {
                runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null); deleteEntry(alias) } }
            }
        }
        return generate(useStrongBox = false)
    }

    private fun getVerifierKey(profile: String): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val key = store.getKey(verifierAlias(profile), null) as? SecretKey
            ?: error("Защищённый ключ проверки PIN утрачен. Требуется восстановление профиля из локальной резервной копии.")
        requireHardwareBacked(key)
        return key
    }

    private fun createOrGetBiometricKey(profile: String, replace: Boolean): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val alias = bioAlias(profile)
        if (replace && store.containsAlias(alias)) store.deleteEntry(alias)
        if (!replace && store.containsAlias(alias)) {
            val key = store.getKey(alias, null) as SecretKey
            requireHardwareBacked(key)
            return key
        }
        return generateKeystoreAesKey(alias, requireAuthentication = true)
    }

    private fun generateKeystoreAesKey(alias: String, requireAuthentication: Boolean): SecretKey {
        fun generate(useStrongBox: Boolean): SecretKey {
            val builder = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(requireAuthentication)
            if (requireAuthentication) {
                builder.setInvalidatedByBiometricEnrollment(true)
                if (Build.VERSION.SDK_INT >= 30) {
                    builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                } else {
                    @Suppress("DEPRECATION")
                    builder.setUserAuthenticationValidityDurationSeconds(-1)
                }
            }
            if (useStrongBox && Build.VERSION.SDK_INT >= 28) builder.setIsStrongBoxBacked(true)
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            generator.init(builder.build())
            return generator.generateKey().also(::requireHardwareBacked)
        }

        if (Build.VERSION.SDK_INT >= 28) {
            try {
                return generate(useStrongBox = true)
            } catch (_: Exception) {
                runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null); deleteEntry(alias) } }
            }
        }
        return generate(useStrongBox = false)
    }

    private fun getBiometricKey(profile: String): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val key = store.getKey(bioAlias(profile), null) as? SecretKey ?: error("Биометрический ключ утрачен")
        requireHardwareBacked(key)
        return key
    }

    private fun requireHardwareBacked(key: SecretKey) {
        val factory = SecretKeyFactory.getInstance(key.algorithm, KEYSTORE)
        val info = factory.getKeySpec(key, KeyInfo::class.java)
        val secure = if (Build.VERSION.SDK_INT >= 31) {
            val securityLevel = runCatching {
                KeyInfo::class.java.getMethod("getSecurityLevel").invoke(info) as Int
            }.getOrNull()
            securityLevel == 1 || securityLevel == 2 || securityLevel == -1
        } else {
            runCatching {
                KeyInfo::class.java.getMethod("isInsideSecureHardware").invoke(info) as Boolean
            }.getOrDefault(false)
        }
        check(secure) {
            "Android Keystore сообщил о программном уровне защиты ключа. Для KeyNode требуется аппаратный TEE или StrongBox; операция прекращена."
        }
    }

    private val cachedBiometricCiphertext = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
}
