# Keep Android framework-instantiated Autofill service entry point.
-keep public class com.keynode.app.KeyNodeAutofillService extends android.service.autofill.AutofillService { public <init>(); }
# Do not add rules that expose or log credential values.
