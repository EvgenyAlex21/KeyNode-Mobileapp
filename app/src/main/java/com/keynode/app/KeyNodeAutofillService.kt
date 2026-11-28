package com.keynode.app

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.util.Log
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.widget.RemoteViews

private const val AUTOFILL_LOG_TAG = "KeyNodeAutofill"

/** Supplies credentials only through an Android-authenticated Autofill response. */
class KeyNodeAutofillService : AutofillService() {
    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        if (cancellationSignal.isCanceled) {
            Log.d(AUTOFILL_LOG_TAG, "Fill request cancelled before parsing")
            callback.onSuccess(null as FillResponse?)
            return
        }
        try {
            val structure = request.fillContexts.lastOrNull()?.structure
            val fields = structure?.let(AutofillStructureParser::parse)
            val ids = fields?.ids().orEmpty()
            if (fields == null || ids.isEmpty()) {
                Log.d(AUTOFILL_LOG_TAG, "No supported fields detected")
                callback.onSuccess(null as FillResponse?)
                return
            }
            Log.i(AUTOFILL_LOG_TAG, "Fill fields detected: package=${fields.packageName}, username=${fields.usernameId != null}, password=${fields.passwordId != null}")

            val authIntent = Intent(this, AutofillAuthActivity::class.java).apply {
                action = "${packageName}.AUTOFILL_AUTH"
            }
            // The Android Autofill framework adds its authentication arguments to this Intent.
            val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_ONE_SHOT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val requestCode = System.nanoTime().toInt()
            val pendingIntent = PendingIntent.getActivity(this, requestCode, authIntent, flags)
            val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                setTextViewText(android.R.id.text1, "KeyNode · Подтвердить и выбрать пароль")
            }
            val responseBuilder = FillResponse.Builder()
                .setAuthentication(ids, pendingIntent.intentSender, presentation)
            createSaveInfo(fields)?.let(responseBuilder::setSaveInfo)
            val response = responseBuilder.build()
            callback.onSuccess(response)
        } catch (error: Exception) {
            Log.e(AUTOFILL_LOG_TAG, "Unable to prepare fill response", error)
            callback.onFailure("Не удалось подготовить автозаполнение")
        }
    }

    override fun onSaveRequest(
        request: SaveRequest,
        callback: SaveCallback
    ) {
        try {
            val parsedContext = request.fillContexts.asReversed().firstNotNullOfOrNull { fillContext ->
                val contextStructure = fillContext.structure
                AutofillStructureParser.parse(contextStructure)?.let { it to contextStructure }
            } ?: throw IllegalStateException("Поля логина и пароля не распознаны")
            val (fields, structure) = parsedContext
            val captured = AutofillStructureParser.readValues(structure, fields)
                ?: throw IllegalStateException("Не удалось получить заполненный пароль")
            Log.i(AUTOFILL_LOG_TAG, "Save request captured for package=${fields.packageName}, username=${captured.username.isNotBlank()}")

            val site = fields.webDomain?.let { "https://$it" } ?: "package:${fields.packageName}"
            val title = if (fields.webDomain != null) fields.webDomain else {
                runCatching {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(fields.packageName, 0)).toString()
                }.getOrDefault(fields.packageName)
            }

            val prefs = getSharedPreferences("keynode_profiles", MODE_PRIVATE)
            val profile = prefs.getString("last_profile", null)?.let(ProfileAuth::normalizeProfile)
                ?: throw IllegalStateException("Сначала откройте профиль KeyNode")
            if (prefs.getStringSet("profiles", emptySet())?.contains(profile) != true) {
                throw IllegalStateException("Профиль KeyNode не найден")
            }
            val signatureKey = "${Vault.profileToken(profile)}.autofill_cert_${Vault.profileToken(fields.packageName)}"
            val pinnedSignature = prefs.getString(signatureKey, null)
            if (pinnedSignature != null) {
                val signature = AppSignatureFingerprint.forInstalledPackage(this, fields.packageName)
                if (pinnedSignature != signature) {
                    throw SecurityException("Подпись приложения изменилась; сначала подтвердите новый источник в KeyNode")
                }
            }

            // SaveRequest is not a vault unlock. Never write directly through the legacy Keystore
            // path here: launch a FLAG_SECURE Activity which requires explicit origin confirmation
            // and PIN/biometric unwrapping of the profile DEK before touching SQLite.
            val saveIntent = Intent(this, AutofillSaveActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(AutofillSaveActivity.EXTRA_PROFILE, profile)
                putExtra(AutofillSaveActivity.EXTRA_TITLE, title)
                putExtra(AutofillSaveActivity.EXTRA_SITE, site)
                putExtra(AutofillSaveActivity.EXTRA_USERNAME, captured.username)
                putExtra(AutofillSaveActivity.EXTRA_PASSWORD, captured.password)
                putExtra(AutofillSaveActivity.EXTRA_SOURCE_PACKAGE, fields.packageName)
            }
            startActivity(saveIntent)
            callback.onSuccess()
        } catch (error: Exception) {
            Log.e(AUTOFILL_LOG_TAG, "Unable to handle save request", error)
            callback.onFailure("Не удалось сохранить учётные данные в KeyNode")
        }
    }

    private fun createSaveInfo(fields: AutofillFormFields): SaveInfo? {
        val passwordId = fields.passwordId ?: return null
        val usernameId = fields.usernameId
        return if (usernameId != null) {
            SaveInfo.Builder(
                SaveInfo.SAVE_DATA_TYPE_USERNAME or SaveInfo.SAVE_DATA_TYPE_PASSWORD,
                arrayOf(usernameId, passwordId)
            ).setDescription("Сохранить логин и пароль в KeyNode после подтверждения Android")
                .build()
        } else {
            SaveInfo.Builder(
                SaveInfo.SAVE_DATA_TYPE_PASSWORD,
                arrayOf(passwordId)
            ).setDescription("Сохранить пароль в KeyNode после подтверждения Android")
                .build()
        }
    }
}
