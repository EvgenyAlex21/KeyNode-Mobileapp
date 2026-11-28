package com.keynode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TotpGeneratorTest {
    // RFC 6238 Appendix B SHA-1 test vector at T=59 seconds.
    @Test fun rfc6238Sha1VectorMatches() {
        val secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
        assertEquals("287082", TotpGenerator.current(secret, 59_000L).value)
    }

    @Test fun codePeriodCountdownIsCorrect() {
        assertEquals(30, TotpGenerator.current("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", 0L).secondsRemaining)
        assertEquals(1, TotpGenerator.current("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", 29_000L).secondsRemaining)
    }

    @Test fun otpauthUriIsAccepted() {
        val code = TotpGenerator.current(
            "otpauth://totp/Test:user?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=Test",
            59_000L
        )
        assertEquals("287082", code.value)
    }

    @Test fun unsupportedAlgorithmIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            TotpGenerator.current("otpauth://totp/Test?secret=GEZDGNBVGY3TQOJQ&algorithm=SHA256")
        }
    }

    @Test fun malformedSeedIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { TotpGenerator.current("not a seed!") }
    }
}
