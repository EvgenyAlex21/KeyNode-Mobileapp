package com.keynode.app

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.util.Log
import android.widget.RemoteViews

private const val AUTOFILL_LOG_TAG = "KeyNodeAutofill"

class KeyNodeAutofillService : AutofillService() {
    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        if (cancellationSignal.isCanceled) {
            callback.onSuccess(null as FillResponse?)
            return
        }
        try {
            val structure = request.fillContexts.lastOrNull()?.structure
            val fields = structure?.let(AutofillStructureParser::parse)
            if (fields == null || fields.ids().isEmpty()) {
                val packageName = structure?.activityComponent?.packageName ?: "unknown"
                Log.i(AUTOFILL_LOG_TAG, "No credential target field detected: package=$packageName, contexts=${request.fillContexts.size}")
                callback.onSuccess(null as FillResponse?)
                return
            }

            val response = FillResponse.Builder()
            createSaveInfo(fields)?.let(response::setSaveInfo)

            val prefs = getSharedPreferences("keynode_profiles", MODE_PRIVATE)
            val profile = prefs.getString("last_profile", null)
                ?.let(ProfileAuth::normalizeProfile)
                ?.takeIf { prefs.getStringSet("profiles", emptySet())?.contains(it) == true }
            val candidates = profile?.let {
                AutofillIndexStore.matching(this, it, fields.webDomain, fields.packageName)
            }.orEmpty()

            candidates.forEach { candidate ->
                val label = candidate.username.takeIf { it.isNotBlank() }?.let { "${candidate.title} · $it" }
                    ?: candidate.title.ifBlank { candidate.site }
                val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                    setTextViewText(android.R.id.text1, label.take(100))
                }
                val authIntent = Intent(this, AutofillAuthActivity::class.java).apply {
                    action = "${packageName}.AUTOFILL_AUTH.${candidate.id}"
                    putExtra(AutofillAuthActivity.EXTRA_ENTRY_ID, candidate.id)
                }
                val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_ONE_SHOT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val authPendingIntent = PendingIntent.getActivity(
                    this,
                    (System.nanoTime() xor candidate.id).toInt(),
                    authIntent,
                    flags
                )
                val datasetBuilder = Dataset.Builder(presentation)
                fields.usernameId?.let { id -> datasetBuilder.setValue(id, null, presentation) }
                fields.passwordId?.let { id -> datasetBuilder.setValue(id, null, presentation) }
                datasetBuilder.setAuthentication(authPendingIntent.intentSender)
                response.addDataset(datasetBuilder.build())
            }

            Log.i(
                AUTOFILL_LOG_TAG,
                "Fill response prepared: package=${fields.packageName}, domain=${fields.webDomain}, targetFields=${fields.ids().size}, usernameField=${fields.usernameId != null}, passwordField=${fields.passwordId != null}, accounts=${candidates.size}, saveInfo=${fields.passwordId != null}"
            )
            callback.onSuccess(response.build())
        } catch (error: Exception) {
            Log.e(AUTOFILL_LOG_TAG, "Unable to prepare fill response", error)
            callback.onFailure(AppLanguage.text(this, "Не удалось подготовить автозаполнение"))
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        try {
            val parsedContext = request.fillContexts.asReversed().firstNotNullOfOrNull { fillContext ->
                val contextStructure = fillContext.structure
                AutofillStructureParser.parse(contextStructure)
                    ?.takeIf { it.passwordId != null }
                    ?.let { it to contextStructure }
            } ?: throw IllegalStateException("Поле пароля не распознано")
            val (fields, structure) = parsedContext
            val captured = AutofillStructureParser.readValues(structure, fields)
                ?: throw IllegalStateException("Не удалось получить заполненный пароль")
            Log.i(
                AUTOFILL_LOG_TAG,
                "Save request captured for package=${fields.packageName}; username=${captured.username.isNotBlank()}"
            )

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
            val currentSignature = AppSignatureFingerprint.forInstalledPackage(this, fields.packageName)
            if (pinnedSignature != null && pinnedSignature != currentSignature) {
                throw SecurityException("Подпись приложения изменилась; сначала подтвердите новый источник в KeyNode")
            }

            PendingAutofillSaveStore.enqueue(
                this,
                PendingAutofillSaveStore.Pending(
                    profile = profile,
                    title = title,
                    site = site,
                    username = captured.username,
                    password = captured.password,
                    sourcePackage = fields.packageName,
                    sourceFingerprint = currentSignature
                )
            )
            VaultSession.currentVault()?.takeIf { VaultSession.currentProfile() == profile }?.let {
                PendingAutofillSaveStore.flush(this, profile, it)
            }
            prefs.edit().putString(signatureKey, currentSignature).apply()
            callback.onSuccess()
        } catch (error: Exception) {
            Log.e(AUTOFILL_LOG_TAG, "Unable to handle save request", error)
            callback.onFailure(AppLanguage.text(this, "Не удалось сохранить учётные данные в KeyNode"))
        }
    }

    private fun createSaveInfo(fields: AutofillFormFields): SaveInfo? {
        val passwordId = fields.passwordId ?: return null
        val type = SaveInfo.SAVE_DATA_TYPE_PASSWORD or
            if (fields.usernameId != null) SaveInfo.SAVE_DATA_TYPE_USERNAME else 0
        val builder = SaveInfo.Builder(type, arrayOf(passwordId))
        fields.usernameId?.let { builder.setOptionalIds(arrayOf(it)) }
        return builder.build()
    }
}
