package com.keynode.app

import org.junit.Assert.*
import org.junit.Test

class PwnedPasswordsTest {
    @Test fun passwordHashUsesSha1Utf8() {
        assertEquals("5BAA61E4C9B93F3F0682250B6CF8331B7EE68FD8", PwnedPasswords.sha1Hex("password".toCharArray()))
    }

    @Test fun matchingPositiveSuffixIsCompromised() {
        val result = PwnedPasswords.parseRangeResponse("5BAA6", "1E4C9B93F3F0682250B6CF8331B7EE68FD8",
            "1E4C9B93F3F0682250B6CF8331B7EE68FD8:501\r\nABCD0000000000000000000000000000000:0\r\n")
        assertTrue(result.compromised)
        assertEquals(501L, result.prevalence)
    }

    @Test fun paddedZeroCountDoesNotCountAsCompromised() {
        val result = PwnedPasswords.parseRangeResponse("5BAA6", "1E4C9B93F3F0682250B6CF8331B7EE68FD8",
            "1E4C9B93F3F0682250B6CF8331B7EE68FD8:0\r\n")
        assertFalse(result.compromised)
        assertEquals(0L, result.prevalence)
    }

    @Test fun malformedResponseFailsClosed() {
        try {
            PwnedPasswords.parseRangeResponse("5BAA6", "1E4C9B93F3F0682250B6CF8331B7EE68FD8", "not-a-range-response")
            fail("Expected malformed response rejection")
        } catch (_: IllegalArgumentException) { }
    }
}
