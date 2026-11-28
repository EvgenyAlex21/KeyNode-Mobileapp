package com.keynode.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.WindowManager
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor
import javax.crypto.Cipher


class AutofillSaveActivity : FragmentActivity() {
    private lateinit var profile: String
    private lateinit var title: String
    private lateinit var site: String
    private lateinit var username: String
    private lateinit var password: String
    private lateinit var sourcePackage: String
    private lateinit var sourceFingerprint: String
    private var checkingPin = false
    private var pinDialog: AlertDialog? = null
    private val prefs by lazy { getSharedPreferences("keynode_profiles", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        profile = intent.getStringExtra(EXTRA_PROFILE)?.let(ProfileAuth::normalizeProfile)
            ?: return cancel("Профиль не указан")
        if (prefs.getStringSet("profiles", emptySet())?.contains(profile) != true ||
            !ProfileKeyProtection.hasPinWrap(this, profile)
        ) return cancel("Сначала откройте и разблокируйте профиль KeyNode")
        title = intent.getStringExtra(EXTRA_TITLE).orEmpty().take(160)
        site = intent.getStringExtra(EXTRA_SITE).orEmpty().take(512)
        username = intent.getStringExtra(EXTRA_USERNAME).orEmpty().take(512)
        password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty().take(4096)
        sourcePackage = intent.getStringExtra(EXTRA_SOURCE_PACKAGE).orEmpty().take(255)
        if (title.isBlank() || site.isBlank() || password.isBlank() || sourcePackage.isBlank()) {
            Log.w("KeyNodeAutofill", "Save activity received incomplete metadata")
            return cancel("Не удалось получить обязательные данные; запись не сохранена")
        }
        val lockedUntil = prefs.getLong(prefKey("locked_until"), 0L)
        if (System.currentTimeMillis() < lockedUntil) return cancel("KeyNode временно заблокирован. Сохранение отменено.")
        sourceFingerprint = try {
            AppSignatureFingerprint.forInstalledPackage(this, sourcePackage)
        } catch (_: Exception) {
            return cancel("Не удалось проверить подпись приложения-источника")
        }
        val savedFingerprint = prefs.getString(prefKey("autofill_cert_${Vault.profileToken(sourcePackage)}"), null)
        if (savedFingerprint != null && savedFingerprint != sourceFingerprint) {
            return cancel("Подпись приложения изменилась. Сначала подтвердите источник через обычное автозаполнение KeyNode.")
        }
        Log.i("KeyNodeAutofill", "Save confirmation opened for package=$sourcePackage; username=${username.isNotBlank()}")
        showSaveConfirmation(savedFingerprint)
    }

    private fun prefKey(key: String) = "${Vault.profileToken(profile)}.$key"

    private fun showSaveConfirmation(savedFingerprint: String?) {
        val signer = if (savedFingerprint == sourceFingerprint) {
            "Подпись источника совпадает с ранее подтверждённой."
        } else {
            "Подпись источника ещё не закреплена. При сохранении она будет записана для будущих проверок."
        }
        AlertDialog.Builder(this)
            .setTitle("Сохранить пароль в KeyNode?")
            .setMessage("Приложение: $sourcePackage\nСайт / пакет: $site\nНазвание: $title\nЛогин: ${username.ifBlank { "не указан" }}\nПароль: ••••••••••\n\n$signer\nПодтвердите сохранение и затем доступ к ключу хранилища.")
            .setPositiveButton("Продолжить") { _, _ -> authenticateAndSave() }
            .setNegativeButton("Не сохранять") { _, _ -> cancel(null) }
            .setOnCancelListener { if (!isFinishing) cancel(null) }
            .show()
    }

    private fun authenticateAndSave() {
        val biometric = prefs.getBoolean(prefKey("biometric"), false) && ProfileKeyProtection.hasBiometricWrap(this, profile)
        val available = BiometricManager.from(this)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        if (biometric && available) startBiometricPrompt() else showPinDialog()
    }

    private fun startBiometricPrompt() {
        val cipher = runCatching { ProfileKeyProtection.prepareBiometricDecrypt(this, profile) }.getOrElse {
            ProfileKeyProtection.clearInvalidBiometric(this, profile)
            prefs.edit().putBoolean(prefKey("biometric"), false).apply()
            showPinDialog()
            return
        }
        val executor: Executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                val authenticatedCipher = result.cryptoObject?.cipher
                if (authenticatedCipher == null) return cancel("Биометрическая операция не подтверждена")
                runCatching { ProfileKeyProtection.finishBiometricDecrypt(profile, authenticatedCipher) }
                    .onSuccess(::saveWithDataKey)
                    .onFailure { showPinDialog() }
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                ProfileKeyProtection.cancelPendingBiometric(profile)
                if (!isFinishing) showPinDialog()
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Подтвердить сохранение")
            .setSubtitle("Биометрия разрешит расшифровку ключа хранилища")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText("Использовать PIN")
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    private fun showPinDialog() {
        if (isFinishing || pinDialog?.isShowing == true) return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(android.text.InputFilter.LengthFilter(8))
            hint = "PIN-код"
            isSingleLine = true
        }
        val validationText = TextView(this).apply {
            text = "Введите PIN-код"
            textSize = 12f
            setTextColor(getColor(android.R.color.holo_red_dark))
            setPadding(0, (4 * resources.displayMetrics.density).toInt(), 0, 0)
        }
        val inputLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val horizontal = (24 * resources.displayMetrics.density).toInt()
            val vertical = (8 * resources.displayMetrics.density).toInt()
            setPadding(horizontal, vertical, horizontal, 0)
            addView(input, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            addView(validationText, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val candidate = s?.toString().orEmpty()
                val valid = candidate.length in 4..8 && candidate.all(Char::isDigit)
                validationText.text = if (valid) "✓" else "PIN-код"
                validationText.setTextColor(getColor(if (valid) android.R.color.holo_green_dark else android.R.color.holo_red_dark))
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        val dialog = AlertDialog.Builder(this)
            .setTitle("Подтвердить сохранение")
            .setMessage("Введите PIN, чтобы открыть ключ хранилища")
            .setView(inputLayout)
            .setPositiveButton("Сохранить", null)
            .setNegativeButton("Отмена") { _, _ -> cancel(null) }
            .create()
        pinDialog = dialog
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = input.text?.toString().orEmpty()
                if (pin.length !in 4..8 || pin.any { !it.isDigit() }) {
                    validationText.text = "Введите PIN-код"
                    validationText.setTextColor(getColor(android.R.color.holo_red_dark))
                    input.requestFocus()
                    return@setOnClickListener
                }
                if (checkingPin) return@setOnClickListener
                checkingPin = true
                val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                lifecycleScope.launch {
                    val verification = runCatching {
                        withContext(Dispatchers.IO) {
                            if (!ProfileKeyProtection.matchesPinCredential(this@AutofillSaveActivity, profile, pin)) null
                            else ProfileKeyProtection.unlockWithPin(this@AutofillSaveActivity, profile, pin).also { dataKey ->
                                if (ProfileKeyProtection.needsPinVerifierUpgrade(this@AutofillSaveActivity, profile)) {
                                    try {
                                        ProfileKeyProtection.upgradePinVerifier(this@AutofillSaveActivity, profile, pin)
                                    } catch (error: Throwable) {
                                        dataKey.fill(0)
                                        throw error
                                    }
                                }
                            }
                        }
                    }
                    val key = verification.getOrNull()
                    if (isFinishing || !dialog.isShowing) {
                        key?.fill(0)
                        return@launch
                    }
                    checkingPin = false
                    button.isEnabled = true
                    if (verification.isFailure) {
                        dialog.dismiss()
                        cancel("Не удалось проверить PIN через Android Keystore. Откройте KeyNode и проверьте состояние профиля.")
                        return@launch
                    }
                    if (key != null) {
                        prefs.edit().putLong(prefKey("failed_attempts"), 0L).putLong(prefKey("locked_until"), 0L).apply()
                        dialog.dismiss()
                        saveWithDataKey(key)
                    } else {
                        val attempts = prefs.getLong(prefKey("failed_attempts"), 0L).toInt() + 1
                        val editor = prefs.edit().putLong(prefKey("failed_attempts"), attempts.toLong())
                        if (attempts >= 3) {
                            editor.putLong(prefKey("locked_until"), System.currentTimeMillis() + 60L * 60L * 1000L).apply()
                            dialog.dismiss()
                            cancel("Три неверные попытки. KeyNode заблокирован на 1 час.")
                        } else {
                            editor.apply()
                            input.text?.clear()
                            input.error = "Неверный PIN. Осталось попыток: ${3 - attempts}"
                        }
                    }
                }
            }
        }
        dialog.setOnCancelListener { if (!isFinishing) cancel(null) }
        dialog.show()
        input.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    }

    private fun saveWithDataKey(dataKey: ByteArray) {
        if (isFinishing) { dataKey.fill(0); return }
        try {
            val vault = Vault(this, profile, dataKey)
            dataKey.fill(0)
            try {
                val existing = vault.list().firstOrNull {
                    it.site.equals(site, ignoreCase = true) && it.username == username
                }
                if (existing != null) vault.save(existing.copy(title = title, password = password))
                else vault.save(Entry(title = title, site = site, username = username, password = password))
            } finally {
                vault.closeAndClear()
            }
            prefs.edit().putString(prefKey("autofill_cert_${Vault.profileToken(sourcePackage)}"), sourceFingerprint).apply()
            Toast.makeText(this, if (username.isBlank()) "Пароль сохранён в KeyNode" else "Учётные данные сохранены в KeyNode", Toast.LENGTH_LONG).show()
            clearSensitiveExtras()
            finish()
        } catch (_: Exception) {
            dataKey.fill(0)
            cancel("Не удалось сохранить запись в защищённое хранилище")
        }
    }

    private fun clearSensitiveExtras() {
        password = ""
        username = ""
        intent.replaceExtras(Bundle.EMPTY)
    }

    private fun cancel(message: String?) {
        if (message != null && !isFinishing) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        clearSensitiveExtras()
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    override fun onDestroy() {
        pinDialog?.dismiss()
        pinDialog = null
        clearSensitiveExtras()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PROFILE = "keynode.save.profile"
        const val EXTRA_TITLE = "keynode.save.title"
        const val EXTRA_SITE = "keynode.save.site"
        const val EXTRA_USERNAME = "keynode.save.username"
        const val EXTRA_PASSWORD = "keynode.save.password"
        const val EXTRA_SOURCE_PACKAGE = "keynode.save.source_package"
    }
}
