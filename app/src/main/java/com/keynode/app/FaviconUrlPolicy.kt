package com.keynode.app

import java.net.URI
import java.net.InetAddress
import java.security.MessageDigest

internal object FaviconUrlPolicy {
    private val packagePattern = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
    private val commonPackageNamespaces = setOf(
        "com", "org", "net", "edu", "gov", "mil", "int", "io", "app", "dev",
        "co", "ru", "de", "fr", "uk", "us", "cn", "jp", "au", "br", "in",
        "es", "it", "info", "biz", "me", "ai"
    )

    fun websiteHost(site: String): String? {
        val value = site.trim()
        if (value.isEmpty() || value.startsWith("package:", ignoreCase = true)) return null
        if (!value.contains("://") && packagePattern.matches(value) && value.substringBefore('.').lowercase(java.util.Locale.ROOT) in commonPackageNamespaces) return null
        val candidate = if (value.contains("://")) value else "https://$value"
        return try {
            val uri = URI(candidate)
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            if (uri.rawUserInfo != null || uri.port !in setOf(-1, 443)) return null
            if (uri.rawAuthority?.contains(':') == true && uri.port == -1) return null
            CredentialMatcher.hostOf(candidate)
        } catch (_: Exception) {
            null
        }
    }

    fun isAllowedHostSyntax(host: String): Boolean {
        val normalized = host.lowercase(java.util.Locale.ROOT)
        if (normalized.isBlank() || normalized == "localhost" || normalized.endsWith(".localhost") ||
            normalized.endsWith(".local") || normalized.endsWith(".internal") ||
            normalized.endsWith(".test") || normalized.endsWith(".invalid")) return false
        if (normalized.matches(Regex("[0-9.]+")) || normalized.contains(':')) return false
        return true
    }

    fun isPublicResolvedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address
        if (bytes.size == 4) return isPublicIpv4(bytes)
        if (bytes.size != 16) return false
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        if ((first and 0xfe) == 0xfc || (first == 0xfe && (second and 0xc0) == 0x80) || first == 0xff) return false
        val mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
            bytes[10].toInt() == -1 && bytes[11].toInt() == -1
        if (mapped) return isPublicIpv4(bytes.copyOfRange(12, 16))
        if (first !in 0x20..0x3f) return false
        if (first == 0x20 && second == 0x01) {
            val third = bytes[2].toInt() and 0xff
            val fourth = bytes[3].toInt() and 0xff
            if ((third == 0x0d && fourth == 0xb8) || 
                (third == 0x00 && fourth == 0x00) || 
                (third == 0x00 && (fourth and 0xf0) == 0x10) || 
                (third == 0x00 && (fourth and 0xf0) == 0x20)) return false 
        }
        if (first == 0x20 && second == 0x02) return false 
        return true
    }

    private fun isPublicIpv4(bytes: ByteArray): Boolean {
        val a = bytes[0].toInt() and 0xff
        val b = bytes[1].toInt() and 0xff
        val c = bytes[2].toInt() and 0xff
        return when {
            a == 0 || a == 10 || a == 127 || a >= 224 -> false
            a == 100 && b in 64..127 -> false 
            a == 169 && b == 254 -> false
            a == 172 && b in 16..31 -> false
            a == 192 && b == 0 && c == 0 -> false
            a == 192 && b == 0 && c == 2 -> false 
            a == 192 && b == 88 && c == 99 -> false 
            a == 192 && b == 168 -> false
            a == 198 && b in 18..19 -> false 
            a == 198 && b == 51 && c == 100 -> false 
            a == 203 && b == 0 && c == 113 -> false 
            else -> true
        }
    }

    fun cacheFileName(site: String): String? {
        val host = websiteHost(site) ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(host.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(it) } + ".png"
    }
}
