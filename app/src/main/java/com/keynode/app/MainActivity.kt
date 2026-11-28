package com.keynode.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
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

class MainActivity : ComponentActivity() {
    internal var userInteractionListener: (() -> Unit)? = null

    override fun onUserInteraction() {
        super.onUserInteraction()
        userInteractionListener?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent { KeyNodeApp() }
    }
}

private enum class AuthScreen { LOGIN, REGISTER, RECOVERY, RESET_PIN, UPGRADE_KEY }
private enum class Page { VAULT, SETTINGS, DETAIL, SECURITY }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyNodeApp() {
    val context = LocalContext.current
    val activity = context as ComponentActivity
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
    var faviconRevision by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Entry?>(null) }
    var selected by remember { mutableStateOf<Entry?>(null) }
    var showEntryDialog by remember { mutableStateOf(false) }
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
        entries = emptyList()
        pendingRecoveryKey?.fill(0)
        pendingRecoveryKey = null
        unlocked = false
        authScreen = AuthScreen.LOGIN
        page = Page.VAULT
        selected = null
        pin = ""
        biometricAttempted = false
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
        if (uri != null) {
            runCatching {
                val passphrase = exportPassword.toCharArray()
                val xlsx = ByteArrayOutputStream().also { ExcelWorkbook.write(entries, it) }.toByteArray()
                val bytes = try { EncryptedBackup.encryptXlsx(xlsx, passphrase) } finally { passphrase.fill('\u0000') }
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: kotlin.error("Не удалось открыть файл для записи")
                exportPassword = ""
                notice = "Зашифрованная резервная копия .kbx сохранена. Для импорта потребуется её пароль."
            }.onFailure { notice = it.message ?: "Ошибка экспорта" }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { readBounded(it, 20 * 1024 * 1024) }
                    ?: kotlin.error("Не удалось прочитать выбранный файл")
                if (EncryptedBackup.isEncrypted(bytes)) {
                    pendingEncryptedImport = bytes
                    showImportPasswordDialog = true
                } else {
                    val imported = ExcelWorkbook.read(ByteArrayInputStream(bytes))
                    val vault = currentVault ?: kotlin.error("Хранилище не открыто")
                    vault.replaceAll(imported)
                    entries = vault.list()
                    notice = "Импортировано записей: ${imported.size}. Текущие записи заменены."
                }
            }.onFailure { notice = it.message ?: "Ошибка импорта" }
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
                onFallback = { ProfileKeyProtection.cancelPendingBiometric(profile) }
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
        primary = Color(0xFF85B9C8), secondary = Color(0xFFB9D7E0), background = Color(0xFF0B1220),
        surface = Color(0xFF131E30), surfaceVariant = Color(0xFF1D2A40)
    ) else lightColorScheme(
        primary = Color(0xFF14284F), secondary = Color(0xFF447F91), background = Color(0xFFF5F7FB),
        surface = Color.White, surfaceVariant = Color(0xFFEAF0F6)
    )

    MaterialTheme(colorScheme = palette, typography = Typography()) {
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
                            val cipher = runCatching { ProfileKeyProtection.prepareBiometricDecrypt(context, profile) }.getOrNull()
                            if (cipher == null) {
                                ProfileKeyProtection.clearInvalidBiometric(context, profile)
                                biometricConfigured = false
                                biometricEnabled = false
                                prefs.edit().putBoolean(profileKey(profile, "biometric"), false).apply()
                                error = "Биометрический ключ недоступен. Войдите по PIN и подключите отпечаток снова."
                            } else showBiometricCryptoPrompt(activity, cipher, "Вход в KeyNode", "Подтвердите доступ к ключу хранилища",
                                onSuccess = { authenticatedCipher ->
                                    runCatching {
                                        val key = ProfileKeyProtection.finishBiometricDecrypt(profile, authenticatedCipher)
                                        openVault(profile, key)
                                    }.onFailure { error = it.message ?: "Ошибка входа" }
                                },
                                onFallback = { ProfileKeyProtection.cancelPendingBiometric(profile); biometricAttempted = true }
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
                                                }.onFailure { notice = it.message ?: "Не удалось сохранить биометрическую привязку" }
                                                dataKey.fill(0)
                                            },
                                            onFallback = { dataKey.fill(0); ProfileKeyProtection.cancelPendingBiometric(profile); notice = "Настройка биометрии отменена." }
                                        )
                                    }
                                    .onFailure { dataKey.fill(0); notice = it.message ?: "Не удалось создать биометрический ключ" }
                            }
                        }
                    },
                    onExport = { showExportDialog = true },
                    onImport = { importLauncher.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream", "*/*")) },
                    onAutofillSettings = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply { data = Uri.parse("package:${context.packageName}") }) }
                            .onFailure { notice = "Не удалось открыть настройки автозаполнения" }
                    },
                    onBack = { page = Page.VAULT },
                    onLock = ::lockVault,
                    onChangePin = { credentialChange = "pin"; currentCredential = ""; newCredential = ""; repeatCredential = "" },
                    onChangeRecovery = { credentialChange = "recovery"; currentCredential = ""; newCredential = ""; repeatCredential = "" }
                )
                page == Page.SECURITY -> SecurityCheckContent(
                    entries = entries,
                    onBack = { page = Page.VAULT }
                )
                page == Page.DETAIL && selected != null -> EntryDetail(
                    entry = selected!!,
                    iconRevision = faviconRevision,
                    onBack = { page = Page.VAULT; selected = null },
                    onEdit = { editing = selected; showEntryDialog = true },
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
                    iconRevision = faviconRevision,
                    search = search,
                    onSearch = { search = it },
                    onSettings = { page = Page.SETTINGS },
                    onLock = ::lockVault,
                    onAdd = { editing = null; showEntryDialog = true },
                    onOpen = { selected = it; page = Page.DETAIL },
                    onSecurityCheck = { page = Page.SECURITY }
                )
            }

            if (showEntryDialog) {
                EntryEditorDialog(editing,
                    onSave = { entry ->
                        runCatching {
                            currentVault?.save(entry) ?: kotlin.error("Хранилище не открыто")
                            entries = currentVault?.list().orEmpty()
                            showEntryDialog = false
                            editing = null
                            // Fetch a website favicon only after an explicit save action.
                            if (entry.type == EntryType.LOGIN && entry.site.isNotBlank()) {
                                coroutineScope.launch {
                                    val fetched = runCatching {
                                        FaviconStore.fetchAfterSave(context, entry.site)
                                    }.getOrDefault(false)
                                    if (fetched) faviconRevision++
                                }
                            }
                        }.onFailure { notice = it.message ?: "Не удалось сохранить запись" }
                    },
                    onDismiss = { showEntryDialog = false; editing = null }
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
                    onDismissRequest = { showImportPasswordDialog = false; pendingEncryptedImport = null },
                    title = { Text("Пароль резервной копии") },
                    text = { OutlinedTextField(importPassword, { importPassword = it }, label = { Text("Пароль .kbx") }, singleLine = true, visualTransformation = PasswordVisualTransformation()) },
                    confirmButton = {
                        TextButton(onClick = {
                            runCatching {
                                val encrypted = pendingEncryptedImport ?: kotlin.error("Файл не выбран")
                                val pass = importPassword.toCharArray()
                                val xlsx = try { EncryptedBackup.decryptBackup(encrypted, pass) } finally { pass.fill('\u0000') }
                                val imported = ExcelWorkbook.read(ByteArrayInputStream(xlsx))
                                val vault = currentVault ?: kotlin.error("Хранилище не открыто")
                                vault.replaceAll(imported)
                                entries = vault.list()
                                notice = "Импортировано записей: ${imported.size}. Текущие записи заменены."
                                showImportPasswordDialog = false
                                importPassword = ""
                                pendingEncryptedImport = null
                            }.onFailure { notice = it.message ?: "Ошибка импорта" }
                        }) { Text("Расшифровать и импортировать") }
                    },
                    dismissButton = { TextButton(onClick = { showImportPasswordDialog = false; pendingEncryptedImport = null }) { Text("Отмена") } }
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
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(88.dp).clip(RoundedCornerShape(24.dp)).background(Color.White), contentAlignment = Alignment.Center) {
            Image(painterResource(com.keynode.app.R.drawable.keynode_icon_foreground), contentDescription = "Логотип KeyNode", modifier = Modifier.size(82.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("KEYNODE", fontSize = 29.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        Text("Ваши данные. Под вашим контролем.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(28.dp))
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp)) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    when (screen) {
                        AuthScreen.REGISTER -> "Создать хранилище"
                        AuthScreen.RECOVERY -> "Восстановление доступа"
                        AuthScreen.RESET_PIN -> "Новый PIN-код"
                        AuthScreen.UPGRADE_KEY -> "Обновление защиты"
                        AuthScreen.LOGIN -> "Добро пожаловать"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                if (screen != AuthScreen.RESET_PIN) {
                    OutlinedTextField(account, onAccount, Modifier.fillMaxWidth(), label = { Text("Логин профиля") }, singleLine = true)
                }
                when (screen) {
                    AuthScreen.REGISTER -> {
                        SecureField("PIN-код · 4–8 цифр", pin, onPin, pinVisible, onPinVisible, true)
                        SecureField("Повторите PIN-код", repeatPin, onRepeatPin, repeatVisible, onRepeatVisible, true)
                        SecureField("Секретный код восстановления · от 8 символов", recovery, onRecovery, recoveryVisible, onRecoveryVisible, false)
                        Button(onClick = onRegister, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp), enabled = !busy) { Text(if (busy) "Создание хранилища…" else "Создать защищённое хранилище") }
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
                        Button(onClick = onLogin, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), enabled = remaining == 0L && !busy) { Text(if (busy) "Проверка PIN…" else "Войти по PIN") }
                        if (biometricAvailable && remaining == 0L) OutlinedButton(onClick = onBiometric, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp), enabled = !busy) {
                            Icon(Icons.Default.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Войти по биометрии")
                        }
                        TextButton(onClick = onShowRecovery, Modifier.align(Alignment.CenterHorizontally)) { Text("Секретный код / восстановление") }
                        if (hasProfiles) TextButton(onClick = onShowRegister, Modifier.align(Alignment.CenterHorizontally)) { Text("Создать ещё один профиль") }
                    }
                    AuthScreen.RECOVERY -> {
                        SecureField("Секретный код", recovery, onRecovery, recoveryVisible, onRecoveryVisible, false)
                        Button(onClick = onVerifyRecovery, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), enabled = !busy) { Text(if (busy) "Проверка…" else "Проверить секретный код") }
                        TextButton(onClick = onShowLogin) { Text("Назад ко входу") }
                    }
                    AuthScreen.RESET_PIN -> {
                        SecureField("Новый PIN · 4–8 цифр", newPin, onNewPin, pinVisible, onPinVisible, true)
                        SecureField("Повторите новый PIN", repeatNewPin, onRepeatNewPin, repeatVisible, onRepeatVisible, true)
                        Button(onClick = onResetPin, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), enabled = !busy) { Text(if (busy) "Обновление ключа…" else "Сохранить новый PIN и войти") }
                    }
                    AuthScreen.UPGRADE_KEY -> {
                        Text("Старый ключ не был связан с PIN и восстановлением. Подтвердите секретный код, чтобы безопасно создать новый случайный ключ и перешифровать все записи.", style = MaterialTheme.typography.bodyMedium)
                        SecureField("Секретный код восстановления", recovery, onRecovery, recoveryVisible, onRecoveryVisible, false)
                        Button(onClick = onCompleteKeyUpgrade, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), enabled = !busy) { Text(if (busy) "Перешифрование…" else "Перешифровать хранилище") }
                    }
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("Локальное хранилище · AES-256-GCM · Android Keystore", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.NumberPassword) else KeyboardOptions.Default,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = toggle) { Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility, if (visible) "Скрыть" else "Показать") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultContent(
    entries: List<Entry>, iconRevision: Int, search: String, onSearch: (String) -> Unit,
    onSettings: () -> Unit, onLock: () -> Unit, onAdd: () -> Unit, onOpen: (Entry) -> Unit, onSecurityCheck: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Column { Text("KeyNode", fontWeight = FontWeight.Bold); Text("Личное хранилище", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                actions = {
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Настройки") }
                    IconButton(onClick = onLock) { Icon(Icons.Default.Lock, "Заблокировать") }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd, shape = RoundedCornerShape(18.dp)) { Icon(Icons.Default.Add, "Добавить запись") }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp)) {
            Text("Ваше хранилище", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("${entries.count { it.type == EntryType.LOGIN }} паролей · ${entries.count { it.type == EntryType.SECURE_NOTE }} защищённых заметок", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = onSecurityCheck, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)) {
                Text("Проверить безопасность паролей  ·  ${PasswordAuditor.audit(entries).findings.size} рекомендаций")
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(search, onSearch, Modifier.fillMaxWidth(), placeholder = { Text("Поиск по названию, логину или адресу") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true, shape = RoundedCornerShape(16.dp))
            Spacer(Modifier.height(12.dp))
            val filtered = entries.filter {
                it.title.contains(search, true) || it.username.contains(search, true) ||
                    it.site.contains(search, true) || it.note.contains(search, true)
            }
            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (search.isBlank()) "Пока нет записей" else "Ничего не найдено", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(if (search.isBlank()) "Добавьте сайт или приложение, чтобы начать" else "Измените запрос и попробуйте снова", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 100.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    items(filtered, key = { it.id }) { entry ->
                        Card(Modifier.fillMaxWidth().clickable { onOpen(entry) }, shape = RoundedCornerShape(19.dp)) {
                            Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                                EntryIcon(entry, Modifier.size(46.dp), iconRevision)
                                Column(Modifier.weight(1f).padding(start = 13.dp)) {
                                    Text(entry.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                                    Text(
                                        if (entry.type == EntryType.SECURE_NOTE) "Защищённая заметка" else entry.username,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (entry.type == EntryType.LOGIN && entry.site.isNotBlank()) Text(entry.site, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                                Text("›", fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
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
private fun EntryDetail(entry: Entry, iconRevision: Int, onBack: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onCopy: (String) -> Unit) {
    var showPassword by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад") }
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
            DetailField("Сайт / приложение", entry.site, onCopy)
            DetailField("Логин", entry.username, onCopy)
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp), shape = RoundedCornerShape(18.dp)) {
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
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp), shape = RoundedCornerShape(18.dp)) {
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
    }
}

@Composable
private fun DetailField(label: String, value: String, onCopy: (String) -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 6.dp), shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                Text(value.ifBlank { "—" }, style = MaterialTheme.typography.bodyLarge)
            }
            if (value.isNotBlank()) IconButton(onClick = { onCopy(value) }) { Icon(Icons.Default.ContentCopy, "Копировать") }
        }
    }
}

@Composable
private fun SecurityCheckContent(entries: List<Entry>, onBack: () -> Unit) {
    val report = remember(entries) { PasswordAuditor.audit(entries) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад") }
            Text("Проверка безопасности", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${report.totalEntries} записей проверено", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("${report.weakCount} записей со слабыми паролями · ${report.reusedCount} записей используют повторяющиеся пароли")
                Text("Проверка выполняется локально. Пароли и их хеши не отправляются в интернет.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
        if (report.findings.isEmpty()) {
            Text("Проблем не найдено по локальным правилам проверки.", style = MaterialTheme.typography.titleMedium)
            Text("Это не означает, что пароль не встречался в известных утечках: онлайн-проверка утечек намеренно не выполняется.", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    onBack: () -> Unit, onLock: () -> Unit,
    onChangePin: () -> Unit, onChangeRecovery: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад") }
            Text("Настройки", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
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
        SettingsCard("Сеанс") {
            OutlinedButton(onClick = onLock, Modifier.fillMaxWidth()) { Icon(Icons.Default.Lock, null); Spacer(Modifier.width(8.dp)); Text("Заблокировать и выйти") }
        }
        Spacer(Modifier.height(20.dp))
        Text("KeyNode · локальное хранилище", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 7.dp), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChecked: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChecked, enabled = enabled)
    }
}

@Composable
private fun EntryEditorDialog(old: Entry?, onSave: (Entry) -> Unit, onDismiss: () -> Unit) {
    var title by remember(old?.id) { mutableStateOf(old?.title.orEmpty()) }
    var site by remember(old?.id) { mutableStateOf(old?.site.orEmpty()) }
    var username by remember(old?.id) { mutableStateOf(old?.username.orEmpty()) }
    var password by remember(old?.id) { mutableStateOf(old?.password.orEmpty()) }
    var note by remember(old?.id) { mutableStateOf(old?.note.orEmpty()) }
    var totpSecret by remember(old?.id) { mutableStateOf(old?.totpSecret.orEmpty()) }
    var type by remember(old?.id) { mutableStateOf(old?.type ?: EntryType.LOGIN) }
    var visible by remember { mutableStateOf(false) }
    var validation by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (old == null) "Новая запись" else "Редактирование") },
        text = {
            Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("Тип записи", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = type == EntryType.LOGIN, onClick = { type = EntryType.LOGIN })
                    Text("Логин и пароль")
                    Spacer(Modifier.width(12.dp))
                    RadioButton(selected = type == EntryType.SECURE_NOTE, onClick = { type = EntryType.SECURE_NOTE })
                    Text("Защищённая заметка")
                }
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Название") }, singleLine = true)
                if (type == EntryType.LOGIN) {
                    OutlinedTextField(site, { site = it }, Modifier.fillMaxWidth(), label = { Text("URL сайта или package:com.example.app") }, singleLine = true)
                    OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("Логин") }, singleLine = true)
                    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(), trailingIcon = { IconButton(onClick = { visible = !visible }) { Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility, "Показать пароль") } })
                    OutlinedButton(onClick = { password = PasswordGenerator.generate(length = 20) }, Modifier.fillMaxWidth()) {
                        Text("Сгенерировать надёжный пароль")
                    }
                    OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Заметка (необязательно)") }, minLines = 2)
                    OutlinedTextField(totpSecret, { totpSecret = it }, Modifier.fillMaxWidth(), label = { Text("Секрет 2FA · Base32 или otpauth://totp") }, minLines = 2)
                } else {
                    OutlinedTextField(
                        note, { note = it }, Modifier.fillMaxWidth(),
                        label = { Text("Текст защищённой заметки") },
                        placeholder = { Text("Личные записи, коды восстановления, важная информация…") },
                        minLines = 5
                    )
                    Text("Содержимое хранится локально в зашифрованном хранилище и не участвует в автозаполнении паролей.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                if (validation.isNotBlank()) Text(validation, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    title.isBlank() -> validation = "Укажите название записи"
                    type == EntryType.SECURE_NOTE && note.isBlank() -> validation = "Введите текст защищённой заметки"
                    type == EntryType.LOGIN && site.isBlank() -> validation = "Укажите URL или пакет приложения"
                    type == EntryType.LOGIN && username.isBlank() -> validation = "Укажите логин"
                    type == EntryType.LOGIN && password.isBlank() -> validation = "Укажите пароль"
                    else -> {
                        val normalizedTotp = if (type == EntryType.LOGIN) runCatching {
                            if (totpSecret.isBlank()) "" else TotpGenerator.extractSecret(totpSecret)
                        }.getOrElse { validation = it.message ?: "Неверный секрет 2FA"; return@TextButton } else ""
                        val entry = if (type == EntryType.SECURE_NOTE) {
                            Entry(id = old?.id ?: 0L, title = title.trim(), note = note.trim(), type = EntryType.SECURE_NOTE)
                        } else {
                            Entry(id = old?.id ?: 0L, title = title.trim(), site = site.trim(), username = username, password = password, note = note, totpSecret = normalizedTotp, type = EntryType.LOGIN)
                        }
                        onSave(entry)
                    }
                }
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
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

private fun isPotentiallyRootedDevice(): Boolean {
    if (Build.TAGS?.contains("test-keys", ignoreCase = true) == true) return true
    val indicators = listOf(
        "/system/app/Superuser.apk", "/system/bin/su", "/system/xbin/su",
        "/sbin/su", "/data/adb/magisk", "/sbin/.magisk"
    )
    return indicators.any { path -> runCatching { File(path).exists() }.getOrDefault(false) }
}

private fun showBiometricCryptoPrompt(
    activity: ComponentActivity,
    cipher: Cipher,
    title: String,
    subtitle: String,
    onSuccess: (Cipher) -> Unit,
    onFallback: () -> Unit
) {
    val manager = BiometricManager.from(activity)
    if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
        onFallback()
        return
    }
    val executor: Executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            super.onAuthenticationSucceeded(result)
            val authenticatedCipher = result.cryptoObject?.cipher
            if (authenticatedCipher == null) onFallback() else onSuccess(authenticatedCipher)
        }
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            super.onAuthenticationError(errorCode, errString)
            onFallback()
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
