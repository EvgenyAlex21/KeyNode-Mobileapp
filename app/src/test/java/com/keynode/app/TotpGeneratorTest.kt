package com.keynode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TotpGeneratorTest {
    private val sha1Secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"

    @Test fun rfc6238Sha1VectorMatches() {
        assertEquals("287082", TotpGenerator.current(sha1Secret, 59_000L).value)
    }

    @Test fun rfc6238Sha1EightDigitVectorMatches() {
        val uri = "otpauth://totp/RFC:sha1?secret=$sha1Secret&algorithm=SHA1&digits=8&period=30&issuer=RFC"
        assertEquals("94287082", TotpGenerator.current(uri, 59_000L).value)
    }

    @Test fun rfc6238Sha256VectorMatches() {
        val secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA"
        val uri = "otpauth://totp/RFC:sha256?secret=$secret&algorithm=SHA256&digits=8"
        assertEquals("46119246", TotpGenerator.current(uri, 59_000L).value)
    }

    @Test fun rfc6238Sha512VectorMatches() {
        val secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNA"
        val uri = "otpauth://totp/RFC:sha512?secret=$secret&algorithm=SHA512&digits=8"
        assertEquals("90693936", TotpGenerator.current(uri, 59_000L).value)
    }

    @Test fun codePeriodCountdownIsCorrect() {
        assertEquals(30, TotpGenerator.current(sha1Secret, 0L).secondsRemaining)
        assertEquals(1, TotpGenerator.current(sha1Secret, 29_000L).secondsRemaining)
    }

    @Test fun customPeriodCountdownIsCorrect() {
        val uri = "otpauth://totp/Test?secret=$sha1Secret&period=45"
        assertEquals(45, TotpGenerator.current(uri, 0L).secondsRemaining)
        assertEquals(1, TotpGenerator.current(uri, 44_000L).secondsRemaining)
    }

    @Test fun longerStandardPeriodIsAccepted() {
        val uri = "otpauth://totp/Test?secret=$sha1Secret&period=3600"
        assertEquals(3600, TotpGenerator.current(uri, 0L).secondsRemaining)
    }

    @Test fun otpauthUriMetadataIsParsed() {
        val provisioning = TotpGenerator.parse(
            "otpauth://totp/Example%20Service:alice%40example.com?secret=$sha1Secret&issuer=Example%20Service&algorithm=SHA1&digits=6&period=30"
        )
        assertEquals("Example Service", provisioning.issuer)
        assertEquals("alice@example.com", provisioning.account)
        assertEquals(6, provisioning.digits)
        assertEquals(30, provisioning.period)
    }

    @Test fun otpauthUriIsAcceptedAndMetadataPreservedForStorage() {
        val uri = "otpauth://totp/Test:user?secret=$sha1Secret&issuer=Test&digits=6"
        assertEquals("287082", TotpGenerator.current(uri, 59_000L).value)
        assertEquals(uri, TotpGenerator.normalizeForStorage(uri))
    }

    @Test fun unsupportedAlgorithmIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            TotpGenerator.current("otpauth://totp/Test?secret=$sha1Secret&algorithm=MD5")
        }
    }

    @Test fun hotpUriIsRejectedWithAnExplanation() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            TotpGenerator.current("otpauth://hotp/Test?secret=$sha1Secret&counter=0")
        }
        assertEquals(true, error.message.orEmpty().contains("HOTP"))
    }

    @Test fun unsupportedDigitsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            TotpGenerator.current("otpauth://totp/Test?secret=$sha1Secret&digits=7")
        }
    }

    @Test fun malformedSeedIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { TotpGenerator.current("not a seed!") }
        assertThrows(IllegalArgumentException::class.java) { TotpGenerator.current("ABC") }
    }
}
