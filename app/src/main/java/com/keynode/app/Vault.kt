package com.keynode.app

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.io.*
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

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
        db.rawQuery("PRAGMA secure_delete=ON", null).use { cursor -> cursor.moveToFirst() }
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
                "entry_type TEXT NOT NULL DEFAULT 'LOGIN'," +
                "folder_id TEXT NOT NULL DEFAULT ''," +
                "collection_id TEXT NOT NULL DEFAULT ''" +
                ")"
        )
        createAuxiliaryTables(db)
    }

    private fun createAuxiliaryTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS vault_groups(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_vault_groups_kind ON vault_groups(kind)")
        db.execSQL("CREATE TABLE IF NOT EXISTS attachments(" +
            "id TEXT PRIMARY KEY NOT NULL, entry_id INTEGER NOT NULL, file_name TEXT NOT NULL, mime_type TEXT NOT NULL, byte_size INTEGER NOT NULL, " +
            "FOREIGN KEY(entry_id) REFERENCES entries(id) ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_attachments_entry ON attachments(entry_id)")
        db.execSQL("CREATE TABLE IF NOT EXISTS passkeys(" +
            "id TEXT PRIMARY KEY NOT NULL, rp_id TEXT NOT NULL, credential_id TEXT NOT NULL, user_handle TEXT NOT NULL, " +
            "user_name TEXT NOT NULL, display_name TEXT NOT NULL, private_key TEXT NOT NULL, public_key TEXT NOT NULL, created_at INTEGER NOT NULL, sign_count INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_passkeys_created ON passkeys(created_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 3) db.execSQL("ALTER TABLE entries ADD COLUMN totp_secret TEXT NOT NULL DEFAULT ''")
        if (oldVersion < 4) db.execSQL("ALTER TABLE entries ADD COLUMN entry_type TEXT NOT NULL DEFAULT 'LOGIN'")
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE entries ADD COLUMN folder_id TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE entries ADD COLUMN collection_id TEXT NOT NULL DEFAULT ''")
        }
        createAuxiliaryTables(db)
        if (oldVersion < 8 && !hasColumn(db, "passkeys", "sign_count")) {
            db.execSQL("ALTER TABLE passkeys ADD COLUMN sign_count INTEGER NOT NULL DEFAULT 0")
        }
    }

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            while (cursor.moveToNext()) if (cursor.getString(1) == column) return true
        }
        return false
    }

    override fun list(): List<Entry> {
        val groupNames = mutableMapOf<String, Pair<GroupKind, String>>()
        readableDatabase.rawQuery("SELECT id,name,kind FROM vault_groups", null).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val kind = runCatching { GroupKind.valueOf(cursor.getString(2)) }.getOrDefault(GroupKind.FOLDER)
                groupNames[id] = kind to decrypt(cursor.getString(1))
            }
        }
        val result = mutableListOf<Entry>()
        readableDatabase.rawQuery(
            "SELECT id,title,site,username,password,note,totp_secret,entry_type,folder_id,collection_id FROM entries ORDER BY id",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val folderId = cursor.getString(8).orEmpty()
                val collectionId = cursor.getString(9).orEmpty()
                result += Entry(
                    id = cursor.getLong(0),
                    title = decrypt(cursor.getString(1)),
                    site = decrypt(cursor.getString(2)),
                    username = decrypt(cursor.getString(3)),
                    password = decrypt(cursor.getString(4)),
                    note = decrypt(cursor.getString(5)),
                    totpSecret = decrypt(cursor.getString(6)),
                    type = runCatching { EntryType.valueOf(cursor.getString(7)) }.getOrDefault(EntryType.LOGIN),
                    folderId = folderId,
                    collectionId = collectionId,
                    folderName = groupNames[folderId]?.takeIf { it.first == GroupKind.FOLDER }?.second.orEmpty(),
                    collectionName = groupNames[collectionId]?.takeIf { it.first == GroupKind.COLLECTION }?.second.orEmpty()
                )
            }
        }
        return result.sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    override fun save(entry: Entry): Long {
        val folderId = resolveGroupId(GroupKind.FOLDER, entry.folderId, entry.folderName)
        val collectionId = resolveGroupId(GroupKind.COLLECTION, entry.collectionId, entry.collectionName)
        val title = encrypt(entry.title)
        val site = encrypt(entry.site)
        val username = encrypt(entry.username)
        val password = encrypt(entry.password)
        val note = encrypt(entry.note)
        val totpSecret = encrypt(entry.totpSecret)
        val db = writableDatabase
        return if (entry.id == 0L) {
            val values = ContentValues().apply {
                put("title", title)
                put("site", site)
                put("username", username)
                put("password", password)
                put("note", note)
                put("totp_secret", totpSecret)
                put("entry_type", entry.type.name)
                put("folder_id", folderId)
                put("collection_id", collectionId)
            }
            db.insertOrThrow("entries", null, values).also { refreshAutofillIndex() }
        } else {
            db.execSQL(
                "UPDATE entries SET title=?,site=?,username=?,password=?,note=?,totp_secret=?,entry_type=?,folder_id=?,collection_id=? WHERE id=?",
                arrayOf<Any>(title, site, username, password, note, totpSecret, entry.type.name, folderId, collectionId, entry.id)
            )
            entry.id.also { refreshAutofillIndex() }
        }
    }

    internal fun refreshAutofillIndex() {
        if (cleared || masterKeyMaterial == null) return
        runCatching { AutofillIndexStore.replace(appContext, profileId, list()) }
    }

    fun listGroups(kind: GroupKind): List<VaultGroup> {
        val result = mutableListOf<VaultGroup>()
        readableDatabase.rawQuery("SELECT id,name,kind FROM vault_groups WHERE kind=?", arrayOf(kind.name)).use { cursor ->
            while (cursor.moveToNext()) result += VaultGroup(cursor.getString(0), decrypt(cursor.getString(1)), kind)
        }
        return result.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    fun saveGroup(group: VaultGroup): VaultGroup {
        val cleanName = group.name.trim()
        require(cleanName.isNotBlank() && cleanName.length <= 80) { "Название группы должно содержать 1–80 символов" }
        val existing = listGroups(group.kind).firstOrNull { it.name.equals(cleanName, ignoreCase = true) && it.id != group.id }
        require(existing == null) { "Группа с таким названием уже существует" }
        val id = group.id.ifBlank { UUID.randomUUID().toString() }
        val db = writableDatabase
        val value = encrypt(cleanName)
        db.execSQL(
            "INSERT OR REPLACE INTO vault_groups(id,name,kind) VALUES(?,?,?)",
            arrayOf(id, value, group.kind.name)
        )
        return VaultGroup(id, cleanName, group.kind)
    }

    fun deleteGroup(id: String, kind: GroupKind) {
        val column = if (kind == GroupKind.FOLDER) "folder_id" else "collection_id"
        writableDatabase.beginTransaction()
        try {
            writableDatabase.execSQL("UPDATE entries SET $column='' WHERE $column=?", arrayOf(id))
            writableDatabase.delete("vault_groups", "id=? AND kind=?", arrayOf(id, kind.name))
            writableDatabase.setTransactionSuccessful()
        } finally { writableDatabase.endTransaction() }
    }

    private fun resolveGroupId(kind: GroupKind, id: String, name: String): String {
        if (id.isNotBlank()) {
            val exists = listGroups(kind).any { it.id == id }
            if (exists) return id
        }
        if (name.isBlank()) return ""
        return listGroups(kind).firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.id
            ?: saveGroup(VaultGroup(name = name.trim(), kind = kind)).id
    }

    override fun delete(id: Long) {
        val attachmentIds = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT id FROM attachments WHERE entry_id=?", arrayOf(id.toString())).use { c ->
            while (c.moveToNext()) attachmentIds += c.getString(0)
        }
        writableDatabase.delete("entries", "id=?", arrayOf(id.toString()))
        attachmentIds.forEach(::deleteAttachmentFile)
        refreshAutofillIndex()
    }

    fun deleteEntries(ids: Set<Long>) {
        val safeIds = ids.filter { it > 0L }.toSet()
        if (safeIds.isEmpty()) return
        val attachmentIds = mutableListOf<String>()
        val db = writableDatabase
        db.beginTransaction()
        try {
            safeIds.forEach { id ->
                db.rawQuery("SELECT id FROM attachments WHERE entry_id=?", arrayOf(id.toString())).use { c ->
                    while (c.moveToNext()) attachmentIds += c.getString(0)
                }
                db.delete("attachments", "entry_id=?", arrayOf(id.toString()))
                db.delete("entries", "id=?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        attachmentIds.forEach(::deleteAttachmentFile)
        refreshAutofillIndex()
    }

    fun appendImported(importedEntries: List<Entry>): Pair<Int, Int> {
        require(importedEntries.size <= 5_000) { "Превышен лимит импортируемых записей: 5000" }
        val knownByIdentity = list().associateByTo(mutableMapOf(), EntryImportMerge::identityKey)
        var inserted = 0
        var duplicates = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            importedEntries.forEach { entry ->
                val key = EntryImportMerge.identityKey(entry)
                val existing = knownByIdentity[key]
                if (existing != null) {
                    if (entry.totpSecret.isNotBlank() && entry.totpSecret != existing.totpSecret &&
                        existing.type in setOf(EntryType.LOGIN, EntryType.AUTHENTICATOR)) {
                        val encryptedTitle = if (existing.type == EntryType.AUTHENTICATOR && entry.title.isNotBlank()) {
                            encrypt(entry.title.trim())
                        } else null
                        if (encryptedTitle != null) {
                            db.execSQL(
                                "UPDATE entries SET totp_secret=?, title=? WHERE id=?",
                                arrayOf<Any?>(encrypt(entry.totpSecret), encryptedTitle, existing.id)
                            )
                            knownByIdentity[key] = existing.copy(title = entry.title.trim(), totpSecret = entry.totpSecret)
                        } else {
                            db.execSQL(
                                "UPDATE entries SET totp_secret=? WHERE id=?",
                                arrayOf<Any?>(encrypt(entry.totpSecret), existing.id)
                            )
                            knownByIdentity[key] = existing.copy(totpSecret = entry.totpSecret)
                        }
                    }
                    duplicates += 1
                    return@forEach
                }
                val folderId = resolveGroupIdInTransaction(db, GroupKind.FOLDER, entry.folderId, entry.folderName)
                val collectionId = resolveGroupIdInTransaction(db, GroupKind.COLLECTION, entry.collectionId, entry.collectionName)
                db.execSQL(
                    "INSERT INTO entries(title,site,username,password,note,totp_secret,entry_type,folder_id,collection_id) VALUES(?,?,?,?,?,?,?,?,?)",
                    arrayOf(
                        encrypt(entry.title.trim()), encrypt(entry.site.trim()), encrypt(entry.username),
                        encrypt(entry.password), encrypt(entry.note), encrypt(entry.totpSecret),
                        entry.type.name, folderId, collectionId
                    )
                )
                knownByIdentity[key] = entry
                inserted += 1
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        refreshAutofillIndex()
        return inserted to duplicates
    }

    fun replaceAllPreservingTwoFactor(importedEntries: List<Entry>) {
        require(importedEntries.size <= 5_000) { "Превышен лимит записей" }
        val merged = EntryImportMerge.preserveTwoFactor(importedEntries, list())
        replaceAll(merged)
    }

    override fun replaceAll(entries: List<Entry>) {
        require(entries.size <= 5_000) { "Превышен лимит записей" }
        val existingAttachmentIds = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT id FROM attachments", null).use { c -> while (c.moveToNext()) existingAttachmentIds += c.getString(0) }
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("attachments", null, null)
            db.delete("entries", null, null)
            db.delete("vault_groups", null, null)
            entries.forEach { entry ->
                val folderId = resolveGroupIdInTransaction(db, GroupKind.FOLDER, entry.folderId, entry.folderName)
                val collectionId = resolveGroupIdInTransaction(db, GroupKind.COLLECTION, entry.collectionId, entry.collectionName)
                db.execSQL(
                    "INSERT INTO entries(title,site,username,password,note,totp_secret,entry_type,folder_id,collection_id) VALUES(?,?,?,?,?,?,?,?,?)",
                    arrayOf(
                        encrypt(entry.title), encrypt(entry.site), encrypt(entry.username),
                        encrypt(entry.password), encrypt(entry.note), encrypt(entry.totpSecret),
                        entry.type.name, folderId, collectionId
                    )
                )
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        existingAttachmentIds.forEach(::deleteAttachmentFile)
        refreshAutofillIndex()
    }

    private fun resolveGroupIdInTransaction(db: SQLiteDatabase, kind: GroupKind, id: String, name: String): String {
        if (id.isNotBlank()) {
            db.rawQuery("SELECT id FROM vault_groups WHERE id=? AND kind=?", arrayOf(id, kind.name)).use { if (it.moveToFirst()) return id }
        }
        if (name.isBlank()) return ""
        listGroups(kind).firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.let { return it.id }
        val newId = UUID.randomUUID().toString()
        db.execSQL("INSERT INTO vault_groups(id,name,kind) VALUES(?,?,?)", arrayOf(newId, encrypt(name.trim()), kind.name))
        return newId
    }

    fun snapshotForBackup(): VaultBackupArchive.Snapshot {
        val entries = list()
        val folders = listGroups(GroupKind.FOLDER).map { it.name }
        val collections = listGroups(GroupKind.COLLECTION).map { it.name }
        val passkeys = mutableListOf<PasskeyCredential>()
        val attachments = mutableListOf<VaultBackupArchive.Attachment>()
        try {
            listPasskeySummaries().forEach { summary ->
                passkeys += getPasskey(summary.id) ?: throw IllegalStateException("Passkey не удалось прочитать")
            }
            entries.forEachIndexed { index, entry ->
                listAttachments(entry.id).forEach { info ->
                    val (_, content) = decryptAttachment(info.id)
                    attachments += VaultBackupArchive.Attachment(index, info.fileName, info.mimeType, content)
                }
            }
            return VaultBackupArchive.Snapshot(entries, folders, collections, passkeys, attachments).also(VaultBackupArchive::validate)
        } catch (t: Throwable) {
            passkeys.forEach { it.privateKeyPkcs8.fill(0); it.publicKeySpki.fill(0) }
            attachments.forEach { it.bytes.fill(0) }
            throw t
        }
    }

    fun replaceFromBackup(snapshot: VaultBackupArchive.Snapshot) {
        VaultBackupArchive.validate(snapshot)
        val oldAttachmentIds = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT id FROM attachments", null).use { c -> while (c.moveToNext()) oldAttachmentIds += c.getString(0) }

        val newFiles = mutableListOf<String>()
        val stagedAttachmentIds = snapshot.attachments.map {
            val id = UUID.randomUUID().toString()
            val file = attachmentFile(id)
            file.parentFile?.mkdirs()
            try {
                FileOutputStream(file).use { output ->
                    val written = AttachmentFileCrypto.encrypt(
                        ByteArrayInputStream(it.bytes), output, getOrCreateKey(), attachmentAad(id), MAX_ATTACHMENT_BYTES
                    )
                    require(written == it.bytes.size.toLong()) { "Размер вложения изменился при восстановлении" }
                }
                newFiles += id
                id
            } catch (t: Throwable) {
                file.delete()
                newFiles.forEach(::deleteAttachmentFile)
                throw t
            }
        }

        val db = writableDatabase
        try {
            db.beginTransaction()
            try {
                db.delete("attachments", null, null)
                db.delete("entries", null, null)
                db.delete("vault_groups", null, null)
                db.delete("passkeys", null, null)

                val folderIds = snapshot.folders.associateWith { name ->
                    UUID.randomUUID().toString().also { id ->
                        db.execSQL("INSERT INTO vault_groups(id,name,kind) VALUES(?,?,?)", arrayOf(id, encrypt(name), GroupKind.FOLDER.name))
                    }
                }
                val collectionIds = snapshot.collections.associateWith { name ->
                    UUID.randomUUID().toString().also { id ->
                        db.execSQL("INSERT INTO vault_groups(id,name,kind) VALUES(?,?,?)", arrayOf(id, encrypt(name), GroupKind.COLLECTION.name))
                    }
                }

                val entryIds = snapshot.entries.map { entry ->
                    val folderId = folderIds.entries.firstOrNull { it.key.equals(entry.folderName, true) }?.value.orEmpty()
                    val collectionId = collectionIds.entries.firstOrNull { it.key.equals(entry.collectionName, true) }?.value.orEmpty()
                    db.execSQL(
                        "INSERT INTO entries(title,site,username,password,note,totp_secret,entry_type,folder_id,collection_id) VALUES(?,?,?,?,?,?,?,?,?)",
                        arrayOf(encrypt(entry.title), encrypt(entry.site), encrypt(entry.username), encrypt(entry.password),
                            encrypt(entry.note), encrypt(entry.totpSecret), entry.type.name, folderId, collectionId)
                    )
                    db.rawQuery("SELECT last_insert_rowid()", null).use { c ->
                        check(c.moveToFirst()) { "Не удалось получить id восстановленной записи" }
                        c.getLong(0)
                    }
                }

                snapshot.passkeys.forEach { key ->
                    val id = UUID.randomUUID().toString()
                    db.execSQL(
                        "INSERT INTO passkeys(id,rp_id,credential_id,user_handle,user_name,display_name,private_key,public_key,created_at,sign_count) VALUES(?,?,?,?,?,?,?,?,?,?)",
                        arrayOf<Any>(id, encrypt(key.rpId), encrypt(key.credentialId), encrypt(key.userHandle), encrypt(key.userName),
                            encrypt(key.displayName), encrypt(Base64.encodeToString(key.privateKeyPkcs8, Base64.NO_WRAP)),
                            encrypt(Base64.encodeToString(key.publicKeySpki, Base64.NO_WRAP)), key.createdAt, key.signCount)
                    )
                }

                snapshot.attachments.forEachIndexed { index, attachment ->
                    val entryId = entryIds[attachment.entryIndex]
                    val id = stagedAttachmentIds[index]
                    db.execSQL(
                        "INSERT INTO attachments(id,entry_id,file_name,mime_type,byte_size) VALUES(?,?,?,?,?)",
                        arrayOf<Any>(id, entryId, encrypt(attachment.fileName), encrypt(attachment.mimeType), attachment.bytes.size)
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (t: Throwable) {
            newFiles.forEach(::deleteAttachmentFile)
            throw t
        }
        oldAttachmentIds.forEach(::deleteAttachmentFile)
    }

    fun addAttachment(entryId: Long, fileName: String, mimeType: String, input: InputStream, maxBytes: Int = MAX_ATTACHMENT_BYTES): AttachmentInfo {
        require(entryId > 0L) { "Сначала сохраните запись" }
        readableDatabase.rawQuery("SELECT id FROM entries WHERE id=?", arrayOf(entryId.toString())).use {
            require(it.moveToFirst()) { "Запись не найдена" }
        }
        val currentTotal = readableDatabase.rawQuery("SELECT COALESCE(SUM(byte_size),0) FROM attachments", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        require(currentTotal < MAX_TOTAL_ATTACHMENT_BYTES) { "Достигнут общий лимит вложений 100 МБ" }
        require(maxBytes in 1..MAX_ATTACHMENT_BYTES) { "Некорректный лимит вложения" }
        val id = UUID.randomUUID().toString()
        val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\').filter { it >= ' ' && it != '\u007f' }.take(120).ifBlank { "attachment.bin" }
        val cleanMime = mimeType.substringBefore(';').take(120).ifBlank { "application/octet-stream" }
        val file = attachmentFile(id)
        val directory = file.parentFile ?: throw IOException("Не удалось определить каталог вложений")
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Не удалось создать защищённый каталог вложений")
        }
        try {
            val remainingTotal = MAX_TOTAL_ATTACHMENT_BYTES - currentTotal
            val allowed = minOf(maxBytes.toLong(), remainingTotal).toInt()
            require(allowed > 0) { "Достигнут общий лимит вложений 100 МБ" }
            val attachmentKey = getOrCreateKey()
            val output = FileOutputStream(file)
            val written = AttachmentFileCrypto.encrypt(
                input,
                output,
                attachmentKey,
                attachmentAad(id),
                allowed
            )
            val expectedEncryptedLength = 12L + written + 16L
            require(file.isFile && file.length() == expectedEncryptedLength) {
                "Зашифрованный файл вложения записан не полностью"
            }
            require(currentTotal + written <= MAX_TOTAL_ATTACHMENT_BYTES) {
                "Достигнут общий лимит вложений 100 МБ"
            }
            writableDatabase.execSQL(
                "INSERT INTO attachments(id,entry_id,file_name,mime_type,byte_size) VALUES(?,?,?,?,?)",
                arrayOf<Any>(id, entryId, encrypt(cleanName), encrypt(cleanMime), written)
            )
            return AttachmentInfo(id, entryId, cleanName, cleanMime, written)
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }

    fun listAttachments(entryId: Long): List<AttachmentInfo> {
        val result = mutableListOf<AttachmentInfo>()
        readableDatabase.rawQuery("SELECT id,entry_id,file_name,mime_type,byte_size FROM attachments WHERE entry_id=? ORDER BY rowid", arrayOf(entryId.toString())).use { c ->
            while (c.moveToNext()) result += AttachmentInfo(c.getString(0), c.getLong(1), decrypt(c.getString(2)), decrypt(c.getString(3)), c.getLong(4))
        }
        return result
    }

    fun decryptAttachment(id: String): Pair<AttachmentInfo, ByteArray> {
        val metadata = readableDatabase.rawQuery(
            "SELECT id,entry_id,file_name,mime_type,byte_size FROM attachments WHERE id=?", arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst()) throw IllegalArgumentException("Вложение не найдено")
            AttachmentInfo(c.getString(0), c.getLong(1), decrypt(c.getString(2)), decrypt(c.getString(3)), c.getLong(4))
        }
        require(metadata.sizeBytes in 1..MAX_ATTACHMENT_BYTES.toLong()) { "Некорректный размер вложения" }
        val file = attachmentFile(id)
        require(file.isFile && file.length() <= MAX_ATTACHMENT_BYTES + 12L + 16L) { "Зашифрованный файл вложения отсутствует или повреждён" }
        val bytes = FileInputStream(file).use { raw ->
            AttachmentFileCrypto.decrypt(raw, getOrCreateKey(), attachmentAad(id), MAX_ATTACHMENT_BYTES, metadata.sizeBytes)
        }
        return metadata to bytes
    }

    fun deleteAttachment(id: String) {
        writableDatabase.delete("attachments", "id=?", arrayOf(id))
        deleteAttachmentFile(id)
    }

    private fun attachmentAad(id: String) = "KeyNodeAttachment:${profileToken(profileId)}:$id:v1".toByteArray(Charsets.UTF_8)
    private fun attachmentDirectory(): File = File(appContext.filesDir, "keynode/attachments/${profileToken(profileId)}")
    private fun attachmentFile(id: String): File {
        require(id.matches(Regex("[0-9a-fA-F-]{36}"))) { "Invalid attachment id" }
        return File(attachmentDirectory(), "$id.kna")
    }
    private fun deleteAttachmentFile(id: String) { runCatching { attachmentFile(id).delete() } }

    fun savePasskey(passkey: PasskeyCredential): PasskeyCredential {
        require(passkey.rpId.isNotBlank() && passkey.credentialId.isNotBlank())
        require(passkey.privateKeyPkcs8.isNotEmpty() && passkey.publicKeySpki.isNotEmpty())
        val id = passkey.id.ifBlank { UUID.randomUUID().toString() }
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO passkeys(id,rp_id,credential_id,user_handle,user_name,display_name,private_key,public_key,created_at,sign_count) VALUES(?,?,?,?,?,?,?,?,?,?)",
            arrayOf<Any>(id, encrypt(passkey.rpId), encrypt(passkey.credentialId), encrypt(passkey.userHandle), encrypt(passkey.userName),
                encrypt(passkey.displayName), encrypt(Base64.encodeToString(passkey.privateKeyPkcs8, Base64.NO_WRAP)), encrypt(Base64.encodeToString(passkey.publicKeySpki, Base64.NO_WRAP)), passkey.createdAt, passkey.signCount)
        )
        return passkey.copy(id = id, privateKeyPkcs8 = passkey.privateKeyPkcs8.clone(), publicKeySpki = passkey.publicKeySpki.clone())
    }

    fun listPasskeySummaries(rpId: String? = null): List<PasskeySummary> {
        val result = mutableListOf<PasskeySummary>()
        readableDatabase.rawQuery(
            "SELECT id,rp_id,credential_id,user_handle,user_name,display_name,created_at,sign_count FROM passkeys",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val summary = PasskeySummary(
                    id = c.getString(0),
                    rpId = decrypt(c.getString(1)),
                    credentialId = decrypt(c.getString(2)),
                    userHandle = decrypt(c.getString(3)),
                    userName = decrypt(c.getString(4)),
                    displayName = decrypt(c.getString(5)),
                    createdAt = c.getLong(6),
                    signCount = c.getLong(7)
                )
                if (rpId == null || summary.rpId.equals(rpId, ignoreCase = true)) result += summary
            }
        }
        return result
    }

    fun getPasskey(id: String): PasskeyCredential? = readableDatabase.rawQuery(
        "SELECT id,rp_id,credential_id,user_handle,user_name,display_name,private_key,public_key,created_at,sign_count FROM passkeys WHERE id=?",
        arrayOf(id)
    ).use { c ->
        if (!c.moveToFirst()) return@use null
        PasskeyCredential(
            id = c.getString(0),
            rpId = decrypt(c.getString(1)),
            credentialId = decrypt(c.getString(2)),
            userHandle = decrypt(c.getString(3)),
            userName = decrypt(c.getString(4)),
            displayName = decrypt(c.getString(5)),
            privateKeyPkcs8 = Base64.decode(decrypt(c.getString(6)), Base64.NO_WRAP),
            publicKeySpki = Base64.decode(decrypt(c.getString(7)), Base64.NO_WRAP),
            createdAt = c.getLong(8),
            signCount = c.getLong(9)
        )
    }

    fun incrementPasskeySignCount(id: String): Long {
        val db = writableDatabase
        db.execSQL("UPDATE passkeys SET sign_count=sign_count+1 WHERE id=?", arrayOf(id))
        return db.rawQuery("SELECT sign_count FROM passkeys WHERE id=?", arrayOf(id)).use { c ->
            require(c.moveToFirst()) { "Passkey не найдена" }
            c.getLong(0)
        }
    }

    fun deletePasskey(id: String) { writableDatabase.delete("passkeys", "id=?", arrayOf(id)) }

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

    fun closeAndClear() {
        if (!cleared) {
            close()
            masterKeyMaterial?.fill(0)
            cleared = true
        }
    }

    fun copyDataKeyForRewrap(): ByteArray {
        check(!cleared) { "Хранилище закрыто" }
        return masterKeyMaterial?.clone() ?: error("Legacy vault key is not exportable")
    }

    companion object {
        private const val DATABASE_VERSION = 8
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        const val MAX_ATTACHMENT_BYTES = 25 * 1024 * 1024
        const val MAX_TOTAL_ATTACHMENT_BYTES = 100L * 1024 * 1024

        internal fun profileToken(profileId: String): String = MessageDigest
            .getInstance("SHA-256")
            .digest(profileId.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { "%02x".format(it) }
    }
}

interface VaultRepository {
    fun list(): List<Entry>
    fun save(entry: Entry): Long
    fun delete(id: Long)
    fun replaceAll(entries: List<Entry>)
}

enum class EntryType { LOGIN, SECURE_NOTE, AUTHENTICATOR }
enum class GroupKind { FOLDER, COLLECTION }

data class VaultGroup(val id: String = "", val name: String, val kind: GroupKind)
data class AttachmentInfo(val id: String, val entryId: Long, val fileName: String, val mimeType: String, val sizeBytes: Long)
data class PasskeySummary(
    val id: String, val rpId: String, val credentialId: String, val userHandle: String,
    val userName: String, val displayName: String, val createdAt: Long, val signCount: Long
)
data class PasskeyCredential(
    val id: String = "", val rpId: String, val credentialId: String, val userHandle: String,
    val userName: String, val displayName: String, val privateKeyPkcs8: ByteArray, val publicKeySpki: ByteArray,
    val createdAt: Long = System.currentTimeMillis(), val signCount: Long = 0L
)

data class Entry(
    val id: Long = 0,
    val title: String,
    val site: String = "",
    val username: String = "",
    val password: String = "",
    val note: String = "",
    val totpSecret: String = "",
    val type: EntryType = EntryType.LOGIN,
    val folderId: String = "",
    val collectionId: String = "",
    val folderName: String = "",
    val collectionName: String = ""
)

object VaultSession {
    @Volatile private var activeProfileId: String? = null
    @Volatile private var activeVault: Vault? = null

    @Synchronized fun set(profile: String, vault: Vault) {
        activeProfileId = ProfileAuth.normalizeProfile(profile)
        activeVault = vault
        vault.refreshAutofillIndex()
    }

    @Synchronized fun clear() {
        activeProfileId = null
        activeVault = null
    }

    fun currentVault(): Vault? = activeVault
    fun currentProfile(): String? = activeProfileId
}
