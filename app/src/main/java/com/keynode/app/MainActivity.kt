package com.keynode.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.graphics.Bitmap
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import javax.crypto.Cipher

class MainActivity : FragmentActivity() {
    internal var userInteractionListener: (() -> Unit)? = null

    override fun onUserInteraction() {
        super.onUserInteraction()
        userInteractionListener?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, true)
        setContent { KeyNodeApp() }
    }
}

private enum class AuthScreen { LOGIN, REGISTER, RECOVERY, RESET_PIN, UPGRADE_KEY }
private enum class Page { VAULT, SETTINGS, DETAIL, SECURITY, GROUPS, PASSKEYS, EDITOR }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyNodeApp() {
    val context = LocalContext.current
    val activity = context as MainActivity
    val prefs = remember { context.getSharedPreferences("keynode_profiles", Context.MODE_PRIVATE) }
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    var profiles by remember { mutableStateOf(run {
        val existing = prefs.getStringSet("profiles", emptySet())?.toSet().orEmpty()
        if (existing.isNotEmpty()) existing else {
            val legacy = context.getSharedPreferences("kn", Context.MODE_PRIVATE)
            val legacyUser = ProfileAuth.normalizeProfile(legacy.getString("user", "") ?: "")
            if (legacyUser.isNotBlank() && legacy.contains("pinHash")) {
                val legacySalt = legacy.getString("salt", "") ?: ""
                val legacyRecoveryHash = legacy.getString("recoveryHash", "") ?: ""
                val prefix = Vault.profileToken(legacyUser)
                prefs.edit()
                    .putStringSet("profiles", setOf(legacyUser))
                    .putString("${prefix}.pin_salt", legacySalt)
                    .putString("${prefix}.pin_hash", legacy.getString("pinHash", ""))
                    .putString("${prefix}.pin_iterations", "210000")
                    .putString("${prefix}.recovery_salt", legacySalt)
                    .putString("${prefix}.recovery_hash", legacyRecoveryHash)
                    .putString("${prefix}.recovery_iterations", "210000")
                    .putString("${prefix}.display_name", legacyUser)
                    .apply()
                setOf(legacyUser)
            } else emptySet()
        }
    }) }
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
    var attachmentRevision by remember { mutableIntStateOf(0) }
    var pendingAttachmentEntryId by remember { mutableLongStateOf(0L) }
    var pendingAttachmentExport by remember { mutableStateOf<AttachmentInfo?>(null) }
    var breachResults by remember { mutableStateOf<Map<Long, PwnedPasswords.Result>>(emptyMap()) }
    var passkeys by remember { mutableStateOf(emptyList<PasskeySummary>()) }
    var breachCheckBusy by remember { mutableStateOf(false) }
    var backupBusy by remember { mutableStateOf(false) }
    var faviconRevision by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Entry?>(null) }
    var selected by remember { mutableStateOf<Entry?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showImportPasswordDialog by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var importPassword by remember { mutableStateOf("") }
    var credentialChange by remember { mutableStateOf("") }
    var currentCredential by remember { mutableStateOf("") }
    var newCredential by remember { mutableStateOf("") }
    var repeatCredential by remember { mutableStateOf("") }
    var pendingEncryptedImport by remember { mutableStateOf<ByteArray?>(null) }
    var copiedSecret by remember { mutableStateOf<String?>(null) }
    var clipboardRevision by remember { mutableIntStateOf(0) }
    var darkTheme by remember { mutableStateOf(prefs.getBoolean("global_dark", true)) }
    var autoLockMinutes by remember { mutableIntStateOf(5) }
    var biometricEnabled by remember { mutableStateOf(true) }
    var lockedUntil by remember { mutableLongStateOf(0L) }
    var clockNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastInteractionAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var currentVault by remember { mutableStateOf<Vault?>(null) }
    var pendingUpgradePin by remember { mutableStateOf("") }
    var pendingRecoveryKey by remember { mutableStateOf<ByteArray?>(null) }
    var pendingRecoveryNeedsUpgrade by remember { mutableStateOf(false) }
    var showRecoveryInput by remember { mutableStateOf(false) }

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
        // Autofill can only use the most recently unlocked profile; it never guesses between accounts.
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

    val addAttachmentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val entryId = pendingAttachmentEntryId
                require(entryId > 0L) { "Сначала откройте запись" }
                val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: uri.lastPathSegment ?: "attachment.bin"
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val created = context.contentResolver.openInputStream(uri)?.use { input ->
                    currentVault?.addAttachment(entryId, displayName, mime, input)
                } ?: error("Не удалось прочитать выбранный файл")
                require(created != null) { "Хранилище закрыто" }
                attachmentRevision++
                notice = "Файл добавлен и зашифрован внутри KeyNode. Размер: ${created.sizeBytes / 1024} КБ."
            }.onFailure { notice = it.message ?: "Не удалось зашифровать вложение" }
        }
        pendingAttachmentEntryId = 0L
    }
    val exportAttachmentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val attachment = pendingAttachmentExport
        if (uri != null && attachment != null) {
            runCatching {
                val (_, bytes) = currentVault?.decryptAttachment(attachment.id) ?: error("Хранилище закрыто")
                try {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Не удалось создать файл")
                } finally { bytes.fill(0) }
                notice = "Вложение расшифровано и экспортировано. Внешняя копия больше не защищена KeyNode."
            }.onFailure { notice = it.message ?: "Не удалось экспортировать вложение" }
        }
        pendingAttachmentExport = null
    }

    val plainExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val bytes = ByteArrayOutputStream().also { ExcelWorkbook.write(entries, it) }.toByteArray()
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: kotlin.error("Не удалось открыть файл для записи")
                notice = "Excel-файл сохранён. Он содержит пароли и секреты 2FA в открытом виде. Храните его безопасно."
            }.onFailure { notice = it.message ?: "Ошибка экспорта" }
        }
    }
    val encryptedExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri != null && !backupBusy) {
            val passphrase = exportPassword.toCharArray()
            backupBusy = true
            coroutineScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val vault = currentVault ?: error("Хранилище не открыто")
                        val snapshot = vault.snapshotForBackup()
                        val archive = try { VaultBackupArchive.write(snapshot) } finally { snapshot.clearSensitive() }
                        val bytes = try { EncryptedBackup.encryptVaultArchive(archive, passphrase) } finally { archive.fill(0) }
                        try {
                            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                                ?: error("Не удалось открыть файл для записи")
                        } finally { bytes.fill(0) }
                    }
                    exportPassword = ""
                    notice = "Полная зашифрованная резервная копия .kbx сохранена: записи, папки, коллекции, Passkeys и вложения."
                } catch (t: Throwable) {
                    notice = t.message ?: "Ошибка экспорта резервной копии"
                } finally {
                    passphrase.fill('\u0000')
                    backupBusy = false
                }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null && !backupBusy) {
            backupBusy = true
            coroutineScope.launch {
                try {
                    val bytes = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { readBounded(it, 140 * 1024 * 1024) }
                            ?: error("Не удалось прочитать выбранный файл")
                    }
                    if (EncryptedBackup.isEncrypted(bytes)) {
                        pendingEncryptedImport?.fill(0)
                        pendingEncryptedImport = bytes
                        showImportPasswordDialog = true
                    } else {
                        val vault = currentVault ?: error("Хранилище не открыто")
                        val importedCount = withContext(Dispatchers.IO) {
                            try {
                                val imported = ExcelWorkbook.read(ByteArrayInputStream(bytes))
                                vault.replaceAll(imported)
                                imported.size
                            } finally { bytes.fill(0) }
                        }
                        val refreshed = withContext(Dispatchers.IO) {
                            VaultViewData(vault.list(), vault.listGroups(GroupKind.FOLDER), vault.listGroups(GroupKind.COLLECTION), vault.listPasskeySummaries())
                        }
                        entries = refreshed.entries
                        folders = refreshed.folders
                        collections = refreshed.collections
                        passkeys = refreshed.passkeys
                        breachResults = emptyMap()
                        attachmentRevision++
                        notice = "Импортировано записей: $importedCount. Текущие записи заменены. XLSX не содержит вложений и Passkeys."
                    }
                } catch (t: Throwable) {
                    notice = t.message ?: "Ошибка импорта"
                } finally { backupBusy = false }
            }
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
    LaunchedEffect(authScreen, profile, biometricEnabled, biometricConfigured, biometricAvailable, biometricAttempted, unlocked, clockNow, lockedUntil) {
        if (authScreen == AuthScreen.LOGIN && !unlocked && profile.isNotBlank() && biometricEnabled && biometricConfigured && biometricAvailable && !biometricAttempted && clockNow >= lockedUntil) {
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
                    runCatching {
                        val key = ProfileKeyProtection.finishBiometricDecrypt(profile, authenticatedCipher)
                        openVault(profile, key)
                    }.onFailure { error = it.message ?: "Не удалось открыть хранилище" }
                },
                onFallback = { _ -> ProfileKeyProtection.cancelPendingBiometric(profile) }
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
        if (copied != null) {
            kotlinx.coroutines.delay(30_000)
            if (clipboard.getText()?.text == copied) clipboard.setText(AnnotatedString(""))
            if (copiedSecret == copied) copiedSecret = null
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
                    // Measure each background interval independently; do not accumulate old ones.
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
        if (pin.length !in 4..8 || pin.any { !it.isDigit() }) { error = "PIN должен содержать 4–8 цифр"; return }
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
        if (pin.length !in 4..8 || pin.any { !it.isDigit() }) { error = "PIN должен содержать 4–8 цифр"; return }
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
        val pinIterations = readProfilePref(normalized, "pin_iterations", "210000").toIntOrNull() ?: 210000
        val pinSalt = readProfilePref(normalized, "pin_salt")
        val pinHash = readProfilePref(normalized, "pin_hash")
        authBusy = true
        coroutineScope.launch {
            try {
                val valid = withContext(Dispatchers.Default) {
                    ProfileAuth.matches(enteredPin, pinSalt, pinHash, pinIterations)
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
                if (!ProfileKeyProtection.hasPinWrap(context, normalized)) {
                    pendingUpgradePin = enteredPin
                    authScreen = AuthScreen.UPGRADE_KEY
                    error = "Для обновления шифрования подтвердите секретный код восстановления один раз. Старые записи будут перешифрованы новым случайным ключом."
                    return@launch
                }
                if (pinIterations != ProfileAuth.CURRENT_ITERATIONS) {
                    val upgraded = withContext(Dispatchers.Default) {
                        val salt = ProfileAuth.newSalt()
                        Triple(salt, ProfileAuth.hashSecret(enteredPin, salt), ProfileAuth.CURRENT_ITERATIONS)
                    }
                    setProfilePref(normalized, "pin_salt", upgraded.first)
                    setProfilePref(normalized, "pin_hash", upgraded.second)
                    setProfilePref(normalized, "pin_iterations", upgraded.third.toString())
                }
                val dataKey = withContext(Dispatchers.IO) {
                    ProfileKeyProtection.unlockWithPin(context, normalized, enteredPin)
                }
                setLong(normalized, "failed_attempts", 0)
                setLong(normalized, "locked_until", 0)
                openVault(normalized, dataKey)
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
        val recoveryIterations = readProfilePref(normalized, "recovery_iterations", "210000").toIntOrNull() ?: 210000
        val recoverySalt = readProfilePref(normalized, "recovery_salt")
        val recoveryHash = readProfilePref(normalized, "recovery_hash")
        authBusy = true
        coroutineScope.launch {
            try {
                val valid = withContext(Dispatchers.Default) {
                    ProfileAuth.matches(enteredRecovery, recoverySalt, recoveryHash, recoveryIterations)
                }
                if (!valid) {
                    error = "Секретный код неверен"
                    return@launch
                }
                profile = normalized
                pendingRecoveryKey?.fill(0)
                pendingRecoveryKey = null
                pendingRecoveryNeedsUpgrade = !ProfileKeyProtection.hasPinWrap(context, normalized)
                if (!pendingRecoveryNeedsUpgrade) {
                    pendingRecoveryKey = withContext(Dispatchers.IO) {
                        ProfileKeyProtection.unlockWithRecovery(context, normalized, enteredRecovery)
                    }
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
        if (recoveryNewPin.length !in 4..8 || recoveryNewPin.any { !it.isDigit() }) { error = "Новый PIN должен содержать 4–8 цифр"; return }
        if (recoveryNewPin != recoveryRepeatPin) { error = "Новые PIN-коды не совпадают"; return }
        val enteredNewPin = recoveryNewPin
        val enteredRecovery = recoveryCode
        val needsUpgrade = pendingRecoveryNeedsUpgrade
        val recoveredKey = pendingRecoveryKey
        authBusy = true
        coroutineScope.launch {
            var dataKey: ByteArray? = null
            try {
                val keyForVault = if (needsUpgrade) {
                    withContext(Dispatchers.IO) {
                        ProfileKeyProtection.migrateLegacyVault(context, profile, enteredNewPin, enteredRecovery)
                    }
                } else recoveredKey ?: error("Ключ восстановления не открыт")
                dataKey = keyForVault
                if (!needsUpgrade) {
                    withContext(Dispatchers.IO) {
                        ProfileKeyProtection.updatePinCredential(context, profile, keyForVault, enteredNewPin)
                    }
                }
                setLong(profile, "failed_attempts", 0)
                setLong(profile, "locked_until", 0)
                lockedUntil = 0L
                pin = ""
                pendingRecoveryKey = null
                pendingRecoveryNeedsUpgrade = false
                recoveryCode = ""
                openVault(profile, keyForVault)
                dataKey = null // openVault zeroes the caller's array after copying it.
            } catch (t: Throwable) {
                error = t.message ?: "Не удалось открыть хранилище"
                if (!needsUpgrade) {
                    pendingRecoveryKey?.fill(0)
                    pendingRecoveryKey = null
                    authScreen = AuthScreen.RECOVERY
                }
            } finally {
                dataKey?.fill(0)
                authBusy = false
            }
        }
    }

    fun completeKeyUpgrade() {
        if (authBusy) return
        val normalized = profile
        val enteredRecovery = recoveryCode
        val enteredPin = pendingUpgradePin
        val iterations = readProfilePref(normalized, "recovery_iterations", "210000").toIntOrNull() ?: 210000
        val salt = readProfilePref(normalized, "recovery_salt")
        val hash = readProfilePref(normalized, "recovery_hash")
        authBusy = true
        coroutineScope.launch {
            var dataKey: ByteArray? = null
            try {
                val valid = withContext(Dispatchers.Default) { ProfileAuth.matches(enteredRecovery, salt, hash, iterations) }
                if (!valid) {
                    error = "Секретный код неверен"
                    return@launch
                }
                val keyForVault = withContext(Dispatchers.IO) {
                    ProfileKeyProtection.migrateLegacyVault(context, normalized, enteredPin, enteredRecovery)
                }
                dataKey = keyForVault
                pendingUpgradePin = ""
                recoveryCode = ""
                authScreen = AuthScreen.LOGIN
                openVault(normalized, keyForVault)
                dataKey = null
            } catch (t: Throwable) {
                error = t.message ?: "Не удалось обновить шифрование хранилища"
            } finally {
                dataKey?.fill(0)
                authBusy = false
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

    MaterialTheme(colorScheme = palette, typography = appTypography) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when {
                !unlocked -> AuthContent(
                    screen = authScreen,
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
                    onVerifyRecovery = ::verifyRecovery, onResetPin = ::resetPin, onCompleteKeyUpgrade = ::completeKeyUpgrade,
                    onBiometric = {
                        if (profile.isNotBlank() && biometricAvailable && biometricConfigured) {
                            val cipherResult = runCatching { ProfileKeyProtection.prepareBiometricDecrypt(context, profile) }; val cipher = cipherResult.getOrNull()
                            if (cipher == null) {
                                ProfileKeyProtection.clearInvalidBiometric(context, profile)
                                biometricConfigured = false
                                biometricEnabled = false
                                prefs.edit().putBoolean(profileKey(profile, "biometric"), false).apply()
                                error = "Биометрический ключ недоступен.\n\n${cipherResult.exceptionOrNull()?.let { biometricDebugMessage("Подготовка биометрического входа", it) } ?: "Причина не определена"}\n\nВойдите по PIN и подключите биометрию снова."
                            } else showBiometricCryptoPrompt(activity, cipher, "Вход в KeyNode", "Подтвердите доступ к ключу хранилища",
                                onSuccess = { authenticatedCipher ->
                                    runCatching {
                                        val key = ProfileKeyProtection.finishBiometricDecrypt(profile, authenticatedCipher)
                                        openVault(profile, key)
                                    }.onFailure { error = it.message ?: "Ошибка входа" }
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
                page == Page.SETTINGS -> SettingsContent(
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
                                                }.onFailure { notice = biometricDebugMessage("Сохранение биометрической привязки", it) }
                                                dataKey.fill(0)
                                            },
                                            onFallback = { promptError -> dataKey.fill(0); ProfileKeyProtection.cancelPendingBiometric(profile); notice = if (promptError.isNotBlank()) promptError else "Настройка биометрии отменена." }
                                        )
                                    }
                                    .onFailure { dataKey.fill(0); notice = biometricDebugMessage("Создание биометрического ключа", it) }
                            }
                        }
                    },
                    onExport = { showExportDialog = true },
                    onImport = { importLauncher.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream", "*/*")) },
                    onAutofillSettings = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply { data = Uri.parse("package:${context.packageName}") }) }
                            .onFailure { notice = "Не удалось открыть настройки автозаполнения" }
                    },
                    onManagePasskeys = { passkeys = currentVault?.listPasskeySummaries().orEmpty(); page = Page.PASSKEYS },
                    onEnablePasskeys = {
                        runCatching {
                            val providerIntent = if (Build.VERSION.SDK_INT >= 35) {
                                Intent("android.settings.CREDENTIAL_PROVIDER").setData(Uri.parse("package:${context.packageName}"))
                            } else Intent(Settings.ACTION_SETTINGS)
                            context.startActivity(providerIntent)
                            if (Build.VERSION.SDK_INT < 35) notice = "Откройте Пароли и аккаунты → Поставщики учётных данных → KeyNode и включите его."
                        }.onFailure { notice = "Не удалось открыть настройки поставщиков учётных данных" }
                    },
                    onBack = { page = Page.VAULT },
                    onLock = ::lockVault,
                    onChangePin = { credentialChange = "pin"; currentCredential = ""; newCredential = ""; repeatCredential = "" },
                    onChangeRecovery = { credentialChange = "recovery"; currentCredential = ""; newCredential = ""; repeatCredential = "" }
                )
                page == Page.SECURITY -> SecurityCheckContent(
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
                page == Page.GROUPS -> GroupsContent(
                    folders = folders,
                    collections = collections,
                    onSave = { kind, name ->
                        runCatching {
                            currentVault?.saveGroup(VaultGroup(name = name, kind = kind)) ?: error("Хранилище закрыто")
                            folders = currentVault?.listGroups(GroupKind.FOLDER).orEmpty()
                            collections = currentVault?.listGroups(GroupKind.COLLECTION).orEmpty()
                            entries = currentVault?.list().orEmpty()
                        }.onFailure { notice = it.message ?: "Не удалось создать группу" }
                    },
                    onDelete = { group ->
                        runCatching {
                            currentVault?.deleteGroup(group.id, group.kind)
                            folders = currentVault?.listGroups(GroupKind.FOLDER).orEmpty()
                            collections = currentVault?.listGroups(GroupKind.COLLECTION).orEmpty()
                            entries = currentVault?.list().orEmpty()
                            selectedFolderId = selectedFolderId?.takeIf { it != group.id }
                            selectedCollectionId = selectedCollectionId?.takeIf { it != group.id }
                        }.onFailure { notice = it.message ?: "Не удалось удалить группу" }
                    },
                    onBack = { page = Page.VAULT }
                )
                page == Page.PASSKEYS -> PasskeysContent(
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
                page == Page.EDITOR -> EntryEditorScreen(
                    old = editing, folders = folders, collections = collections,
                    onSave = { entry ->
                        runCatching {
                            currentVault?.save(entry) ?: error("Хранилище не открыто")
                            entries = currentVault?.list().orEmpty()
                            folders = currentVault?.listGroups(GroupKind.FOLDER).orEmpty()
                            collections = currentVault?.listGroups(GroupKind.COLLECTION).orEmpty()
                            editing = null
                            selected = null
                            page = Page.VAULT
                            if (entry.type == EntryType.LOGIN && entry.site.isNotBlank()) coroutineScope.launch {
                                if (runCatching { FaviconStore.fetchAfterSave(context, entry.site) }.getOrDefault(false)) faviconRevision++
                            }
                        }.onFailure { notice = it.message ?: "Не удалось сохранить запись" }
                    },
                    onDismiss = { editing = null; page = if (selected != null) Page.DETAIL else Page.VAULT }
                )
                page == Page.DETAIL && selected != null -> EntryDetail(
                    entry = selected!!,
                    iconRevision = faviconRevision,
                    attachments = remember(selected!!.id, attachmentRevision) { currentVault?.listAttachments(selected!!.id).orEmpty() },
                    onAddAttachment = { pendingAttachmentEntryId = selected!!.id; addAttachmentLauncher.launch(arrayOf("*/*")) },
                    onExportAttachment = { attachment -> pendingAttachmentExport = attachment; exportAttachmentLauncher.launch(attachment.fileName) },
                    onDeleteAttachment = { attachment -> currentVault?.deleteAttachment(attachment.id); attachmentRevision++ },
                    onBack = { page = Page.VAULT; selected = null },
                    onEdit = { editing = selected; page = Page.EDITOR },
                    onDelete = {
                        currentVault?.delete(selected!!.id)
                        entries = currentVault?.list().orEmpty()
                        selected = null
                        page = Page.VAULT
                    },
                    onCopy = { value ->
                        clipboard.setText(AnnotatedString(value))
                        copiedSecret = value
                        clipboardRevision += 1
                        notice = "Скопировано в буфер обмена. KeyNode очистит его через 30 секунд, если значение не будет заменено."
                    }
                )
                else -> VaultContent(
                    entries = entries,
                    folders = folders,
                    collections = collections,
                    selectedFolderId = selectedFolderId,
                    selectedCollectionId = selectedCollectionId,
                    onFolderFilter = { selectedFolderId = it },
                    onCollectionFilter = { selectedCollectionId = it },
                    iconRevision = faviconRevision,
                    search = search,
                    onSearch = { search = it },
                    onSettings = { page = Page.SETTINGS },
                    onManageGroups = { page = Page.GROUPS },
                    onLock = ::lockVault,
                    onAdd = { editing = null; page = Page.EDITOR },
                    onOpen = { selected = it; page = Page.DETAIL },
                    onSecurityCheck = { page = Page.SECURITY }
                )
            }

            if (showExportDialog) {
                AlertDialog(
                    onDismissRequest = { showExportDialog = false },
                    title = { Text("Экспорт данных") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Открытый Excel-файл можно прочитать без KeyNode. Используйте его только в безопасном месте.")
                            OutlinedTextField(exportPassword, { exportPassword = it }, label = { Text("Пароль для .kbx (не менее 10 символов)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                            Text("Зашифрованная копия .kbx использует пароль и AES-256-GCM; её можно перенести на другое устройство.", style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    confirmButton = {
                        Column(horizontalAlignment = Alignment.End) {
                            TextButton(onClick = {
                                showExportDialog = false
                                plainExportLauncher.launch("KeyNode-export.xlsx")
                            }) { Text("Экспортировать Excel (без шифрования)") }
                            TextButton(onClick = {
                                if (exportPassword.length < 10) notice = "Пароль резервной копии должен содержать не менее 10 символов"
                                else {
                                    showExportDialog = false
                                    encryptedExportLauncher.launch("KeyNode-backup.kbx")
                                }
                            }) { Text("Экспортировать .kbx (AES-256-GCM)") }
                        }
                    },
                    dismissButton = { TextButton(onClick = { showExportDialog = false }) { Text("Отмена") } }
                )
            }
            if (credentialChange.isNotBlank()) {
                AlertDialog(
                    onDismissRequest = { if (!authBusy) credentialChange = "" },
                    title = { Text(if (credentialChange == "pin") "Сменить PIN" else "Сменить секретный код") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            OutlinedTextField(currentCredential, { currentCredential = it }, Modifier.fillMaxWidth(), label = { Text("Текущий PIN профиля") }, singleLine = true, enabled = !authBusy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                            OutlinedTextField(newCredential, { newCredential = if (credentialChange == "pin") it.filter(Char::isDigit).take(8) else it }, Modifier.fillMaxWidth(), label = { Text(if (credentialChange == "pin") "Новый PIN · 4–8 цифр" else "Новый секретный код · от 8 символов") }, singleLine = true, enabled = !authBusy, visualTransformation = PasswordVisualTransformation())
                            OutlinedTextField(repeatCredential, { repeatCredential = if (credentialChange == "pin") it.filter(Char::isDigit).take(8) else it }, Modifier.fillMaxWidth(), label = { Text("Повторите новое значение") }, singleLine = true, enabled = !authBusy, visualTransformation = PasswordVisualTransformation())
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
                                enteredNew != enteredRepeat -> notice = "Новые значения не совпадают"
                                requestedType == "pin" && (enteredNew.length !in 4..8 || enteredNew.any { !it.isDigit() }) -> notice = "PIN должен содержать 4–8 цифр"
                                requestedType == "recovery" && enteredNew.length < 8 -> notice = "Секретный код должен содержать не менее 8 символов"
                                else -> {
                                    val salt = readProfilePref(profile, "pin_salt")
                                    val hash = readProfilePref(profile, "pin_hash")
                                    val iterations = readProfilePref(profile, "pin_iterations", "210000").toIntOrNull() ?: 210000
                                    val dataKey = runCatching { currentVault?.copyDataKeyForRewrap() }.getOrNull()
                                    if (dataKey == null) {
                                        notice = "Хранилище закрыто. Снова войдите в профиль."
                                    } else {
                                        authBusy = true
                                        coroutineScope.launch {
                                            try {
                                                val currentValid = withContext(Dispatchers.Default) {
                                                    ProfileAuth.matches(enteredCurrent, salt, hash, iterations)
                                                }
                                                if (!currentValid) {
                                                    notice = "Текущий PIN неверен"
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
                    dismissButton = { TextButton(enabled = !authBusy, onClick = { credentialChange = "" }) { Text("Отмена") } }
                )
            }
            if (showImportPasswordDialog) {
                AlertDialog(
                    onDismissRequest = {
                        if (!backupBusy) {
                            showImportPasswordDialog = false
                            pendingEncryptedImport?.fill(0)
                            pendingEncryptedImport = null
                        }
                    },
                    title = { Text("Пароль резервной копии") },
                    text = { OutlinedTextField(importPassword, { importPassword = it }, enabled = !backupBusy, label = { Text("Пароль .kbx") }, singleLine = true, visualTransformation = PasswordVisualTransformation()) },
                    confirmButton = {
                        TextButton(enabled = !backupBusy, onClick = {
                            val encrypted = pendingEncryptedImport?.clone() ?: run { notice = "Файл не выбран"; return@TextButton }
                            val passphrase = importPassword.toCharArray()
                            backupBusy = true
                            coroutineScope.launch {
                                try {
                                    val importNotice = withContext(Dispatchers.IO) {
                                        val payload = try { EncryptedBackup.decryptBackup(encrypted, passphrase) }
                                        finally { passphrase.fill('\u0000') }
                                        val vault = currentVault ?: error("Хранилище не открыто")
                                        try {
                                            when (EncryptedBackup.versionOf(encrypted)) {
                                                1 -> {
                                                    val imported = ExcelWorkbook.read(ByteArrayInputStream(payload))
                                                    vault.replaceAll(imported)
                                                    "Импортировано записей: ${imported.size}. Старая копия .kbx не содержит вложений и Passkeys."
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
                                    notice = importNotice
                                    showImportPasswordDialog = false
                                    importPassword = ""
                                    pendingEncryptedImport?.fill(0)
                                    pendingEncryptedImport = null
                                } catch (t: Throwable) {
                                    notice = t.message ?: "Ошибка импорта"
                                } finally {
                                    encrypted.fill(0)
                                    passphrase.fill('\u0000')
                                    backupBusy = false
                                }
                            }
                        }) { Text(if (backupBusy) "Обработка…" else "Расшифровать и импортировать") }
                    },
                    dismissButton = { TextButton(enabled = !backupBusy, onClick = { showImportPasswordDialog = false; pendingEncryptedImport?.fill(0); pendingEncryptedImport = null }) { Text("Отмена") } }
                )
            }
            if (notice.isNotBlank()) {
                AlertDialog(
                    onDismissRequest = { notice = "" },
                    title = { Text("KeyNode") },
                    text = { Text(notice) },
                    confirmButton = { TextButton(onClick = { notice = "" }) { Text("Понятно") } }
                )
            }
        }
    }
}

@Composable
private fun AuthContent(
    screen: AuthScreen, account: String, onAccount: (String) -> Unit,
    pin: String, onPin: (String) -> Unit, repeatPin: String, onRepeatPin: (String) -> Unit,
    recovery: String, onRecovery: (String) -> Unit, newPin: String, onNewPin: (String) -> Unit,
    repeatNewPin: String, onRepeatNewPin: (String) -> Unit,
    pinVisible: Boolean, onPinVisible: () -> Unit, repeatVisible: Boolean, onRepeatVisible: () -> Unit,
    recoveryVisible: Boolean, onRecoveryVisible: () -> Unit,
    error: String, lockedUntil: Long, clockNow: Long, hasProfiles: Boolean, biometricAvailable: Boolean, busy: Boolean,
    onRegister: () -> Unit, onLogin: () -> Unit, onVerifyRecovery: () -> Unit, onResetPin: () -> Unit, onCompleteKeyUpgrade: () -> Unit,
    onBiometric: () -> Unit, onShowRegister: () -> Unit, onShowLogin: () -> Unit,
    showRecoveryInput: Boolean, onShowRecovery: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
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
                .size(96.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(scheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painterResource(com.keynode.app.R.drawable.keynode_icon_foreground),
                contentDescription = "Логотип KeyNode",
                modifier = Modifier.size(72.dp)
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
                        AuthScreen.UPGRADE_KEY -> "Обновление защиты"
                        AuthScreen.LOGIN -> "Добро пожаловать"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurface
                )
                if (screen != AuthScreen.RESET_PIN) {
                    OutlinedTextField(account, onAccount, Modifier.fillMaxWidth(), label = { Text("Логин профиля") }, singleLine = true, shape = RoundedCornerShape(16.dp))
                }
                when (screen) {
                    AuthScreen.REGISTER -> {
                        SecureField("PIN-код · 4–8 цифр", pin, onPin, pinVisible, onPinVisible, true)
                        SecureField("Повторите PIN-код", repeatPin, onRepeatPin, repeatVisible, onRepeatVisible, true)
                        SecureField("Секретный код восстановления · от 8 символов", recovery, onRecovery, recoveryVisible, onRecoveryVisible, false)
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
                        TextButton(onClick = onShowLogin) { Text("Назад ко входу") }
                    }
                    AuthScreen.RESET_PIN -> {
                        SecureField("Новый PIN · 4–8 цифр", newPin, onNewPin, pinVisible, onPinVisible, true)
                        SecureField("Повторите новый PIN", repeatNewPin, onRepeatNewPin, repeatVisible, onRepeatVisible, true)
                        Button(onClick = onResetPin, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp), enabled = !busy) { Text(if (busy) "Обновление ключа…" else "Сохранить новый PIN и войти") }
                    }
                    AuthScreen.UPGRADE_KEY -> {
                        Text("Старый ключ не был связан с PIN и восстановлением. Подтвердите секретный код, чтобы безопасно создать новый случайный ключ и перешифровать все записи.", style = MaterialTheme.typography.bodyMedium)
                        SecureField("Секретный код восстановления", recovery, onRecovery, recoveryVisible, onRecoveryVisible, false)
                        Button(onClick = onCompleteKeyUpgrade, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp), enabled = !busy) { Text(if (busy) "Перешифрование…" else "Перешифровать хранилище") }
                    }
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.height(18.dp))
        Spacer(Modifier.height(8.dp))
        Text(
            "Локальное хранилище · AES-256-GCM · Android Keystore",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
        )
    }
}

@Composable
private fun SecureField(label: String, value: String, onValue: (String) -> Unit, visible: Boolean, toggle: () -> Unit, numeric: Boolean) {
    OutlinedTextField(
        value = value,
        onValueChange = { text -> onValue(if (numeric) text.filter(Char::isDigit).take(8) else text) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultContent(
    entries: List<Entry>, folders: List<VaultGroup>, collections: List<VaultGroup>,
    selectedFolderId: String?, selectedCollectionId: String?,
    onFolderFilter: (String?) -> Unit, onCollectionFilter: (String?) -> Unit,
    iconRevision: Int, search: String, onSearch: (String) -> Unit,
    onSettings: () -> Unit, onManageGroups: () -> Unit, onLock: () -> Unit,
    onAdd: () -> Unit, onOpen: (Entry) -> Unit, onSecurityCheck: () -> Unit
) {
    val loginCount = entries.count { it.type == EntryType.LOGIN }
    val noteCount = entries.count { it.type == EntryType.SECURE_NOTE }
    val auditCount = PasswordAuditor.audit(entries).findings.size
    val scheme = MaterialTheme.colorScheme
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("KeyNode", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                        Text("Личное хранилище", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                    }
                },
                actions = {
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Настройки", tint = scheme.onSurfaceVariant) }
                    IconButton(onClick = onLock) { Icon(Icons.Default.Lock, "Заблокировать", tint = scheme.onSurfaceVariant) }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = scheme.surface,
                    titleContentColor = scheme.onSurface
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAdd,
                shape = RoundedCornerShape(20.dp),
                containerColor = scheme.primary,
                contentColor = scheme.onPrimary
            ) { Icon(Icons.Default.Add, "Добавить запись") }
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
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(16.dp),
                        border = ButtonDefaults.outlinedButtonBorder.copy(width = 1.dp)
                    ) {
                        Icon(Icons.Default.Security, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Аудит ($auditCount)")
                    }
                    OutlinedButton(
                        onClick = onManageGroups,
                        modifier = Modifier.height(48.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Default.Folder, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Папки")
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
            if (folders.isNotEmpty()) item {
                Text("Папки",fontWeight=FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) { FilterChip(selectedFolderId==null,{onFolderFilter(null)},label={Text("Все")}); folders.forEach { g -> FilterChip(selectedFolderId==g.id,{onFolderFilter(if(selectedFolderId==g.id)null else g.id)},label={Text(g.name)}) } }
            }
            if (collections.isNotEmpty()) item {
                Text("Коллекции",fontWeight=FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) { FilterChip(selectedCollectionId==null,{onCollectionFilter(null)},label={Text("Все")}); collections.forEach { g -> FilterChip(selectedCollectionId==g.id,{onCollectionFilter(if(selectedCollectionId==g.id)null else g.id)},label={Text(g.name)}) } }
            }
            val filtered = entries.filter { e -> (selectedFolderId==null || e.folderId==selectedFolderId) && (selectedCollectionId==null || e.collectionId==selectedCollectionId) && (search.isBlank() || e.title.contains(search,true) || e.username.contains(search,true) || e.site.contains(search,true) || e.note.contains(search,true) || e.folderName.contains(search,true) || e.collectionName.contains(search,true)) }
            if(filtered.isEmpty()) item { Box(Modifier.fillMaxWidth().height(220.dp),contentAlignment=Alignment.Center) { Column(horizontalAlignment=Alignment.CenterHorizontally) { Text(if(search.isBlank())"Хранилище пусто" else "Ничего не найдено",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold); Text(if(search.isBlank())"Добавьте первый пароль или заметку" else "Попробуйте изменить запрос",color=MaterialTheme.colorScheme.onSurfaceVariant) } } }
            else items(filtered,key={it.id}) { entry ->
                Card(
                    Modifier.fillMaxWidth().clickable { onOpen(entry) },
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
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
                                maxLines = 1
                            )
                            Text(
                                if (entry.type == EntryType.SECURE_NOTE) "Защищённая заметка"
                                else entry.username.ifBlank { "Без логина" },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1
                            )
                            if (entry.type == EntryType.LOGIN && entry.site.isNotBlank()) {
                                Text(
                                    entry.site,
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            }
                            val labels = listOf(entry.folderName, entry.collectionName).filter { it.isNotBlank() }.joinToString(" · ")
                            if (labels.isNotBlank()) {
                                Text(
                                    labels,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                    maxLines = 1
                                )
                            }
                        }
                        Icon(
                            Icons.Default.ArrowBack,
                            contentDescription = null,
                            modifier = Modifier.rotate(180f).size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                }
            }
        }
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
                contentDescription = "Иконка ${entry.title}",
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

@Composable
private fun EntryDetail(
    entry: Entry, iconRevision: Int, attachments: List<AttachmentInfo>,
    onAddAttachment: () -> Unit, onExportAttachment: (AttachmentInfo) -> Unit,
    onDeleteAttachment: (AttachmentInfo) -> Unit,
    onBack: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onCopy: (String) -> Unit
) {
    val context = LocalContext.current
    var showPassword by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp).navigationBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text("Данные записи", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "Редактировать") }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Удалить") }
        }
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            EntryIcon(entry, Modifier.size(58.dp), iconRevision)
            Text(entry.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
        if (entry.type == EntryType.SECURE_NOTE) {
            DetailField("Содержимое защищённой заметки", entry.note, onCopy)
        } else {
            Card(Modifier.fillMaxWidth().padding(vertical = 5.dp), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh), elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Сайт / приложение", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                        Text(entry.site.ifBlank { "—" }, style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.clickable(enabled = !entry.site.startsWith("package:", true) && siteTitleFromAddress(entry.site).isNotBlank()) {
                                val raw = entry.site.trim()
                                val url = if (raw.contains("://")) raw else "https://$raw"
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            })
                    }
                    if (entry.site.isNotBlank()) IconButton(onClick = { onCopy(entry.site) }) { Icon(Icons.Default.ContentCopy, "Копировать") }
                }
            }
            DetailField("Логин", entry.username, onCopy)
            Card(Modifier.fillMaxWidth().padding(vertical = 5.dp), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh), elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Пароль", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (showPassword) entry.password else "••••••••••••", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        IconButton(onClick = { showPassword = !showPassword }) { Icon(if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility, "Показать пароль") }
                        IconButton(onClick = { onCopy(entry.password) }) { Icon(Icons.Default.ContentCopy, "Копировать пароль") }
                    }
                }
            }
        }
        if (entry.type == EntryType.LOGIN && entry.totpSecret.isNotBlank()) {
            val currentTotp by produceState<TotpGenerator.Code?>(initialValue = null, key1 = entry.totpSecret) {
                while (true) {
                    value = runCatching { TotpGenerator.current(entry.totpSecret) }.getOrNull()
                    delay(1_000)
                }
            }
            Card(Modifier.fillMaxWidth().padding(vertical = 5.dp), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh), elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("Код двухфакторной аутентификации", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(currentTotp?.value ?: "------", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { currentTotp?.value?.let(onCopy) }, enabled = currentTotp != null) {
                            Icon(Icons.Default.ContentCopy, "Копировать код 2FA")
                        }
                    }
                    Text(currentTotp?.let { "Новый код через ${it.secondsRemaining} с" } ?: "Не удалось прочитать секрет TOTP", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (entry.type == EntryType.LOGIN && entry.note.isNotBlank()) DetailField("Заметка", entry.note, onCopy)
        if (entry.folderName.isNotBlank() || entry.collectionName.isNotBlank()) {
            DetailField("Папка / коллекция", listOf(entry.folderName, entry.collectionName).filter { it.isNotBlank() }.joinToString(" · "), onCopy)
        }
        Card(Modifier.fillMaxWidth().padding(vertical = 5.dp), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh), elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Зашифрованные вложения", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = onAddAttachment) { Icon(Icons.Default.AttachFile, "Добавить вложение") }
                }
                Text("Файлы хранятся во внутренней памяти только в зашифрованном виде. Экспорт создаёт расшифрованную копию вне KeyNode.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                attachments.forEach { attachment ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(attachment.fileName, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                            Text("${(attachment.sizeBytes / 1024).coerceAtLeast(1)} КБ · ${attachment.mimeType}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onExportAttachment(attachment) }) { Icon(Icons.Default.FileDownload, "Экспортировать вложение") }
                        IconButton(onClick = { onDeleteAttachment(attachment) }) { Icon(Icons.Default.Delete, "Удалить вложение") }
                    }
                }
                if (attachments.isEmpty()) Text("Пока нет вложений", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onAddAttachment, Modifier.fillMaxWidth()) { Text("Добавить файл (до 25 МБ)") }
            }
        }
    }
}

@Composable
private fun DetailField(label: String, value: String, onCopy: (String) -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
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

@Composable
private fun GroupsContent(
    folders: List<VaultGroup>, collections: List<VaultGroup>,
    onSave: (GroupKind, String) -> Unit, onDelete: (VaultGroup) -> Unit, onBack: () -> Unit
) {
    var folderDraft by remember { mutableStateOf("") }
    var collectionDraft by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp).navigationBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text("Папки и коллекции", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Text("Организация хранится локально и зашифрована вместе с остальными метаданными записей.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        SettingsCard("Папки") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(folderDraft, { folderDraft = it }, Modifier.weight(1f), label = { Text("Новая папка") }, singleLine = true)
                IconButton(onClick = { if (folderDraft.isNotBlank()) { onSave(GroupKind.FOLDER, folderDraft); folderDraft = "" } }, enabled = folderDraft.isNotBlank()) { Icon(Icons.Default.Add, "Создать папку") }
            }
            folders.forEach { group ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
                    Text(group.name, Modifier.weight(1f).padding(start = 10.dp))
                    IconButton(onClick = { onDelete(group) }) { Icon(Icons.Default.Delete, "Удалить папку") }
                }
            }
            if (folders.isEmpty()) Text("Папок пока нет", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsCard("Коллекции") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(collectionDraft, { collectionDraft = it }, Modifier.weight(1f), label = { Text("Новая коллекция") }, singleLine = true)
                IconButton(onClick = { if (collectionDraft.isNotBlank()) { onSave(GroupKind.COLLECTION, collectionDraft); collectionDraft = "" } }, enabled = collectionDraft.isNotBlank()) { Icon(Icons.Default.Add, "Создать коллекцию") }
            }
            collections.forEach { group ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.CollectionsBookmark, null, tint = MaterialTheme.colorScheme.primary)
                    Text(group.name, Modifier.weight(1f).padding(start = 10.dp))
                    IconButton(onClick = { onDelete(group) }) { Icon(Icons.Default.Delete, "Удалить коллекцию") }
                }
            }
            if (collections.isEmpty()) Text("Коллекций пока нет", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PasskeysContent(
    passkeys: List<PasskeySummary>,
    onDelete: (PasskeySummary) -> Unit,
    onEnable: () -> Unit,
    onBack: () -> Unit
) {
    var pendingDelete by remember { mutableStateOf<PasskeySummary?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp).navigationBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text("Passkeys", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Text(
            "Passkeys хранятся в зашифрованном профиле. Доступ к закрытому ключу требует сильной биометрии при каждом использовании. Поддерживаются только ES256 и проверенные нативные Android-приложения с Digital Asset Links; браузеры пока не включены.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = onEnable, Modifier.fillMaxWidth()) { Text("Настроить системного поставщика") }
        if (passkeys.isEmpty()) {
            SettingsCard("Пока нет сохранённых Passkeys") {
                Text("Сначала подключите KeyNode в настройках Android. Затем поддерживаемое нативное приложение сможет предложить создать Passkey для своего домена. Для сайтов в браузере поддержка пока отключена.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            SettingsCard("Сохранённые ключи · ${passkeys.size}") {
                passkeys.forEach { item ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Fingerprint, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(item.rpId, fontWeight = FontWeight.SemiBold)
                            Text(item.userName.ifBlank { item.displayName }, style = MaterialTheme.typography.bodySmall)
                            Text("Создан: ${java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.getDefault()).format(java.util.Date(item.createdAt))}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { pendingDelete = item }) { Icon(Icons.Default.Delete, "Удалить Passkey") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить Passkey?") },
            text = { Text("Ключ для ${item.rpId} будет удалён из текущего профиля KeyNode. Удалите также Passkey в аккаунте самого сервиса, если хотите полностью закрыть возможность входа этим ключом.") },
            confirmButton = { TextButton(onClick = { onDelete(item); pendingDelete = null }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun SecurityCheckContent(
    entries: List<Entry>, breachResults: Map<Long, PwnedPasswords.Result>, breachCheckBusy: Boolean,
    onCheckBreaches: () -> Unit, onBack: () -> Unit
) {
    val report = remember(entries) { PasswordAuditor.audit(entries) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp).navigationBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text("Проверка безопасности", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh), elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${report.totalEntries} записей проверено", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("${report.weakCount} записей со слабыми паролями · ${report.reusedCount} записей используют повторяющиеся пароли")
                Text("Проверка выполняется локально. Пароли и их хеши не отправляются в интернет.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(Modifier.fillMaxWidth().padding(top = 14.dp), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("Известные утечки паролей", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Необязательная онлайн-проверка через Have I Been Pwned. KeyNode отправляет только первые 5 символов SHA-1-хеша; полный пароль и полный хеш остаются на устройстве. Проверка начинается только после нажатия.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Button(onClick = onCheckBreaches, enabled = !breachCheckBusy && entries.any { it.type == EntryType.LOGIN && it.password.isNotEmpty() }, modifier = Modifier.fillMaxWidth()) {
                    if (breachCheckBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Security, null)
                    Spacer(Modifier.width(8.dp)); Text(if (breachCheckBusy) "Проверка…" else "Проверить известные утечки")
                }
                if (breachResults.isNotEmpty()) {
                    val exposed = breachResults.values.count { it.compromised }
                    Text("Проверено: ${breachResults.size} · найдено скомпрометированных: $exposed", fontWeight = FontWeight.SemiBold)
                    entries.filter { breachResults.containsKey(it.id) }.forEach { entry ->
                        val result = breachResults[entry.id] ?: return@forEach
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, fontWeight = FontWeight.Medium)
                                Text(if (result.compromised) "Есть в базе ${result.prevalence} раз" else "Совпадение не найдено", color = if (result.compromised) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        if (report.findings.isEmpty()) {
            Text("Проблем не найдено по локальным правилам проверки.", style = MaterialTheme.typography.titleMedium)
        } else {
            Text("Рекомендации", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            report.findings.forEach { finding ->
                Card(Modifier.fillMaxWidth().padding(vertical = 5.dp), shape = RoundedCornerShape(17.dp)) {
                    Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(finding.title, fontWeight = FontWeight.SemiBold)
                        val descriptions = finding.reasons.map { reason ->
                            when (reason) {
                                PasswordFindingReason.SHORT -> "Короче 12 символов"
                                PasswordFindingReason.LOW_DIVERSITY -> "Мало разнообразных символов или повторяющийся шаблон"
                                PasswordFindingReason.COMMON_PATTERN -> "Распространённый или простой пароль"
                                PasswordFindingReason.REUSED -> "Такой же пароль используется в другой записи"
                            }
                        }
                        descriptions.forEach { Text("• $it", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsContent(
    dark: Boolean, onDark: (Boolean) -> Unit, autoLock: Int, onAutoLock: (Int) -> Unit,
    biometric: Boolean, biometricAvailable: Boolean, onBiometric: (Boolean) -> Unit,
    onExport: () -> Unit, onImport: () -> Unit, onAutofillSettings: () -> Unit,
    onManagePasskeys: () -> Unit, onEnablePasskeys: () -> Unit,
    onBack: () -> Unit, onLock: () -> Unit,
    onChangePin: () -> Unit, onChangeRecovery: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp).navigationBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text("Настройки", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
        SettingsCard("Внешний вид") {
            SettingSwitch("Тёмная тема", dark, onDark)
        }
        SettingsCard("Защита") {
            SettingSwitch("Предлагать биометрию при входе", biometric, onBiometric, enabled = biometricAvailable || biometric)
            Text("Доступность устройства: ${if (biometricAvailable) "BIOMETRIC_STRONG доступна" else "сильная биометрия не настроена"}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text("При включении PIN-ключ будет дополнительно обёрнут ключом Android Keystore, который требует подтверждения биометрией при каждом использовании. Если биометрия будет переустановлена, потребуется вход по PIN и повторная настройка.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onChangePin, Modifier.fillMaxWidth()) { Text("Сменить PIN-код") }
            OutlinedButton(onClick = onChangeRecovery, Modifier.fillMaxWidth()) { Text("Сменить секретный код") }
            Text("Автоблокировка", fontWeight = FontWeight.SemiBold)
            val options = listOf(1, 5, 10, 15, 30, 0)
            options.forEach { value ->
                Row(Modifier.fillMaxWidth().clickable { onAutoLock(value) }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = autoLock == value, onClick = { onAutoLock(value) })
                    Text(if (value == 0) "При каждом сворачивании" else "Через $value мин.")
                }
            }
        }
        SettingsCard("Резервное копирование") {
            Text("Открытый Excel и зашифрованная копия KeyNode (.kbx). Импорт проходит полную проверку до замены текущих записей.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onExport, Modifier.fillMaxWidth()) { Text("Экспортировать данные") }
            OutlinedButton(onClick = onImport, Modifier.fillMaxWidth()) { Text("Импортировать XLSX / KBX") }
        }
        SettingsCard("Автозаполнение") {
            Text("KeyNode может предложить сохранённые логины и пароли через системный Autofill Android. Перед выдачей данных нужно подтвердить источник, а затем пройти биометрию или ввести PIN.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Для сайтов используется точное совпадение домена, для приложений — точное совпадение package ID. Поддомены и похожие адреса автоматически не считаются совпадением. Связь сайта и приложения через Digital Asset Links пока не проверяется: перед каждым заполнением проверьте показанные домен и package ID.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onAutofillSettings, Modifier.fillMaxWidth()) { Text("Включить KeyNode в настройках Android") }
        }
        SettingsCard("Passkeys / WebAuthn") {
            Text("KeyNode зарегистрирован как системный поставщик Passkeys для Android 14+. Для нативных приложений проверяется Digital Asset Links и подпись вызывающего приложения; браузерные вызовы пока намеренно отклоняются до настройки и аудита allowlist доверенных браузеров.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onManagePasskeys, Modifier.fillMaxWidth()) { Text("Управление Passkeys") }
            Button(onClick = onEnablePasskeys, Modifier.fillMaxWidth()) { Text("Подключить KeyNode как поставщик Passkeys") }
        }
        SettingsCard("Сеанс") {
            OutlinedButton(onClick = onLock, Modifier.fillMaxWidth()) { Icon(Icons.Default.Lock, null); Spacer(Modifier.width(8.dp)); Text("Заблокировать и выйти") }
        }
        Spacer(Modifier.height(20.dp))
        Text("KeyNode · локальное хранилище", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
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
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
        )
        Switch(checked, onChecked, enabled = enabled)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryEditorScreen(old: Entry?, folders: List<VaultGroup>, collections: List<VaultGroup>, onSave: (Entry) -> Unit, onDismiss: () -> Unit) {
    var title by remember(old?.id) { mutableStateOf(old?.title.orEmpty()) }
    var site by remember(old?.id) { mutableStateOf(old?.site.orEmpty()) }
    var username by remember(old?.id) { mutableStateOf(old?.username.orEmpty()) }
    var password by remember(old?.id) { mutableStateOf(old?.password.orEmpty()) }
    var note by remember(old?.id) { mutableStateOf(old?.note.orEmpty()) }
    var totpSecret by remember(old?.id) { mutableStateOf(old?.totpSecret.orEmpty()) }
    var type by remember(old?.id) { mutableStateOf(old?.type ?: EntryType.LOGIN) }
    var folderName by remember(old?.id) { mutableStateOf(old?.folderName.orEmpty()) }
    var collectionName by remember(old?.id) { mutableStateOf(old?.collectionName.orEmpty()) }
    var folderMenu by remember { mutableStateOf(false) }; var collectionMenu by remember { mutableStateOf(false) }; var visible by remember { mutableStateOf(false) }; var validation by remember { mutableStateOf("") }
    Scaffold(topBar={ TopAppBar(title={Text(if(old==null)"Новая запись" else "Редактирование")},navigationIcon={IconButton(onClick=onDismiss){Icon(Icons.Default.ArrowBack,"Назад")}}) },bottomBar={
        Surface(tonalElevation=4.dp) { Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) { OutlinedButton(onClick=onDismiss,modifier=Modifier.weight(1f)) { Text("Отмена") }; Button(onClick={
            when { title.isBlank()->validation="Укажите название"; type==EntryType.SECURE_NOTE && note.isBlank()->validation="Введите текст заметки"; type==EntryType.LOGIN && site.isBlank()->validation="Укажите URL или package"; type==EntryType.LOGIN && password.isBlank()->validation="Укажите пароль"; else -> { val normalized=if(type==EntryType.LOGIN)runCatching{if(totpSecret.isBlank())"" else TotpGenerator.extractSecret(totpSecret)}.getOrElse{validation=it.message?:"Неверный секрет 2FA";return@Button}else ""; onSave(if(type==EntryType.SECURE_NOTE)Entry(id=old?.id?:0L,title=title.trim(),note=note.trim(),type=type,folderName=folderName,collectionName=collectionName) else Entry(id=old?.id?:0L,title=title.trim(),site=site.trim(),username=username,password=password,note=note,totpSecret=normalized,type=type,folderName=folderName,collectionName=collectionName)) }
            }
        },modifier=Modifier.weight(1f)){Text("Сохранить")} } }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal=18.dp,vertical=12.dp).navigationBarsPadding(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Card(shape=RoundedCornerShape(20.dp)) { Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) { Text("Тип",fontWeight=FontWeight.SemiBold); Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { FilterChip(type==EntryType.LOGIN,{type=EntryType.LOGIN},label={Text("Логин и пароль")}); FilterChip(type==EntryType.SECURE_NOTE,{type=EntryType.SECURE_NOTE},label={Text("Заметка")}) } } }
            OutlinedTextField(title,{title=it},Modifier.fillMaxWidth(),label={Text("Название")},singleLine=true,shape=RoundedCornerShape(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { folderMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (folderName.isBlank()) "Без папки" else folderName, maxLines = 1)
                    }
                    DropdownMenu(expanded = folderMenu, onDismissRequest = { folderMenu = false }) {
                        DropdownMenuItem(text = { Text("Без папки") }, onClick = {
                            folderName = ""
                            folderMenu = false
                        })
                        folders.forEach { group ->
                            DropdownMenuItem(text = { Text(group.name) }, onClick = {
                                folderName = group.name
                                folderMenu = false
                            })
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { collectionMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (collectionName.isBlank()) "Без коллекции" else collectionName, maxLines = 1)
                    }
                    DropdownMenu(expanded = collectionMenu, onDismissRequest = { collectionMenu = false }) {
                        DropdownMenuItem(text = { Text("Без коллекции") }, onClick = {
                            collectionName = ""
                            collectionMenu = false
                        })
                        collections.forEach { group ->
                            DropdownMenuItem(text = { Text(group.name) }, onClick = {
                                collectionName = group.name
                                collectionMenu = false
                            })
                        }
                    }
                }
            }
            if(type==EntryType.LOGIN){
                OutlinedTextField(site,{newSite->val oldGenerated=siteTitleFromAddress(site);site=newSite;val generated=siteTitleFromAddress(newSite);if(generated.isNotBlank()&&(title.isBlank()||title==oldGenerated))title=generated},Modifier.fillMaxWidth(),label={Text("URL сайта или package")},placeholder={Text("https://example.com")},singleLine=true,shape=RoundedCornerShape(16.dp))
                OutlinedTextField(username,{username=it},Modifier.fillMaxWidth(),label={Text("Логин (необязательно)")},singleLine=true,shape=RoundedCornerShape(16.dp))
                OutlinedTextField(password,{password=it},Modifier.fillMaxWidth(),label={Text("Пароль")},singleLine=true,visualTransformation=if(visible)VisualTransformation.None else PasswordVisualTransformation(),trailingIcon={IconButton(onClick={visible=!visible}){Icon(if(visible)Icons.Default.VisibilityOff else Icons.Default.Visibility,"Показать пароль")}},shape=RoundedCornerShape(16.dp))
                OutlinedButton(onClick={password=PasswordGenerator.generate(length=20)},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp)){Text("Сгенерировать надёжный пароль")}
                OutlinedTextField(note,{note=it},Modifier.fillMaxWidth(),label={Text("Заметка (необязательно)")},minLines=3,shape=RoundedCornerShape(16.dp))
                OutlinedTextField(totpSecret,{totpSecret=it},Modifier.fillMaxWidth(),label={Text("Секрет 2FA (необязательно)")},minLines=2,shape=RoundedCornerShape(16.dp))
            }else OutlinedTextField(note,{note=it},Modifier.fillMaxWidth(),label={Text("Текст заметки")},minLines=6,shape=RoundedCornerShape(16.dp))
            if(validation.isNotBlank())Text(validation,color=MaterialTheme.colorScheme.error)
        }
    }
}

private fun readBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8_192)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        require(total <= maxBytes) { "Файл превышает допустимый размер ${(maxBytes / (1024 * 1024))} МБ" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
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


private fun biometricDebugMessage(stage: String, throwable: Throwable): String {
    val chain = generateSequence(throwable) { it.cause }.take(5).joinToString("\n") { t -> "${t::class.java.name}: ${t.message ?: "без сообщения"}" }
    val stack = throwable.stackTrace.take(12).joinToString("\n") { "at $it" }
    return "DEBUG BIOMETRY\nЭтап: $stage\n$chain\n\nStack trace:\n$stack"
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
        onFallback("DEBUG BIOMETRY\nBIOMETRIC_STRONG availability code=$availability")
        return
    }
    val executor: Executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            super.onAuthenticationSucceeded(result)
            val authenticatedCipher = result.cryptoObject?.cipher
            if (authenticatedCipher == null) onFallback("DEBUG BIOMETRY\nCryptoObject cipher отсутствует в AuthenticationResult") else onSuccess(authenticatedCipher)
        }
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            super.onAuthenticationError(errorCode, errString)
            onFallback("DEBUG BIOMETRY\nBiometricPrompt errorCode=$errorCode\nСообщение: $errString")
        }
        override fun onAuthenticationFailed() { super.onAuthenticationFailed() }
    })
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        .setNegativeButtonText("Использовать PIN")
        .build()
    prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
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
