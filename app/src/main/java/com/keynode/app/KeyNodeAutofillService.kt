package com.keynode.app

import android.service.autofill.AutofillService
import android.service.autofill.FillRequest
import android.service.autofill.FillCallback
import android.service.autofill.FillResponse
import android.service.autofill.SaveRequest
import android.service.autofill.SaveCallback

/** Service is registered for Android Autofill discovery. Secure dataset delivery requires
 * an authenticated unlock flow and is intentionally not enabled in this starter release. */
class KeyNodeAutofillService : AutofillService() {
 override fun onFillRequest(request: FillRequest, callback: FillCallback) { callback.onSuccess(null) }
 override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) { callback.onSuccess() }
}
