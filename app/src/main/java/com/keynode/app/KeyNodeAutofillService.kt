package com.keynode.app

import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.os.CancellationSignal

/**
 * Correctly registered Android Autofill endpoint. It intentionally returns no credentials
 * until the authenticated activity round-trip (PIN/biometric confirmation and one-time
 * dataset delivery) is implemented. Returning a password here without that flow would
 * expose secrets to any requesting form while the vault is locked.
 */
class KeyNodeAutofillService : AutofillService() {
    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        callback.onSuccess(null as FillResponse?)
    }

    override fun onSaveRequest(
        request: SaveRequest,
        cancellationSignal: CancellationSignal,
        callback: SaveCallback
    ) {
        // Report the capability as unavailable rather than claiming that data was saved.
        callback.onFailure("Сохранение паролей через Autofill пока не поддерживается")
    }
}
