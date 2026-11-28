package com.keynode.app

import android.app.PendingIntent
import android.content.Intent
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.PublicKeyCredentialEntry
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import java.util.concurrent.atomic.AtomicInteger

/** Android 14+ Credential Provider endpoint. Native Android app origins are supported;
 * browser/privileged-origin calls are rejected until a vetted browser signing allowlist exists.
 */
@RequiresApi(34)
class KeyNodeCredentialProviderService : CredentialProviderService() {
    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>
    ) {
        try {
            if (cancellationSignal.isCanceled) return
            val passkeyRequest = request as? BeginCreatePublicKeyCredentialRequest
                ?: throw IllegalArgumentException("Тип учётных данных не поддерживается")
            PasskeyProtocol.parseCreateOptions(passkeyRequest.requestJson)
            val pending = pendingIntent(ACTION_CREATE)
            callback.onResult(BeginCreateCredentialResponse(listOf(CreateEntry("Личное хранилище KeyNode", pending))))
        } catch (t: Throwable) {
            Log.w(TAG, "Passkey create query rejected", t)
            callback.onError(CreateCredentialUnknownException())
        }
    }

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>
    ) {
        try {
            if (cancellationSignal.isCanceled) return
            val vault = VaultSession.currentVault()
            if (vault == null) {
                val action = AuthenticationAction("Разблокировать KeyNode", pendingIntent(ACTION_UNLOCK))
                callback.onResult(BeginGetCredentialResponse.Builder().addAuthenticationAction(action).build())
                return
            }
            callback.onResult(buildGetResponse(this, request, vault))
        } catch (t: Throwable) {
            Log.w(TAG, "Passkey get query rejected", t)
            callback.onError(GetCredentialUnknownException())
        }
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>
    ) {
        callback.onResult(null)
    }

    private fun pendingIntent(action: String): PendingIntent {
        val intent = Intent(this, PasskeyFlowActivity::class.java).setAction(action)
        return PendingIntent.getActivity(
            this,
            nextRequestCode(),
            intent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    companion object {
        const val ACTION_CREATE = "com.keynode.app.PASSKEY_CREATE"
        const val ACTION_GET = "com.keynode.app.PASSKEY_GET"
        const val ACTION_UNLOCK = "com.keynode.app.PASSKEY_UNLOCK"
        const val EXTRA_PASSKEY_ID = "keynode.passkey.id"
        private const val TAG = "KeyNodePasskey"
        private val pendingIntentIds = AtomicInteger((System.currentTimeMillis() and 0x3fffffff).toInt())
        private fun nextRequestCode(): Int = pendingIntentIds.incrementAndGet()

        fun buildGetResponse(context: android.content.Context, request: BeginGetCredentialRequest, vault: Vault): BeginGetCredentialResponse {
            val builder = BeginGetCredentialResponse.Builder()
            request.beginGetCredentialOptions.filterIsInstance<BeginGetPublicKeyCredentialOption>().forEach { option ->
                val opts = PasskeyProtocol.parseGetOptions(option.requestJson)
                val passkeys = vault.listPasskeySummaries(opts.rpId).filter { passkey ->
                    opts.allowedCredentialIds.isEmpty() || passkey.credentialId in opts.allowedCredentialIds
                }
                passkeys.forEach { passkey ->
                    val intent = Intent(context, PasskeyFlowActivity::class.java)
                        .setAction(ACTION_GET)
                        .putExtra(EXTRA_PASSKEY_ID, passkey.id)
                    val pending = PendingIntent.getActivity(
                        context, nextRequestCode(), intent,
                        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    builder.addCredentialEntry(
                        PublicKeyCredentialEntry.Builder(context, passkey.userName, pending, option)
                            .setDisplayName(passkey.displayName)
                            .build()
                    )
                }
            }
            return builder.build()
        }
    }
}
