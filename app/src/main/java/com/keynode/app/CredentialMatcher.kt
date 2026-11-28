package com.keynode.app

import java.net.IDN
import java.net.URI
import java.util.Locale

/** Strict origin/package matching for Autofill. No substring or parent-domain matching. */
object CredentialMatcher {
    fun matches(entrySite: String, targetDomain: String?, targetPackage: String?): Boolean {
        val saved = entrySite.trim()
        if (saved.isEmpty()) return false

        if (!targetDomain.isNullOrBlank()) {
            val savedHost = hostOf(saved) ?: return false
            val requestedHost = normalizeHost(targetDomain) ?: return false
            return savedHost == requestedHost
        }

        if (!targetPackage.isNullOrBlank()) {
            val packageId = if (saved.startsWith("package:", ignoreCase = true)) {
                saved.substringAfter(':').trim()
            } else saved
            return PACKAGE_PATTERN.matches(packageId) &&
                packageId.equals(targetPackage.trim(), ignoreCase = false)
        }
        return false
    }

    fun hostOf(value: String): String? {
        val candidate = value.trim()
        if (candidate.isEmpty() || candidate.startsWith("package:", ignoreCase = true)) return null
        val withScheme = if (SCHEME_PATTERN.containsMatchIn(candidate)) candidate else "https://$candidate"
        return try {
            val uri = URI(withScheme)
            if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https")) return null
            val authority = uri.rawAuthority ?: return null
            val host = uri.host ?: authority.substringAfterLast('@').substringBefore(':')
            normalizeHost(host)
        } catch (_: Exception) {
            null
        }
    }

    private fun normalizeHost(host: String): String? {
        return try {
            val cleaned = host.trim().trimEnd('.').lowercase(Locale.ROOT)
            if (cleaned.isEmpty() || cleaned.contains('/') || cleaned.contains(':')) null
            else IDN.toASCII(cleaned, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        } catch (_: Exception) {
            null
        }
    }

    private val SCHEME_PATTERN = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    private val PACKAGE_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
}
