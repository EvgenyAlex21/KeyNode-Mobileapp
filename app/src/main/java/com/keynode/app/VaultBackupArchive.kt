package com.keynode.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.KeyFactory
import java.security.AlgorithmParameters
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECFieldFp
import java.security.spec.X509EncodedKeySpec
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

/** Plaintext archive format that is always wrapped by EncryptedBackup before it is written to disk. */
internal object VaultBackupArchive {
    private class WipingByteArrayOutputStream : ByteArrayOutputStream() {
        fun clearSensitive() { buf.fill(0); reset() }
    }

    private val magic = byteArrayOf(0x4b, 0x4e, 0x56, 0x41, 0x55, 0x4c, 0x54, 0x00) // KNVAULT\0
    private const val VERSION = 1
    private const val MAX_ENTRIES = 5_000
    private const val MAX_GROUPS = 500
    private const val MAX_PASSKEYS = 500
    private const val MAX_ATTACHMENTS = 1_000
    private const val MAX_TOTAL_ATTACHMENT_BYTES = 100L * 1024 * 1024
    private const val MAX_EXCEL_BYTES = 20 * 1024 * 1024

    data class Attachment(val entryIndex: Int, val fileName: String, val mimeType: String, val bytes: ByteArray)
    data class Snapshot(
        val entries: List<Entry>,
        val folders: List<String>,
        val collections: List<String>,
        val passkeys: List<PasskeyCredential>,
        val attachments: List<Attachment>
    ) {
        fun clearSensitive() {
            passkeys.forEach { it.privateKeyPkcs8.fill(0); it.publicKeySpki.fill(0) }
            attachments.forEach { it.bytes.fill(0) }
        }
    }

    fun write(snapshot: Snapshot): ByteArray {
        validate(snapshot)
        val xlsxBuffer = WipingByteArrayOutputStream()
        var xlsx = ByteArray(0)
        val archiveBuffer = WipingByteArrayOutputStream()
        try {
            ExcelWorkbook.write(snapshot.entries, xlsxBuffer)
            xlsx = xlsxBuffer.toByteArray()
            require(xlsx.size <= MAX_EXCEL_BYTES) { "Таблица резервной копии слишком велика" }
            DataOutputStream(archiveBuffer).use { out ->
                out.write(magic)
                out.writeInt(VERSION)
                writeBytes(out, xlsx, MAX_EXCEL_BYTES)
                writeStringList(out, snapshot.folders, MAX_GROUPS, 80)
                writeStringList(out, snapshot.collections, MAX_GROUPS, 80)
                out.writeInt(snapshot.passkeys.size)
                snapshot.passkeys.forEach { key ->
                    writeString(out, key.rpId, 253)
                    writeString(out, key.credentialId, 2_048)
                    writeString(out, key.userHandle, 128)
                    writeString(out, key.userName, 256)
                    writeString(out, key.displayName, 256)
                    writeBytes(out, key.privateKeyPkcs8, 8_192)
                    writeBytes(out, key.publicKeySpki, 8_192)
                    out.writeLong(key.createdAt)
                    out.writeLong(key.signCount)
                }
                out.writeInt(snapshot.attachments.size)
                snapshot.attachments.forEach { attachment ->
                    out.writeInt(attachment.entryIndex)
                    writeString(out, attachment.fileName, 120)
                    writeString(out, attachment.mimeType, 120)
                    writeBytes(out, attachment.bytes, Vault.MAX_ATTACHMENT_BYTES)
                }
            }
            return archiveBuffer.toByteArray()
        } finally {
            xlsx.fill(0)
            xlsxBuffer.clearSensitive()
            archiveBuffer.clearSensitive()
        }
    }

    fun read(bytes: ByteArray): Snapshot {
        require(bytes.size <= MAX_EXCEL_BYTES + MAX_TOTAL_ATTACHMENT_BYTES + 16L * 1024 * 1024) {
            "Резервная копия превышает допустимый размер"
        }
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val header = ByteArray(magic.size)
            input.readFully(header)
            require(header.contentEquals(magic)) { "Неверный формат расширенной копии KeyNode" }
            require(input.readInt() == VERSION) { "Неподдерживаемая версия расширенной копии" }
            val xlsx = readBytes(input, MAX_EXCEL_BYTES)
            val entries = try { ExcelWorkbook.read(ByteArrayInputStream(xlsx)) } finally { xlsx.fill(0) }
            require(entries.size <= MAX_ENTRIES)
            val folders = readStringList(input, MAX_GROUPS, 80)
            val collections = readStringList(input, MAX_GROUPS, 80)
            val passkeyCount = input.readInt()
            require(passkeyCount in 0..MAX_PASSKEYS) { "Некорректное число Passkeys" }
            val passkeys = ArrayList<PasskeyCredential>(passkeyCount)
            val attachments = ArrayList<Attachment>()
            try {
                repeat(passkeyCount) {
                    val rpId = PasskeyProtocol.normalizeRpId(readString(input, 253))
                    val credentialId = readString(input, 2_048)
                    val userHandle = readString(input, 128)
                    val userName = readString(input, 256)
                    val displayName = readString(input, 256)
                    val privateKey = readBytes(input, 8_192)
                    val publicKey = readBytes(input, 8_192)
                    val createdAt = input.readLong()
                    val signCount = input.readLong()
                    passkeys += PasskeyCredential(
                        rpId = rpId, credentialId = credentialId, userHandle = userHandle,
                        userName = userName, displayName = displayName,
                        privateKeyPkcs8 = privateKey, publicKeySpki = publicKey,
                        createdAt = createdAt, signCount = signCount
                    )
                }
                val attachmentCount = input.readInt()
                require(attachmentCount in 0..MAX_ATTACHMENTS) { "Некорректное число вложений" }
                var totalAttachmentBytes = 0L
                repeat(attachmentCount) {
                    val entryIndex = input.readInt()
                    val fileName = readString(input, 120)
                    val mimeType = readString(input, 120)
                    val content = readBytes(input, Vault.MAX_ATTACHMENT_BYTES)
                    totalAttachmentBytes += content.size
                    require(totalAttachmentBytes <= MAX_TOTAL_ATTACHMENT_BYTES) { "Общий размер вложений превышает 100 МБ" }
                    attachments += Attachment(entryIndex, fileName, mimeType, content)
                }
                require(input.read() == -1) { "В конце резервной копии обнаружены лишние данные" }
                val snapshot = Snapshot(entries, folders, collections, passkeys, attachments)
                validate(snapshot)
                return snapshot
            } catch (t: Throwable) {
                passkeys.forEach { it.privateKeyPkcs8.fill(0); it.publicKeySpki.fill(0) }
                attachments.forEach { it.bytes.fill(0) }
                throw t
            }
        }
    }

    fun validate(snapshot: Snapshot) {
        require(snapshot.entries.size <= MAX_ENTRIES) { "Превышен лимит записей" }
        require(snapshot.folders.size <= MAX_GROUPS && snapshot.collections.size <= MAX_GROUPS) { "Слишком много папок или коллекций" }
        requireValidGroupNames(snapshot.folders)
        requireValidGroupNames(snapshot.collections)
        require(snapshot.passkeys.size <= MAX_PASSKEYS) { "Слишком много Passkeys" }
        val passkeyIds = HashSet<String>()
        snapshot.passkeys.forEach { passkey ->
            val rpId = PasskeyProtocol.normalizeRpId(passkey.rpId)
            val credentialRaw = Base64.getUrlDecoder().decode(passkey.credentialId)
            val userRaw = Base64.getUrlDecoder().decode(passkey.userHandle)
            try {
                require(credentialRaw.size in 16..1024 && userRaw.size in 1..64) { "Некорректный credential ID или user handle" }
                require(passkey.userName.isNotBlank() && passkey.userName.length <= 256 && passkey.displayName.length <= 256)
                require(passkey.userName.none(Char::isISOControl) && passkey.displayName.none(Char::isISOControl))
                require(passkey.createdAt >= 0 && passkey.signCount in 0..0xffff_ffffL)
                require(passkeyIds.add("$rpId:${passkey.credentialId}")) { "В копии повторяется Passkey" }
                validateKeyPair(passkey.privateKeyPkcs8, passkey.publicKeySpki)
            } finally {
                credentialRaw.fill(0)
                userRaw.fill(0)
            }
        }
        require(snapshot.attachments.size <= MAX_ATTACHMENTS) { "Слишком много вложений" }
        var total = 0L
        snapshot.attachments.forEach { attachment ->
            require(attachment.entryIndex in snapshot.entries.indices) { "Вложение связано с отсутствующей записью" }
            require(attachment.fileName.isNotBlank() && attachment.fileName.length <= 120 && attachment.fileName.none { it < ' ' || it == '/' || it == '\\' })
            require(attachment.mimeType.isNotBlank() && attachment.mimeType.length <= 120)
            require(attachment.bytes.size in 1..Vault.MAX_ATTACHMENT_BYTES) { "Некорректный размер вложения" }
            total += attachment.bytes.size
            require(total <= MAX_TOTAL_ATTACHMENT_BYTES) { "Общий размер вложений превышает 100 МБ" }
        }
        val folderNames = snapshot.folders.map { it.lowercase(Locale.ROOT) }.toSet()
        val collectionNames = snapshot.collections.map { it.lowercase(Locale.ROOT) }.toSet()
        snapshot.entries.forEach { entry ->
            require(entry.folderName.isBlank() || entry.folderName.lowercase(Locale.ROOT) in folderNames) { "У записи отсутствует папка из манифеста" }
            require(entry.collectionName.isBlank() || entry.collectionName.lowercase(Locale.ROOT) in collectionNames) { "У записи отсутствует коллекция из манифеста" }
        }
    }

    private fun validateKeyPair(privateBytes: ByteArray, publicBytes: ByteArray) {
        require(privateBytes.size in 1..8_192 && publicBytes.size in 1..8_192) { "Некорректный размер ключа Passkey" }
        val factory = KeyFactory.getInstance("EC")
        val privateKey = factory.generatePrivate(PKCS8EncodedKeySpec(privateBytes)) as? ECPrivateKey
            ?: throw IllegalArgumentException("Закрытый Passkey не является EC-ключом")
        val publicKey = factory.generatePublic(X509EncodedKeySpec(publicBytes)) as? ECPublicKey
            ?: throw IllegalArgumentException("Открытый Passkey не является EC-ключом")
        require(isP256(privateKey.params) && isP256(publicKey.params)) {
            "Поддерживаются только ключи Passkey NIST P-256 / ES256"
        }
        val probe = ByteArray(32).also(SecureRandom()::nextBytes)
        val signatureBytes = Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey)
            update(probe)
            sign()
        }
        val valid = Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey)
            update(probe)
            verify(signatureBytes)
        }
        probe.fill(0)
        signatureBytes.fill(0)
        require(valid) { "Открытый и закрытый ключи Passkey не соответствуют друг другу" }
    }

    private fun isP256(actual: ECParameterSpec): Boolean {
        val parameters = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
        val expected = parameters.getParameterSpec(ECParameterSpec::class.java)
        val actualField = actual.curve.field as? ECFieldFp ?: return false
        val expectedField = expected.curve.field as? ECFieldFp ?: return false
        return actualField.p == expectedField.p &&
            actual.curve.a == expected.curve.a && actual.curve.b == expected.curve.b &&
            actual.generator.affineX == expected.generator.affineX &&
            actual.generator.affineY == expected.generator.affineY &&
            actual.order == expected.order && actual.cofactor == expected.cofactor
    }

    private fun requireValidGroupNames(names: List<String>) {
        val unique = HashSet<String>()
        names.forEach { name ->
            val trimmed = name.trim()
            require(trimmed.isNotBlank() && trimmed.length <= 80 && trimmed == name && trimmed.none(Char::isISOControl)) { "Некорректное название папки или коллекции" }
            require(unique.add(trimmed.lowercase(Locale.ROOT))) { "Повторяется название папки или коллекции" }
        }
    }

    private fun writeStringList(out: DataOutputStream, values: List<String>, maxCount: Int, maxChars: Int) {
        require(values.size <= maxCount)
        out.writeInt(values.size)
        values.forEach { writeString(out, it, maxChars) }
    }
    private fun readStringList(input: DataInputStream, maxCount: Int, maxChars: Int): List<String> {
        val count = input.readInt()
        require(count in 0..maxCount)
        return List(count) { readString(input, maxChars) }
    }
    private fun writeString(out: DataOutputStream, value: String, maxChars: Int) {
        require(value.length <= maxChars)
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= maxChars * 4)
        writeBytes(out, bytes, maxChars * 4)
        bytes.fill(0)
    }
    private fun readString(input: DataInputStream, maxChars: Int): String {
        val bytes = readBytes(input, maxChars * 4)
        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (t: Throwable) {
            throw IllegalArgumentException("Повреждённая UTF-8 строка в резервной копии", t)
        } finally { bytes.fill(0) }
        require(text.length <= maxChars)
        return text
    }
    private fun writeBytes(out: DataOutputStream, value: ByteArray, maxBytes: Int) {
        require(value.size <= maxBytes) { "Слишком большое поле резервной копии" }
        out.writeInt(value.size)
        out.write(value)
    }
    private fun readBytes(input: DataInputStream, maxBytes: Int): ByteArray {
        val size = input.readInt()
        require(size in 0..maxBytes) { "Некорректный размер поля резервной копии" }
        return ByteArray(size).also { input.readFully(it) }
    }
}
