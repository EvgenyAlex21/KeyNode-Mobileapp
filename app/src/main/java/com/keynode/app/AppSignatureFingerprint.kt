package com.keynode.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/** Stable SHA-256 pin for the currently installed target-app signing certificate set. */
object AppSignatureFingerprint {
    fun forInstalledPackage(context: Context, packageName: String): String {
        require(packageName.isNotBlank())
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val info = pm.getPackageInfo(
            packageName,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        )
        @Suppress("DEPRECATION")
        val certificates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.map { it.toByteArray() }.orEmpty()
        } else {
            info.signatures?.map { it.toByteArray() }.orEmpty()
        }
        return digest(certificates)
    }

    internal fun digest(certificates: List<ByteArray>): String {
        require(certificates.isNotEmpty()) { "No signing certificates available" }
        val hashes = certificates.map { cert ->
            MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02x".format(it) }
        }.sorted()
        return hashes.joinToString(":")
    }
}
