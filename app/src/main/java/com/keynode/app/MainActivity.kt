package com.keynode.app

import android.content.Context
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.SystemClock
import android.os.PersistableBundle
import android.provider.Settings
import android.provider.OpenableColumns
import android.view.WindowManager
import android.widget.Toast
import android.util.Log
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.material3.Text as Material3Text
import androidx.compose.runtime.*
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import android.graphics.Bitmap
import kotlinx.coroutines.launch
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.crypto.Cipher

class MainActivity : FragmentActivity() {
    internal var userInteractionListener: (() -> Unit)? = null
    internal var activeBiometricPrompt: BiometricPrompt? = null
    private val pendingActivityResults = mutableMapOf<Int, (Int, Intent?) -> Unit>()

    internal fun launchDocumentActivity(
        intent: Intent,
        requestCode: Int,
        callback: (resultCode: Int, data: Intent?) -> Unit
    ) {
        require(requestCode in 0..0xFFFF) { "Код запроса должен помещаться в 16 бит" }
        check(!pendingActivityResults.containsKey(requestCode)) { "Операция с таким кодом уже выполняется" }
        pendingActivityResults[requestCode] = callback
        Log.i("KeyNodeDocumentPicker", "Launching document action=${intent.action} requestCode=$requestCode")
        try {
            startActivityForResult(intent, requestCode)
        } catch (error: Throwable) {
            pendingActivityResults.remove(requestCode)
            throw error
        }
    }

    @Deprecated("Legacy callback used only to bridge document pickers on older FragmentActivity versions")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val callback = pendingActivityResults.remove(requestCode)
        Log.i("KeyNodeDocumentPicker", "Document result requestCode=$requestCode resultCode=$resultCode uriPresent=${data?.data != null}")
        if (callback != null) {
            try {
                callback(resultCode, data)
            } catch (error: Throwable) {
                Log.e("KeyNodeActivityResult", "Document result callback failed; requestCode=$requestCode", error)
            }
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        userInteractionListener?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, true)
        setContent { KeyNodeApp() }
    }
}

private const val BACKUP_LOG_TAG = "KeyNodeBackup"
private const val REQUEST_ADD_ATTACHMENT = 0x4B01
private const val REQUEST_EXPORT_ATTACHMENT = 0x4B02
private const val REQUEST_EXPORT_XLSX = 0x4B03
private const val REQUEST_EXPORT_KBX = 0x4B04
private const val REQUEST_IMPORT_BACKUP = 0x4B05
private const val REQUEST_EXPORT_CSV = 0x4B06
private const val REQUEST_EXPORT_ZIP = 0x4B07

private enum class AuthScreen { LOGIN, REGISTER, RECOVERY, RESET_PIN }
private enum class Page { VAULT, SETTINGS, DETAIL, SECURITY, GROUPS, GROUP_DETAIL, PASSKEYS, AUTHENTICATOR, EDITOR }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyNodeApp() {
    val context = LocalContext.current
    val activity = context as MainActivity
    val prefs = remember { context.getSharedPreferences("keynode_profiles", Context.MODE_PRIVATE) }
    val clipboard = remember { context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    var appLanguage by remember { mutableStateOf(AppLanguage.load(context)) }

    var profiles by remember { mutableStateOf(prefs.getStringSet("profiles", emptySet())?.toSet().orEmpty()) }
    var authScreen by remember { mutableStateOf(if (profiles.isEmpty()) AuthScreen.REGISTER else AuthScreen.LOGIN) }
    var page by remember { mutableStateOf(Page.VAULT) }
    var profile by remember { mutableStateOf(profiles.singleOrNull().orEmpty()) }
    var account by remember { mutableStateOf(profile) }
    var pin by remember { mutableStateOf("") }
    var repeatPin by remember { mutableStateOf("") }
    var recoveryCode by remember { mutableStateOf("") }
    var recoveryNewPin by remember { mutableStateOf("") }
    var recoveryRepeatPin by remember { mutableStateOf("") }
    var pinVisible by remember { mutableStateOf(false) }
    var repeatVisible by remember { mutableStateOf(false) }
    var recoveryVisible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var unlocked by remember { mutableStateOf(false) }
    var authBusy by remember { mutableStateOf(false) }
    var biometricAttempted by remember { mutableStateOf(false) }
    var biometricAvailable by remember { mutableStateOf(false) }
    var biometricConfigured by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf(emptyList<Entry>()) }
    var folders by remember { mutableStateOf(emptyList<VaultGroup>()) }
    var collections by remember { mutableStateOf(emptyList<VaultGroup>()) }
    var selectedFolderId by remember { mutableStateOf<String?>(null) }
    var selectedCollectionId by remember { mutableStateOf<String?>(null) }
    var openedGroup by remember { mutableStateOf<VaultGroup?>(null) }
    var editorReturnPage by remember { mutableStateOf(Page.VAULT) }
    var editorInitialType by remember { mutableStateOf(EntryType.LOGIN) }
    var scannedOtpValue by remember { mutableStateOf<String?>(null) }
    var entryGroupPreset by remember { mutableStateOf<VaultGroup?>(null) }
    var detailReturnPage by remember { mutableStateOf(Page.VAULT) }
    var entryTypeFilter by remember { mutableStateOf<EntryType?>(null) }
    var attachmentRevision by remember { mutableIntStateOf(0) }
    var pendingAttachmentEntryId by remember { mutableLongStateOf(0L) }
    var pendingAttachmentExport by remember { mutableStateOf<AttachmentInfo?>(null) }
    var breachResults by remember { mutableStateOf<Map<Long, PwnedPasswords.Result>>(emptyMap()) }
    var passkeys by remember { mutableStateOf(emptyList<PasskeySummary>()) }
    var breachCheckBusy by remember { mutableStateOf(false) }
    var backupBusy by remember { mutableStateOf(false) }
    var backupStage by remember { mutableStateOf("") }
    var faviconRevision by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Entry?>(null) }
    var selected by remember { mutableStateOf<Entry?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showWipeDialog by remember { mutableStateOf(false) }
    var showImportPasswordDialog by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var importPassword by remember { mutableStateOf("") }
    val exportPasswordInteraction = remember { MutableInteractionSource() }
    val importPasswordInteraction = remember { MutableInteractionSource() }
    val exportPasswordFocused by exportPasswordInteraction.collectIsFocusedAsState()
    val importPasswordFocused by importPasswordInteraction.collectIsFocusedAsState()
    val exportPasswordValid = exportPassword.length >= 10
    val importPasswordValid = importPassword.length >= 10
    var credentialChange by remember { mutableStateOf("") }
    var currentCredential by remember { mutableStateOf("") }
    var newCredential by remember { mutableStateOf("") }
    var repeatCredential by remember { mutableStateOf("") }
    var pendingEncryptedImport by remember { mutableStateOf<ByteArray?>(null) }
    var copiedSecret by remember { mutableStateOf<String?>(null) }
    var copiedClipboardLabel by remember { mutableStateOf<String?>(null) }
    var clipboardRevision by remember { mutableIntStateOf(0) }
    var darkTheme by remember { mutableStateOf(prefs.getBoolean("global_dark", true)) }
    var autoLockMinutes by remember { mutableIntStateOf(5) }
    var biometricEnabled by remember { mutableStateOf(true) }
    var lockedUntil by remember { mutableLongStateOf(0L) }
    var clockNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var activityResumed by remember { mutableStateOf(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var vaultRefreshRevision by remember { mutableIntStateOf(0) }
    var lastInteractionAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var currentVault by remember { mutableStateOf<Vault?>(null) }
    var pendingRecoveryKey by remember { mutableStateOf<ByteArray?>(null) }
    var showRecoveryInput by remember { mutableStateOf(false) }

    fun launchOtpQrScanner() {
        runCatching {
            val options = GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .enableAutoZoom()
                .build()
            val scanner: GmsBarcodeScanner = GmsBarcodeScanning.getClient(activity, options)
            scanner.startScan()
                .addOnSuccessListener { barcode: Barcode ->
                    val value = barcode.rawValue?.trim().orEmpty()
                    if (value.isNotBlank()) scannedOtpValue = value
                    else notice = "В QR-коде нет данных. Введите секрет вручную."
                }
                .addOnCanceledListener { }
                .addOnFailureListener { error: Exception ->
                    notice = "Не удалось прочитать QR-код: ${error.message ?: "проверьте Google Play Services"}"
                }
        }.onFailure {
            notice = "Сканер QR-кодов недоступен. Вставьте ссылку otpauth://totp или Base32-секрет вручную."
        }
    }

    fun findExistingProfile(name: String): String? {
        val entered = name.trim()
        val normalized = ProfileAuth.normalizeProfile(entered)
        return profiles.firstOrNull { it == normalized }
            ?: profiles.firstOrNull { it.equals(entered, ignoreCase = true) }
    }
    fun profileKey(p: String, key: String): String = "${Vault.profileToken(p)}.$key"
    fun readProfilePref(p: String, key: String, default: String = ""): String =
        prefs.getString(profileKey(p, key), default) ?: default
    fun setProfilePref(p: String, key: String, value: String) {
        prefs.edit().putString(profileKey(p, key), value).apply()
    }
    fun readLong(p: String, key: String, default: Long = 0L): Long =
        prefs.getLong(profileKey(p, key), default)
    fun setLong(p: String, key: String, value: Long) {
        prefs.edit().putLong(profileKey(p, key), value).apply()
    }
    fun openVault(p: String, dataKey: ByteArray) {
        currentVault?.closeAndClear()
        val v = try { Vault(context, p, dataKey) } finally { dataKey.fill(0) }
        try {
            runCatching { PendingAutofillSaveStore.flush(context, p, v) }
                .onFailure { Log.e("KeyNodeAutofill", "Could not merge pending accepted Autofill saves", it) }
            v.refreshAutofillIndex()
            entries = v.list()
        } catch (t: Throwable) {
            v.closeAndClear()
            throw t
        }
        currentVault = v
        folders = v.listGroups(GroupKind.FOLDER)
        collections = v.listGroups(GroupKind.COLLECTION)
        passkeys = v.listPasskeySummaries()
        selectedFolderId = null
        selectedCollectionId = null
        VaultSession.set(p, v)
        profile = p
        account = p
        unlocked = true
        page = Page.VAULT
        authScreen = AuthScreen.LOGIN
        error = ""
        notice = if (isPotentiallyRootedDevice()) {
            "Обнаружены признаки root или тестовой прошивки. Защита KeyNode может быть ослаблена; не храните на этом устройстве критически важные секреты."
        } else ""
        pin = ""
        biometricAttempted = false
        setLong(p, "last_unlock", System.currentTimeMillis())
        prefs.edit().putString("last_profile", p).apply()
    }
    fun lockVault() {
        currentVault?.closeAndClear()
        currentVault = null
        VaultSession.clear()
        entries = emptyList()
        folders = emptyList()
        collections = emptyList()
        passkeys = emptyList()
        selectedFolderId = null
        selectedCollectionId = null
        pendingRecoveryKey?.fill(0)
        pendingRecoveryKey = null
        unlocked = false
        authScreen = AuthScreen.LOGIN
        page = Page.VAULT
        selected = null
        pin = ""
        biometricAttempted = false
    }

    fun handleAddAttachmentResult(uri: Uri?) {
        if (uri != null) {
            val entryId = pendingAttachmentEntryId
            val vault = currentVault
            Log.i("KeyNodeAttachment", "Attachment picker returned a document; entryId=$entryId")
            coroutineScope.launch {
                try {
                    require(entryId > 0L) { "Не выбрана запись для вложения. Вернитесь в запись и повторите действие." }
                    requireNotNull(vault) { "Хранилище закрыто. Войдите в профиль и повторите действие." }
                    val created = withContext(Dispatchers.IO) {
                        val resolver = context.contentResolver
                        val metadata = resolver.query(
                            uri,
                            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                            null, null, null
                        )?.use { cursor ->
                            if (!cursor.moveToFirst()) null else {
                                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                                val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
                                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else -1L
                                name to size
                            }
                        }
                        val displayName = metadata?.first?.takeIf { it.isNotBlank() }
                            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                            ?: "attachment.bin"
                        val reportedSize = metadata?.second ?: -1L
                        require(reportedSize <= Vault.MAX_ATTACHMENT_BYTES.toLong()) {
                            "Файл слишком большой. Максимальный размер одного вложения — 25 МБ."
                        }
                        val mime = resolver.getType(uri) ?: "application/octet-stream"
                        val input = resolver.openInputStream(uri)
                            ?: error("Android не смог открыть выбранный файл. Выберите файл из памяти устройства.")
                        input.use { stream ->
                            vault.addAttachment(entryId, displayName, mime, stream)
                        }
                    }
                    attachmentRevision++
                    Log.i("KeyNodeAttachment", "Attachment encrypted and saved; entryId=$entryId sizeBytes=${created.sizeBytes}")
                    notice = "Файл «${created.fileName}» зашифрован и добавлен. Размер: ${created.sizeBytes / 1024} КБ."
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Log.e("KeyNodeAttachment", "Attachment add/encrypt failed; entryId=$entryId", t)
                    notice = attachmentFailureMessage("Добавление и шифрование файла", t)
                } finally {
                    pendingAttachmentEntryId = 0L
                }
            }
        } else {
            pendingAttachmentEntryId = 0L
        }
    }
    fun launchAddAttachmentPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching {
            activity.launchDocumentActivity(intent, REQUEST_ADD_ATTACHMENT) { resultCode, data ->
                handleAddAttachmentResult(if (resultCode == android.app.Activity.RESULT_OK) data?.data else null)
            }
        }.onFailure {
            Log.e("KeyNodeAttachment", "Unable to launch attachment picker", it)
            notice = "Не удалось открыть выбор файла. Проверьте, что на устройстве доступен файловый менеджер."
        }
    }
    fun handleExportAttachmentResult(uri: Uri?) {
        val attachment = pendingAttachmentExport
        if (uri != null && attachment != null) {
            coroutineScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val (_, bytes) = currentVault?.decryptAttachment(attachment.id)
                            ?: error("Хранилище закрыто. Войдите в профиль и повторите экспорт.")
                        try {
                            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                                ?: error("Android не смог создать файл назначения.")
                        } finally {
                            bytes.fill(0)
                        }
                    }
                    notice = "Вложение расшифровано и экспортировано. Внешняя копия больше не защищена KeyNode."
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    notice = attachmentFailureMessage("Расшифрование и экспорт файла", t)
                } finally {
                    pendingAttachmentExport = null
                }
            }
        } else {
            pendingAttachmentExport = null
        }
    }
    fun launchExportAttachmentPicker(fileName: String) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        runCatching {
            activity.launchDocumentActivity(intent, REQUEST_EXPORT_ATTACHMENT) { resultCode, data ->
                handleExportAttachmentResult(if (resultCode == android.app.Activity.RESULT_OK) data?.data else null)
            }
        }.onFailure {
            Log.e("KeyNodeAttachment", "Unable to launch attachment export picker", it)
            pendingAttachmentExport = null
            notice = "Не удалось открыть окно сохранения вложения: ${it.message ?: it::class.java.simpleName}"
        }
    }
    fun handlePlainExportResult(uri: Uri?) {
        if (uri != null && !backupBusy) {
            backupBusy = true
            backupStage = "Подготовка XLSX"
            Log.i(BACKUP_LOG_TAG, "Plain export started")
            coroutineScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val bytes = ByteArrayOutputStream().also { ExcelWorkbook.write(entries, it) }.toByteArray()
                        try {
                            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                                ?: error("Не удалось открыть файл для записи")
                        } finally { bytes.fill(0) }
                    }
                    Log.i(BACKUP_LOG_TAG, "Plain export completed")
                    notice = "Excel-файл сохранён. Он содержит пароли и секреты 2FA в открытом виде. Храните его безопасно."
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Log.e(BACKUP_LOG_TAG, "Plain export failed", t)
                    notice = "Экспорт XLSX не выполнен: ${t.message ?: t::class.java.simpleName}. Подробности записаны в журнал KeyNode."
                } finally {
                    backupBusy = false
                    backupStage = ""
                }
            }
        } else if (uri == null) {
            Log.i(BACKUP_LOG_TAG, "Plain export cancelled by user")
        }
    }
    fun launchPlainExportPicker() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            putExtra(Intent.EXTRA_TITLE, "KeyNode-export_${backupTimestamp()}.xlsx")
        }
        runCatching {
            activity.launchDocumentActivity(intent, REQUEST_EXPORT_XLSX) { resultCode, data ->
                handlePlainExportResult(if (resultCode == android.app.Activity.RESULT_OK) data?.data else null)
            }
        }.onFailure {
            Log.e(BACKUP_LOG_TAG, "Unable to launch XLSX export picker", it)
            notice = "Не удалось открыть окно сохранения Excel: ${it.message ?: it::class.java.simpleName}"
        }
    }
    fun handleCsvExportResult(uri: Uri?) {
        if (uri != null && !backupBusy) {
            backupBusy = true
            backupStage = "Подготовка CSV"
            Log.i(BACKUP_LOG_TAG, "CSV export started")
            coroutineScope.launch {
                var bytes: ByteArray? = null
                try {
                    bytes = withContext(Dispatchers.IO) { PasswordCsvExporter.toByteArray(entries) }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes!!) }
                            ?: error("Не удалось открыть файл для записи")
                    }
                    Log.i(BACKUP_LOG_TAG, "CSV export completed")
                    notice = "CSV-файл сохранён. Он содержит пароли и секреты 2FA в открытом виде; записи аутентификатора также включены. Храните файл безопасно."
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Log.e(BACKUP_LOG_TAG, "CSV export failed", t)
                    notice = "Экспорт CSV не выполнен: ${t.message ?: t::class.java.simpleName}."
                } finally {
                    bytes?.fill(0)
                    backupBusy = false
                    backupStage = ""
                }
            }
        }
    }
    fun launchCsvExportPicker() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/csv"
            putExtra(Intent.EXTRA_TITLE, "KeyNode-export_${backupTimestamp()}.csv")
        }
        activity.launchDocumentActivity(intent, REQUEST_EXPORT_CSV) { resultCode, data ->
            handleCsvExportResult(if (resultCode == android.app.Activity.RESULT_OK) data?.data else null)
        }
    }
    fun handleZipExportResult(uri: Uri?) {
        if (uri != null && !backupBusy) {
            backupBusy = true
            backupStage = "Создание ZIP-архива"
            Log.i(BACKUP_LOG_TAG, "ZIP export started")
            coroutineScope.launch {
                var bytes: ByteArray? = null
                try {
                    bytes = withContext(Dispatchers.IO) { PasswordCsvArchiveExporter.toByteArray(entries) }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes!!) }
                            ?: error("Не удалось открыть файл для записи")
                    }
                    Log.i(BACKUP_LOG_TAG, "ZIP export completed")
                    notice = "ZIP-архив сохранён: внутри passwords.csv с паролями и записями 2FA. Архив не зашифрован и не включает Passkeys и вложения."
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Log.e(BACKUP_LOG_TAG, "ZIP export failed", t)
                    notice = "Экспорт ZIP не выполнен: ${t.message ?: t::class.java.simpleName}."
                } finally {
                    bytes?.fill(0)
                    backupBusy = false
                    backupStage = ""
                }
            }
        }
    }
    fun launchZipExportPicker() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "KeyNode-export_${backupTimestamp()}.zip")
        }
        activity.launchDocumentActivity(intent, REQUEST_EXPORT_ZIP) { resultCode, data ->
            handleZipExportResult(if (resultCode == android.app.Activity.RESULT_OK) data?.data else null)
        }
    }

    fun handleEncryptedExportResult(uri: Uri?) {
        if (uri != null && !backupBusy) {
            val passphrase = exportPassword.toCharArray()
            backupBusy = true
            backupStage = "Создание снимка хранилища"
            Log.i(BACKUP_LOG_TAG, "Encrypted export started")
            coroutineScope.launch {
                var archive: ByteArray? = null
                var encryptedBytes: ByteArray? = null
                try {
                    val vault = currentVault ?: error("Хранилище не открыто")
                    backupStage = "Чтение записей и вложений"
                    val snapshot = withContext(Dispatchers.IO) { vault.snapshotForBackup() }
                    backupStage = "Формирование архива"
                    try {
                        archive = withContext(Dispatchers.IO) { VaultBackupArchive.write(snapshot) }
                    } finally {
                        snapshot.clearSensitive()
                    }
                    backupStage = "Шифрование резервной копии"
                    encryptedBytes = withContext(Dispatchers.IO) {
                        EncryptedBackup.encryptVaultArchive(archive!!, passphrase).also { archive!!.fill(0); archive = null }
                    }
                    backupStage = "Запись файла на устройство"
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(encryptedBytes!!) }
                            ?: error("Не удалось открыть файл для записи")
                    }
                    Log.i(BACKUP_LOG_TAG, "Encrypted export completed")
                    exportPassword = ""
                    notice = "Полная зашифрованная резервная копия .kbx сохранена: записи, папки, коллекции, Passkeys и вложения."
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Log.e(BACKUP_LOG_TAG, "Encrypted export failed", t)
                    notice = "Экспорт .kbx не выполнен: ${t.message ?: t::class.java.simpleName}. Подробности записаны в журнал KeyNode."
                } finally {
                    archive?.fill(0)
                    encryptedBytes?.fill(0)
                    passphrase.fill('\u0000')
                    backupBusy = false
                    backupStage = ""
                }
            }
        } else if (uri == null) {
            Log.i(BACKUP_LOG_TAG, "Encrypted export cancelled by user")
        }
    }
    fun launchEncryptedExportPicker() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, "KeyNode-backup_${backupTimestamp()}.kbx")
        }
        runCatching {
            activity.launchDocumentActivity(intent, REQUEST_EXPORT_KBX) { resultCode, data ->
                handleEncryptedExportResult(if (resultCode == android.app.Activity.RESULT_OK) data?.data else null)
            }
        }.onFailure {
            Log.e(BACKUP_LOG_TAG, "Unable to launch KBX export picker", it)
            notice = "Не удалось открыть окно сохранения .kbx: ${it.message ?: it::class.java.simpleName}"
        }
    }
    fun handleImportResult(uri: Uri?) {
        if (uri != null && !backupBusy) {
            backupBusy = true
            backupStage = "Чтение выбранного файла"
            Log.i(BACKUP_LOG_TAG, "Import started")
            coroutineScope.launch {
                var rawBytes: ByteArray? = null
                try {
                    val documentMeta = withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.query(
                                uri,
                                arrayOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME),
                                null, null, null
                            )?.use { cursor ->
                                if (cursor.moveToFirst()) {
                                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                    val size = if (sizeIndex >= 0) cursor.getLong(sizeIndex).takeIf { it > 0L } else null
                                    val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
                                    size to name
                                } else null
                            }
                        }.getOrNull()
                    }
                    val expectedSize = documentMeta?.first
                    val displayName = documentMeta?.second.orEmpty()
                    require(expectedSize == null || expectedSize <= 140L * 1024 * 1024) {
                        "Файл слишком большой. Максимальный размер импорта — 140 МБ."
                    }
                    rawBytes = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use {
                            readBounded(it, 140 * 1024 * 1024, expectedSize?.toInt())
                        } ?: error("Не удалось прочитать выбранный файл")
                    }
                    val bytes = rawBytes ?: error("Не удалось прочитать выбранный файл")
                    if (EncryptedBackup.isEncrypted(bytes)) {
                        val version = runCatching { EncryptedBackup.versionOf(bytes) }.getOrDefault(-1)
                        Log.i(BACKUP_LOG_TAG, "Import format detected: KBX version=$version")
                        pendingEncryptedImport?.fill(0)
                        pendingEncryptedImport = bytes
                        rawBytes = null 
                        showImportPasswordDialog = true
                        backupStage = ""
                    } else {
                        val vault = currentVault ?: error("Хранилище не открыто")
                        val browserPasswordCsv = if (hasZipSignature(bytes)) {
                            withContext(Dispatchers.IO) { PasswordCsvArchiveImporter.extractPasswordsCsv(bytes) }
                        } else null
                        val importSummary = when {
                            browserPasswordCsv != null -> {
                                backupStage = "Чтение CSV из ZIP-экспорта браузера"
                                try {
                                    Log.i(BACKUP_LOG_TAG, "Import format detected: browser ZIP with Passwords.csv")
                                    val csvResult = withContext(Dispatchers.IO) { BrowserCsvImporter.read(browserPasswordCsv) }
                                    val (added, duplicates) = withContext(Dispatchers.IO) { vault.appendImported(csvResult.entries) }
                                    "Импорт браузерного ZIP завершён: добавлено $added, точных дубликатов пропущено $duplicates, строк пропущено ${csvResult.skippedRows}. Существующие записи и вложения сохранены."
                                } finally {
                                    browserPasswordCsv.fill(0)
                                }
                            }
                            hasZipSignature(bytes) -> {
                                backupStage = "Проверка таблицы XLSX"
                                Log.i(BACKUP_LOG_TAG, "Import format detected: XLSX")
                                val importedCount = withContext(Dispatchers.IO) {
                                    val imported = ExcelWorkbook.read(ByteArrayInputStream(bytes))
                                    val (added, duplicates) = vault.appendImported(imported)
                                    added to duplicates
                                }
                                "Импорт Excel завершён: добавлено ${importedCount.first}, точных дубликатов пропущено ${importedCount.second}. Существующие записи, папки, 2FA и вложения не затираются. XLSX не включает Passkeys и вложения."
                            }
                            else -> {
                                backupStage = "Разбор CSV браузера или менеджера паролей"
                                Log.i(BACKUP_LOG_TAG, "Import format detected: browser/password-manager CSV; filename=${displayName.take(80)}")
                                val csvResult = withContext(Dispatchers.IO) { BrowserCsvImporter.read(bytes) }
                                val (added, duplicates) = withContext(Dispatchers.IO) { vault.appendImported(csvResult.entries) }
                                "Импорт CSV завершён: добавлено $added, точных дубликатов пропущено $duplicates, строк пропущено ${csvResult.skippedRows}. Существующие записи и вложения сохранены."
                            }
                        }
                        bytes.fill(0)
                        rawBytes = null
                        val refreshed = withContext(Dispatchers.IO) {
                            VaultViewData(vault.list(), vault.listGroups(GroupKind.FOLDER), vault.listGroups(GroupKind.COLLECTION), vault.listPasskeySummaries())
                        }
                        entries = refreshed.entries
                        folders = refreshed.folders
                        collections = refreshed.collections
                        passkeys = refreshed.passkeys
                        breachResults = emptyMap()
                        attachmentRevision++
                        Log.i(BACKUP_LOG_TAG, "Import completed; records=${refreshed.entries.size}")
                        notice = importSummary
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Log.e(BACKUP_LOG_TAG, "Import failed at stage=$backupStage", t)
                    notice = "Импорт не выполнен на этапе «${backupStage.ifBlank { "подготовка" }}»: ${t.message ?: t::class.java.simpleName}. Подробности записаны в журнал KeyNode."
                } finally {
                    rawBytes?.fill(0)
                    backupBusy = false
                    if (!showImportPasswordDialog) backupStage = ""
                }
            }
        } else if (uri == null) {
            Log.i(BACKUP_LOG_TAG, "Import picker cancelled by user")
        }
    }
    fun launchImportPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching {
            activity.launchDocumentActivity(intent, REQUEST_IMPORT_BACKUP) { resultCode, data ->
                handleImportResult(if (resultCode == android.app.Activity.RESULT_OK) data?.data else null)
            }
        }.onFailure {
            Log.e(BACKUP_LOG_TAG, "Unable to launch backup import picker", it)
            notice = "Не удалось открыть окно выбора резервной копии: ${it.message ?: it::class.java.simpleName}"
        }
    }
    LaunchedEffect(profile, authScreen) {
        if (profile.isNotBlank() && authScreen == AuthScreen.LOGIN) {
            lockedUntil = readLong(profile, "locked_until")
            biometricEnabled = prefs.getBoolean(profileKey(profile, "biometric"), ProfileKeyProtection.hasBiometricWrap(context, profile))
            biometricEnabled = biometricEnabled && ProfileKeyProtection.hasBiometricWrap(context, profile)
            biometricConfigured = ProfileKeyProtection.hasBiometricWrap(context, profile)
            autoLockMinutes = prefs.getInt(profileKey(profile, "auto_lock"), 5)
            val manager = BiometricManager.from(context)
            biometricAvailable = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    activityResumed = true
                    vaultRefreshRevision++
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> activityResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(vaultRefreshRevision, unlocked, profile) {
        if (vaultRefreshRevision <= 0 || !unlocked || profile.isBlank()) return@LaunchedEffect
        delay(300)
        val vault = currentVault ?: return@LaunchedEffect
        try {
            val refreshed = withContext(Dispatchers.IO) {
                PendingAutofillSaveStore.flush(context, profile, vault)
                vault.refreshAutofillIndex()
                val entryAndGroups = Triple(
                    vault.list(),
                    vault.listGroups(GroupKind.FOLDER),
                    vault.listGroups(GroupKind.COLLECTION)
                )
                entryAndGroups to vault.listPasskeySummaries()
            }
            entries = refreshed.first.first
            folders = refreshed.first.second
            collections = refreshed.first.third
            passkeys = refreshed.second
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (refreshError: Throwable) {
            Log.w("KeyNodeAutofill", "Could not refresh vault after returning to foreground", refreshError)
        }
    }
    LaunchedEffect(authScreen, profile, biometricEnabled, biometricConfigured, biometricAvailable, biometricAttempted, unlocked, clockNow, lockedUntil, activityResumed) {
        if (activityResumed && authScreen == AuthScreen.LOGIN && !unlocked && profile.isNotBlank() && biometricEnabled && biometricConfigured && biometricAvailable && !biometricAttempted && clockNow >= lockedUntil) {
            delay(350)
            if (!activityResumed || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                authScreen != AuthScreen.LOGIN || unlocked || biometricAttempted
            ) return@LaunchedEffect
            biometricAttempted = true
            val cipher = runCatching { ProfileKeyProtection.prepareBiometricDecrypt(context, profile) }.getOrElse {
                ProfileKeyProtection.clearInvalidBiometric(context, profile)
                biometricConfigured = false
                biometricEnabled = false
                prefs.edit().putBoolean(profileKey(profile, "biometric"), false).apply()
                error = "Биометрический ключ сброшен или биометрия изменилась. Войдите по PIN и настройте её заново."
                null
            }
            if (cipher != null) showBiometricCryptoPrompt(activity, cipher, "Вход в KeyNode", "Подтвердите доступ к ключу хранилища",
                onSuccess = { authenticatedCipher ->
                    var dataKey: ByteArray? = null
                    try {
                        dataKey = ProfileKeyProtection.finishBiometricDecrypt(profile, authenticatedCipher)
                        openVault(profile, dataKey!!)
                        dataKey = null 
                    } catch (t: Throwable) {
                        error = t.message ?: "Не удалось открыть хранилище. Войдите по PIN-коду."
                    } finally {
                        dataKey?.fill(0)
                    }
                },
                onFallback = { promptError ->
                    ProfileKeyProtection.cancelPendingBiometric(profile)
                    error = promptError.ifBlank { "Биометрический вход отменен. Войдите по PIN-коду." }
                }
            )
        }
    }
    LaunchedEffect(lockedUntil) {
        while (lockedUntil > System.currentTimeMillis()) {
            clockNow = System.currentTimeMillis()
            kotlinx.coroutines.delay(1_000)
        }
        clockNow = System.currentTimeMillis()
    }
    DisposableEffect(activity) {
        activity.userInteractionListener = { lastInteractionAt = System.currentTimeMillis() }
        onDispose { activity.userInteractionListener = null }
    }
    LaunchedEffect(clipboardRevision) {
        val copied = copiedSecret
        val expectedLabel = copiedClipboardLabel
        if (copied != null && expectedLabel != null) {
            kotlinx.coroutines.delay(30_000)
            val currentClip = clipboard.primaryClip
            val currentLabel = clipboard.primaryClipDescription?.label?.toString()
            val currentText = currentClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(context)
                ?.toString()
            if (currentLabel == expectedLabel && currentText == copied) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    clipboard.clearPrimaryClip()
                } else {
                    clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
            if (copiedSecret == copied && copiedClipboardLabel == expectedLabel) {
                copiedSecret = null
                copiedClipboardLabel = null
            }
        }
    }

    LaunchedEffect(unlocked, profile, autoLockMinutes) {
        if (unlocked) lastInteractionAt = System.currentTimeMillis()
        if (autoLockMinutes > 0) {
            while (unlocked) {
                kotlinx.coroutines.delay(1_000)
                if (System.currentTimeMillis() - lastInteractionAt >= autoLockMinutes * 60_000L) {
                    lockVault()
                    break
                }
            }
        }
    }
    DisposableEffect(lifecycleOwner, profile, unlocked, autoLockMinutes) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && profile.isNotBlank() && unlocked) {
                setLong(profile, "background_at", System.currentTimeMillis())
            }
            if (event == Lifecycle.Event.ON_START && profile.isNotBlank() && unlocked) {
                val backgroundAt = readLong(profile, "background_at")
                if (backgroundAt > 0L) {
                    val timeout = autoLockMinutes * 60_000L
                    val mustLock = autoLockMinutes == 0 || System.currentTimeMillis() - backgroundAt >= timeout
                    setLong(profile, "background_at", 0L)
                    if (mustLock) lockVault()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun registerProfile() {
        val normalized = ProfileAuth.normalizeProfile(account)
        if (authBusy) return
        if (normalized.length < 3) { error = "Логин должен содержать не менее 3 символов"; return }
        if (findExistingProfile(account) != null) { error = "Профиль с таким логином уже существует"; return }
        if (pin.length !in 6..8 || pin.any { !it.isDigit() }) { error = "PIN должен содержать 6–8 цифр"; return }
        if (pin != repeatPin) { error = "PIN-коды не совпадают"; return }
        if (recoveryCode.trim().length < 8) { error = "Секретный код должен содержать не менее 8 символов"; return }
        val enteredPin = pin
        val enteredRecovery = recoveryCode
        val displayName = account.trim()
        authBusy = true
        coroutineScope.launch {
            var dataKey: ByteArray? = null
            try {
                dataKey = withContext(Dispatchers.IO) {
                    ProfileKeyProtection.createProfileKey(context, normalized, enteredPin, enteredRecovery)
                }
                setProfilePref(normalized, "display_name", displayName)
                val updated = profiles + normalized
                check(prefs.edit().putStringSet("profiles", updated).commit()) { "Не удалось сохранить профиль" }
                profiles = updated
                profile = normalized
                biometricEnabled = false
                biometricConfigured = false
                val keyForVault = dataKey ?: error("Не удалось создать ключ хранилища")
                openVault(normalized, keyForVault)
                dataKey = null
            } catch (t: Throwable) {
                error = t.message ?: "Не удалось создать защищённое хранилище"
            } finally {
                dataKey?.fill(0)
                authBusy = false
            }
        }
    }

    fun loginWithPin() {
        if (authBusy) return
        val normalized = findExistingProfile(account)
        if (normalized == null) { error = "Профиль не найден"; return }
        if (pin.length !in 4..8 || pin.any { !it.isDigit() }) { error = "Введите PIN-код"; return }
        profile = normalized
        val until = readLong(normalized, "locked_until")
        lockedUntil = until
        if (System.currentTimeMillis() < until) { showRecoveryInput = true; error = "Временная блокировка активна. Введите секретный код восстановления."; return }
        if (until > 0L) {
            setLong(normalized, "locked_until", 0L)
            setLong(normalized, "failed_attempts", 0L)
            lockedUntil = 0L
        }
        val enteredPin = pin
        authBusy = true
        coroutineScope.launch {
            try {
                val valid = withContext(Dispatchers.IO) {
                    ProfileKeyProtection.matchesPinCredential(context, normalized, enteredPin)
                }
                if (!valid) {
                    val failures = readLong(normalized, "failed_attempts").toInt() + 1
                    setLong(normalized, "failed_attempts", failures.toLong())
                    if (failures >= 3) {
                        val expiry = System.currentTimeMillis() + 60 * 60 * 1000L
                        setLong(normalized, "locked_until", expiry)
                        lockedUntil = expiry
                        showRecoveryInput = true
                        error = "Три неверные попытки. Хранилище заблокировано на 1 час. Используйте секретный код."
                    } else error = "Неверный PIN. Осталось попыток: ${3 - failures}"
                    return@launch
                }
                val dataKey = withContext(Dispatchers.IO) {
                    ProfileKeyProtection.unlockWithPin(context, normalized, enteredPin)
                }
                if (ProfileKeyProtection.needsPinVerifierUpgrade(context, normalized)) {
                    withContext(Dispatchers.IO) {
                        ProfileKeyProtection.upgradePinVerifier(context, normalized, enteredPin)
                    }
                }
                setLong(normalized, "failed_attempts", 0)
                setLong(normalized, "locked_until", 0)
                openVault(normalized, dataKey)
                if (enteredPin.length < 6) {
                    notice = "Ваш прежний PIN короче 6 цифр. Для усиления защиты измените его в настройках на 6–8 цифр (рекомендуется 8)."
                }
            } catch (t: Throwable) {
                error = t.message ?: "Не удалось открыть хранилище"
            } finally { authBusy = false }
        }
    }

    fun verifyRecovery() {
        if (authBusy) return
        val normalized = findExistingProfile(account)
        if (normalized == null) { error = "Профиль не найден"; return }
        val enteredRecovery = recoveryCode
        authBusy = true
        coroutineScope.launch {
            try {
                val valid = withContext(Dispatchers.IO) {
                    ProfileKeyProtection.matchesRecoveryCredential(context, normalized, enteredRecovery)
                }
                if (!valid) {
                    error = "Секретный код неверен"
                    return@launch
                }
                profile = normalized
                pendingRecoveryKey?.fill(0)
                pendingRecoveryKey = null
                pendingRecoveryKey = withContext(Dispatchers.IO) {
                    ProfileKeyProtection.unlockWithRecovery(context, normalized, enteredRecovery)
                }
                authScreen = AuthScreen.RESET_PIN
                error = "Секретный код принят. Задайте новый PIN-код."
                recoveryNewPin = ""
                recoveryRepeatPin = ""
            } catch (t: Throwable) {
                error = t.message ?: "Не удалось открыть ключ восстановления"
            } finally { authBusy = false }
        }
    }

    fun resetPin() {
        if (authBusy) return
        if (recoveryNewPin.length !in 6..8 || recoveryNewPin.any { !it.isDigit() }) { error = "Новый PIN должен содержать 6–8 цифр"; return }
        if (recoveryNewPin != recoveryRepeatPin) { error = "Новые PIN-коды не совпадают"; return }
        val enteredNewPin = recoveryNewPin
        val enteredRecovery = recoveryCode
        val recoveredKey = pendingRecoveryKey
        authBusy = true
        coroutineScope.launch {
            var dataKey: ByteArray? = null
            try {
                val keyForVault = recoveredKey ?: error("Ключ восстановления не открыт")
                dataKey = keyForVault
                withContext(Dispatchers.IO) {
                    ProfileKeyProtection.updatePinCredential(context, profile, keyForVault, enteredNewPin)
                }
                setLong(profile, "failed_attempts", 0)
                setLong(profile, "locked_until", 0)
                lockedUntil = 0L
                pin = ""
                pendingRecoveryKey = null
                recoveryCode = ""
                openVault(profile, keyForVault)
                dataKey = null 
            } catch (t: Throwable) {
                error = t.message ?: "Не удалось открыть хранилище"
                pendingRecoveryKey?.fill(0)
                pendingRecoveryKey = null
                authScreen = AuthScreen.RECOVERY
            } finally {
                dataKey?.fill(0)
                authBusy = false
            }
        }
    }

    var lastBackPressAt by remember { mutableLongStateOf(0L) }
    BackHandler(enabled = !showExportDialog && !showWipeDialog && !showImportPasswordDialog) {
        var navigatedBack = true
        if (unlocked) {
            when (page) {
                Page.EDITOR -> {
                    editing = null
                    entryGroupPreset = null
                    editorInitialType = EntryType.LOGIN
                    scannedOtpValue = null
                    page = editorReturnPage
                }
                Page.DETAIL -> {
                    page = detailReturnPage
                    selected = null
                }
                Page.GROUP_DETAIL -> {
                    page = Page.GROUPS
                    openedGroup = null
                }
                Page.PASSKEYS -> page = Page.SETTINGS
                Page.AUTHENTICATOR -> page = Page.VAULT
                Page.SETTINGS, Page.SECURITY, Page.GROUPS -> page = Page.VAULT
                Page.VAULT -> navigatedBack = false
            }
        } else {
            when (authScreen) {
                AuthScreen.RECOVERY, AuthScreen.RESET_PIN -> {
                    authScreen = AuthScreen.LOGIN
                    showRecoveryInput = false
                    error = ""
                }
                AuthScreen.REGISTER -> {
                    if (profiles.isNotEmpty()) {
                        authScreen = AuthScreen.LOGIN
                        error = ""
                    } else navigatedBack = false
                }
                AuthScreen.LOGIN -> navigatedBack = false
            }
        }
        if (navigatedBack) {
            lastBackPressAt = 0L
        } else {
            val now = SystemClock.elapsedRealtime()
            if (now - lastBackPressAt <= 1_800L) {
                lastBackPressAt = 0L
                activity.finish()
            } else {
                lastBackPressAt = now
                Toast.makeText(context, AppLanguage.text(context, "Нажмите ещё раз, чтобы выйти из KeyNode"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val palette = if (darkTheme) darkColorScheme(
        primary = Color(0xFF5EC8D8),
        onPrimary = Color(0xFF003640),
        primaryContainer = Color(0xFF004E5A),
        onPrimaryContainer = Color(0xFFB0F0FA),
        secondary = Color(0xFF8BB8C8),
        onSecondary = Color(0xFF003544),
        secondaryContainer = Color(0xFF1E3A48),
        onSecondaryContainer = Color(0xFFC5E4F0),
        tertiary = Color(0xFFA8C8A0),
        background = Color(0xFF0A0F1A),
        onBackground = Color(0xFFE6EDF5),
        surface = Color(0xFF111827),
        onSurface = Color(0xFFE6EDF5),
        surfaceVariant = Color(0xFF1C2738),
        onSurfaceVariant = Color(0xFFA8B4C4),
        surfaceContainerLowest = Color(0xFF0A0F1A),
        surfaceContainerLow = Color(0xFF0F1520),
        surfaceContainer = Color(0xFF151D2C),
        surfaceContainerHigh = Color(0xFF1A2436),
        surfaceContainerHighest = Color(0xFF202C40),
        error = Color(0xFFFF6B7A),
        onError = Color(0xFF490012),
        errorContainer = Color(0xFF93001E),
        onErrorContainer = Color(0xFFFFDAD9),
        outline = Color(0xFF3D4F63),
        outlineVariant = Color(0xFF2A384C),
        inverseSurface = Color(0xFFE6EDF5),
        inverseOnSurface = Color(0xFF1A2436),
        inversePrimary = Color(0xFF006877),
        scrim = Color(0xFF000000)
    ) else lightColorScheme(
        primary = Color(0xFF006877),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFA0EFFF),
        onPrimaryContainer = Color(0xFF001F25),
        secondary = Color(0xFF4A6570),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFCDE7F0),
        onSecondaryContainer = Color(0xFF051F27),
        tertiary = Color(0xFF4A6B4A),
        background = Color(0xFFF4F7FB),
        onBackground = Color(0xFF161C24),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF161C24),
        surfaceVariant = Color(0xFFE2EAF0),
        onSurfaceVariant = Color(0xFF40484E),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF0F4F8),
        surfaceContainer = Color(0xFFEAEFF4),
        surfaceContainerHigh = Color(0xFFE4EAF0),
        surfaceContainerHighest = Color(0xFFDEE5EC),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF70787E),
        outlineVariant = Color(0xFFC0C8CE),
        inverseSurface = Color(0xFF2B3138),
        inverseOnSurface = Color(0xFFECF1F7),
        inversePrimary = Color(0xFF5EC8D8),
        scrim = Color(0xFF000000)
    )

    val appTypography = Typography(
        displayLarge = Typography().displayLarge.copy(fontWeight = FontWeight.Bold),
        headlineLarge = Typography().headlineLarge.copy(fontWeight = FontWeight.Bold),
        headlineMedium = Typography().headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = Typography().headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = Typography().titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = Typography().titleMedium.copy(fontWeight = FontWeight.Medium),
        bodyLarge = Typography().bodyLarge,
        bodyMedium = Typography().bodyMedium,
        labelLarge = Typography().labelLarge.copy(fontWeight = FontWeight.Medium)
    )

    CompositionLocalProvider(LocalKeyNodeLanguage provides appLanguage) {
    MaterialTheme(colorScheme = palette, typography = appTypography) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            AnimatedContent(
                targetState = Triple(unlocked, page, authScreen),
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { width -> width / 18 }) togetherWith
                        (fadeOut(tween(150)) + slideOutHorizontally(tween(150)) { width -> -width / 22 })
                },
                label = "KeyNodePageTransition"
            ) { (isUnlocked, visiblePage, visibleAuthScreen) ->
                when {
                !isUnlocked -> AuthContent(
                    screen = visibleAuthScreen,
                    language = appLanguage,
                    onLanguageChange = { selected ->
                        appLanguage = selected
                        prefs.edit().putString(AppLanguage.PREFERENCE_KEY, selected.code).apply()
                    },
                    account = account, onAccount = { account = it; profile = findExistingProfile(it).orEmpty(); biometricAttempted = false; error = "" },
                    pin = pin, onPin = { pin = it.filter(Char::isDigit).take(8); error = "" },
                    repeatPin = repeatPin, onRepeatPin = { repeatPin = it.filter(Char::isDigit).take(8) },
                    recovery = recoveryCode, onRecovery = { recoveryCode = it; error = "" },
                    newPin = recoveryNewPin, onNewPin = { recoveryNewPin = it.filter(Char::isDigit).take(8) },
                    repeatNewPin = recoveryRepeatPin, onRepeatNewPin = { recoveryRepeatPin = it.filter(Char::isDigit).take(8) },
                    pinVisible = pinVisible, onPinVisible = { pinVisible = !pinVisible },
                    repeatVisible = repeatVisible, onRepeatVisible = { repeatVisible = !repeatVisible },
                    recoveryVisible = recoveryVisible, onRecoveryVisible = { recoveryVisible = !recoveryVisible },
                    error = error, lockedUntil = lockedUntil, clockNow = clockNow,
                    hasProfiles = profiles.isNotEmpty(), biometricAvailable = biometricAvailable && biometricConfigured,
                    busy = authBusy,
                    onRegister = ::registerProfile, onLogin = ::loginWithPin,
                    onVerifyRecovery = ::verifyRecovery, onResetPin = ::resetPin,
                    onBiometric = {
                        if (profile.isNotBlank() && biometricAvailable && biometricConfigured) {
                            val cipherResult = runCatching { ProfileKeyProtection.prepareBiometricDecrypt(context, profile) }; val cipher = cipherResult.getOrNull()
                            if (cipher == null) {
                                ProfileKeyProtection.clearInvalidBiometric(context, profile)
                                biometricConfigured = false
                                biometricEnabled = false
                                prefs.edit().putBoolean(profileKey(profile, "biometric"), false).apply()
                                error = "Биометрический ключ недоступен.\n\n${cipherResult.exceptionOrNull()?.let { biometricFailureMessage("Подготовка биометрического входа", it) } ?: "Причина не определена"}\n\nВойдите по PIN и подключите биометрию снова."
                            } else showBiometricCryptoPrompt(activity, cipher, "Вход в KeyNode", "Подтвердите доступ к ключу хранилища",
                                onSuccess = { authenticatedCipher ->
                                    var dataKey: ByteArray? = null
                                    try {
                                        dataKey = ProfileKeyProtection.finishBiometricDecrypt(profile, authenticatedCipher)
                                        openVault(profile, dataKey!!)
                                        dataKey = null 
                                    } catch (t: Throwable) {
                                        error = t.message ?: "Не удалось открыть хранилище. Войдите по PIN-коду."
                                    } finally {
                                        dataKey?.fill(0)
                                    }
                                },
                                onFallback = { promptError -> ProfileKeyProtection.cancelPendingBiometric(profile); biometricAttempted = true; if (promptError.isNotBlank()) error = promptError }
                            )
                        }
                    },
                    onShowRegister = { authScreen = AuthScreen.REGISTER; error = "" },
                    onShowLogin = { authScreen = AuthScreen.LOGIN; biometricAttempted = false; error = "" },
                    showRecoveryInput = showRecoveryInput,
                    onShowRecovery = { authScreen = AuthScreen.RECOVERY; error = "" }
                )
                visiblePage == Page.SETTINGS -> SettingsContent(
                    language = appLanguage,
                    onLanguageChange = { selected ->
                        appLanguage = selected
                        prefs.edit().putString(AppLanguage.PREFERENCE_KEY, selected.code).apply()
                    },
                    onPrivacyPolicy = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(context.getString(R.string.privacy_policy_url))))
                        }.onFailure { notice = "Не удалось открыть политику конфиденциальности" }
                    },
                    dark = darkTheme,
                    onDark = { darkTheme = it; prefs.edit().putBoolean("global_dark", it).apply() },
                    autoLock = autoLockMinutes,
                    onAutoLock = { autoLockMinutes = it; prefs.edit().putInt(profileKey(profile, "auto_lock"), it).apply() },
                    biometric = biometricEnabled,
                    biometricAvailable = biometricAvailable,
                    onBiometric = { enabled ->
                        if (!enabled) {
                            ProfileKeyProtection.removeBiometric(context, profile)
                            biometricEnabled = false
                            biometricConfigured = false
                            prefs.edit().putBoolean(profileKey(profile, "biometric"), false).apply()
                            notice = "Биометрическое разблокирование отключено. PIN по-прежнему защищает хранилище."
                        } else if (!biometricAvailable) {
                            notice = "Настройте на устройстве биометрию класса BIOMETRIC_STRONG."
                        } else {
                            val dataKey = runCatching { currentVault?.copyDataKeyForRewrap() }.getOrNull()
                            if (dataKey == null) {
                                notice = "Сначала разблокируйте хранилище по PIN."
                            } else {
                                runCatching { ProfileKeyProtection.prepareBiometricEncrypt(context, profile) }
                                    .onSuccess { cipher ->
                                        showBiometricCryptoPrompt(activity, cipher, "Подключить биометрию", "Подтвердите биометрию, чтобы разрешить расшифровку ключа хранилища",
                                            onSuccess = { authenticatedCipher ->
                                                runCatching {
                                                    ProfileKeyProtection.finishBiometricEncrypt(context, profile, authenticatedCipher, dataKey)
                                                    biometricEnabled = true
                                                    biometricConfigured = true
                                                    prefs.edit().putBoolean(profileKey(profile, "biometric"), true).apply()
                                                    notice = "Биометрическая защита ключа настроена. Для каждой разблокировки требуется сильная биометрия."
                                                }.onFailure { notice = biometricFailureMessage("Сохранение биометрической привязки", it) }
                                                dataKey.fill(0)
                                            },
                                            onFallback = { promptError -> dataKey.fill(0); ProfileKeyProtection.cancelPendingBiometric(profile); notice = if (promptError.isNotBlank()) promptError else "Настройка биометрии отменена." }
                                        )
                                    }
                                    .onFailure { dataKey.fill(0); notice = biometricFailureMessage("Создание биометрического ключа", it) }
                            }
                        }
                    },
                    onExport = { Log.i(BACKUP_LOG_TAG, "Export dialog opened"); showExportDialog = true },
                    onImport = {
                        Log.i(BACKUP_LOG_TAG, "Import picker requested")
                        runCatching { launchImportPicker() }
                            .onFailure { Log.e(BACKUP_LOG_TAG, "Cannot launch import picker", it); notice = "Не удалось открыть окно выбора файла: ${it.message}" }
                    },
                    onAutofillSettings = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply { data = Uri.parse("package:${context.packageName}") }) }
                            .onFailure { notice = "Не удалось открыть настройки автозаполнения" }
                    },
                    onManagePasskeys = { passkeys = currentVault?.listPasskeySummaries().orEmpty(); page = Page.PASSKEYS },
                    onEnablePasskeys = {
                        runCatching {
                            val intents = buildList {
                                if (Build.VERSION.SDK_INT >= 34) {
                                    add(Intent("android.settings.CREDENTIAL_PROVIDER").setData(Uri.parse("package:${context.packageName}")))
                                }
                                add(Intent(Settings.ACTION_SYNC_SETTINGS))
                                add(Intent(Settings.ACTION_SETTINGS))
                            }
                            var launched = false
                            for (intent in intents) {
                                if (intent.resolveActivity(context.packageManager) != null) {
                                    context.startActivity(intent)
                                    launched = true
                                    break
                                }
                            }
                            if (!launched) error("Нет доступного экрана настроек")
                            notice = "В системных настройках включите KeyNode как поставщика учётных данных / Passkeys (раздел «Пароли и аккаунты» или «Пользователи и аккаунты»)."
                        }.onFailure { notice = "Не удалось открыть настройки поставщиков учётных данных: ${it.message}" }
                    },
                    onBack = { page = Page.VAULT },
                    onLock = ::lockVault,
                    onWipe = { showWipeDialog = true },
                    onChangePin = { credentialChange = "pin"; currentCredential = ""; newCredential = ""; repeatCredential = "" },
                    onChangeRecovery = { credentialChange = "recovery"; currentCredential = ""; newCredential = ""; repeatCredential = "" }
                )
                visiblePage == Page.SECURITY -> SecurityCheckContent(
                    entries = entries,
                    breachResults = breachResults,
                    breachCheckBusy = breachCheckBusy,
                    onCheckBreaches = {
                        if (!breachCheckBusy) {
                            breachCheckBusy = true
                            breachResults = emptyMap()
                            val loginEntries = entries.filter { it.type == EntryType.LOGIN && it.password.isNotEmpty() }
                            coroutineScope.launch {
                                val checked = linkedMapOf<Long, PwnedPasswords.Result>()
                                try {
                                    loginEntries.forEach { entry ->
                                        val result = PwnedPasswords.check(entry.password.toCharArray())
                                        checked[entry.id] = result
                                        breachResults = checked.toMap()
                                    }
                                    val exposed = checked.count { it.value.compromised }
                                    notice = if (exposed == 0) "В проверенной базе HIBP совпадений не найдено. Это не доказывает абсолютную безопасность паролей." else "Найдены совпадения для $exposed записей. Немедленно смените эти пароли на соответствующих сайтах."
                                } catch (t: Throwable) {
                                    notice = t.message ?: "Не удалось выполнить проверку известных утечек"
                                } finally { breachCheckBusy = false }
                            }
                        }
                    },
                    onBack = { page = Page.VAULT }
                )
                visiblePage == Page.GROUPS -> GroupsContent(
                    folders = folders,
                    collections = collections,
                    onSave = { kind, name ->
                        runCatching {
                            currentVault?.saveGroup(VaultGroup(name = name, kind = kind))
                                ?: error("Хранилище закрыто. Войдите в профиль и повторите действие.")
                            folders = currentVault?.listGroups(GroupKind.FOLDER).orEmpty()
                            collections = currentVault?.listGroups(GroupKind.COLLECTION).orEmpty()
                            entries = currentVault?.list().orEmpty()
                            notice = if (kind == GroupKind.FOLDER) "Папка создана." else "Коллекция создана."
                            true
                        }.getOrElse {
                            notice = it.message ?: "Не удалось создать группу."
                            false
                        }
                    },
                    onDelete = { group ->
                        runCatching {
                            currentVault?.deleteGroup(group.id, group.kind)
                                ?: error("Хранилище закрыто")
                            folders = currentVault?.listGroups(GroupKind.FOLDER).orEmpty()
                            collections = currentVault?.listGroups(GroupKind.COLLECTION).orEmpty()
                            entries = currentVault?.list().orEmpty()
                            selectedFolderId = selectedFolderId?.takeIf { it != group.id }
                            selectedCollectionId = selectedCollectionId?.takeIf { it != group.id }
                            if (openedGroup?.id == group.id) openedGroup = null
                        }.onFailure { notice = it.message ?: "Не удалось удалить группу" }
                    },
                    onOpenGroup = { group -> openedGroup = group; page = Page.GROUP_DETAIL },
                    onBack = { page = Page.VAULT }
                )
                visiblePage == Page.GROUP_DETAIL && openedGroup != null -> GroupEntriesContent(
                    group = openedGroup!!,
                    entries = entries.filter { it.type != EntryType.AUTHENTICATOR },
                    onOpenEntry = { entry -> selected = entry; detailReturnPage = Page.GROUP_DETAIL; page = Page.DETAIL },
                    onAddEntry = {
                        editing = null
                        editorInitialType = EntryType.LOGIN
                        scannedOtpValue = null
                        entryGroupPreset = openedGroup
                        editorReturnPage = Page.GROUP_DETAIL
                        page = Page.EDITOR
                    },
                    onBack = { page = Page.GROUPS }
                )
                visiblePage == Page.PASSKEYS -> PasskeysContent(
                    passkeys = passkeys,
                    onDelete = { item ->
                        runCatching {
                            currentVault?.deletePasskey(item.id) ?: error("Хранилище закрыто")
                            passkeys = currentVault?.listPasskeySummaries().orEmpty()
                            notice = "Passkey удалён из этого профиля KeyNode."
                        }.onFailure { notice = it.message ?: "Не удалось удалить Passkey" }
                    },
                    onEnable = {
                        runCatching {
                            val providerIntent = if (Build.VERSION.SDK_INT >= 35) {
                                Intent("android.settings.CREDENTIAL_PROVIDER").setData(Uri.parse("package:${context.packageName}"))
                            } else Intent(Settings.ACTION_SETTINGS)
                            context.startActivity(providerIntent)
                            if (Build.VERSION.SDK_INT < 35) notice = "Откройте Пароли и аккаунты → Поставщики учётных данных → KeyNode и включите его."
                        }.onFailure { notice = "Не удалось открыть настройки поставщиков учётных данных" }
                    },
                    onBack = { page = Page.SETTINGS }
                )
                visiblePage == Page.AUTHENTICATOR -> AuthenticatorContent(
                    entries = entries.filter { it.type == EntryType.AUTHENTICATOR },
                    onBack = { page = Page.VAULT },
                    onAdd = {
                        editing = null
                        entryGroupPreset = null
                        editorInitialType = EntryType.AUTHENTICATOR
                        scannedOtpValue = null
                        editorReturnPage = Page.AUTHENTICATOR
                        page = Page.EDITOR
                    },
                    onEdit = { entry ->
                        editing = entry
                        entryGroupPreset = null
                        editorInitialType = EntryType.AUTHENTICATOR
                        scannedOtpValue = null
                        editorReturnPage = Page.AUTHENTICATOR
                        page = Page.EDITOR
                    },
                    onDelete = { entry ->
                        runCatching {
                            currentVault?.delete(entry.id) ?: error("Хранилище закрыто")
                            entries = currentVault?.list().orEmpty()
                            notice = "Код аутентификатора удалён."
                        }.onFailure { notice = it.message ?: "Не удалось удалить код" }
                    },
                    onCopy = { value ->
                        val clipboardLabel = "KeyNode:${UUID.randomUUID()}"
                        val clip = ClipData.newPlainText(clipboardLabel, value)
                        clip.description.extras = PersistableBundle().apply {
                            val sensitiveExtra = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                ClipDescription.EXTRA_IS_SENSITIVE
                            } else "android.content.extra.IS_SENSITIVE"
                            putBoolean(sensitiveExtra, true)
                        }
                        clipboard.setPrimaryClip(clip)
                        copiedSecret = value
                        copiedClipboardLabel = clipboardLabel
                        clipboardRevision += 1
                        notice = "Одноразовый код скопирован. Буфер обмена будет очищен через 30 секунд."
                    }
                )
                visiblePage == Page.EDITOR -> EntryEditorScreen(
                    old = editing,
                    initialType = editorInitialType,
                    scannedOtpValue = scannedOtpValue,
                    onConsumeScannedOtp = { scannedOtpValue = null },
                    onScanOtp = ::launchOtpQrScanner,
                    folders = folders,
                    collections = collections,
                    presetGroup = entryGroupPreset,
                    attachments = remember(editing?.id, attachmentRevision) {
                        editing?.id?.takeIf { it > 0L }?.let { currentVault?.listAttachments(it) }.orEmpty()
                    },
                    onAddAttachment = {
                        val entryId = editing?.id ?: 0L
                        if (entryId > 0L) {
                            pendingAttachmentEntryId = entryId
                            launchAddAttachmentPicker()
                        } else {
                            notice = "Сначала сохраните заметку, затем добавьте к ней файл."
                        }
                    },
                    onExportAttachment = { attachment ->
                        pendingAttachmentExport = attachment
                        launchExportAttachmentPicker(attachment.fileName)
                    },
                    onDeleteAttachment = { attachment ->
                        runCatching {
                            currentVault?.deleteAttachment(attachment.id) ?: error("Хранилище закрыто.")
                            attachmentRevision++
                            notice = "Вложение удалено."
                        }.onFailure { notice = attachmentFailureMessage("Удаление вложения", it) }
                    },
                    onSave = { entry ->
                        runCatching {
                            currentVault?.save(entry) ?: error("Хранилище не открыто")
                            entries = currentVault?.list().orEmpty()
                            folders = currentVault?.listGroups(GroupKind.FOLDER).orEmpty()
                            collections = currentVault?.listGroups(GroupKind.COLLECTION).orEmpty()
                            editing = null
                            entryGroupPreset = null
                            editorInitialType = EntryType.LOGIN
                            scannedOtpValue = null
                            if (editorReturnPage == Page.DETAIL && selected != null) {
                                selected = entries.firstOrNull { it.id == selected!!.id }
                                page = if (selected == null) Page.VAULT else Page.DETAIL
                            } else {
                                selected = null
                                page = editorReturnPage
                            }
                            if (entry.type == EntryType.LOGIN && entry.site.isNotBlank()) coroutineScope.launch {
                                if (runCatching { FaviconStore.fetchAfterSave(context, entry.site) }.getOrDefault(false)) faviconRevision++
                            }
                            notice = when (entry.type) {
                                EntryType.SECURE_NOTE -> "Заметка сохранена."
                                EntryType.AUTHENTICATOR -> "Одноразовый код сохранён."
                                EntryType.LOGIN -> "Запись сохранена."
                            }
                        }.onFailure { notice = it.message ?: "Не удалось сохранить запись" }
                    },
                    onSaveAndAttach = { entry ->
                        runCatching {
                            val savedId = currentVault?.save(entry) ?: error("Хранилище не открыто")
                            entries = currentVault?.list().orEmpty()
                            folders = currentVault?.listGroups(GroupKind.FOLDER).orEmpty()
                            collections = currentVault?.listGroups(GroupKind.COLLECTION).orEmpty()
                            selected = entries.firstOrNull { it.id == savedId }
                                ?: error("Заметка сохранена, но не удалось открыть её для добавления файла")
                            detailReturnPage = editorReturnPage
                            editing = null
                            entryGroupPreset = null
                            pendingAttachmentEntryId = savedId
                            page = Page.DETAIL
                            launchAddAttachmentPicker()
                        }.onFailure { notice = it.message ?: "Не удалось сохранить заметку перед добавлением файла" }
                    },
                    onDismiss = {
                        editing = null
                        entryGroupPreset = null
                        editorInitialType = EntryType.LOGIN
                        scannedOtpValue = null
                        page = editorReturnPage
                    }
                )
                visiblePage == Page.DETAIL && selected != null -> EntryDetail(
                    entry = selected!!,
                    iconRevision = faviconRevision,
                    attachments = remember(selected!!.id, attachmentRevision) { currentVault?.listAttachments(selected!!.id).orEmpty() },
                    onAddAttachment = { pendingAttachmentEntryId = selected!!.id; launchAddAttachmentPicker() },
                    onExportAttachment = { attachment -> pendingAttachmentExport = attachment; launchExportAttachmentPicker(attachment.fileName) },
                    onDeleteAttachment = { attachment ->
                        runCatching {
                            currentVault?.deleteAttachment(attachment.id) ?: error("Хранилище закрыто.")
                            attachmentRevision++
                            notice = "Вложение удалено."
                        }.onFailure { notice = attachmentFailureMessage("Удаление вложения", it) }
                    },
                    onBack = { page = detailReturnPage; selected = null },
                    onEdit = {
                        editing = selected
                        editorReturnPage = Page.DETAIL
                        entryGroupPreset = null
                        page = Page.EDITOR
                    },
                    onDelete = {
                        runCatching {
                            currentVault?.delete(selected!!.id) ?: error("Хранилище закрыто")
                            entries = currentVault?.list().orEmpty()
                            selected = null
                            page = detailReturnPage
                            notice = "Запись удалена."
                        }.onFailure { notice = it.message ?: "Не удалось удалить запись" }
                    },
                    onCopy = { value ->
                        val clipboardLabel = "KeyNode:${UUID.randomUUID()}"
                        val clip = ClipData.newPlainText(clipboardLabel, value)
                        clip.description.extras = PersistableBundle().apply {
                            val sensitiveExtra = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                ClipDescription.EXTRA_IS_SENSITIVE
                            } else "android.content.extra.IS_SENSITIVE"
                            putBoolean(sensitiveExtra, true)
                        }
                        clipboard.setPrimaryClip(clip)
                        copiedSecret = value
                        copiedClipboardLabel = clipboardLabel
                        clipboardRevision += 1
                        notice = "Скопировано в буфер обмена. KeyNode очистит его через 30 секунд, если значение не будет заменено."
                    }
                )
                else -> VaultContent(
                    entries = entries.filter { it.type != EntryType.AUTHENTICATOR },
                    folders = folders,
                    collections = collections,
                    selectedFolderId = selectedFolderId,
                    selectedCollectionId = selectedCollectionId,
                    onFolderFilter = { selectedFolderId = it; selectedCollectionId = null },
                    onCollectionFilter = { selectedCollectionId = it; selectedFolderId = null },
                    entryTypeFilter = entryTypeFilter,
                    onEntryTypeFilter = { entryTypeFilter = it },
                    iconRevision = faviconRevision,
                    search = search,
                    onSearch = { search = it },
                    onSettings = { page = Page.SETTINGS },
                    onManageGroups = { page = Page.GROUPS },
                    onAuthenticator = { page = Page.AUTHENTICATOR },
                    onLock = ::lockVault,
                    onAdd = { editing = null; entryGroupPreset = null; editorInitialType = EntryType.LOGIN; editorReturnPage = Page.VAULT; page = Page.EDITOR },
                    onOpen = { selected = it; detailReturnPage = Page.VAULT; page = Page.DETAIL },
                    onDeleteMany = { ids ->
                        runCatching {
                            currentVault?.deleteEntries(ids) ?: error("Хранилище не открыто")
                            entries = currentVault?.list().orEmpty()
                            notice = "Удалено записей: ${ids.size}."
                        }.onFailure { notice = it.message ?: "Не удалось удалить выбранные записи." }
                    },
                    onSecurityCheck = { page = Page.SECURITY }
                )
            }
            }

            if (showExportDialog) {
                AlertDialog(
                    onDismissRequest = { if (!backupBusy) showExportDialog = false },
                    title = { Text("Экспорт данных", fontWeight = FontWeight.SemiBold) },
                    text = {
                        Column(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                "Выберите формат резервной копии. Рекомендуется зашифрованный .kbx — он сохраняет записи, папки, коллекции, Passkeys и вложения.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = exportPassword,
                                onValueChange = { exportPassword = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Пароль для .kbx *") },
                                singleLine = true,
                                interactionSource = exportPasswordInteraction,
                                isError = exportPasswordFocused && !exportPasswordValid,
                                supportingText = if (exportPasswordFocused) ({
                                    Text(
                                        if (exportPasswordValid) "✓ Пароль допустим" else "Введите не менее 10 символов",
                                        color = if (exportPasswordValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                    )
                                }) else null,
                                visualTransformation = PasswordVisualTransformation(),
                                enabled = !backupBusy
                            )
                            Text(
                                "XLSX, CSV и ZIP не шифруются. CSV и ZIP содержат пароли и все секреты 2FA; ZIP включает passwords.csv. Эти форматы не содержат Passkeys и вложения. Для полной резервной копии используйте .kbx.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (backupBusy) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text(backupStage.ifBlank { "Создание копии…" }, style = MaterialTheme.typography.bodySmall)
                            }
                            Spacer(Modifier.height(2.dp))
                            Button(
                                enabled = !backupBusy && exportPasswordValid,
                                onClick = {
                                    showExportDialog = false
                                    runCatching { launchEncryptedExportPicker() }
                                        .onFailure {
                                            Log.e(BACKUP_LOG_TAG, "Cannot launch encrypted export picker", it)
                                            notice = "Не удалось открыть окно сохранения: ${it.message}"
                                        }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                                shape = RoundedCornerShape(15.dp)
                            ) { Text("Экспортировать .kbx") }
                            OutlinedButton(
                                enabled = !backupBusy,
                                onClick = {
                                    showExportDialog = false
                                    runCatching { launchPlainExportPicker() }
                                        .onFailure {
                                            Log.e(BACKUP_LOG_TAG, "Cannot launch XLSX export picker", it)
                                            notice = "Не удалось открыть окно сохранения: ${it.message}"
                                        }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                                shape = RoundedCornerShape(15.dp)
                            ) { Text("Экспортировать Excel") }
                            OutlinedButton(
                                enabled = !backupBusy,
                                onClick = {
                                    showExportDialog = false
                                    runCatching { launchCsvExportPicker() }
                                        .onFailure {
                                            Log.e(BACKUP_LOG_TAG, "Cannot launch CSV export picker", it)
                                            notice = "Не удалось открыть окно сохранения CSV: ${it.message}"
                                        }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                                shape = RoundedCornerShape(15.dp)
                            ) { Text("Экспортировать CSV") }
                            OutlinedButton(
                                enabled = !backupBusy,
                                onClick = {
                                    showExportDialog = false
                                    runCatching { launchZipExportPicker() }
                                        .onFailure {
                                            Log.e(BACKUP_LOG_TAG, "Cannot launch ZIP export picker", it)
                                            notice = "Не удалось открыть окно сохранения ZIP: ${it.message}"
                                        }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                                shape = RoundedCornerShape(15.dp)
                            ) { Text("Экспортировать ZIP") }
                            TextButton(
                                enabled = !backupBusy,
                                onClick = { showExportDialog = false },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            ) { Text(LocalizedText(LocalizedText("Отмена"))) }
                        }
                    },
                    confirmButton = {},
                    dismissButton = {}
                )
            }
            if (showWipeDialog) {
                AlertDialog(
                    onDismissRequest = { showWipeDialog = false },
                    title = { Text("Удалить все данные?", fontWeight = FontWeight.SemiBold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Будут безвозвратно удалены: база паролей, вложения, Passkeys, ключи профиля и настройки текущего аккаунта на этом устройстве.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                "Если у вас нет резервной копии .kbx или .xlsx, восстановить данные будет невозможно.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showWipeDialog = false
                                runCatching {
                                    val p = profile
                                    val normalized = ProfileAuth.normalizeProfile(p)
                                    currentVault?.closeAndClear()
                                    currentVault = null
                                    VaultSession.clear()
                                    val token = Vault.profileToken(normalized)
                                    context.deleteDatabase("vault_${token}.db")
                                    context.getDatabasePath("vault_${token}.db")?.let { db ->
                                        runCatching { db.delete() }
                                        runCatching { File(db.path + "-journal").delete() }
                                        runCatching { File(db.path + "-wal").delete() }
                                        runCatching { File(db.path + "-shm").delete() }
                                    }
                                    runCatching {
                                        File(context.filesDir, "keynode/attachments/$token").deleteRecursively()
                                    }
                                    ProfileKeyProtection.wipeProfile(context, normalized)
                                    runCatching { PendingAutofillSaveStore.removeProfile(context, normalized) }
                                    val editor = prefs.edit()
                                    val remaining = (prefs.getStringSet("profiles", emptySet()) ?: emptySet())
                                        .filter { ProfileAuth.normalizeProfile(it) != normalized }
                                        .toSet()
                                    editor.putStringSet("profiles", remaining)
                                    val last = prefs.getString("last_profile", null)
                                    if (last != null && ProfileAuth.normalizeProfile(last) == normalized) {
                                        editor.remove("last_profile")
                                    }
                                    editor.apply()
                                    profiles = remaining
                                    entries = emptyList()
                                    folders = emptyList()
                                    collections = emptyList()
                                    passkeys = emptyList()
                                    selected = null
                                    unlocked = false
                                    profile = remaining.firstOrNull().orEmpty()
                                    account = profile
                                    pin = ""
                                    repeatPin = ""
                                    recoveryCode = ""
                                    recoveryNewPin = ""
                                    recoveryRepeatPin = ""
                                    biometricAttempted = false
                                    biometricConfigured = false
                                    biometricEnabled = false
                                    authScreen = if (remaining.isEmpty()) AuthScreen.REGISTER else AuthScreen.LOGIN
                                    page = Page.VAULT
                                    notice = "Все данные профиля удалены с устройства."
                                }.onFailure { notice = it.message ?: "Не удалось удалить данные" }
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) { Text("Удалить безвозвратно") }
                    },
                    dismissButton = { TextButton(onClick = { showWipeDialog = false }) { Text(LocalizedText(LocalizedText("Отмена"))) } }
                )
            }
            if (credentialChange.isNotBlank()) {
                val currentCredentialInteraction = remember(credentialChange) { MutableInteractionSource() }
                val newCredentialInteraction = remember(credentialChange) { MutableInteractionSource() }
                val repeatCredentialInteraction = remember(credentialChange) { MutableInteractionSource() }
                val currentCredentialFocused by currentCredentialInteraction.collectIsFocusedAsState()
                val newCredentialFocused by newCredentialInteraction.collectIsFocusedAsState()
                val repeatCredentialFocused by repeatCredentialInteraction.collectIsFocusedAsState()
                val currentCredentialValid = if (credentialChange == "pin") {
                    currentCredential.length in 4..8 && currentCredential.all(Char::isDigit)
                } else currentCredential.trim().length >= 8
                val newCredentialValid = if (credentialChange == "pin") newCredential.length in 6..8 && newCredential.all(Char::isDigit) else newCredential.trim().length >= 8
                val repeatCredentialValid = repeatCredential.isNotBlank() && repeatCredential == newCredential &&
                    (credentialChange != "pin" || repeatCredential.length in 6..8 && repeatCredential.all(Char::isDigit))
                AlertDialog(
                    onDismissRequest = { if (!authBusy) credentialChange = "" },
                    title = { Text(if (credentialChange == "pin") "Сменить PIN" else "Сменить секретный код") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            OutlinedTextField(
                                currentCredential,
                                { currentCredential = if (credentialChange == "pin") it.filter(Char::isDigit).take(8) else it },
                                Modifier.fillMaxWidth(),
                                label = { Text(if (credentialChange == "pin") "Текущий PIN профиля *" else "Текущий секретный код *") },
                                singleLine = true,
                                enabled = !authBusy,
                                interactionSource = currentCredentialInteraction,
                                isError = currentCredentialFocused && !currentCredentialValid,
                                supportingText = if (currentCredentialFocused) ({
                                    Text(
                                        if (currentCredentialValid) "✓ Значение допустимо"
                                        else if (credentialChange == "pin") "Введите текущий PIN-код" else "Введите текущий секретный код: не менее 8 символов",
                                        color = if (currentCredentialValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                    )
                                }) else null,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = if (credentialChange == "pin") KeyboardOptions(keyboardType = KeyboardType.NumberPassword) else KeyboardOptions.Default
                            )
                            OutlinedTextField(
                                newCredential,
                                { newCredential = if (credentialChange == "pin") it.filter(Char::isDigit).take(8) else it },
                                Modifier.fillMaxWidth(),
                                label = { Text(if (credentialChange == "pin") "Новый PIN *" else "Новый секретный код *") },
                                singleLine = true,
                                enabled = !authBusy,
                                interactionSource = newCredentialInteraction,
                                isError = newCredentialFocused && !newCredentialValid,
                                supportingText = if (newCredentialFocused) ({
                                    Text(
                                        if (newCredentialValid) "✓ Значение допустимо" else if (credentialChange == "pin") "Введите 6–8 цифр; рекомендуется 8" else "Минимум 8 символов",
                                        color = if (newCredentialValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                    )
                                }) else null,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = if (credentialChange == "pin") KeyboardOptions(keyboardType = KeyboardType.NumberPassword) else KeyboardOptions.Default
                            )
                            OutlinedTextField(
                                repeatCredential,
                                { repeatCredential = if (credentialChange == "pin") it.filter(Char::isDigit).take(8) else it },
                                Modifier.fillMaxWidth(),
                                label = { Text("Повторите новое значение *") },
                                singleLine = true,
                                enabled = !authBusy,
                                interactionSource = repeatCredentialInteraction,
                                isError = repeatCredentialFocused && !repeatCredentialValid,
                                supportingText = if (repeatCredentialFocused) ({
                                    Text(
                                        if (repeatCredentialValid) "✓ Значения совпадают" else if (repeatCredential.isBlank()) "Обязательное поле" else "Значения не совпадают",
                                        color = if (repeatCredentialValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                    )
                                }) else null,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = if (credentialChange == "pin") KeyboardOptions(keyboardType = KeyboardType.NumberPassword) else KeyboardOptions.Default
                            )
                            if (authBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = !authBusy, onClick = {
                            val requestedType = credentialChange
                            val enteredCurrent = currentCredential
                            val enteredNew = newCredential
                            val enteredRepeat = repeatCredential
                            when {
                                requestedType == "pin" && (enteredCurrent.length !in 4..8 || enteredCurrent.any { !it.isDigit() }) -> notice = "Введите текущий PIN-код"
                                requestedType == "recovery" && enteredCurrent.trim().length < 8 -> notice = "Введите текущий секретный код: не менее 8 символов"
                                enteredNew.isBlank() -> notice = "Новое значение обязательно"
                                enteredRepeat.isBlank() -> notice = "Повторите новое значение"
                                enteredNew != enteredRepeat -> notice = "Новые значения не совпадают"
                                requestedType == "pin" && (enteredNew.length !in 6..8 || enteredNew.any { !it.isDigit() }) -> notice = "PIN должен содержать 6–8 цифр"
                                requestedType == "recovery" && enteredNew.length < 8 -> notice = "Секретный код должен содержать не менее 8 символов"
                                else -> {
                                    val dataKey = runCatching { currentVault?.copyDataKeyForRewrap() }.getOrNull()
                                    if (dataKey == null) {
                                        notice = "Хранилище закрыто. Снова войдите в профиль."
                                    } else {
                                        authBusy = true
                                        coroutineScope.launch {
                                            try {
                                                val currentValid = withContext(Dispatchers.IO) {
                                                    if (requestedType == "pin") {
                                                        ProfileKeyProtection.matchesPinCredential(context, profile, enteredCurrent)
                                                    } else {
                                                        ProfileKeyProtection.matchesRecoveryCredential(context, profile, enteredCurrent)
                                                    }
                                                }
                                                if (!currentValid) {
                                                    notice = if (requestedType == "pin") "Текущий PIN неверен" else "Текущий секретный код неверен"
                                                    return@launch
                                                }
                                                withContext(Dispatchers.IO) {
                                                    if (requestedType == "pin") {
                                                        ProfileKeyProtection.updatePinCredential(context, profile, dataKey, enteredNew)
                                                    } else {
                                                        ProfileKeyProtection.updateRecoveryCredential(context, profile, dataKey, enteredNew)
                                                    }
                                                }
                                                notice = if (requestedType == "pin") {
                                                    "PIN-код изменён. Новый PIN связан с ключом хранилища."
                                                } else {
                                                    "Секретный код изменён. Ключ восстановления обновлён."
                                                }
                                                credentialChange = ""
                                                currentCredential = ""
                                                newCredential = ""
                                                repeatCredential = ""
                                            } catch (t: Throwable) {
                                                notice = t.message ?: "Не удалось обновить данные доступа"
                                            } finally {
                                                dataKey.fill(0)
                                                authBusy = false
                                            }
                                        }
                                    }
                                }
                            }
                        }) { Text(if (authBusy) "Обработка…" else "Сохранить") }
                    },
                    dismissButton = { TextButton(enabled = !authBusy, onClick = { credentialChange = "" }) { Text(LocalizedText(LocalizedText("Отмена"))) } }
                )
            }
            if (showImportPasswordDialog) {
                AlertDialog(
                    onDismissRequest = {
                        if (!backupBusy) {
                            showImportPasswordDialog = false
                            importPassword = ""
                            pendingEncryptedImport?.fill(0)
                            pendingEncryptedImport = null
                        }
                    },
                    title = { Text("Импорт резервной копии", fontWeight = FontWeight.SemiBold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Введите пароль, которым была защищена копия .kbx. Текущие данные профиля будут заменены содержимым успешно проверенной копии.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                importPassword,
                                { importPassword = it },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !backupBusy,
                                label = { Text("Пароль .kbx *") },
                                singleLine = true,
                                interactionSource = importPasswordInteraction,
                                isError = importPasswordFocused && !importPasswordValid,
                                supportingText = if (importPasswordFocused) ({
                                    Text(if (importPasswordValid) "✓ Длина пароля допустима" else "Введите не менее 10 символов",
                                        color = if (importPasswordValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                                }) else null,
                                visualTransformation = PasswordVisualTransformation()
                            )
                            if (backupBusy) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text(backupStage.ifBlank { "Обработка резервной копии…" }, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = !backupBusy, onClick = {
                            val encrypted = pendingEncryptedImport?.clone() ?: run { notice = "Файл не выбран"; return@TextButton }
                            val passphrase = importPassword.toCharArray()
                            backupBusy = true
                            backupStage = "Проверка пароля и расшифрование"
                            coroutineScope.launch {
                                try {
                                    val importNotice = withContext(Dispatchers.IO) {
                                        Log.i(BACKUP_LOG_TAG, "KBX decryption started")
                                        val payload = try { EncryptedBackup.decryptBackup(encrypted, passphrase) }
                                        finally { passphrase.fill('\u0000') }
                                        val vault = currentVault ?: error("Хранилище не открыто")
                                        try {
                                            when (EncryptedBackup.versionOf(encrypted)) {
                                                1 -> {
                                                    val imported = ExcelWorkbook.read(ByteArrayInputStream(payload))
                                                    val (added, duplicates) = vault.appendImported(imported)
                                                    "Импортировано записей из старой копии .kbx: добавлено $added, точных дубликатов пропущено $duplicates. Текущее хранилище сохранено."
                                                }
                                                2 -> {
                                                    val snapshot = VaultBackupArchive.read(payload)
                                                    try {
                                                        vault.replaceFromBackup(snapshot)
                                                        "Полностью восстановлены записи, папки, коллекции, Passkeys и вложения."
                                                    } finally { snapshot.clearSensitive() }
                                                }
                                                else -> error("Неподдерживаемая версия .kbx")
                                            }
                                        } finally { payload.fill(0) }
                                    }
                                    val vault = currentVault ?: error("Хранилище закрыто")
                                    val refreshed = withContext(Dispatchers.IO) {
                                        VaultViewData(vault.list(), vault.listGroups(GroupKind.FOLDER), vault.listGroups(GroupKind.COLLECTION), vault.listPasskeySummaries())
                                    }
                                    entries = refreshed.entries
                                    folders = refreshed.folders
                                    collections = refreshed.collections
                                    passkeys = refreshed.passkeys
                                    breachResults = emptyMap()
                                    attachmentRevision++
                                    Log.i(BACKUP_LOG_TAG, "KBX import completed")
                                    notice = importNotice
                                    showImportPasswordDialog = false
                                    importPassword = ""
                                    pendingEncryptedImport?.fill(0)
                                    pendingEncryptedImport = null
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (t: Throwable) {
                                    Log.e(BACKUP_LOG_TAG, "KBX import failed", t)
                                    notice = "Не удалось импортировать .kbx: ${t.message ?: t::class.java.simpleName}. Подробности записаны в журнал KeyNode."
                                } finally {
                                    encrypted.fill(0)
                                    passphrase.fill('\u0000')
                                    backupBusy = false
                                    backupStage = ""
                                }
                            }
                        }) { Text(if (backupBusy) "Обработка…" else "Расшифровать и импортировать") }
                    },
                    dismissButton = { TextButton(enabled = !backupBusy, onClick = { showImportPasswordDialog = false; importPassword = ""; pendingEncryptedImport?.fill(0); pendingEncryptedImport = null }) { Text(LocalizedText(LocalizedText("Отмена"))) } }
                )
            }
            if (notice.isNotBlank()) {
                AlertDialog(
                    onDismissRequest = { notice = "" },
                    title = { Text("KeyNode") },
                    text = {
                        Box(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                            Text(notice, style = MaterialTheme.typography.bodyMedium)
                        }
                    },
                    confirmButton = { TextButton(onClick = { notice = "" }) { Text("Понятно") } }
                )
            }
        }
    }
    }
}

@Composable
private fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current
) {
    Material3Text(
        text = AppLanguage.translate(text, LocalKeyNodeLanguage.current),
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout,
        style = style
    )
}

@Composable
private fun AuthContent(
    screen: AuthScreen, language: KeyNodeLanguage, onLanguageChange: (KeyNodeLanguage) -> Unit,
    account: String, onAccount: (String) -> Unit,
    pin: String, onPin: (String) -> Unit, repeatPin: String, onRepeatPin: (String) -> Unit,
    recovery: String, onRecovery: (String) -> Unit, newPin: String, onNewPin: (String) -> Unit,
    repeatNewPin: String, onRepeatNewPin: (String) -> Unit,
    pinVisible: Boolean, onPinVisible: () -> Unit, repeatVisible: Boolean, onRepeatVisible: () -> Unit,
    recoveryVisible: Boolean, onRecoveryVisible: () -> Unit,
    error: String, lockedUntil: Long, clockNow: Long, hasProfiles: Boolean, biometricAvailable: Boolean, busy: Boolean,
    onRegister: () -> Unit, onLogin: () -> Unit, onVerifyRecovery: () -> Unit, onResetPin: () -> Unit, 
    onBiometric: () -> Unit, onShowRegister: () -> Unit, onShowLogin: () -> Unit,
    showRecoveryInput: Boolean, onShowRecovery: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var showLanguageDialog by remember { mutableStateOf(false) }
    val accountInteraction = remember { MutableInteractionSource() }
    val accountFocused by accountInteraction.collectIsFocusedAsState()
    val accountValid = account.trim().length >= 3
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp)
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .size(124.dp)
                .clip(RoundedCornerShape(34.dp))
                .background(scheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painterResource(com.keynode.app.R.drawable.keynode_icon_foreground),
                contentDescription = LocalizedText("Логотип KeyNode"),
                modifier = Modifier.size(104.dp)
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "KEYNODE",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Black,
            letterSpacing = 3.sp,
            color = scheme.onBackground
        )
        Text(
            "Ваши данные. Под вашим контролем.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant
        )
        Spacer(Modifier.height(32.dp))
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerHigh),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    when (screen) {
                        AuthScreen.REGISTER -> "Создать хранилище"
                        AuthScreen.RECOVERY -> "Восстановление доступа"
                        AuthScreen.RESET_PIN -> "Новый PIN-код"
                        AuthScreen.LOGIN -> "Добро пожаловать"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurface
                )
                if (screen != AuthScreen.RESET_PIN) {
                    OutlinedTextField(
                        value = account,
                        onValueChange = onAccount,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Логин профиля *") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        interactionSource = accountInteraction,
                        isError = accountFocused && !accountValid,
                        supportingText = if (accountFocused) ({
                            Text(
                                if (accountValid) "Логин допустим" else "Обязательное поле · не менее 3 символов",
                                color = if (accountValid) scheme.primary else scheme.error
                            )
                        }) else null
                    )
                }
                when (screen) {
                    AuthScreen.REGISTER -> {
                        SecureField(
                            "PIN-код", pin, onPin, pinVisible, onPinVisible, true,
                            validationHint = "Введите 6–8 цифр; рекомендуется 8",
                            isValidOverride = pin.length in 6..8 && pin.all(Char::isDigit)
                        )
                        SecureField(
                            "Повторите PIN-код", repeatPin, onRepeatPin, repeatVisible, onRepeatVisible, true,
                            validationHint = if (repeatPin.isBlank()) "Повторите PIN-код" else "PIN-коды должны совпадать",
                            isValidOverride = repeatPin.length in 6..8 && repeatPin.all(Char::isDigit) && repeatPin == pin
                        )
                        SecureField("Секретный код восстановления", recovery, onRecovery, recoveryVisible, onRecoveryVisible, false)
                        Button(onClick = onRegister, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp), enabled = !busy) { Text(if (busy) "Создание хранилища…" else "Создать защищённое хранилище") }
                        Text("Секретный код понадобится при блокировке. Не храните его рядом с PIN.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AuthScreen.LOGIN -> {
                        SecureField("PIN-код", pin, onPin, pinVisible, onPinVisible, true)
                        val remaining = (lockedUntil - clockNow).coerceAtLeast(0L)
                        if (remaining > 0) {
                            val minutes = (remaining / 60_000).toInt()
                            val seconds = (remaining / 1_000 % 60).toInt()
                            Text("Блокировка: %02d:%02d".format(minutes, seconds), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                        }
                        Button(onClick = onLogin, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp), enabled = remaining == 0L && !busy) { Text(if (busy) "Проверка PIN…" else "Войти по PIN") }
                        if (biometricAvailable && remaining == 0L) OutlinedButton(onClick = onBiometric, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(18.dp), enabled = !busy) {
                            Icon(Icons.Default.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Войти по биометрии")
                        }
                        TextButton(onClick = onShowRecovery, Modifier.align(Alignment.CenterHorizontally)) { Text("Секретный код / восстановление") }
                        if (hasProfiles) TextButton(onClick = onShowRegister, Modifier.align(Alignment.CenterHorizontally)) { Text("Создать ещё один профиль") }
                    }
                    AuthScreen.RECOVERY -> {
                        SecureField("Секретный код", recovery, onRecovery, recoveryVisible, onRecoveryVisible, false)
                        Button(onClick = onVerifyRecovery, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp), enabled = !busy) { Text(if (busy) "Проверка…" else "Проверить секретный код") }
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextButton(onClick = onShowLogin) { Text("Назад ко входу") } }
                    }
                    AuthScreen.RESET_PIN -> {
                        SecureField(
                            "Новый PIN", newPin, onNewPin, pinVisible, onPinVisible, true,
                            validationHint = "Введите 6–8 цифр; рекомендуется 8",
                            isValidOverride = newPin.length in 6..8 && newPin.all(Char::isDigit)
                        )
                        SecureField(
                            "Повторите новый PIN", repeatNewPin, onRepeatNewPin, repeatVisible, onRepeatVisible, true,
                            validationHint = if (repeatNewPin.isBlank()) "Повторите новый PIN" else "PIN-коды должны совпадать",
                            isValidOverride = repeatNewPin.length in 6..8 && repeatNewPin.all(Char::isDigit) && repeatNewPin == newPin
                        )
                        Button(onClick = onResetPin, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp), enabled = !busy) { Text(if (busy) "Обновление ключа…" else "Сохранить новый PIN и войти") }
                    }
                }
                if (error.isNotBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = scheme.errorContainer,
                        tonalElevation = 2.dp
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = scheme.onErrorContainer, modifier = Modifier.size(24.dp))
                            Text(
                                error,
                                color = scheme.onErrorContainer,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Spacer(Modifier.height(8.dp))
        Text(
            "Локальное хранилище · AES-256-GCM · Android Keystore",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
        )
        Spacer(Modifier.height(2.dp))
        TextButton(
            onClick = { showLanguageDialog = true },
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
        ) {
            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Сменить язык", fontWeight = FontWeight.SemiBold)
        }
    }
    if (showLanguageDialog) {
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            icon = {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(52.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Language, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            },
            title = {
                Text(
                    "Язык приложения",
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Выберите язык интерфейса KeyNode.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    listOf(
                        Triple(KeyNodeLanguage.RUSSIAN, "Русский", "Русский интерфейс"),
                        Triple(KeyNodeLanguage.ENGLISH, "English", "English interface")
                    ).forEach { (option, label, subtitle) ->
                        val selected = language == option
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onLanguageChange(option)
                                    showLanguageDialog = false
                                },
                            shape = RoundedCornerShape(18.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                else MaterialTheme.colorScheme.outlineVariant
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(label, fontWeight = FontWeight.SemiBold, color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                RadioButton(
                                    selected = selected,
                                    onClick = {
                                        onLanguageChange(option)
                                        showLanguageDialog = false
                                    }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguageDialog = false }) { Text("Готово") }
            }
        )
    }

}

@Composable
private fun SecureField(
    label: String, value: String, onValue: (String) -> Unit, visible: Boolean,
    toggle: () -> Unit, numeric: Boolean, validationHint: String? = null, isValidOverride: Boolean? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val requirement = validationHint ?: if (numeric) "Введите PIN-код" else "Введите не менее 8 символов"
    val valid = isValidOverride ?: if (numeric) value.length in 6..8 && value.all(Char::isDigit) else value.trim().length >= 8
    OutlinedTextField(
        value = value,
        onValueChange = { text -> onValue(if (numeric) text.filter(Char::isDigit).take(8) else text) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("$label *") },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        interactionSource = interaction,
        isError = focused && !valid,
        supportingText = if (focused) ({
            Text(
                if (valid) "✓ Значение допустимо" else requirement,
                color = if (valid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }) else null,
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.NumberPassword) else KeyboardOptions.Default,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = toggle) {
                Icon(
                    if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    if (visible) "Скрыть" else "Показать",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun VaultContent(
    entries: List<Entry>, folders: List<VaultGroup>, collections: List<VaultGroup>,
    selectedFolderId: String?, selectedCollectionId: String?,
    onFolderFilter: (String?) -> Unit, onCollectionFilter: (String?) -> Unit,
    entryTypeFilter: EntryType?, onEntryTypeFilter: (EntryType?) -> Unit,
    iconRevision: Int, search: String, onSearch: (String) -> Unit,
    onSettings: () -> Unit, onManageGroups: () -> Unit, onAuthenticator: () -> Unit, onLock: () -> Unit,
    onAdd: () -> Unit, onOpen: (Entry) -> Unit, onDeleteMany: (Set<Long>) -> Unit,
    onSecurityCheck: () -> Unit
) {
    var selectedEntryIds by remember { mutableStateOf(emptySet<Long>()) }
    var exitingEntryIds by remember { mutableStateOf(emptySet<Long>()) }
    var showBulkDeleteDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val loginCount = entries.count { it.type == EntryType.LOGIN }
    val noteCount = entries.count { it.type == EntryType.SECURE_NOTE }
    val auditCount = PasswordAuditor.audit(entries).findings.size
    val scheme = MaterialTheme.colorScheme
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (selectedEntryIds.isNotEmpty()) {
                        IconButton(onClick = { selectedEntryIds = emptySet() }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = LocalizedText("Отменить выделение"))
                        }
                    }
                },
                title = {
                    if (selectedEntryIds.isNotEmpty()) {
                        Text("Выбрано: ${selectedEntryIds.size}", fontWeight = FontWeight.SemiBold)
                    } else {
                        Column {
                            Text("KeyNode", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                            Text("Личное хранилище", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                        }
                    }
                },
                actions = {
                    if (selectedEntryIds.isNotEmpty()) {
                        IconButton(onClick = { showBulkDeleteDialog = true }) {
                            Icon(Icons.Default.Delete, contentDescription = LocalizedText("Удалить выбранные записи"), tint = scheme.error)
                        }
                    } else {
                        IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Настройки", tint = scheme.onSurfaceVariant) }
                        IconButton(onClick = onLock) { Icon(Icons.Default.Lock, "Заблокировать", tint = scheme.onSurfaceVariant) }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = scheme.surface,
                    titleContentColor = scheme.onSurface
                )
            )
        },
        floatingActionButton = {
            if (selectedEntryIds.isEmpty()) {
                FloatingActionButton(
                    onClick = onAdd,
                    shape = RoundedCornerShape(20.dp),
                    containerColor = scheme.primary,
                    contentColor = scheme.onPrimary
                ) { Icon(Icons.Default.Add, "Добавить запись") }
            }
        },
        containerColor = scheme.background
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = scheme.primaryContainer),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "Ваше хранилище",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = scheme.onPrimaryContainer
                        )
                        Text(
                            "Всё важное — в одном защищённом месте",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onPrimaryContainer.copy(alpha = 0.9f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            VaultStat(loginCount.toString(), "Паролей", Modifier.weight(1f))
                            VaultStat(noteCount.toString(), "Заметок", Modifier.weight(1f))
                            VaultStat(auditCount.toString(), "Советов", Modifier.weight(1f))
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onSecurityCheck,
                        modifier = Modifier.weight(1f).height(46.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(16.dp),
                        border = ButtonDefaults.outlinedButtonBorder.copy(width = 1.dp)
                    ) {
                        Icon(Icons.Default.Security, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Аудит", fontSize = 11.sp, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onManageGroups,
                        modifier = Modifier.weight(1f).height(46.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Default.Folder, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Папка", fontSize = 11.sp, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onAuthenticator,
                        modifier = Modifier.weight(1f).height(46.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Default.Lock, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("2FA", fontSize = 11.sp, maxLines = 1, softWrap = false)
                    }
                }
            }
            item {
                OutlinedTextField(
                    search,
                    onSearch,
                    Modifier.fillMaxWidth(),
                    placeholder = { Text("Поиск по названию, логину или адресу") },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = scheme.onSurfaceVariant) },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = scheme.primary,
                        unfocusedBorderColor = scheme.outlineVariant,
                        focusedContainerColor = scheme.surfaceContainerHigh,
                        unfocusedContainerColor = scheme.surfaceContainerHigh
                    )
                )
            }
            if (folders.isNotEmpty() || collections.isNotEmpty()) item {
                var groupMenuExpanded by remember { mutableStateOf(false) }
                val activeGroupLabel = when {
                    selectedFolderId != null -> folders.firstOrNull { it.id == selectedFolderId }?.name ?: "Папка"
                    selectedCollectionId != null -> collections.firstOrNull { it.id == selectedCollectionId }?.name ?: "Коллекция"
                    else -> "Все папки и коллекции"
                }
                ExposedDropdownMenuBox(
                    expanded = groupMenuExpanded,
                    onExpandedChange = { groupMenuExpanded = it }
                ) {
                    OutlinedTextField(
                        value = activeGroupLabel,
                        onValueChange = {},
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth().menuAnchor(),
                        label = { Text("Папка или коллекция") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = groupMenuExpanded) },
                        shape = RoundedCornerShape(16.dp)
                    )
                    ExposedDropdownMenu(expanded = groupMenuExpanded, onDismissRequest = { groupMenuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Все папки и коллекции") },
                            onClick = { onFolderFilter(null); onCollectionFilter(null); groupMenuExpanded = false }
                        )
                        if (folders.isNotEmpty()) {
                            DropdownMenuItem(enabled = false, text = { Text("ПАПКИ", style = MaterialTheme.typography.labelSmall) }, onClick = {})
                            folders.forEach { group ->
                                DropdownMenuItem(
                                    text = { Text(group.name, maxLines = 1) },
                                    onClick = { onFolderFilter(group.id); groupMenuExpanded = false },
                                    trailingIcon = if (selectedFolderId == group.id) {{ Icon(Icons.Default.Folder, null, tint = scheme.primary) }} else null
                                )
                            }
                        }
                        if (collections.isNotEmpty()) {
                            HorizontalDivider()
                            DropdownMenuItem(enabled = false, text = { Text("КОЛЛЕКЦИИ", style = MaterialTheme.typography.labelSmall) }, onClick = {})
                            collections.forEach { group ->
                                DropdownMenuItem(
                                    text = { Text(group.name, maxLines = 1) },
                                    onClick = { onCollectionFilter(group.id); groupMenuExpanded = false },
                                    trailingIcon = if (selectedCollectionId == group.id) {{ Icon(Icons.Default.CollectionsBookmark, null, tint = scheme.primary) }} else null
                                )
                            }
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = entryTypeFilter == null, onClick = { onEntryTypeFilter(null) }, label = { Text("Все") })
                    FilterChip(selected = entryTypeFilter == EntryType.LOGIN, onClick = { onEntryTypeFilter(EntryType.LOGIN) }, label = { Text("Пароли") })
                    FilterChip(selected = entryTypeFilter == EntryType.SECURE_NOTE, onClick = { onEntryTypeFilter(EntryType.SECURE_NOTE) }, label = { Text("Заметки") })
                }
            }
            val filtered = entries.filter { e ->
                (selectedFolderId == null || e.folderId == selectedFolderId) &&
                    (selectedCollectionId == null || e.collectionId == selectedCollectionId) &&
                    (entryTypeFilter == null || e.type == entryTypeFilter) &&
                    (search.isBlank() || e.title.contains(search, true) || e.username.contains(search, true) || e.site.contains(search, true) || e.note.contains(search, true) || e.folderName.contains(search, true) || e.collectionName.contains(search, true))
            }
            if(filtered.isEmpty()) item { Box(Modifier.fillMaxWidth().height(220.dp),contentAlignment=Alignment.Center) { Column(horizontalAlignment=Alignment.CenterHorizontally) { Text(if(search.isBlank())"Хранилище пусто" else "Ничего не найдено",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold); Text(if(search.isBlank())"Добавьте первый пароль или заметку" else "Попробуйте изменить запрос",color=MaterialTheme.colorScheme.onSurfaceVariant) } } }
            else items(filtered, key = { it.id }) { entry ->
                val isSelected = entry.id in selectedEntryIds
                val cardColor by animateColorAsState(
                    targetValue = if (isSelected) scheme.primaryContainer else scheme.surfaceContainerHigh,
                    animationSpec = tween(180),
                    label = "EntrySelectionColor"
                )
                AnimatedVisibility(
                    visible = entry.id !in exitingEntryIds,
                    enter = fadeIn(tween(160)),
                    exit = fadeOut(tween(190)) + shrinkVertically(tween(190))
                ) {
                    Card(
                        Modifier.fillMaxWidth().animateContentSize().combinedClickable(
                            onClick = {
                                if (selectedEntryIds.isNotEmpty()) {
                                    selectedEntryIds = if (isSelected) selectedEntryIds - entry.id else selectedEntryIds + entry.id
                                } else onOpen(entry)
                            },
                            onLongClick = { selectedEntryIds = selectedEntryIds + entry.id }
                        ),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = cardColor),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EntryIcon(entry, Modifier.size(48.dp), iconRevision)
                            Column(
                                Modifier.weight(1f).padding(start = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    entry.title,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    color = if (isSelected) scheme.onPrimaryContainer else scheme.onSurface
                                )
                                Text(
                                    if (entry.type == EntryType.SECURE_NOTE) "Защищённая заметка"
                                    else entry.username.ifBlank { "Без логина" },
                                    color = if (isSelected) scheme.onPrimaryContainer.copy(alpha = 0.78f) else scheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1
                                )
                                if (entry.type == EntryType.LOGIN && entry.site.isNotBlank()) {
                                    Text(
                                        entry.site,
                                        color = scheme.primary,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
                                    )
                                }
                                val labels = listOf(entry.folderName, entry.collectionName).filter { it.isNotBlank() }.joinToString(" · ")
                                if (labels.isNotBlank()) {
                                    Text(
                                        labels,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSelected) scheme.onPrimaryContainer.copy(alpha = 0.72f) else scheme.onSurfaceVariant.copy(alpha = 0.85f),
                                        maxLines = 1
                                    )
                                }
                            }
                            if (isSelected) {
                                Icon(Icons.Default.CheckCircle, contentDescription = LocalizedText("Выбрано"), tint = scheme.primary, modifier = Modifier.size(24.dp))
                            } else {
                                Icon(
                                    Icons.Default.ArrowBack,
                                    contentDescription = null,
                                    modifier = Modifier.rotate(180f).size(20.dp),
                                    tint = scheme.onSurfaceVariant.copy(alpha = 0.6f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBulkDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showBulkDeleteDialog = false },
            title = { Text("Удалить выбранные записи?") },
            text = {
                Text("Будет безвозвратно удалено записей: ${selectedEntryIds.size}. Вместе с ними будут удалены прикреплённые зашифрованные файлы.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ids = selectedEntryIds
                        showBulkDeleteDialog = false
                        exitingEntryIds = ids
                        scope.launch {
                            delay(210)
                            onDeleteMany(ids)
                            selectedEntryIds = selectedEntryIds - ids
                            exitingEntryIds = emptySet()
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(LocalizedText(LocalizedText("Удалить"))) }
            },
            dismissButton = { TextButton(onClick = { showBulkDeleteDialog = false }) { Text(LocalizedText(LocalizedText("Отмена"))) } }
        )
    }
}

@Composable
private fun VaultStat(value: String, label: String, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                value,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleLarge,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
            )
        }
    }
}

@Composable
private fun EntryIcon(entry: Entry, modifier: Modifier = Modifier, iconRevision: Int = 0) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, entry.site, entry.type, iconRevision) {
        value = if (entry.type == EntryType.LOGIN) FaviconStore.loadCachedOrPackage(context, entry.site) else null
    }
    Box(
        modifier = modifier.clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center
    ) {
        val iconBitmap = bitmap
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap.asImageBitmap(),
                contentDescription = LocalizedText("Иконка ${entry.title}"),
                modifier = Modifier.fillMaxSize().padding(5.dp)
            )
        } else {
            Text(
                entry.title.trim().take(1).uppercase().ifBlank { "?" },
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatorContent(
    entries: List<Entry>,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (Entry) -> Unit,
    onDelete: (Entry) -> Unit,
    onCopy: (String) -> Unit
) {
    var deleting by remember { mutableStateOf<Entry?>(null) }
    val sortedEntries = remember(entries) { entries.sortedBy { it.title.lowercase(Locale.ROOT) } }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = LocalizedText("Назад"))
                    }
                },
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(LocalizedText("Аутентификатор"), fontWeight = FontWeight.Bold)
                        Text(LocalizedText("Одноразовые коды"), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    IconButton(onClick = onAdd) {
                        Icon(Icons.Default.Add, contentDescription = LocalizedText(LocalizedText("Добавить код")), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAdd,
                shape = RoundedCornerShape(18.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) { Icon(Icons.Default.Add, contentDescription = LocalizedText(LocalizedText("Добавить код"))) }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(LocalizedText("Коды подтверждения"), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(
                            LocalizedText("Добавляйте аккаунты через QR-код настройки 2FA или секретный ключ. Коды обновляются автоматически."),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                        )
                        Text(LocalizedText("${entries.size} ${if (entries.size == 1) "аккаунт" else "аккаунтов"}"),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
            if (sortedEntries.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(42.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(LocalizedText("Пока нет кодов 2FA"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(LocalizedText("Нажмите +, чтобы добавить первый аккаунт"), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            } else {
                items(sortedEntries, key = { it.id }) { entry ->
                    AuthenticatorCodeCard(
                        entry = entry,
                        onCopy = onCopy,
                        onEdit = { onEdit(entry) },
                        onDelete = { deleting = entry }
                    )
                }
            }
        }
    }

    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(LocalizedText("Удалить код?")) },
            text = { Text(LocalizedText(LocalizedText("Запись «${entry.title}» будет удалена из защищённого хранилища."))) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    onDelete(entry)
                }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text(LocalizedText(LocalizedText("Удалить")))
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(LocalizedText(LocalizedText("Отмена"))) } }
        )
    }
}

@Composable
private fun AuthenticatorCodeCard(
    entry: Entry,
    onCopy: (String) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val provisioning = remember(entry.totpSecret) {
        runCatching { TotpGenerator.parse(entry.totpSecret) }.getOrNull()
    }
    val currentCode by produceState<TotpGenerator.Code?>(initialValue = null, key1 = entry.id, key2 = entry.totpSecret) {
        while (true) {
            value = runCatching { TotpGenerator.current(entry.totpSecret) }.getOrNull()
            delay(1_000)
        }
    }
    val period = provisioning?.period ?: 30
    val remaining = currentCode?.secondsRemaining ?: 0
    val progress = if (period > 0) (remaining.toFloat() / period).coerceIn(0f, 1f) else 0f
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val subtitle = listOf(
                        entry.username.ifBlank { provisioning?.account.orEmpty() },
                        entry.site.ifBlank { provisioning?.issuer.orEmpty() }
                    ).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = LocalizedText("Изменить"), tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = LocalizedText(LocalizedText("Удалить")), tint = MaterialTheme.colorScheme.error)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    currentCode?.value?.let { if (it.length == 6) "${it.take(3)} ${it.drop(3)}" else "${it.take(4)} ${it.drop(4)}" } ?: "------",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )
                IconButton(onClick = { currentCode?.value?.let(onCopy) }, enabled = currentCode != null) {
                    Icon(Icons.Default.ContentCopy, contentDescription = LocalizedText("Копировать одноразовый код"),
                        tint = MaterialTheme.colorScheme.primary)
                }
            }
            Box(
                Modifier.fillMaxWidth().height(5.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    Modifier.fillMaxWidth(progress).height(5.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
            Text(
                when {
                    currentCode == null -> LocalizedText("Проверьте секрет TOTP")
                    else -> LocalizedText("Новый код через ${currentCode!!.secondsRemaining} с")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryDetail(
    entry: Entry, iconRevision: Int, attachments: List<AttachmentInfo>,
    onAddAttachment: () -> Unit, onExportAttachment: (AttachmentInfo) -> Unit,
    onDeleteAttachment: (AttachmentInfo) -> Unit,
    onBack: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onCopy: (String) -> Unit
) {
    val context = LocalContext.current
    var showPassword by remember(entry.id) { mutableStateOf(false) }
    var showDeleteDialog by remember(entry.id) { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Данные записи", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = LocalizedText("Назад"))
                    }
                },
                actions = {
                    IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = LocalizedText("Редактировать")) }
                    IconButton(onClick = { showDeleteDialog = true }) { Icon(Icons.Default.Delete, contentDescription = LocalizedText(LocalizedText(LocalizedText("Удалить")))) }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        EntryIcon(entry, Modifier.size(58.dp), iconRevision)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(entry.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(
                                if (entry.type == EntryType.SECURE_NOTE) "Защищённая заметка" else "Учётная запись",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                            )
                        }
                    }
                }
            }

            if (entry.type == EntryType.SECURE_NOTE) {
                item { DetailField("Содержимое защищённой заметки", entry.note, onCopy) }
            } else {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Сайт или приложение", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    entry.site.ifBlank { "Не указано" },
                                    modifier = Modifier.weight(1f).clickable(
                                        enabled = !entry.site.startsWith("package:", true) &&
                                            siteTitleFromAddress(entry.site).isNotBlank()
                                    ) {
                                        val raw = entry.site.trim()
                                        val url = if (raw.contains("://")) raw else "https://$raw"
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (siteTitleFromAddress(entry.site).isNotBlank())
                                        MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                if (entry.site.isNotBlank()) {
                                    IconButton(onClick = { onCopy(entry.site) }) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = LocalizedText("Копировать адрес"))
                                    }
                                }
                            }
                            if (entry.site.startsWith("package:", true)) {
                                Text("Привязано к Android-приложению", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (siteTitleFromAddress(entry.site).isNotBlank()) {
                                Text("Нажмите на адрес, чтобы открыть сайт", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                item { DetailField("Логин", entry.username, onCopy) }
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Пароль", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (showPassword) entry.password else "••••••••••••",
                                    Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = LocalizedText(if (showPassword) "Скрыть пароль" else "Показать пароль"))
                                }
                                IconButton(onClick = { onCopy(entry.password) }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = LocalizedText("Копировать пароль"))
                                }
                            }
                        }
                    }
                }
            }

            if (entry.type == EntryType.LOGIN && entry.totpSecret.isNotBlank()) {
                item {
                    val currentTotp by produceState<TotpGenerator.Code?>(initialValue = null, key1 = entry.totpSecret) {
                        while (true) {
                            value = runCatching { TotpGenerator.current(entry.totpSecret) }.getOrNull()
                            delay(1_000)
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("Код двухфакторной аутентификации", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(currentTotp?.value ?: "------", Modifier.weight(1f),
                                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                IconButton(onClick = { currentTotp?.value?.let(onCopy) }, enabled = currentTotp != null) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = LocalizedText("Копировать код 2FA"))
                                }
                            }
                            Text(currentTotp?.let { "Новый код через ${it.secondsRemaining} с" }
                                ?: "Не удалось прочитать секрет TOTP",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (entry.note.isNotBlank()) item { DetailField("Заметка", entry.note, onCopy) }
            } else if (entry.type == EntryType.LOGIN && entry.note.isNotBlank()) {
                item { DetailField("Заметка", entry.note, onCopy) }
            }

            if (entry.folderName.isNotBlank() || entry.collectionName.isNotBlank()) {
                item {
                    DetailField(
                        "Организация",
                        listOf(entry.folderName, entry.collectionName).filter { it.isNotBlank() }.joinToString(" · "),
                        onCopy
                    )
                }
            }

            if (entry.type == EntryType.SECURE_NOTE) item {
                AttachmentFilesSection(
                    attachments = attachments,
                    onAddAttachment = onAddAttachment,
                    onExportAttachment = onExportAttachment,
                    onDeleteAttachment = onDeleteAttachment
                )
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Удалить запись?") },
            text = { Text("Запись «${entry.title}» будет безвозвратно удалена. Это действие нельзя отменить.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDelete()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(LocalizedText(LocalizedText("Удалить"))) }
            },
            dismissButton = { TextButton(onClick = { showDeleteDialog = false }) { Text(LocalizedText(LocalizedText("Отмена"))) } }
        )
    }
}

@Composable
private fun DetailField(label: String, value: String, onCopy: (String) -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    label,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    value.ifBlank { "—" },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (value.isNotBlank()) {
                IconButton(onClick = { onCopy(value) }) {
                    Icon(Icons.Default.ContentCopy, "Копировать", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupsContent(
    folders: List<VaultGroup>, collections: List<VaultGroup>,
    onSave: (GroupKind, String) -> Boolean,
    onDelete: (VaultGroup) -> Unit,
    onOpenGroup: (VaultGroup) -> Unit,
    onBack: () -> Unit
) {
    var selectedKind by remember { mutableStateOf(GroupKind.FOLDER) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var draftName by remember { mutableStateOf("") }
    val draftNameInteraction = remember { MutableInteractionSource() }
    val draftNameFocused by draftNameInteraction.collectIsFocusedAsState()
    var pendingDelete by remember { mutableStateOf<VaultGroup?>(null) }
    val activeGroups = if (selectedKind == GroupKind.FOLDER) folders else collections
    val kindTitle = if (selectedKind == GroupKind.FOLDER) "папку" else "коллекцию"
    val duplicateDraft = draftName.isNotBlank() && activeGroups.any { it.name.equals(draftName.trim(), ignoreCase = true) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Папки и коллекции", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = LocalizedText("Назад")) }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Порядок в хранилище", style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text("Папки распределяют записи, коллекции объединяют связанные данные.",
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f),
                            style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GroupCountTile(folders.size, "Папок", Modifier.weight(1f))
                            GroupCountTile(collections.size, "Коллекций", Modifier.weight(1f))
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedKind == GroupKind.FOLDER,
                        onClick = { selectedKind = GroupKind.FOLDER },
                        label = { Text("Папки · ${folders.size}") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = selectedKind == GroupKind.COLLECTION,
                        onClick = { selectedKind = GroupKind.COLLECTION },
                        label = { Text("Коллекции · ${collections.size}") },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            item {
                OutlinedButton(
                    onClick = { draftName = ""; showCreateDialog = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(15.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Создать $kindTitle")
                }
            }
            if (activeGroups.isEmpty()) {
                item {
                    GroupEmptyCard(
                        title = if (selectedKind == GroupKind.FOLDER) "Папок пока нет" else "Коллекций пока нет",
                        description = if (selectedKind == GroupKind.FOLDER)
                            "Создайте папку для личных, рабочих или финансовых записей."
                        else "Объединяйте записи из разных папок в одну коллекцию.",
                        icon = if (selectedKind == GroupKind.FOLDER) Icons.Default.Folder else Icons.Default.CollectionsBookmark
                    )
                }
            } else {
                item {
                    Text(
                        if (selectedKind == GroupKind.FOLDER) "Ваши папки" else "Ваши коллекции",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                items(activeGroups, key = { "${selectedKind.name}_${it.id}" }) { group ->
                    GroupItemCard(
                        group = group,
                        onClick = { onOpenGroup(group) },
                        onDelete = { pendingDelete = group }
                    )
                }
            }
            item {
                Text(
                    "Откройте папку или коллекцию, чтобы увидеть только связанные с ней записи. Из списка можно перейти к редактированию и удалению записей.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text(if (selectedKind == GroupKind.FOLDER) "Новая папка" else "Новая коллекция") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it.take(80) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Название *") },
                        singleLine = true,
                        interactionSource = draftNameInteraction,
                        isError = draftNameFocused && (draftName.isBlank() || duplicateDraft),
                        supportingText = if (draftNameFocused) ({
                            Text(
                                when {
                                    draftName.isBlank() -> "Обязательное поле · до 80 символов"
                                    duplicateDraft -> "Такая ${if (selectedKind == GroupKind.FOLDER) "папка" else "коллекция"} уже существует"
                                    else -> "✓ Название допустимо"
                                },
                                color = if (draftName.isBlank() || duplicateDraft) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                        }) else null
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = draftName.isNotBlank() && !duplicateDraft, onClick = {
                    if (onSave(selectedKind, draftName.trim())) showCreateDialog = false
                }) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showCreateDialog = false }) { Text(LocalizedText(LocalizedText("Отмена"))) } }
        )
    }

    pendingDelete?.let { group ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(if (group.kind == GroupKind.FOLDER) "Удалить папку?" else "Удалить коллекцию?") },
            text = { Text("«${group.name}» будет удалена. Записи останутся в хранилище, но потеряют эту привязку.") },
            confirmButton = {
                TextButton(onClick = { onDelete(group); pendingDelete = null },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(LocalizedText(LocalizedText("Удалить"))) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(LocalizedText(LocalizedText("Отмена"))) } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupEntriesContent(
    group: VaultGroup,
    entries: List<Entry>,
    onOpenEntry: (Entry) -> Unit,
    onAddEntry: () -> Unit,
    onBack: () -> Unit
) {
    val groupEntries = remember(group.id, group.kind, entries) {
        entries.filter { entry ->
            if (group.kind == GroupKind.FOLDER) entry.folderId == group.id else entry.collectionId == group.id
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(group.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(if (group.kind == GroupKind.FOLDER) "Папка" else "Коллекция",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, LocalizedText("Назад")) } }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddEntry, containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary) { Icon(Icons.Default.Add, "Добавить запись") }
        }
    ) { innerPadding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    "${groupEntries.size} ${if (group.kind == GroupKind.FOLDER) "записей в папке" else "записей в коллекции"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (groupEntries.isEmpty()) {
                item {
                    GroupEmptyCard(
                        title = "Здесь пока пусто",
                        description = "Добавьте запись и выберите эту ${if (group.kind == GroupKind.FOLDER) "папку" else "коллекцию"}.",
                        icon = if (group.kind == GroupKind.FOLDER) Icons.Default.Folder else Icons.Default.CollectionsBookmark
                    )
                }
            } else {
                items(groupEntries, key = { it.id }) { entry ->
                    Card(
                        modifier = Modifier.fillMaxWidth().animateContentSize().clickable { onOpenEntry(entry) },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            EntryIcon(entry, Modifier.size(42.dp))
                            Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(entry.title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(
                                    if (entry.type == EntryType.SECURE_NOTE) "Защищённая заметка" else entry.username.ifBlank { entry.site },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            Icon(Icons.Default.ArrowBack, contentDescription = LocalizedText("Открыть запись"),
                                modifier = Modifier.rotate(180f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item {
                Text("Нажмите на запись, чтобы посмотреть данные, изменить их или удалить.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun GroupCountTile(count: Int, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(count.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer)
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f))
    }
}

@Composable
private fun GroupCreateSection(
    title: String, description: String, value: String, onValueChange: (String) -> Unit,
    actionLabel: String, enabled: Boolean, onCreate: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Название") },
                singleLine = true,
                shape = RoundedCornerShape(15.dp)
            )
            Button(onClick = onCreate, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun GroupItemCard(group: VaultGroup, onClick: () -> Unit, onDelete: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().animateContentSize().clickable(onClick = onClick),
        shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (group.kind == GroupKind.FOLDER) Icons.Default.Folder else Icons.Default.CollectionsBookmark,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(group.name, Modifier.weight(1f).padding(horizontal = 12.dp),
                style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = LocalizedText("Удалить ${group.name}"), tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun GroupEmptyCard(title: String, description: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PasskeysContent(
    passkeys: List<PasskeySummary>,
    onDelete: (PasskeySummary) -> Unit,
    onEnable: () -> Unit,
    onBack: () -> Unit
) {
    var pendingDelete by remember { mutableStateOf<PasskeySummary?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Passkeys", fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, LocalizedText("Назад")) } }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Fingerprint, contentDescription = null,
                                modifier = Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Spacer(Modifier.width(10.dp))
                            Text("Вход без пароля", style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Text(
                            "Passkeys хранятся в зашифрованном профиле. Доступ к закрытому ключу требует сильной биометрии при каждом использовании. Сейчас поддерживаются проверенные нативные Android-приложения; браузерные вызовы отключены.",
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Button(onClick = onEnable, modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                contentColor = MaterialTheme.colorScheme.primaryContainer)) {
                            Text("Настроить системного поставщика")
                        }
                    }
                }
            }

            if (passkeys.isEmpty()) {
                item {
                    GroupEmptyCard(
                        title = "Passkeys ещё не созданы",
                        description = "Подключите KeyNode в настройках Android. После этого совместимое приложение сможет предложить сохранить ключ входа.",
                        icon = Icons.Default.Fingerprint
                    )
                }
            } else {
                item {
                    Text("Сохранённые ключи · ${passkeys.size}", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold)
                }
                items(passkeys, key = { it.id }) { item ->
                    Card(
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Fingerprint, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(item.rpId, fontWeight = FontWeight.SemiBold)
                                Text(item.userName.ifBlank { item.displayName }, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Создан ${java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.getDefault()).format(java.util.Date(item.createdAt))}",
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { pendingDelete = item }) {
                                Icon(Icons.Default.Delete, contentDescription = LocalizedText("Удалить Passkey"), tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить Passkey?") },
            text = { Text("Ключ для ${item.rpId} будет удалён из текущего профиля KeyNode. Чтобы полностью отключить вход этим ключом, удалите его также в настройках аккаунта самого сервиса.") },
            confirmButton = { TextButton(onClick = { onDelete(item); pendingDelete = null }) { Text(LocalizedText(LocalizedText("Удалить"))) } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(LocalizedText(LocalizedText("Отмена"))) } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SecurityCheckContent(
    entries: List<Entry>, breachResults: Map<Long, PwnedPasswords.Result>, breachCheckBusy: Boolean,
    onCheckBreaches: () -> Unit, onBack: () -> Unit
) {
    val report = remember(entries) { PasswordAuditor.audit(entries) }
    val breachEntries = remember(entries, breachResults) {
        entries.filter { breachResults.containsKey(it.id) }
    }
    val compromisedEntries = remember(breachEntries, breachResults) {
        breachEntries.filter { breachResults[it.id]?.compromised == true }
    }
    var showAllBreaches by remember(entries) { mutableStateOf(false) }
    var showAllFindings by remember(entries) { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Аудит безопасности", fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, LocalizedText("Назад")) } }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Security, contentDescription = null,
                                modifier = Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Состояние паролей", style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                Text("Локальная проверка на этом устройстве",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AuditStatTile(report.totalEntries.toString(), "Проверено", Modifier.weight(1f))
                            AuditStatTile(report.weakCount.toString(), "Слабые", Modifier.weight(1f))
                            AuditStatTile(report.reusedCount.toString(), "Повторы", Modifier.weight(1f))
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Известные утечки", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (breachResults.isNotEmpty()) {
                                val exposed = breachResults.values.count { it.compromised }
                                Text("${breachResults.size} проверено · $exposed совпадений",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (exposed > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            }
                        }
                        Text(
                            "Проверка Have I Been Pwned отправляет только первые 5 символов SHA-1-хеша. Пароль и полный хеш остаются на устройстве. Запуск — вручную.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                        )
                        Button(
                            onClick = onCheckBreaches,
                            enabled = !breachCheckBusy && entries.any { it.type == EntryType.LOGIN && it.password.isNotEmpty() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (breachCheckBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Default.Security, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (breachCheckBusy) "Проверяем…" else "Проверить утечки")
                        }
                        if (breachResults.isEmpty()) {
                            Text(
                                "Проверка ещё не запускалась. Результаты появятся здесь после проверки.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else if (compromisedEntries.isEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text("Совпадений не найдено среди ${breachEntries.size} проверенных записей.",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        } else {
                            HorizontalDivider()
                            Text("Найденные совпадения · ${compromisedEntries.size}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.error)
                            val visibleBreaches = if (showAllBreaches) compromisedEntries else compromisedEntries.take(5)
                            visibleBreaches.forEachIndexed { index, entry ->
                                val result = breachResults[entry.id] ?: return@forEachIndexed
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Warning, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                    Text(entry.title, Modifier.weight(1f).padding(horizontal = 9.dp),
                                        maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                                    Text("${result.prevalence} раз", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error)
                                }
                                if (index != visibleBreaches.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                }
                            }
                            if (compromisedEntries.size > 5) {
                                TextButton(onClick = { showAllBreaches = !showAllBreaches },
                                    modifier = Modifier.fillMaxWidth()) {
                                    Text(if (showAllBreaches) "Свернуть список" else "Показать все совпадения (${compromisedEntries.size})")
                                }
                            }
                            val cleanCount = breachEntries.size - compromisedEntries.size
                            if (cleanCount > 0) {
                                Text("Не найдено совпадений: $cleanCount записей",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Что стоит улучшить", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            if (report.findings.isEmpty()) "Проблем не найдено" else "${report.findings.size} записей требуют внимания",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (report.findings.isNotEmpty()) {
                        Text(report.findings.size.toString(), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (report.findings.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                            Column(Modifier.weight(1f).padding(start = 11.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(if (report.totalEntries == 0) "Пока нечего проверять" else "Локальных проблем нет",
                                    fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (report.totalEntries == 0) "Добавьте пароль для запуска аудита."
                                    else "Пароли проходят текущие локальные проверки.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            } else {
                val visibleFindings = if (showAllFindings) report.findings else report.findings.take(5)
                items(visibleFindings, key = { it.entryId }) { finding ->
                    val reasons = finding.reasons.map { reason ->
                        when (reason) {
                            PasswordFindingReason.SHORT -> "Короче 12 символов"
                            PasswordFindingReason.LOW_DIVERSITY -> "Мало разнообразных символов"
                            PasswordFindingReason.COMMON_PATTERN -> "Распространённый шаблон"
                            PasswordFindingReason.REUSED -> "Повторно используется"
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null,
                            tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(finding.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                                maxLines = 1)
                            Text(reasons.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                        Text(reasons.size.toString(), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    }
                }
                if (report.findings.size > 5) {
                    item {
                        TextButton(onClick = { showAllFindings = !showAllFindings }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (showAllFindings) "Свернуть список" else "Показать все проблемы (${report.findings.size})")
                        }
                    }
                }
            }

            item {
                Text(
                    "Локальный аудит не отправляет пароли в сеть. Онлайн-проверка утечек запускается только по вашему запросу.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AuditStatTile(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f))
            .padding(vertical = 10.dp, horizontal = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer)
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.90f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsContent(
    language: KeyNodeLanguage, onLanguageChange: (KeyNodeLanguage) -> Unit, onPrivacyPolicy: () -> Unit,
    dark: Boolean, onDark: (Boolean) -> Unit, autoLock: Int, onAutoLock: (Int) -> Unit,
    biometric: Boolean, biometricAvailable: Boolean, onBiometric: (Boolean) -> Unit,
    onExport: () -> Unit, onImport: () -> Unit, onAutofillSettings: () -> Unit,
    onManagePasskeys: () -> Unit, onEnablePasskeys: () -> Unit,
    onBack: () -> Unit, onLock: () -> Unit, onWipe: () -> Unit,
    onChangePin: () -> Unit, onChangeRecovery: () -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Настройки", fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, LocalizedText("Назад")) } }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                SettingsCard("Приложение", "Язык интерфейса, тема оформления и автоматическая блокировка.") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Язык")
                            Text(
                                if (language == KeyNodeLanguage.RUSSIAN) "Русский" else "English",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = {
                                onLanguageChange(
                                    if (language == KeyNodeLanguage.RUSSIAN) KeyNodeLanguage.ENGLISH else KeyNodeLanguage.RUSSIAN
                                )
                            }
                        ) {
                            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (language == KeyNodeLanguage.RUSSIAN) "Переключить на английский" else "Переключить на русский")
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                    SettingSwitch("Тёмная тема", dark, onDark)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Автоблокировка", fontWeight = FontWeight.Medium)
                        Text(
                            "Через какое время бездействия автоматически блокировать хранилище?",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val options = listOf(1, 5, 10, 15, 30, 0)
                        fun labelFor(value: Int) = if (value == 0) "При каждом сворачивании" else "Через $value мин."
                        var expanded by remember { mutableStateOf(false) }
                        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                            OutlinedTextField(
                                value = labelFor(autoLock),
                                onValueChange = {},
                                readOnly = true,
                                modifier = Modifier.fillMaxWidth().menuAnchor(),
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                                colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors()
                            )
                            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                options.forEach { value ->
                                    DropdownMenuItem(
                                        text = { Text(labelFor(value)) },
                                        onClick = {
                                            onAutoLock(value)
                                            expanded = false
                                        },
                                        trailingIcon = if (autoLock == value) {
                                            { Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                                        } else null
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                SettingsCard("Защита", "Способы подтверждения доступа к зашифрованному хранилищу.") {
                    SettingSwitch(
                        "Разблокировка по биометрии", biometric, onBiometric,
                        enabled = biometricAvailable || biometric
                    )
                    StatusLine(
                        title = "Биометрия устройства",
                        value = if (biometricAvailable) "Сильная биометрия доступна" else "Не настроена на устройстве",
                        positive = biometricAvailable
                    )
                    Text(
                        "PIN остаётся основным способом восстановления доступа. Биометрический ключ хранится в Android Keystore и требует подтверждения при каждом использовании. После изменения отпечатков или сброса биометрии может потребоваться повторная настройка.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedButton(onClick = onChangePin, modifier = Modifier.fillMaxWidth()) {
                        Text("Изменить PIN-код")
                    }
                    OutlinedButton(onClick = onChangeRecovery, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "Изменить секретный код восстановления",
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            item {
                SettingsCard("Резервная копия", "Сохраняйте копию данных отдельно от телефона.") {
                    Text(
                        "Зашифрованный файл KeyNode (.kbx) включает записи, папки, коллекции, Passkeys и вложения. Экспорт XLSX создаёт незашифрованную таблицу — используйте её только при необходимости.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Импорт поддерживает CSV Chrome / Chromium, Comet, Edge, Firefox, Safari, Yandex Browser, Bitwarden, LastPass и совместимые таблицы. Также читается Safari ZIP с Passwords.csv. CSV добавляет записи; полный .kbx восстанавливает резервную копию. В CSV пароли хранятся открытым текстом — после импорта удалите файл и не отправляйте его другим людям.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(onClick = onExport, modifier = Modifier.fillMaxWidth()) {
                        Text("Экспортировать данные")
                    }
                    OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                        Text("Импортировать CSV / ZIP / XLSX / KBX")
                    }
                }
            }

            item {
                SettingsCard("Автозаполнение", "Используйте сохранённые данные в приложениях и на сайтах.") {
                    Text(
                        "Сначала Android покажет подходящие аккаунты для сайта или приложения. Выберите нужный логин — только после выбора KeyNode запросит биометрию или PIN и подставит пароль. Сохранение после входа не требует PIN. Включите KeyNode в системных настройках Autofill; разрешения «поверх окон» и постоянная фоновая работа не нужны.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Важно для Google Chrome: кроме выбора KeyNode в настройках Android, откройте настройки Chrome → Автозаполнение и включите «Использовать другую службу автозаполнения». В других браузерах проверьте наличие аналогичного переключателя стороннего Autofill.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Для сайтов используется точное совпадение домена (с поддержкой варианта с www), для приложений — package ID. Поддомены и похожие адреса автоматически не считаются совпадением.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedButton(onClick = onAutofillSettings, modifier = Modifier.fillMaxWidth()) {
                        Text("Открыть настройки Autofill Android")
                    }
                }
            }

            item {
                SettingsCard("Passkeys / WebAuthn", "Вход без пароля с использованием криптографического ключа.") {
                    Text(
                        "KeyNode может выступать поставщиком Passkeys (Credential Provider) для Android. Кнопка ниже открывает системные настройки «Пользователи и аккаунты» / «Пароли и аккаунты», где нужно включить KeyNode. Сейчас поддерживаются в основном нативные приложения; браузерные вызовы ограничены.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedButton(onClick = onManagePasskeys, modifier = Modifier.fillMaxWidth()) {
                        Text("Управление Passkeys в KeyNode")
                    }
                    Button(onClick = onEnablePasskeys, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "Открыть системные настройки поставщика",
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            item {
                SettingsCard("Сеанс", "Завершите работу с хранилищем на этом устройстве.") {
                    OutlinedButton(onClick = onLock, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Lock, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Заблокировать хранилище")
                    }
                    OutlinedButton(
                        onClick = onWipe,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Удалить все данные без восстановления",
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(
                        "Удаление стирает локальную базу паролей, вложения, Passkeys и настройки текущего профиля. Восстановить данные будет невозможно без заранее созданной резервной копии.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "KeyNode · локальное зашифрованное хранилище",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        softWrap = true
                    )
                    Text(
                        "Политика конфиденциальности",
                        modifier = Modifier
                            .clickable(onClick = onPrivacyPolicy)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        textDecoration = TextDecoration.Underline
                    )
                }
            }
        }
    }
}

@Composable
private fun AttachmentFilesSection(
    attachments: List<AttachmentInfo>,
    onAddAttachment: () -> Unit,
    onExportAttachment: (AttachmentInfo) -> Unit,
    onDeleteAttachment: (AttachmentInfo) -> Unit,
    addButtonText: String = "Добавить файл · до 25 МБ",
    emptyText: String = "Пока нет вложений",
    helperText: String = "Вложения шифруются локально. При экспорте создаётся обычная расшифрованная копия вне KeyNode."
) {
    Card(
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Файлы и документы", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Вложения хранятся в зашифрованном виде", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Default.AttachFile, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
            AnimatedContent(
                targetState = attachments,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                label = "AttachmentListTransition"
            ) { visibleAttachments ->
                if (visibleAttachments.isEmpty()) {
                    Text(emptyText, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        visibleAttachments.forEach { attachment ->
                            Row(
                                Modifier.fillMaxWidth().animateContentSize().clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.AttachFile, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(attachment.fileName, maxLines = 1, style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium)
                                    Text("${(attachment.sizeBytes / 1024).coerceAtLeast(1)} КБ · ${attachment.mimeType}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { onExportAttachment(attachment) }) {
                                    Icon(Icons.Default.FileDownload, contentDescription = LocalizedText("Экспортировать вложение"))
                                }
                                IconButton(onClick = { onDeleteAttachment(attachment) }) {
                                    Icon(Icons.Default.Delete, contentDescription = LocalizedText("Удалить вложение"),
                                        tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = onAddAttachment,
                modifier = Modifier.fillMaxWidth().animateContentSize(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                AnimatedContent(targetState = addButtonText, label = "AttachmentButtonLabel") { label -> Text(label) }
            }
            Text(helperText, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatusLine(title: String, value: String, positive: Boolean) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
        Surface(
            shape = RoundedCornerShape(50),
            color = if (positive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer
        ) {
            Text(
                if (positive) "Доступно" else "Нет",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                color = if (positive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    description: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!description.isNullOrBlank()) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChecked: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            Modifier.weight(1f).padding(end = 14.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
        )
        Switch(checked, onChecked, enabled = enabled)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryEditorScreen(
    old: Entry?,
    initialType: EntryType = EntryType.LOGIN,
    scannedOtpValue: String? = null,
    onConsumeScannedOtp: () -> Unit = {},
    onScanOtp: () -> Unit = {},
    folders: List<VaultGroup>,
    collections: List<VaultGroup>,
    presetGroup: VaultGroup? = null,
    attachments: List<AttachmentInfo> = emptyList(),
    onAddAttachment: () -> Unit = {},
    onExportAttachment: (AttachmentInfo) -> Unit = {},
    onDeleteAttachment: (AttachmentInfo) -> Unit = {},
    onSave: (Entry) -> Unit,
    onSaveAndAttach: (Entry) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember(old?.id) { mutableStateOf(old?.title.orEmpty()) }
    var titleManuallyEdited by remember(old?.id) { mutableStateOf(old != null && old.title.isNotBlank()) }
    var site by remember(old?.id) { mutableStateOf(old?.site.orEmpty()) }
    var username by remember(old?.id) { mutableStateOf(old?.username.orEmpty()) }
    var password by remember(old?.id) { mutableStateOf(old?.password.orEmpty()) }
    var note by remember(old?.id) { mutableStateOf(old?.note.orEmpty()) }
    var totpSecret by remember(old?.id) { mutableStateOf(old?.totpSecret.orEmpty()) }
    var type by remember(old?.id, initialType) { mutableStateOf(old?.type ?: initialType) }
    var folderName by remember(old?.id, presetGroup?.id) {
        mutableStateOf(old?.folderName ?: presetGroup?.takeIf { it.kind == GroupKind.FOLDER }?.name.orEmpty())
    }
    var collectionName by remember(old?.id, presetGroup?.id) {
        mutableStateOf(old?.collectionName ?: presetGroup?.takeIf { it.kind == GroupKind.COLLECTION }?.name.orEmpty())
    }
    var pickingGroup by remember { mutableStateOf<GroupKind?>(null) }
    var passwordVisible by remember { mutableStateOf(false) }
    var validation by remember { mutableStateOf("") }
    val titleInteraction = remember { MutableInteractionSource() }
    val siteInteraction = remember { MutableInteractionSource() }
    val passwordInteraction = remember { MutableInteractionSource() }
    val noteInteraction = remember { MutableInteractionSource() }
    val totpInteraction = remember { MutableInteractionSource() }
    val titleFocused by titleInteraction.collectIsFocusedAsState()
    val siteFocused by siteInteraction.collectIsFocusedAsState()
    val passwordFocused by passwordInteraction.collectIsFocusedAsState()
    val noteFocused by noteInteraction.collectIsFocusedAsState()
    val totpFocused by totpInteraction.collectIsFocusedAsState()
    val totpValid = totpSecret.isBlank() || runCatching { TotpGenerator.extractSecret(totpSecret) }.isSuccess
    val titleValid = title.isNotBlank()
    val siteValid = isValidSiteOrPackage(site)
    val passwordValid = password.isNotBlank()
    val noteValid = note.isNotBlank()

    LaunchedEffect(scannedOtpValue) {
        val scanned = scannedOtpValue?.trim()?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        totpSecret = scanned
        runCatching { TotpGenerator.parse(scanned) }
            .onSuccess { provisioning ->
                if (!titleManuallyEdited) {
                    title = listOf(provisioning.issuer, provisioning.account)
                        .filter { it.isNotBlank() }
                        .joinToString(" — ")
                        .ifBlank { "Новый аутентификатор" }
                }
                if (site.isBlank()) site = provisioning.issuer
                if (username.isBlank()) username = provisioning.account
                validation = "QR-код распознан. Проверьте название и сохраните запись."
            }
            .onFailure { validation = it.message ?: "QR-код не содержит корректный TOTP-секрет." }
        onConsumeScannedOtp()
    }

    fun buildEntry(): Entry? {
        validation = ""
        when {
            title.isBlank() -> validation = "Укажите название записи."
            type == EntryType.SECURE_NOTE && note.isBlank() -> validation = "Введите текст заметки."
            type == EntryType.LOGIN && site.isBlank() -> validation = "Укажите адрес сайта или package приложения."
            type == EntryType.LOGIN && !isValidSiteOrPackage(site) -> validation = "Введите корректный URL сайта или package ID приложения."
            type == EntryType.LOGIN && password.isBlank() -> validation = "Введите пароль."
            type == EntryType.AUTHENTICATOR && totpSecret.isBlank() -> validation = "Добавьте TOTP-секрет или отсканируйте QR-код."
        }
        if (validation.isNotBlank()) return null
        val normalizedTotp = if (type != EntryType.SECURE_NOTE && totpSecret.isNotBlank()) {
            runCatching { TotpGenerator.normalizeForStorage(totpSecret) }.getOrElse {
                validation = it.message ?: "Проверьте секрет TOTP."
                return null
            }
        } else ""
        return when (type) {
            EntryType.SECURE_NOTE -> Entry(
                id = old?.id ?: 0L,
                title = title.trim(),
                note = note.trim(),
                type = type,
                folderName = folderName,
                collectionName = collectionName
            )
            EntryType.AUTHENTICATOR -> Entry(
                id = old?.id ?: 0L,
                title = title.trim(),
                site = site.trim(),
                username = username.trim(),
                note = note.trim(),
                totpSecret = normalizedTotp,
                type = type,
                folderName = "",
                collectionName = ""
            )
            EntryType.LOGIN -> Entry(
                id = old?.id ?: 0L,
                title = title.trim(),
                site = site.trim(),
                username = username.trim(),
                password = password,
                note = note.trim(),
                totpSecret = normalizedTotp,
                type = type,
                folderName = folderName,
                collectionName = collectionName
            )
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(if (old == null) "Новая запись" else "Редактирование")
                        Text(
                            when (type) {
                                EntryType.LOGIN -> "Учётные данные"
                                EntryType.SECURE_NOTE -> "Личная заметка"
                                EntryType.AUTHENTICATOR -> "Одноразовые коды 2FA"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.ArrowBack, contentDescription = LocalizedText("Назад")) }
                }
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shadowElevation = 8.dp
            ) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text(LocalizedText(LocalizedText("Отмена"))) }
                    Button(
                        onClick = {
                            buildEntry()?.let(onSave)
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(if (old == null) "Сохранить запись" else "Сохранить изменения")
                    }
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                val colors = MaterialTheme.colorScheme
                val loginButtonColor by animateColorAsState(
                    if (type == EntryType.LOGIN) colors.primary else colors.surfaceContainerHigh,
                    animationSpec = tween(190), label = "LoginTypeButtonColor"
                )
                val noteButtonColor by animateColorAsState(
                    if (type == EntryType.SECURE_NOTE) colors.primary else colors.surfaceContainerHigh,
                    animationSpec = tween(190), label = "NoteTypeButtonColor"
                )
                val authenticatorButtonColor by animateColorAsState(
                    if (type == EntryType.AUTHENTICATOR) colors.primary else colors.surfaceContainerHigh,
                    animationSpec = tween(190), label = "AuthenticatorTypeButtonColor"
                )
                val loginContentColor by animateColorAsState(
                    if (type == EntryType.LOGIN) colors.onPrimary else colors.onSurface,
                    animationSpec = tween(190), label = "LoginTypeContentColor"
                )
                val noteContentColor by animateColorAsState(
                    if (type == EntryType.SECURE_NOTE) colors.onPrimary else colors.onSurface,
                    animationSpec = tween(190), label = "NoteTypeContentColor"
                )
                val authenticatorContentColor by animateColorAsState(
                    if (type == EntryType.AUTHENTICATOR) colors.onPrimary else colors.onSurface,
                    animationSpec = tween(190), label = "AuthenticatorTypeContentColor"
                )
                Card(
                    modifier = Modifier.fillMaxWidth().animateContentSize(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.primaryContainer),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(17.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Тип записи", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            color = colors.onPrimaryContainer)
                        if (old == null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                Button(
                                    onClick = { type = EntryType.LOGIN; validation = "" },
                                    modifier = Modifier.weight(1f).animateContentSize(),
                                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = loginButtonColor, contentColor = loginContentColor)
                                ) { Text("Пароль", maxLines = 1) }
                                Button(
                                    onClick = { type = EntryType.SECURE_NOTE; validation = "" },
                                    modifier = Modifier.weight(1f).animateContentSize(),
                                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = noteButtonColor, contentColor = noteContentColor)
                                ) { Text("Заметка", maxLines = 1) }
                                Button(
                                    onClick = { type = EntryType.AUTHENTICATOR; validation = "" },
                                    modifier = Modifier.weight(1f).animateContentSize(),
                                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = authenticatorButtonColor, contentColor = authenticatorContentColor)
                                ) { Text("2FA", fontSize = 11.sp, maxLines = 1, softWrap = false) }
                            }
                        } else {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = colors.surfaceContainerHigh
                            ) {
                                Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        when (type) {
                                            EntryType.LOGIN -> "Логин и пароль"
                                            EntryType.SECURE_NOTE -> "Заметка"
                                            EntryType.AUTHENTICATOR -> "Аутентификатор"
                                        },
                                        modifier = Modifier.weight(1f),
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface
                                    )
                                    Text("Тип нельзя изменить", style = MaterialTheme.typography.labelSmall,
                                        color = colors.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            item {
                EditorSection(
                    title = "Основное",
                    description = "Название поможет быстро найти эту запись."
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = {
                            title = it
                            titleManuallyEdited = it.isNotBlank()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(LocalizedText(if (type == EntryType.AUTHENTICATOR) "Название 2FA *" else "Название *")) },
                        placeholder = {
                            Text(LocalizedText(
                                if (type == EntryType.AUTHENTICATOR) "Можно ввести вручную или заполнить сканированием QR-кода"
                                else "Например, Личный кабинет"
                            ))
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(15.dp),
                        interactionSource = titleInteraction,
                        isError = titleFocused && !titleValid,
                        supportingText = if (titleFocused) ({
                            Text(LocalizedText(if (titleValid) "✓ Название задано" else "Обязательное поле"),
                                color = if (titleValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        }) else null
                    )
                    if (type != EntryType.AUTHENTICATOR) {
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            OutlinedButton(
                                onClick = { pickingGroup = GroupKind.FOLDER },
                                modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Default.Folder, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(folderName.ifBlank { "Папка" }, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { pickingGroup = GroupKind.COLLECTION },
                                modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Default.CollectionsBookmark, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(collectionName.ifBlank { "Коллекция" }, maxLines = 1)
                            }
                        }
                        if (folders.isEmpty() || collections.isEmpty()) {
                            Text(
                                "Папки и коллекции можно создать на главном экране в разделе «Папки».",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (type == EntryType.LOGIN) {
                item {
                    EditorSection(
                        title = "Сайт или приложение",
                        description = "Укажите сайт или package ID приложения. Это поле обязательно."
                    ) {
                        OutlinedTextField(
                            value = site,
                            onValueChange = { newSite ->
                                val previousGeneratedTitle = siteTitleFromAddress(site)
                                site = newSite
                                val generatedTitle = siteTitleFromAddress(newSite)
                                if (generatedTitle.isNotBlank() && (title.isBlank() || title == previousGeneratedTitle)) {
                                    title = generatedTitle
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("URL сайта или package *") },
                            placeholder = { Text("Адрес сайта или приложения") },
                            singleLine = true,
                            shape = RoundedCornerShape(15.dp),
                            interactionSource = siteInteraction,
                            isError = siteFocused && !siteValid,
                            supportingText = if (siteFocused) ({
                                Text(if (siteValid) "✓ Адрес допустим" else "Введите корректный URL или package ID приложения",
                                    color = if (siteValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                            }) else null
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Логин · необязательно") },
                            placeholder = { Text("Имя пользователя или email") },
                            singleLine = true,
                            shape = RoundedCornerShape(15.dp)
                        )
                    }
                }
                item {
                    EditorSection(
                        title = "Пароль",
                        description = "Пароль обязателен. Логин можно оставить пустым."
                    ) {
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Пароль *") },
                            singleLine = true,
                            interactionSource = passwordInteraction,
                            isError = passwordFocused && !passwordValid,
                            supportingText = if (passwordFocused) ({
                                Text(if (passwordValid) "✓ Пароль введён" else "Обязательное поле",
                                    color = if (passwordValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                            }) else null,
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = LocalizedText(if (passwordVisible) "Скрыть пароль" else "Показать пароль")
                                    )
                                }
                            },
                            shape = RoundedCornerShape(15.dp)
                        )
                        OutlinedButton(
                            onClick = { password = PasswordGenerator.generate(length = 20); passwordVisible = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Сгенерировать надёжный пароль")
                        }
                    }
                }
                item {
                    EditorSection(
                        title = "Дополнительно",
                        description = "Заметка и секрет двухфакторной аутентификации — необязательные поля."
                    ) {
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Заметка") },
                            placeholder = { Text("Дополнительная информация") },
                            minLines = 3,
                            shape = RoundedCornerShape(15.dp)
                        )
                        OutlinedTextField(
                            value = totpSecret,
                            onValueChange = { totpSecret = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Секрет 2FA · необязательно") },
                            placeholder = { Text("Вставьте секретный ключ") },
                            minLines = 2,
                            shape = RoundedCornerShape(15.dp),
                            interactionSource = totpInteraction,
                            isError = totpFocused && !totpValid,
                            supportingText = if (totpFocused) ({
                                Text(
                                    if (totpValid) "✓ Секрет 2FA допустим" else "Проверьте секрет: он должен быть корректным Base32-ключом",
                                    color = if (totpValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }) else null
                        )
                    }
                }
            } else if (type == EntryType.AUTHENTICATOR) {
                item {
                    EditorSection(
                        title = "Сервисы и аккаунт",
                        description = "Укажите сервис и имя аккаунта, чтобы быстро находить нужный код."
                    ) {
                        OutlinedTextField(
                            value = site,
                            onValueChange = { site = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(LocalizedText("Сервис или сайт · необязательно")) },
                            placeholder = { Text(LocalizedText("Например, GitHub или example.com")) },
                            singleLine = true,
                            shape = RoundedCornerShape(15.dp)
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(LocalizedText("Аккаунт · необязательно")) },
                            placeholder = { Text(LocalizedText("Email или имя пользователя")) },
                            singleLine = true,
                            shape = RoundedCornerShape(15.dp)
                        )
                    }
                }
                item {
                    EditorSection(
                        title = "Секрет одноразового кода",
                        description = "Отсканируйте QR-код, который сайт показывает при настройке приложения-аутентификатора, или вставьте Base32-секрет / ссылку otpauth://totp."
                    ) {
                        OutlinedButton(
                            onClick = onScanOtp,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Default.Security, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(LocalizedText("Сканировать QR-код"))
                        }
                        OutlinedTextField(
                            value = totpSecret,
                            onValueChange = { totpSecret = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(LocalizedText("Base32-секрет или otpauth URI *")) },
                            placeholder = { Text(LocalizedText("JBSWY3DPEHPK3PXP или otpauth://totp/…")) },
                            minLines = 3,
                            shape = RoundedCornerShape(15.dp),
                            interactionSource = totpInteraction,
                            isError = totpFocused && !totpValid,
                            supportingText = if (totpFocused || totpSecret.isNotBlank()) ({
                                Text(
                                    LocalizedText(when {
                                        totpSecret.isBlank() -> "Поле обязательно для записи аутентификатора"
                                        totpValid -> "✓ Секрет распознан. Поддерживаются SHA1/SHA256/SHA512, 6/8 цифр и период из URI"
                                        else -> "Введите корректный Base32-секрет или ссылку otpauth://totp"
                                    }),
                                    color = if (totpValid && totpSecret.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }) else null
                        )
                        if (note.isNotBlank() || type == EntryType.AUTHENTICATOR) {
                            OutlinedTextField(
                                value = note,
                                onValueChange = { note = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(LocalizedText("Заметка · необязательно")) },
                                minLines = 2,
                                shape = RoundedCornerShape(15.dp)
                            )
                        }
                    }
                }
            } else {
                item {
                    EditorSection(
                        title = "Содержимое заметки",
                        description = "Текст заметки будет храниться в зашифрованном виде."
                    ) {
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Текст заметки *") },
                            minLines = 7,
                            shape = RoundedCornerShape(15.dp),
                            interactionSource = noteInteraction,
                            isError = noteFocused && !noteValid,
                            supportingText = if (noteFocused) ({
                                Text(if (noteValid) "✓ Содержимое задано" else "Обязательное поле",
                                    color = if (noteValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                            }) else null
                        )
                    }
                }
            }

            item {
                AnimatedVisibility(
                    visible = type == EntryType.SECURE_NOTE,
                    enter = fadeIn(tween(190)) + expandVertically(tween(190)),
                    exit = fadeOut(tween(120)) + shrinkVertically(tween(120))
                ) {
                    AttachmentFilesSection(
                        attachments = attachments,
                        onAddAttachment = {
                            if (old == null) buildEntry()?.let(onSaveAndAttach) else onAddAttachment()
                        },
                        onExportAttachment = onExportAttachment,
                        onDeleteAttachment = onDeleteAttachment,
                        addButtonText = if (old == null) "Сохранить заметку и выбрать файл" else "Добавить файл · до 25 МБ",
                        emptyText = if (old == null) "Файлы можно добавить сразу после сохранения заметки" else "Пока нет вложений",
                        helperText = if (old == null)
                            "Новая заметка будет сохранена, после чего откроется выбор файла. Вложение сохранится в зашифрованном виде."
                        else
                            "Вложения шифруются локально. При экспорте создаётся обычная расшифрованная копия вне KeyNode."
                    )
                }
            }

            item {
                AnimatedVisibility(
                    visible = validation.isNotBlank(),
                    enter = fadeIn(tween(160)) + expandVertically(tween(160)),
                    exit = fadeOut(tween(100)) + shrinkVertically(tween(100))
                ) {
                    if (validation.isNotBlank()) Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Text(validation, Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }

    pickingGroup?.let { kind ->
        val isFolder = kind == GroupKind.FOLDER
        val options = if (isFolder) folders else collections
        val currentName = if (isFolder) folderName else collectionName
        AlertDialog(
            onDismissRequest = { pickingGroup = null },
            title = { Text(if (isFolder) "Выбрать папку" else "Выбрать коллекцию") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()).animateContentSize(),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                            if (isFolder) folderName = "" else collectionName = ""
                            pickingGroup = null
                        },
                        color = if (currentName.isBlank()) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(Modifier.padding(horizontal = 13.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (isFolder) Icons.Default.Folder else Icons.Default.CollectionsBookmark, null,
                                tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(11.dp))
                            Text(if (isFolder) "Без папки" else "Без коллекции", Modifier.weight(1f))
                            if (currentName.isBlank()) Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    options.forEach { group ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                if (isFolder) folderName = group.name else collectionName = group.name
                                pickingGroup = null
                            },
                            color = if (currentName == group.name) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(Modifier.padding(horizontal = 13.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (isFolder) Icons.Default.Folder else Icons.Default.CollectionsBookmark, null,
                                    tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(11.dp))
                                Text(group.name, Modifier.weight(1f), maxLines = 1)
                                if (currentName == group.name) Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    if (options.isEmpty()) {
                        Text(
                            if (isFolder) "Папок пока нет. Создайте их в разделе «Папки» на главном экране."
                            else "Коллекций пока нет. Создайте их в разделе «Папки» на главном экране.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickingGroup = null }) { Text("Закрыть") } }
        )
    }
}

@Composable
private fun EditorSection(
    title: String,
    description: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Text(LocalizedText(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (!description.isNullOrBlank()) {
                Text(LocalizedText(description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

private fun backupTimestamp(): String = LocalDateTime.now().format(
    DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)
)

private fun hasZipSignature(bytes: ByteArray): Boolean =
    bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
        (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte())

private fun readBounded(input: java.io.InputStream, maxBytes: Int, expectedLength: Int? = null): ByteArray {
    require(maxBytes > 0)
    if (expectedLength != null && expectedLength in 0..maxBytes) {
        val result = ByteArray(expectedLength)
        var offset = 0
        while (offset < result.size) {
            val count = input.read(result, offset, result.size - offset)
            if (count < 0) break
            offset += count
        }
        val hasExtra = input.read() != -1
        if (offset != expectedLength || hasExtra) {
            result.fill(0)
            throw IllegalArgumentException("Размер файла изменился во время чтения или не совпадает с метаданными")
        }
        return result
    }
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8_192)
    var total = 0
    try {
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "Файл превышает допустимый размер ${(maxBytes / (1024 * 1024))} МБ" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    } finally {
        buffer.fill(0)
    }
}

private data class VaultViewData(
    val entries: List<Entry>,
    val folders: List<VaultGroup>,
    val collections: List<VaultGroup>,
    val passkeys: List<PasskeySummary>
)

private fun isPotentiallyRootedDevice(): Boolean {
    if (Build.TAGS?.contains("test-keys", ignoreCase = true) == true) return true
    val indicators = listOf(
        "/system/app/Superuser.apk", "/system/bin/su", "/system/xbin/su",
        "/sbin/su", "/data/adb/magisk", "/sbin/.magisk"
    )
    return indicators.any { path -> runCatching { File(path).exists() }.getOrDefault(false) }
}


private fun attachmentFailureMessage(stage: String, throwable: Throwable): String {
    val causes = generateSequence(throwable) { it.cause }.take(5).toList()
    val root = causes.lastOrNull() ?: throwable
    val friendly = when (root) {
        is SecurityException -> "Android не предоставил KeyNode доступ к выбранному файлу. Повторно выберите файл через системный диалог."
        is java.io.FileNotFoundException -> "Файл перемещён, удалён или недоступен у выбранного провайдера."
        is java.io.IOException -> root.message ?: "Не удалось прочитать или записать файл."
        is android.database.sqlite.SQLiteFullException -> "Недостаточно свободного места для сохранения метаданных вложения."
        is android.database.sqlite.SQLiteException -> "Не удалось записать сведения о файле в базу хранилища."
        is java.security.GeneralSecurityException -> "Android Keystore не смог выполнить шифрование или проверку файла."
        is IllegalArgumentException -> root.message ?: "Файл не прошёл проверку размера или формата."
        else -> root.message ?: "Неизвестная ошибка операции с файлом."
    }
    val diagnostic = causes.joinToString("\n") { cause ->
        "${cause.javaClass.simpleName}: ${(cause.message ?: "без сообщения").take(240)}"
    }
    return "Не удалось выполнить операцию с вложением.\nЭтап: $stage\nПричина: $friendly\n\nДиагностика:\n$diagnostic"
}

private fun biometricFailureMessage(stage: String, throwable: Throwable): String {
    Log.e("KeyNodeBiometric", "Biometric operation failed at stage=$stage", throwable)
    return "Не удалось выполнить операцию с биометрией. Войдите по PIN-коду и повторите попытку."
}

private fun showBiometricCryptoPrompt(
    activity: FragmentActivity,
    cipher: Cipher,
    title: String,
    subtitle: String,
    onSuccess: (Cipher) -> Unit,
    onFallback: (String) -> Unit
) {
    val manager = BiometricManager.from(activity)
    val availability = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    if (availability != BiometricManager.BIOMETRIC_SUCCESS) {
        Log.w("KeyNodeBiometric", "BIOMETRIC_STRONG is not available; code=$availability")
        onFallback("Сильная биометрия сейчас недоступна. Войдите по PIN-коду.")
        return
    }
    if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
        onFallback("Биометрический экран ещё не готов. Войдите по PIN-коду и повторите попытку.")
        return
    }
    val executor: Executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            super.onAuthenticationSucceeded(result)
            (activity as? MainActivity)?.activeBiometricPrompt = null
            val authenticatedCipher = result.cryptoObject?.cipher
            if (authenticatedCipher == null) {
                Log.e("KeyNodeBiometric", "Biometric success result did not contain CryptoObject cipher")
                onFallback("Не удалось подтвердить ключ хранилища. Войдите по PIN-коду.")
            } else onSuccess(authenticatedCipher)
        }
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            super.onAuthenticationError(errorCode, errString)
            (activity as? MainActivity)?.activeBiometricPrompt = null
            Log.w("KeyNodeBiometric", "BiometricPrompt ended; errorCode=$errorCode message=$errString")
            val friendly = when (errorCode) {
                10, 5 -> "Биометрический вход отменен. Войдите по PIN-коду."
                13 -> "Выбран вход по PIN-коду."
                7, 9 -> "Слишком много попыток биометрии. Используйте PIN-код."
                else -> "Биометрический вход не выполнен. Войдите по PIN-коду."
            }
            onFallback(friendly)
        }
        override fun onAuthenticationFailed() {
            super.onAuthenticationFailed()
            Log.d("KeyNodeBiometric", "Fingerprint/biometric sample was not recognized; waiting for retry")
        }
    })
    (activity as? MainActivity)?.activeBiometricPrompt = prompt
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(AppLanguage.text(activity, title))
        .setSubtitle(AppLanguage.text(activity, subtitle))
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        .setNegativeButtonText(AppLanguage.text(activity, "Использовать PIN"))
        .build()
    runCatching { prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher)) }
        .onFailure {
            (activity as? MainActivity)?.activeBiometricPrompt = null
            Log.e("KeyNodeBiometric", "Could not launch the biometric prompt", it)
            onFallback("Не удалось запустить биометрическую проверку. Войдите по PIN-коду.")
        }
}

private fun isValidSiteOrPackage(raw: String): Boolean {
    val value = raw.trim()
    if (value.isBlank()) return false
    if (value.startsWith("package:", true)) {
        val packageId = value.substringAfter(':').trim()
        return Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+").matches(packageId)
    }
    return CredentialMatcher.hostOf(value) != null
}

private fun siteTitleFromAddress(raw: String): String {
    val value = raw.trim()
    if (value.isBlank()) return ""
    if (value.startsWith("package:", true)) return value.substringAfter(':').trim()
    return runCatching {
        val normalized = if (value.contains("://")) value else "https://$value"
        android.net.Uri.parse(normalized).host?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: ""
    }.getOrDefault("")
}
