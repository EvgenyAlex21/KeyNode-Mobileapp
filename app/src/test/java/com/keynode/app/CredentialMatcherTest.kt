package com.keynode.app

import org.junit.Assert.*
import org.junit.Test

class CredentialMatcherTest {
    @Test fun exactWebOriginMatches() {
        assertTrue(CredentialMatcher.matches("https://example.com/login", "example.com", "com.browser"))
        assertTrue(CredentialMatcher.matches("example.com", "EXAMPLE.COM", "com.browser"))
    }

    @Test fun subdomainsDoNotMatchEachOther() {
        assertFalse(CredentialMatcher.matches("https://example.com", "login.example.com", "com.browser"))
        assertFalse(CredentialMatcher.matches("https://login.example.com", "example.com", "com.browser"))
    }

    @Test fun partialAndLookalikeDomainsDoNotMatch() {
        assertFalse(CredentialMatcher.matches("https://example.com.attacker.test", "example.com", "com.browser"))
        assertFalse(CredentialMatcher.matches("https://notexample.com", "example.com", "com.browser"))
    }

    @Test fun packageMatchIsExact() {
        assertTrue(CredentialMatcher.matches("package:com.example.app", null, "com.example.app"))
        assertTrue(CredentialMatcher.matches("PACKAGE:com.example.app", null, "com.example.app"))
        assertTrue(CredentialMatcher.matches("com.example.app", null, "com.example.app"))
        assertFalse(CredentialMatcher.matches("com.example.app.debug", null, "com.example.app"))
        assertFalse(CredentialMatcher.matches("com.example.app", null, "com.example"))
    }

    @Test fun webDomainTakesPrecedenceOverPackage() {
        assertFalse(CredentialMatcher.matches("package:com.example.app", "example.com", "com.example.app"))
    }

    @Test fun unsupportedSchemesAreRejected() {
        assertFalse(CredentialMatcher.matches("ftp://example.com", "example.com", "com.browser"))
        assertFalse(CredentialMatcher.matches("javascript://example.com", "example.com", "com.browser"))
    }

    @Test fun internationalizedDomainNormalizes() {
        assertTrue(CredentialMatcher.matches("https://xn--e1afmkfd.xn--p1ai", "пример.рф", "com.browser"))
    }
}
