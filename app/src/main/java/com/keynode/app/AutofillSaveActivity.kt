package com.keynode.app

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.fragment.app.FragmentActivity

/**
 * Compatibility endpoint for credentials already accepted by Android Autofill.
 * It does not show a second confirmation or open the vault master key: an already-open vault is updated directly,
 * otherwise the accepted payload is queued as AES-GCM ciphertext under Android Keystore.
 */
class AutofillSaveActivity : FragmentActivity() {
    private lateinit var profile: String
    private var title: String = ""
    private var site: String = ""
    private var username: String = ""
    private var password: String = ""
    private var sourcePackage: String = ""
    private var sourceFingerprint: String = ""
    private val prefs by lazy { getSharedPreferences("keynode_profiles", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        profile = intent.getStringExtra(EXTRA_PROFILE)?.let(ProfileAuth::normalizeProfile)
            ?: return cancel("Профиль не указан")
        if (prefs.getStringSet("profiles", emptySet())?.contains(profile) != true) {
            return cancel("Профиль KeyNode не найден")
        }
        title = intent.getStringExtra(EXTRA_TITLE).orEmpty().take(160)
        site = intent.getStringExtra(EXTRA_SITE).orEmpty().take(512)
        username = intent.getStringExtra(EXTRA_USERNAME).orEmpty().take(512)
        password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty().take(4096)
        sourcePackage = intent.getStringExtra(EXTRA_SOURCE_PACKAGE).orEmpty().take(255)
        if (title.isBlank() || site.isBlank() || password.isBlank() || sourcePackage.isBlank()) {
            return cancel("Не удалось получить обязательные данные; запись не сохранена")
        }
        sourceFingerprint = intent.getStringExtra(EXTRA_SOURCE_FINGERPRINT).orEmpty()
        val actualFingerprint = runCatching {
            AppSignatureFingerprint.forInstalledPackage(this, sourcePackage)
        }.getOrElse { return cancel("Не удалось проверить подпись приложения-источника") }
        if (sourceFingerprint.isBlank() || sourceFingerprint != actualFingerprint) {
            return cancel("Подпись приложения изменилась. Сохранение отменено.")
        }
        val key = "${Vault.profileToken(profile)}.autofill_cert_${Vault.profileToken(sourcePackage)}"
        val pinnedFingerprint = prefs.getString(key, null)
        if (pinnedFingerprint != null && pinnedFingerprint != actualFingerprint) {
            return cancel("Подпись приложения изменилась. Сначала подтвердите источник через обычное автозаполнение KeyNode.")
        }
        // This activity is only a compatibility endpoint for an accepted Autofill save flow.
        // Android has already collected the user's consent before it launches this endpoint;
        // never show a second KeyNode confirmation dialog here.
        saveWithoutAuthentication()
    }

    private fun tr(source: String) = AppLanguage.text(this, source)

    private fun saveWithoutAuthentication() {
        if (isFinishing) return
        try {
            val activeVault = VaultSession.currentVault()
            val activeProfile = VaultSession.currentProfile()
            if (activeVault != null && activeProfile == profile) {
                saveIntoVault(activeVault)
            } else {
                PendingAutofillSaveStore.enqueue(
                    this,
                    PendingAutofillSaveStore.Pending(
                        profile = profile,
                        title = title,
                        site = site,
                        username = username,
                        password = password,
                        sourcePackage = sourcePackage,
                        sourceFingerprint = sourceFingerprint
                    )
                )
            }
            prefs.edit().putString(
                "${Vault.profileToken(profile)}.autofill_cert_${Vault.profileToken(sourcePackage)}",
                sourceFingerprint
            ).apply()
            Toast.makeText(
                this,
                tr(if (activeVault != null && activeProfile == profile) "Учётные данные сохранены в KeyNode" else "Пароль сохранён в зашифрованную очередь KeyNode и будет добавлен после разблокировки"),
                Toast.LENGTH_LONG
            ).show()
            finishAndClearSensitiveData()
        } catch (error: Exception) {
            android.util.Log.e("KeyNodeAutofill", "Could not save credentials without opening the vault", error)
            cancel("Не удалось сохранить запись в защищённое хранилище")
        }
    }

    private fun saveIntoVault(vault: Vault) {
        val existing = vault.list().firstOrNull {
            it.type == EntryType.LOGIN && CredentialMatcher.matches(it.site, CredentialMatcher.hostOf(site), null) && it.username == username
        }
        if (existing != null) {
            if (existing.password != password || existing.title != title) {
                vault.save(existing.copy(title = title, password = password))
            }
        } else {
            vault.save(Entry(title = title, site = site, username = username, password = password))
        }
    }

    private fun finishAndClearSensitiveData() {
        password = ""
        username = ""
        intent.replaceExtras(Bundle.EMPTY)
        finish()
    }

    private fun cancel(message: String?) {
        if (message != null && !isFinishing) {
            Toast.makeText(this, tr(message), Toast.LENGTH_LONG).show()
        }
        setResult(Activity.RESULT_CANCELED)
        finishAndClearSensitiveData()
    }

    override fun onDestroy() {
        password = ""
        username = ""
        intent.replaceExtras(Bundle.EMPTY)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PROFILE = "keynode.save.profile"
        const val EXTRA_TITLE = "keynode.save.title"
        const val EXTRA_SITE = "keynode.save.site"
        const val EXTRA_USERNAME = "keynode.save.username"
        const val EXTRA_PASSWORD = "keynode.save.password"
        const val EXTRA_SOURCE_PACKAGE = "keynode.save.source_package"
        const val EXTRA_SOURCE_FINGERPRINT = "keynode.save.source_fingerprint"
    }
}
