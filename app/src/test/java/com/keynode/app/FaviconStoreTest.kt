package com.keynode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress

class FaviconStoreTest {
    @Test fun acceptsHttpsWebsiteAndAddsHttpsToBareHost() {
        assertEquals("example.com", FaviconUrlPolicy.websiteHost("https://example.com/login"))
        assertEquals("com.example.app", FaviconUrlPolicy.websiteHost("https://com.example.app"))
        assertEquals("example.com", FaviconUrlPolicy.websiteHost("example.com"))
        assertEquals("example.com", FaviconUrlPolicy.websiteHost("example.com:443/path"))
    }

    @Test fun rejectsInsecureOrAmbiguousTargets() {
        assertNull(FaviconUrlPolicy.websiteHost("http://example.com"))
        assertNull(FaviconUrlPolicy.websiteHost("ftp://example.com"))
        assertNull(FaviconUrlPolicy.websiteHost("https://user:pass@example.com"))
        assertNull(FaviconUrlPolicy.websiteHost("https://example.com:8443"))
        assertNull(FaviconUrlPolicy.websiteHost("package:com.example.app"))
        assertNull(FaviconUrlPolicy.websiteHost("com.example.app"))
    }

    @Test fun normalizesInternationalizedHostnames() {
        assertEquals("xn--e1afmkfd.xn--p1ai", FaviconUrlPolicy.websiteHost("пример.рф"))
    }

    @Test fun rejectsLocalAndLiteralIpDestinationsBeforeDnsLookup() {
        listOf("localhost", "printer.local", "vault.internal", "192.168.1.10", "127.0.0.1", "::1")
            .forEach { host -> assertEquals(false, FaviconUrlPolicy.isAllowedHostSyntax(host)) }
        assertEquals(true, FaviconUrlPolicy.isAllowedHostSyntax("example.com"))
    }

    @Test fun rejectsMalformedBareSchemesAndHostPorts() {
        assertNull(FaviconUrlPolicy.websiteHost("mailto:hello@example.com"))
        assertNull(FaviconUrlPolicy.websiteHost("example.com:abc"))
        assertNull(FaviconUrlPolicy.websiteHost("https://[::1]/"))
    }

    @Test fun rejectsResolvedPrivateAndSharedAddressRanges() {
        listOf("127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.1.1", "100.64.0.1", "169.254.1.1", "224.0.0.1", "192.88.99.1")
            .forEach { assertEquals(false, FaviconUrlPolicy.isPublicResolvedAddress(InetAddress.getByName(it))) }
        listOf("8.8.8.8", "1.1.1.1")
            .forEach { assertEquals(true, FaviconUrlPolicy.isPublicResolvedAddress(InetAddress.getByName(it))) }
        assertEquals(false, FaviconUrlPolicy.isPublicResolvedAddress(InetAddress.getByName("fc00::1")))
        assertEquals(false, FaviconUrlPolicy.isPublicResolvedAddress(InetAddress.getByName("2001:db8::1")))
        assertEquals(false, FaviconUrlPolicy.isPublicResolvedAddress(InetAddress.getByName("2001:20::1")))
        assertEquals(false, FaviconUrlPolicy.isPublicResolvedAddress(InetAddress.getByName("2002:0808:0808::1")))
        assertEquals(false, FaviconUrlPolicy.isPublicResolvedAddress(InetAddress.getByName("::ffff:192.168.1.1")))
    }

    @Test fun cacheNameDoesNotContainOriginalDomain() {
        val fileName = FaviconUrlPolicy.cacheFileName("https://example.com")
        assertEquals(36, fileName?.length)
        assertNull(FaviconUrlPolicy.cacheFileName("package:com.example.app"))
    }
}
