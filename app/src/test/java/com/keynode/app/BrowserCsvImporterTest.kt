package com.keynode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserCsvImporterTest {
    @Test
    fun importsChromiumAndCometCsvWithOptionalUsernameAndQuotedFields() {
        val csv = """name,url,username,password,note
"4PDA, форум",https://4pda.ru/forum/index.php,Login_expl,qwerty123,"first line
second line"
,https://example.org/login,,only-password,
""".toByteArray(Charsets.UTF_8)
        val result = BrowserCsvImporter.read(csv)
        assertEquals(2, result.entries.size)
        assertEquals("4PDA, форум", result.entries[0].title)
        assertEquals("Login_expl", result.entries[0].username)
        assertEquals("first line\nsecond line", result.entries[0].note)
        assertEquals("", result.entries[1].username)
        assertEquals("example.org", result.entries[1].title)
    }

    @Test
    fun importsFirefoxStyleSemicolonCsvAndIgnoresUnmappedColumns() {
        val csv = """url;username;password;httpRealm;formActionOrigin;guid
https://example.net;alice;secret;;https://example.net/login;123
""".toByteArray(Charsets.UTF_8)
        val result = BrowserCsvImporter.read(csv)
        assertEquals(';', result.detectedDelimiter)
        assertEquals(1, result.entries.size)
        assertEquals("https://example.net", result.entries.single().site)
        assertEquals("alice", result.entries.single().username)
    }

    @Test
    fun importsSafariOtpAuthAndFolderColumns() {
        val csv = """Title,URL,Username,Password,Notes,OTPAuth,Folder
Mail,https://mail.example,alice,pwd,mail account,otpauth://totp/Mail?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ,Personal
""".toByteArray(Charsets.UTF_8)
        val entry = BrowserCsvImporter.read(csv).entries.single()
        assertEquals("otpauth://totp/Mail?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", entry.totpSecret)
        assertEquals("Personal", entry.folderName)
        assertTrue(entry.note.contains("mail account"))
    }


    @Test
    fun importsBitwardenStyleLoginColumnsWithUnderscores() {
        val csv = """folder,name,login_uri,login_username,login_password,login_totp
Work,Mail,https://mail.example,alice,secret,otpauth://totp/Mail?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ
""".toByteArray(Charsets.UTF_8)
        val entry = BrowserCsvImporter.read(csv).entries.single()
        assertEquals("Mail", entry.title)
        assertEquals("https://mail.example", entry.site)
        assertEquals("alice", entry.username)
        assertEquals("secret", entry.password)
        assertEquals("Work", entry.folderName)
        assertEquals("otpauth://totp/Mail?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", entry.totpSecret)
    }


    @Test
    fun importsTypedSecureNoteCsvWithoutLoginColumns() {
        val csv = """name,entry_type,notes,folder,collection
Recovery codes,SECURE_NOTE,"codes are stored here",Personal,Important
""".toByteArray(Charsets.UTF_8)
        val entry = BrowserCsvImporter.read(csv).entries.single()
        assertEquals(EntryType.SECURE_NOTE, entry.type)
        assertEquals("Recovery codes", entry.title)
        assertEquals("codes are stored here", entry.note)
        assertEquals("Personal", entry.folderName)
        assertEquals("Important", entry.collectionName)
    }

    @Test
    fun importsLocalizedRussianBrowserCsvHeaders() {
        val csv = """Название,Адрес сайта,Логин,Пароль,Заметка
Почта,https://mail.example,alice,secret,Личный аккаунт
""".toByteArray(Charsets.UTF_8)
        val entry = BrowserCsvImporter.read(csv).entries.single()
        assertEquals("Почта", entry.title)
        assertEquals("https://mail.example", entry.site)
        assertEquals("alice", entry.username)
        assertEquals("secret", entry.password)
        assertEquals("Личный аккаунт", entry.note)
    }

    @Test
    fun rejectsCsvWithoutRequiredPasswordColumn() {
        val csv = "name,url,username\nMail,https://mail.example,alice\n".toByteArray()
        try {
            BrowserCsvImporter.read(csv)
            throw AssertionError("Expected invalid CSV to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("password"))
        }
    }
    @Test
    fun importsStandaloneAuthenticatorRecordsAndKeepsOtpUriMetadata() {
        val uri = "otpauth://totp/Example%20Service:alice%40example.com?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=Example%20Service&algorithm=SHA256&digits=8&period=45"
        val csv = """name,url,username,password,note,totp_secret,entry_type
My custom label,Example Service,alice@example.com,,,"$uri",AUTHENTICATOR
""".toByteArray(Charsets.UTF_8)
        val entry = BrowserCsvImporter.read(csv).entries.single()
        assertEquals(EntryType.AUTHENTICATOR, entry.type)
        assertEquals("My custom label", entry.title)
        assertEquals("Example Service", entry.site)
        assertEquals("alice@example.com", entry.username)
        assertEquals(uri, entry.totpSecret)
    }

    @Test
    fun infersLegacyTotpOnlyCsvRowsWithoutEntryTypeAsAuthenticators() {
        val csv = """name,url,username,password,2FA secret
Example Service,Example Service,alice@example.com,,GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ
""".toByteArray(Charsets.UTF_8)
        val entry = BrowserCsvImporter.read(csv).entries.single()
        assertEquals(EntryType.AUTHENTICATOR, entry.type)
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", entry.totpSecret)
    }

}
