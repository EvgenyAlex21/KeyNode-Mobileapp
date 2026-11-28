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
import java.io.ByteArrayInputStream
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor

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

private enum class AuthScreen { LOGIN, REGISTER, RECOVERY, RESET_PIN }
private enum class Page { VAULT, SETTINGS, DETAIL }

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
    var biometricAttempted by remember { mutableStateOf(false) }
    var biometricAvailable by remember { mutableStateOf(false) }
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
    var currentVault by remember { mutableStateOf<VaultRepository?>(null) }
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
    fun openVault(p: String) {
        val v = Vault(context, p)
        entries = v.list()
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
                notice = "Excel-файл сохранён. Он содержит пароли в открытом виде. Храните его безопасно."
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
            biometricEnabled = prefs.getBoolean(profileKey(profile, "biometric"), true)
            autoLockMinutes = prefs.getInt(profileKey(profile, "auto_lock"), 5)
            val manager = BiometricManager.from(context)
            biometricAvailable = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
        }
    }
    LaunchedEffect(authScreen, profile, biometricEnabled, biometricAvailable, biometricAttempted, unlocked, clockNow, lockedUntil) {
        if (authScreen == AuthScreen.LOGIN && !unlocked && profile.isNotBlank() && biometricEnabled && biometricAvailable && !biometricAttempted && clockNow >= lockedUntil) {
            biometricAttempted = true
            showBiometricPrompt(activity,
                onSuccess = { runCatching { openVault(profile) }.onFailure { error = it.message ?: "Не удалось открыть хранилище" } },
                onFallback = { /* PIN remains available on the login screen. */ }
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
        if (normalized.length < 3) { error = "Логин должен содержать не менее 3 символов"; return }
        if (findExistingProfile(account) != null) { error = "Профиль с таким логином уже существует"; return }
        if (pin.length !in 4..8 || pin.any { !it.isDigit() }) { error = "PIN должен содержать 4–8 цифр"; return }
        if (pin != repeatPin) { error = "PIN-коды не совпадают"; return }
        if (recoveryCode.trim().length < 8) { error = "Секретный код должен содержать не менее 8 символов"; return }
        val pinSalt = ProfileAuth.newSalt()
        val recoverySalt = ProfileAuth.newSalt()
        setProfilePref(normalized, "pin_salt", pinSalt)
        setProfilePref(normalized, "pin_hash", ProfileAuth.hashSecret(pin, pinSalt))
        setProfilePref(normalized, "pin_iterations", ProfileAuth.CURRENT_ITERATIONS.toString())
        setProfilePref(normalized, "recovery_salt", recoverySalt)
        setProfilePref(normalized, "recovery_hash", ProfileAuth.hashSecret(recoveryCode, recoverySalt))
        setProfilePref(normalized, "recovery_iterations", ProfileAuth.CURRENT_ITERATIONS.toString())
        setProfilePref(normalized, "display_name", account.trim())
        val updated = profiles + normalized
        prefs.edit().putStringSet("profiles", updated).apply()
        profiles = updated
        profile = normalized
        runCatching { openVault(normalized) }.onFailure { error = it.message ?: "Не удалось создать хранилище" }
    }

    fun loginWithPin() {
        val normalized = findExistingProfile(account)
        if (normalized == null) { error = "Профиль не найден"; return }
        profile = normalized
        val until = readLong(normalized, "locked_until")
        lockedUntil = until
        if (System.currentTimeMillis() < until) { showRecoveryInput = true; error = "Временная блокировка активна. Введите секретный код восстановления."; return }
        if (until > 0L) {
            setLong(normalized, "locked_until", 0L)
            setLong(normalized, "failed_attempts", 0L)
            lockedUntil = 0L
        }
        val pinIterations = readProfilePref(normalized, "pin_iterations", "210000").toIntOrNull() ?: 210000
        val valid = ProfileAuth.matches(
            pin,
            readProfilePref(normalized, "pin_salt"),
            readProfilePref(normalized, "pin_hash"),
            pinIterations
        )
        if (valid) {
            if (pinIterations != ProfileAuth.CURRENT_ITERATIONS) {
                val upgradedSalt = ProfileAuth.newSalt()
                setProfilePref(normalized, "pin_salt", upgradedSalt)
                setProfilePref(normalized, "pin_hash", ProfileAuth.hashSecret(pin, upgradedSalt))
                setProfilePref(normalized, "pin_iterations", ProfileAuth.CURRENT_ITERATIONS.toString())
            }
            setLong(normalized, "failed_attempts", 0)
            setLong(normalized, "locked_until", 0)
            runCatching { openVault(normalized) }.onFailure { error = it.message ?: "Не удалось открыть хранилище" }
        } else {
            val failures = (readLong(normalized, "failed_attempts").toInt() + 1)
            setLong(normalized, "failed_attempts", failures.toLong())
            if (failures >= 3) {
                val expiry = System.currentTimeMillis() + 60 * 60 * 1000L
                setLong(normalized, "locked_until", expiry)
                lockedUntil = expiry
                showRecoveryInput = true
                error = "Три неверные попытки. Хранилище заблокировано на 1 час. Используйте секретный код."
            } else error = "Неверный PIN. Осталось попыток: ${3 - failures}"
        }
    }

    fun verifyRecovery() {
        val normalized = findExistingProfile(account)
        if (normalized == null) { error = "Профиль не найден"; return }
        val recoveryIterations = readProfilePref(normalized, "recovery_iterations", "210000").toIntOrNull() ?: 210000
        val valid = ProfileAuth.matches(
            recoveryCode,
            readProfilePref(normalized, "recovery_salt"),
            readProfilePref(normalized, "recovery_hash"),
            recoveryIterations
        )
        if (valid) {
            profile = normalized
            authScreen = AuthScreen.RESET_PIN
            error = "Секретный код принят. Задайте новый PIN-код."
            recoveryNewPin = ""
            recoveryRepeatPin = ""
        } else error = "Секретный код неверен"
    }

    fun resetPin() {
        if (recoveryNewPin.length !in 4..8 || recoveryNewPin.any { !it.isDigit() }) { error = "Новый PIN должен содержать 4–8 цифр"; return }
        if (recoveryNewPin != recoveryRepeatPin) { error = "Новые PIN-коды не совпадают"; return }
        val salt = ProfileAuth.newSalt()
        setProfilePref(profile, "pin_salt", salt)
        setProfilePref(profile, "pin_hash", ProfileAuth.hashSecret(recoveryNewPin, salt))
        setProfilePref(profile, "pin_iterations", ProfileAuth.CURRENT_ITERATIONS.toString())
        setLong(profile, "failed_attempts", 0)
        setLong(profile, "locked_until", 0)
        lockedUntil = 0L
        pin = ""
        runCatching { openVault(profile) }.onFailure { error = it.message ?: "Не удалось открыть хранилище" }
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
                    hasProfiles = profiles.isNotEmpty(), biometricAvailable = biometricAvailable,
                    onRegister = ::registerProfile, onLogin = ::loginWithPin,
                    onVerifyRecovery = ::verifyRecovery, onResetPin = ::resetPin,
                    onBiometric = {
                        if (profile.isNotBlank() && biometricAvailable) showBiometricPrompt(activity,
                            onSuccess = { runCatching { openVault(profile) }.onFailure { error = it.message ?: "Ошибка входа" } },
                            onFallback = { biometricAttempted = true })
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
                        if (!enabled || biometricAvailable) {
                            biometricEnabled = enabled
                            prefs.edit().putBoolean(profileKey(profile, "biometric"), enabled).apply()
                        } else notice = "На устройстве не настроена биометрия класса BIOMETRIC_WEAK."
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
                    onOpen = { selected = it; page = Page.DETAIL }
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
                            coroutineScope.launch {
                                val fetched = runCatching {
                                    FaviconStore.fetchAfterSave(context, entry.site)
                                }.getOrDefault(false)
                                if (fetched) faviconRevision++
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
                    onDismissRequest = { credentialChange = "" },
                    title = { Text(if (credentialChange == "pin") "Сменить PIN" else "Сменить секретный код") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            OutlinedTextField(currentCredential, { currentCredential = it }, Modifier.fillMaxWidth(), label = { Text("Текущий PIN") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                            OutlinedTextField(newCredential, { newCredential = if (credentialChange == "pin") it.filter(Char::isDigit).take(8) else it }, Modifier.fillMaxWidth(), label = { Text(if (credentialChange == "pin") "Новый PIN · 4–8 цифр" else "Новый секретный код · от 8 символов") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                            OutlinedTextField(repeatCredential, { repeatCredential = if (credentialChange == "pin") it.filter(Char::isDigit).take(8) else it }, Modifier.fillMaxWidth(), label = { Text("Повторите новое значение") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val currentIterations = readProfilePref(profile, "pin_iterations", "210000").toIntOrNull() ?: 210000
                            val currentValid = ProfileAuth.matches(currentCredential, readProfilePref(profile, "pin_salt"), readProfilePref(profile, "pin_hash"), currentIterations)
                            when {
                                !currentValid -> notice = "Текущий PIN неверен"
                                newCredential != repeatCredential -> notice = "Новые значения не совпадают"
                                credentialChange == "pin" && (newCredential.length !in 4..8 || newCredential.any { !it.isDigit() }) -> notice = "PIN должен содержать 4–8 цифр"
                                credentialChange == "recovery" && newCredential.length < 8 -> notice = "Секретный код должен содержать не менее 8 символов"
                                else -> {
                                    val salt = ProfileAuth.newSalt()
                                    if (credentialChange == "pin") {
                                        setProfilePref(profile, "pin_salt", salt)
                                        setProfilePref(profile, "pin_hash", ProfileAuth.hashSecret(newCredential, salt))
                                        setProfilePref(profile, "pin_iterations", ProfileAuth.CURRENT_ITERATIONS.toString())
                                        notice = "PIN-код изменён"
                                    } else {
                                        setProfilePref(profile, "recovery_salt", salt)
                                        setProfilePref(profile, "recovery_hash", ProfileAuth.hashSecret(newCredential, salt))
                                        setProfilePref(profile, "recovery_iterations", ProfileAuth.CURRENT_ITERATIONS.toString())
                                        notice = "Секретный код восстановления изменён"
                                    }
                                    credentialChange = ""
                                }
                            }
                        }) { Text("Сохранить") }
                    },
                    dismissButton = { TextButton(onClick = { credentialChange = "" }) { Text("Отмена") } }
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
    error: String, lockedUntil: Long, clockNow: Long, hasProfiles: Boolean, biometricAvailable: Boolean,
    onRegister: () -> Unit, onLogin: () -> Unit, onVerifyRecovery: () -> Unit, onResetPin: () -> Unit,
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
                        Button(onClick = onRegister, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) { Text("Создать защищённое хранилище") }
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
                        Button(onClick = onLogin, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), enabled = remaining == 0L) { Text("Войти по PIN") }
                        if (biometricAvailable && remaining == 0L) OutlinedButton(onClick = onBiometric, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Default.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Войти по биометрии")
                        }
                        TextButton(onClick = onShowRecovery, Modifier.align(Alignment.CenterHorizontally)) { Text("Секретный код / восстановление") }
                        if (hasProfiles) TextButton(onClick = onShowRegister, Modifier.align(Alignment.CenterHorizontally)) { Text("Создать ещё один профиль") }
                    }
                    AuthScreen.RECOVERY -> {
                        SecureField("Секретный код", recovery, onRecovery, recoveryVisible, onRecoveryVisible, false)
                        Button(onClick = onVerifyRecovery, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) { Text("Проверить секретный код") }
                        TextButton(onClick = onShowLogin) { Text("Назад ко входу") }
                    }
                    AuthScreen.RESET_PIN -> {
                        SecureField("Новый PIN · 4–8 цифр", newPin, onNewPin, pinVisible, onPinVisible, true)
                        SecureField("Повторите новый PIN", repeatNewPin, onRepeatNewPin, repeatVisible, onRepeatVisible, true)
                        Button(onClick = onResetPin, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) { Text("Сохранить новый PIN и войти") }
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
    onSettings: () -> Unit, onLock: () -> Unit, onAdd: () -> Unit, onOpen: (Entry) -> Unit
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
            Text("Ваши пароли", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("${entries.size} сохранённых записей", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(search, onSearch, Modifier.fillMaxWidth(), placeholder = { Text("Поиск по названию, логину или адресу") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true, shape = RoundedCornerShape(16.dp))
            Spacer(Modifier.height(12.dp))
            val filtered = entries.filter {
                it.title.contains(search, true) || it.username.contains(search, true) || it.site.contains(search, true)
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
                                    Text(entry.username, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                                    if (entry.site.isNotBlank()) Text(entry.site, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1)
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
    val bitmap by produceState<Bitmap?>(initialValue = null, entry.site, iconRevision) {
        value = FaviconStore.loadCachedOrPackage(context, entry.site)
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
        if (entry.note.isNotBlank()) DetailField("Заметка", entry.note, onCopy)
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
            Text("Доступность: ${if (biometricAvailable) "биометрия поддерживается" else "биометрия не настроена"}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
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
    var visible by remember { mutableStateOf(false) }
    var validation by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (old == null) "Новая запись" else "Редактирование") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Название") }, singleLine = true)
                OutlinedTextField(site, { site = it }, Modifier.fillMaxWidth(), label = { Text("URL сайта или package:com.example.app") }, singleLine = true)
                OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("Логин") }, singleLine = true)
                OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(), trailingIcon = { IconButton(onClick = { visible = !visible }) { Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility, "Показать пароль") } })
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Заметка (необязательно)") }, minLines = 2)
                if (validation.isNotBlank()) Text(validation, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    title.isBlank() -> validation = "Укажите название записи"
                    site.isBlank() -> validation = "Укажите URL или пакет приложения"
                    username.isBlank() -> validation = "Укажите логин"
                    password.isBlank() -> validation = "Укажите пароль"
                    else -> onSave(Entry(old?.id ?: 0L, title.trim(), site.trim(), username, password, note))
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

private fun showBiometricPrompt(activity: ComponentActivity, onSuccess: () -> Unit, onFallback: () -> Unit) {
    val manager = BiometricManager.from(activity)
    if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) != BiometricManager.BIOMETRIC_SUCCESS) {
        onFallback()
        return
    }
    val executor: Executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            super.onAuthenticationSucceeded(result)
            onSuccess()
        }
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            super.onAuthenticationError(errorCode, errString)
            onFallback()
        }
        override fun onAuthenticationFailed() { super.onAuthenticationFailed() }
    })
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Вход в KeyNode")
        .setSubtitle("Подтвердите личность для открытия хранилища")
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        .setNegativeButtonText("Использовать PIN")
        .build()
    prompt.authenticate(info)
}
