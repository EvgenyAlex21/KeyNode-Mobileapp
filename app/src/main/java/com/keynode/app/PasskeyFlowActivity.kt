package com.keynode.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.provider.PendingIntentHandler
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.Executor

/** Runs the selected Credential Manager operation. A fresh BIOMETRIC_STRONG prompt unlocks
 * the profile DEK via an auth-per-use Keystore Cipher before private keys can be accessed.
 */
class PasskeyFlowActivity : FragmentActivity() {
    private var activeProfile: String = ""
    private var operationFinished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Credential operations must not appear in screenshots or task-switcher snapshots.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        if (android.os.Build.VERSION.SDK_INT < 34) return cancel("Passkeys доступны на Android 14 и новее")
        when (intent.action) {
            KeyNodeCredentialProviderService.ACTION_CREATE -> beginCreate()
            KeyNodeCredentialProviderService.ACTION_GET -> beginGet()
            KeyNodeCredentialProviderService.ACTION_UNLOCK -> beginUnlock()
            else -> cancel("Неизвестная операция Passkey")
        }
    }

    private fun beginCreate() {
        val providerRequest = runCatching { PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) }.getOrNull()
            ?: return cancel("Не удалось получить запрос создания Passkey")
        val request = providerRequest.callingRequest as? CreatePublicKeyCredentialRequest
            ?: return cancel("Запрос не является WebAuthn create")
        if (request.clientDataHash != null || providerRequest.callingAppInfo.isOriginPopulated()) {
            return cancel("Запрос от браузера отклонён: доверенный origin allowlist пока не настроен")
        }
        val options = runCatching { PasskeyProtocol.parseCreateOptions(request.requestJson) }
            .getOrElse { return cancel(it.message ?: "Некорректный WebAuthn-запрос") }
        verifyNativeCallerBeforeUnlock(providerRequest.callingAppInfo, options.rpId) { verified ->
            withAuthenticatedVault("Создать Passkey для ${options.rpId}") { vault ->
            val excluded = options.excludeCredentialIds
            require(vault.listPasskeySummaries(options.rpId).none { it.credentialId in excluded }) {
                "Этот Passkey уже зарегистрирован для указанного пользователя"
            }
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec("secp256r1"))
            val keyPair = generator.generateKeyPair()
            val credentialId = PasskeyProtocol.newCredentialId()
            val registrationJson = PasskeyProtocol.registrationResponse(options, verified.origin, credentialId, keyPair)
            val record = PasskeyCredential(
                rpId = options.rpId,
                credentialId = PasskeyProtocol.encodeBase64Url(credentialId),
                userHandle = options.userHandle,
                userName = options.userName,
                displayName = options.displayName,
                privateKeyPkcs8 = keyPair.private.encoded,
                publicKeySpki = keyPair.public.encoded
            )
            try {
                vault.savePasskey(record)
                val result = Intent()
                PendingIntentHandler.setCreateCredentialResponse(result, CreatePublicKeyCredentialResponse(registrationJson))
                OperationResult(Activity.RESULT_OK, result)
            } finally {
                credentialId.fill(0)
                record.privateKeyPkcs8.fill(0)
                record.publicKeySpki.fill(0)
            }
            }
        }
    }

    private fun beginGet() {
        val providerRequest = runCatching { PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) }.getOrNull()
            ?: return cancel("Не удалось получить запрос входа по Passkey")
        val option = providerRequest.credentialOptions.filterIsInstance<GetPublicKeyCredentialOption>().singleOrNull()
            ?: return cancel("Неподдерживаемый запрос Passkey")
        if (option.clientDataHash != null || providerRequest.callingAppInfo.isOriginPopulated()) {
            return cancel("Запрос от браузера отклонён: доверенный origin allowlist пока не настроен")
        }
        val options = runCatching { PasskeyProtocol.parseGetOptions(option.requestJson) }
            .getOrElse { return cancel(it.message ?: "Некорректный WebAuthn-запрос") }
        val passkeyId = intent.getStringExtra(KeyNodeCredentialProviderService.EXTRA_PASSKEY_ID)
            ?: return cancel("Не выбран Passkey")
        verifyNativeCallerBeforeUnlock(providerRequest.callingAppInfo, options.rpId) { verified ->
            withAuthenticatedVault("Использовать Passkey для ${options.rpId}") { vault ->
            val passkey = vault.getPasskey(passkeyId) ?: error("Passkey удалён или не найден")
            require(passkey.rpId.equals(options.rpId, ignoreCase = true)) { "RP ID не совпадает" }
            val count = vault.incrementPasskeySignCount(passkey.id)
            val responseJson = try {
                PasskeyProtocol.assertionResponse(passkey, options, verified.origin, count)
            } finally {
                passkey.privateKeyPkcs8.fill(0)
                passkey.publicKeySpki.fill(0)
            }
            val result = Intent()
            PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(PublicKeyCredential(responseJson)))
            OperationResult(Activity.RESULT_OK, result)
            }
        }
    }

    private fun verifyNativeCallerBeforeUnlock(
        caller: androidx.credentials.provider.CallingAppInfo,
        rpId: String,
        onVerified: (PasskeyOriginVerifier.VerifiedCaller) -> Unit
    ) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { PasskeyOriginVerifier.verifyNativeCaller(this@PasskeyFlowActivity, caller, rpId) }
            }
            val verified = result.getOrElse {
                cancel(it.message ?: "Не удалось подтвердить приложение и домен")
                return@launch
            }
            if (!isFinishing && !operationFinished) onVerified(verified)
        }
    }

    private fun beginUnlock() {
        val beginRequest = runCatching { PendingIntentHandler.retrieveBeginGetCredentialRequest(intent) }.getOrNull()
            ?: return cancel("Не удалось продолжить запрос Credential Manager")
        withAuthenticatedVault("Разблокировать KeyNode") { vault ->
            val response = KeyNodeCredentialProviderService.buildGetResponse(this@PasskeyFlowActivity, beginRequest, vault)
            val result = Intent()
            PendingIntentHandler.setBeginGetCredentialResponse(result, response)
            OperationResult(Activity.RESULT_OK, result)
        }
    }

    /** One-shot biometric DEK unwrap. The returned Vault is closed immediately after the operation. */
    private fun withAuthenticatedVault(title: String, operation: suspend (Vault) -> OperationResult) {
        if (operationFinished) return
        val prefs = getSharedPreferences("keynode_profiles", MODE_PRIVATE)
        activeProfile = ProfileAuth.normalizeProfile(prefs.getString("last_profile", "").orEmpty())
        if (activeProfile.isBlank() || !ProfileKeyProtection.hasBiometricWrap(this, activeProfile)) {
            return cancel("Для Passkeys сначала настройте биометрическую защиту профиля KeyNode")
        }
        val canAuthenticate = BiometricManager.from(this)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        if (canAuthenticate != BiometricManager.BIOMETRIC_SUCCESS) {
            return cancel("Для использования Passkeys нужна настроенная сильная биометрия (BIOMETRIC_STRONG)")
        }
        val cipher = runCatching { ProfileKeyProtection.prepareBiometricDecrypt(this, activeProfile) }
            .getOrElse { return cancel(it.message ?: "Не удалось подготовить биометрический ключ") }
        val executor: Executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                ProfileKeyProtection.cancelPendingBiometric(activeProfile)
                cancel("Биометрическая проверка отменена")
            }

            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                val authenticatedCipher = result.cryptoObject?.cipher
                    ?: return cancel("Android не вернул криптографически подтверждённый Cipher")
                val dataKey = runCatching { ProfileKeyProtection.finishBiometricDecrypt(activeProfile, authenticatedCipher) }
                    .getOrElse { return cancel(it.message ?: "Не удалось расшифровать ключ профиля") }
                lifecycleScope.launch {
                    var vault: Vault? = null
                    try {
                        vault = withContext(Dispatchers.IO) {
                            try { Vault(this@PasskeyFlowActivity, activeProfile, dataKey) }
                            finally { dataKey.fill(0) }
                        }
                        val operationResult = withContext(Dispatchers.IO) { operation(vault!!) }
                        if (!isFinishing && !operationFinished) {
                            operationFinished = true
                            setResult(operationResult.resultCode, operationResult.data)
                            finish()
                        }
                    } catch (t: Throwable) {
                        dataKey.fill(0)
                        cancel(t.message ?: "Операция Passkey не выполнена")
                    } finally {
                        withContext(Dispatchers.IO) { vault?.closeAndClear() }
                    }
                }
            }
        })
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle("Подтвердите доступ к криптографическому ключу хранилища")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText("Отмена")
            .setConfirmationRequired(true)
            .build()
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    private fun cancel(message: String) {
        if (operationFinished) return
        operationFinished = true
        if (activeProfile.isNotBlank()) ProfileKeyProtection.cancelPendingBiometric(activeProfile)
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    override fun onDestroy() {
        if (!operationFinished && activeProfile.isNotBlank()) ProfileKeyProtection.cancelPendingBiometric(activeProfile)
        super.onDestroy()
    }

    private data class OperationResult(val resultCode: Int, val data: Intent?)
}
