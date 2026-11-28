package com.keynode.app

import android.app.Activity
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.app.AlertDialog
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.widget.RemoteViews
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

class AutofillAuthActivity : FragmentActivity() {
    private lateinit var fields: AutofillFormFields
    private lateinit var profile: String
    private val profilePrefs by lazy { getSharedPreferences("keynode_profiles", MODE_PRIVATE) }
    private var pinDialog: AlertDialog? = null
    private var biometricStarted = false
    private var checkingPin = false
    private lateinit var sourceFingerprint: String
    private var previouslyPinnedFingerprint: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        val structure = assistStructureFromIntent() ?: return cancel("Не удалось определить поля формы")
        fields = AutofillStructureParser.parse(structure) ?: return cancel("Форма не распознана как форма входа")
        profile = profilePrefs.getString("last_profile", null)
            ?.let(ProfileAuth::normalizeProfile)
            ?.takeIf { candidate ->
                profilePrefs.getStringSet("profiles", emptySet())?.contains(candidate) == true
            } ?: return cancel("Сначала войдите в нужный профиль KeyNode")

        val lockedUntil = profilePrefs.getLong(prefKey("locked_until"), 0L)
        if (System.currentTimeMillis() < lockedUntil) {
            return cancel("KeyNode временно заблокирован. Восстановите доступ в приложении.")
        }

        sourceFingerprint = try {
            AppSignatureFingerprint.forInstalledPackage(this, fields.packageName)
        } catch (_: Exception) {
            return cancel("Не удалось проверить подпись приложения. Автозаполнение отменено.")
        }
        previouslyPinnedFingerprint = profilePrefs.getString(prefKey("autofill_cert_${Vault.profileToken(fields.packageName)}"), null)
        if (!ProfileKeyProtection.hasPinWrap(this, profile)) {
            return cancel("Профиль ещё не обновлён до защищённого ключа. Откройте KeyNode, войдите и завершите обновление защиты.")
        }
        val biometricEnabled = profilePrefs.getBoolean(prefKey("biometric"), false) && ProfileKeyProtection.hasBiometricWrap(this, profile)
        val biometricAvailable = BiometricManager.from(this)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        showOriginConfirmation {
            if (biometricEnabled && biometricAvailable) startBiometricPrompt() else showPinDialog()
        }
    }

    @Suppress("DEPRECATION")
    private fun assistStructureFromIntent(): AssistStructure? =
        intent.getParcelableExtra(AutofillManager.EXTRA_ASSIST_STRUCTURE)

    private fun showOriginConfirmation(onConfirmed: () -> Unit) {
        val source = fields.webDomain?.let { "домен $it" } ?: "приложение ${fields.packageName}"
        val signerText = when {
            previouslyPinnedFingerprint == null ->
                "Подпись приложения ещё не подтверждена. Если продолжите, текущая подпись будет сохранена для последующих проверок. "
            previouslyPinnedFingerprint == sourceFingerprint ->
                "Подпись приложения совпадает с ранее подтверждённой. "
            else ->
                "ВНИМАНИЕ: подпись приложения отличается от ранее подтверждённой. Это может быть легитимное обновление сертификата, но также может указывать на подмену приложения. "
        }
        val originTrustText = if (fields.webDomain != null) {
            "Связь между приложением и веб-доменом не проверена через Digital Asset Links. "
        } else {
            "Для нативного приложения проверяются package ID и подпись установленного приложения. "
        }
        val message = "Запрос пришёл от ${fields.packageName} для $source. $signerText" +
            originTrustText +
            "Проверьте название приложения, package ID и домен. Продолжайте только если доверяете этому источнику."
        AlertDialog.Builder(this)
            .setTitle("Проверьте сайт или приложение")
            .setMessage(message)
            .setPositiveButton("Я проверил, продолжить") { _, _ -> onConfirmed() }
            .setNegativeButton("Не подставлять") { _, _ -> cancel() }
            .setOnCancelListener { if (!isFinishing) cancel() }
            .show()
    }

    private fun startBiometricPrompt() {
        if (biometricStarted || isFinishing) return
        biometricStarted = true
        val cipher = runCatching { ProfileKeyProtection.prepareBiometricDecrypt(this, profile) }.getOrElse {
            ProfileKeyProtection.clearInvalidBiometric(this, profile)
            profilePrefs.edit().putBoolean(prefKey("biometric"), false).apply()
            if (!isFinishing) showPinDialog()
            return
        }
        val executor: Executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                val authenticatedCipher = result.cryptoObject?.cipher
                if (authenticatedCipher == null) return cancel("Биометрическая операция не подтверждена")
                runCatching { ProfileKeyProtection.finishBiometricDecrypt(profile, authenticatedCipher) }
                    .onSuccess { completeAuthentication(it) }
                    .onFailure { cancel("Не удалось расшифровать ключ хранилища") }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                ProfileKeyProtection.cancelPendingBiometric(profile)
                if (!isFinishing) showPinDialog()
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                Toast.makeText(this@AutofillAuthActivity, "Отпечаток не распознан", Toast.LENGTH_SHORT).show()
            }
        })
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Разблокировать KeyNode")
            .setSubtitle("Биометрия разрешит расшифровку ключа хранилища")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText("Использовать PIN")
            .build()
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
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
            .setTitle("Разблокировать KeyNode")
            .setMessage("Подтвердите доступ к сохранённым учётным данным")
            .setView(inputLayout)
            .setPositiveButton("Разблокировать", null)
            .setNegativeButton("Отмена") { _, _ -> cancel() }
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
                val confirmButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                confirmButton.isEnabled = false
                lifecycleScope.launch {
                    val verification = runCatching {
                        withContext(Dispatchers.IO) {
                            ProfileKeyProtection.matchesPinCredential(this@AutofillAuthActivity, profile, pin)
                        }
                    }
                    if (isFinishing || !dialog.isShowing) return@launch
                    checkingPin = false
                    confirmButton.isEnabled = true
                    if (verification.isFailure) {
                        dialog.dismiss()
                        return@launch cancel("Не удалось проверить PIN через Android Keystore. Откройте KeyNode и проверьте состояние профиля.")
                    }
                    if (verification.getOrThrow()) {
                        val dataKey = runCatching {
                            withContext(Dispatchers.IO) {
                                ProfileKeyProtection.unlockWithPin(this@AutofillAuthActivity, profile, pin).also { key ->
                                    if (ProfileKeyProtection.needsPinVerifierUpgrade(this@AutofillAuthActivity, profile)) {
                                        try {
                                            ProfileKeyProtection.upgradePinVerifier(this@AutofillAuthActivity, profile, pin)
                                        } catch (error: Throwable) {
                                            key.fill(0)
                                            throw error
                                        }
                                    }
                                }
                            }
                        }.getOrElse {
                            dialog.dismiss()
                            return@launch cancel("Не удалось разблокировать ключ. Откройте KeyNode и проверьте профиль.")
                        }
                        profilePrefs.edit()
                            .putLong(prefKey("failed_attempts"), 0L)
                            .putLong(prefKey("locked_until"), 0L)
                            .apply()
                        dialog.dismiss()
                        completeAuthentication(dataKey)
                    } else {
                        val failures = profilePrefs.getLong(prefKey("failed_attempts"), 0L).toInt() + 1
                        val editor = profilePrefs.edit().putLong(prefKey("failed_attempts"), failures.toLong())
                        if (failures >= 3) {
                            editor.putLong(prefKey("locked_until"), System.currentTimeMillis() + 60L * 60L * 1000L)
                            editor.apply()
                            dialog.dismiss()
                            cancel("Три неверные попытки. KeyNode заблокирован на 1 час. Используйте секретный код в приложении.")
                        } else {
                            editor.apply()
                            input.text?.clear()
                            input.error = "Неверный PIN. Осталось попыток: ${3 - failures}"
                        }
                    }
                }
            }
        }
        dialog.setOnCancelListener { if (!isFinishing) cancel() }
        dialog.show()
        input.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    }

    private fun completeAuthentication(dataKey: ByteArray) {
        if (isFinishing) { dataKey.fill(0); return }
        try {
            val vault = Vault(this, profile, dataKey)
            dataKey.fill(0)
            val allEntries = try { vault.list() } finally { vault.closeAndClear() }
            profilePrefs.edit().putString(
                prefKey("autofill_cert_${Vault.profileToken(fields.packageName)}"),
                sourceFingerprint
            ).apply()
            val matching = allEntries.filter { entry ->
                entry.type == EntryType.LOGIN && entry.password.isNotEmpty() &&
                    CredentialMatcher.matches(entry.site, fields.webDomain, fields.packageName.takeIf { fields.webDomain.isNullOrBlank() })
            }
            val response = buildFillResponse(matching)
            if (matching.isEmpty()) {
                Toast.makeText(this, "Для этого сайта или приложения запись не найдена. После ввода данных Android может предложить сохранить их.", Toast.LENGTH_LONG).show()
            }
            val result = Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response)
            result.putExtras(Bundle.EMPTY)
            setResult(Activity.RESULT_OK, result)
            finish()
        } catch (_: Exception) {
            dataKey.fill(0)
            cancel("Не удалось безопасно открыть хранилище")
        }
    }

    private fun buildFillResponse(entries: List<Entry>): FillResponse {
        val response = FillResponse.Builder()
        val passwordId = fields.passwordId
        if (passwordId != null) {
            val usernameId = fields.usernameId
            val saveInfo = if (usernameId != null) {
                android.service.autofill.SaveInfo.Builder(
                    android.service.autofill.SaveInfo.SAVE_DATA_TYPE_USERNAME or android.service.autofill.SaveInfo.SAVE_DATA_TYPE_PASSWORD,
                    arrayOf(usernameId, passwordId)
                ).setDescription("Сохранить логин и пароль в KeyNode после подтверждения Android").build()
            } else {
                android.service.autofill.SaveInfo.Builder(
                    android.service.autofill.SaveInfo.SAVE_DATA_TYPE_PASSWORD,
                    arrayOf(passwordId)
                ).setDescription("Сохранить пароль в KeyNode после подтверждения Android").build()
            }
            response.setSaveInfo(saveInfo)
        }
        entries.take(50).forEach { entry ->
            if (entry.password.isEmpty()) return@forEach
            val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                val label = if (entry.username.isBlank()) entry.title else "${entry.title} · ${entry.username}"
                setTextViewText(android.R.id.text1, label.take(100))
            }
            val dataset = Dataset.Builder(presentation)
            fields.usernameId?.let { id ->
                dataset.setValue(id, AutofillValue.forText(entry.username), presentation)
            }
            fields.passwordId?.let { id ->
                dataset.setValue(id, AutofillValue.forText(entry.password), presentation)
            }
            response.addDataset(dataset.build())
        }
        return response.build()
    }

    private fun prefKey(key: String): String = "${Vault.profileToken(profile)}.$key"

    private fun cancel(message: String? = null) {
        if (message != null && !isFinishing) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        setResult(Activity.RESULT_CANCELED, Intent().putExtras(Bundle.EMPTY))
        finish()
    }

    override fun onDestroy() {
        pinDialog?.dismiss()
        pinDialog = null
        super.onDestroy()
    }
}
