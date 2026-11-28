package com.keynode.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Per-profile encrypted local store. The database filename and Keystore alias are
 * derived from the normalized profile id; profile names never enter SQL identifiers. */
class Vault(context: Context, profileId: String, masterKey: ByteArray? = null) : SQLiteOpenHelper(
    context.applicationContext,
    "vault_${profileToken(profileId)}.db",
    null,
    DATABASE_VERSION
), VaultRepository {
    private val appContext = context.applicationContext
    private val profileId = ProfileAuth.normalizeProfile(profileId)
    private val keyAlias = "KeyNodeVault_${profileToken(this.profileId)}"
    private val masterKeyMaterial: ByteArray? = masterKey?.clone()?.also { require(it.size == 32) { "Vault key must be 256 bits" } }
    private var cleared = false

    init { migrateLegacySingleProfileIfNeeded() }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.execSQL("PRAGMA secure_delete=ON")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE entries(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "title TEXT NOT NULL," +
                "site TEXT NOT NULL," +
                "username TEXT NOT NULL," +
                "password TEXT NOT NULL," +
                "note TEXT NOT NULL DEFAULT ''," +
                "totp_secret TEXT NOT NULL DEFAULT ''," +
                "entry_type TEXT NOT NULL DEFAULT 'LOGIN'" +
                ")"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE entries ADD COLUMN totp_secret TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE entries ADD COLUMN entry_type TEXT NOT NULL DEFAULT 'LOGIN'")
        }
    }

    override fun list(): List<Entry> {
        val result = mutableListOf<Entry>()
        readableDatabase.rawQuery(
            "SELECT id,title,site,username,password,note,totp_secret,entry_type FROM entries ORDER BY title COLLATE NOCASE",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += Entry(
                    id = cursor.getLong(0),
                    title = decrypt(cursor.getString(1)),
                    site = decrypt(cursor.getString(2)),
                    username = decrypt(cursor.getString(3)),
                    password = decrypt(cursor.getString(4)),
                    note = decrypt(cursor.getString(5)),
                    totpSecret = decrypt(cursor.getString(6)),
                    type = runCatching { EntryType.valueOf(cursor.getString(7)) }.getOrDefault(EntryType.LOGIN)
                )
            }
        }
        // Stored values are ciphertext; sort only after decrypting the labels.
        return result.sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    override fun save(entry: Entry) {
        val values = arrayOf(
            encrypt(entry.title), encrypt(entry.site), encrypt(entry.username),
            encrypt(entry.password), encrypt(entry.note), encrypt(entry.totpSecret)
        )
        val db = writableDatabase
        if (entry.id == 0L) {
            db.execSQL(
                "INSERT INTO entries(title,site,username,password,note,totp_secret,entry_type) VALUES(?,?,?,?,?,?,?)",
                values + arrayOf(entry.type.name)
            )
        } else {
            db.execSQL(
                "UPDATE entries SET title=?,site=?,username=?,password=?,note=?,totp_secret=?,entry_type=? WHERE id=?",
                arrayOf<Any>(values[0], values[1], values[2], values[3], values[4], values[5], entry.type.name, entry.id)
            )
        }
    }

    override fun delete(id: Long) {
        writableDatabase.delete("entries", "id=?", arrayOf(id.toString()))
    }

    override fun replaceAll(entries: List<Entry>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("entries", null, null)
            entries.forEach { entry ->
                db.execSQL(
                    "INSERT INTO entries(title,site,username,password,note,totp_secret,entry_type) VALUES(?,?,?,?,?,?,?)",
                    arrayOf(
                        encrypt(entry.title), encrypt(entry.site), encrypt(entry.username),
                        encrypt(entry.password), encrypt(entry.note), encrypt(entry.totpSecret), entry.type.name
                    )
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Preserve data created by the first single-profile prototype when upgrading. */
    private fun migrateLegacySingleProfileIfNeeded() {
        val legacyPrefs = appContext.getSharedPreferences("kn", Context.MODE_PRIVATE)
        val oldUser = ProfileAuth.normalizeProfile(legacyPrefs.getString("user", "") ?: "")
        val legacyFile = appContext.getDatabasePath("keynode.db")
        if (oldUser.isBlank() || oldUser != profileId || !legacyFile.exists()) return
        val migrationPrefs = appContext.getSharedPreferences("keynode_profiles", Context.MODE_PRIVATE)
        val marker = "legacy_migrated_${profileToken(profileId)}"
        if (migrationPrefs.getBoolean(marker, false)) return

        val oldKey = legacyKey() ?: throw IllegalStateException("Старый ключ не найден: миграция прежнего хранилища невозможна")
        val db = SQLiteDatabase.openDatabase(legacyFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val imported = mutableListOf<Entry>()
            db.rawQuery("SELECT id,title,site,username,password,note FROM entries ORDER BY id", null).use { cursor ->
                while (cursor.moveToNext()) {
                    imported += Entry(
                        title = decryptLegacy(cursor.getString(1), oldKey),
                        site = decryptLegacy(cursor.getString(2), oldKey),
                        username = decryptLegacy(cursor.getString(3), oldKey),
                        password = decryptLegacy(cursor.getString(4), oldKey),
                        note = decryptLegacy(cursor.getString(5), oldKey)
                    )
                }
            }
            replaceAll(imported)
            migrationPrefs.edit().putBoolean(marker, true).apply()
        } finally {
            db.close()
        }
    }

    private fun legacyKey(): SecretKey? {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return store.getKey("KeyNodeVault", null) as? SecretKey
    }

    private fun decryptLegacy(encoded: String, key: SecretKey): String {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        require(bytes.size > 12) { "Старая запись повреждена" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, bytes.copyOfRange(0, 12)))
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.iv + cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        try {
            val encrypted = Base64.decode(encoded, Base64.NO_WRAP)
            require(encrypted.size > GCM_IV_BYTES) { "Encrypted field is truncated" }
            val iv = encrypted.copyOfRange(0, GCM_IV_BYTES)
            val payload = encrypted.copyOfRange(GCM_IV_BYTES, encrypted.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(payload).toString(Charsets.UTF_8)
        } catch (e: Exception) {
            throw IllegalStateException(
                "Не удалось расшифровать хранилище. Возможно, ключ устройства был сброшен или данные повреждены.",
                e
            )
        }
    }

    private fun getOrCreateKey(): SecretKey {
        if (cleared) throw IllegalStateException("Хранилище закрыто")
        masterKeyMaterial?.let { return SecretKeySpec(it, "AES") }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    /** Zeroes the in-memory DEK and closes SQLite handles when the vault is locked. */
    fun closeAndClear() {
        if (!cleared) {
            close()
            masterKeyMaterial?.fill(0)
            cleared = true
        }
    }

    /** A short-lived copy used only to re-wrap the DEK after changing a profile credential. */
    fun copyDataKeyForRewrap(): ByteArray {
        check(!cleared) { "Хранилище закрыто" }
        return masterKeyMaterial?.clone() ?: error("Legacy vault key is not exportable")
    }

    companion object {
        private const val DATABASE_VERSION = 4
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128

        internal fun profileToken(profileId: String): String = MessageDigest
            .getInstance("SHA-256")
            .digest(profileId.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { "%02x".format(it) }
    }
}

interface VaultRepository {
    fun list(): List<Entry>
    fun save(entry: Entry)
    fun delete(id: Long)
    fun replaceAll(entries: List<Entry>)
}

enum class EntryType { LOGIN, SECURE_NOTE }

data class Entry(
    val id: Long = 0,
    val title: String,
    val site: String = "",
    val username: String = "",
    val password: String = "",
    val note: String = "",
    val totpSecret: String = "",
    val type: EntryType = EntryType.LOGIN
)
