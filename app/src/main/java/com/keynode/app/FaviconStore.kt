package com.keynode.app

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal object FaviconStore {
    private const val MAX_DOWNLOAD_BYTES = 512 * 1024
    private const val MAX_IMAGE_DIMENSION = 1024
    private const val CONNECT_TIMEOUT_MS = 3_500
    private val packagePattern = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")

    fun websiteHost(site: String): String? = FaviconUrlPolicy.websiteHost(site)

    fun cacheFileName(site: String): String? = FaviconUrlPolicy.cacheFileName(site)

    suspend fun fetchAfterSave(context: Context, site: String): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (site.startsWith("package:", ignoreCase = true)) return@withContext false
        val possiblePackage = site.trim()
        if (packagePattern.matches(possiblePackage) && isInstalledPackage(appContext, possiblePackage)) {
            return@withContext false
        }
        val host = websiteHost(site) ?: return@withContext false
        val cache = cacheFile(appContext, site) ?: return@withContext false
        if (cache.isFile && cache.length() > 0L) return@withContext true
        val pinnedAddresses = PinnedHttps.resolvePublicAddresses(host) ?: return@withContext false

        val paths = listOf("/favicon.ico", "/favicon.png", "/apple-touch-icon.png")
        for (path in paths) {
            val bitmap = downloadBitmap(host, path, pinnedAddresses) ?: continue
            return@withContext savePngAtomically(bitmap, cache)
        }
        false
    }

    suspend fun loadCachedOrPackage(context: Context, site: String): Bitmap? = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val trimmed = site.trim()
        val isExplicitPackage = trimmed.startsWith("package:", ignoreCase = true)
        val candidate = if (isExplicitPackage) trimmed.substringAfter(':') else trimmed
        if (isExplicitPackage || packagePattern.matches(candidate)) {
            packageIcon(appContext, candidate)?.let { return@withContext it }
            if (isExplicitPackage) return@withContext null
        }
        val cache = cacheFile(appContext, site) ?: return@withContext null
        if (!cache.isFile) return@withContext null
        BitmapFactory.decodeFile(cache.absolutePath)
    }

    private fun isInstalledPackage(context: Context, packageName: String): Boolean = try {
        context.packageManager.getApplicationInfo(packageName, 0)
        true
    } catch (_: Exception) {
        false
    }

    private fun packageIcon(context: Context, packageName: String): Bitmap? {
        return try {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            drawable.toBitmapSafely()
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun Drawable.toBitmapSafely(): Bitmap {
        val width = intrinsicWidth.coerceAtLeast(1).coerceAtMost(512)
        val height = intrinsicHeight.coerceAtLeast(1).coerceAtMost(512)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        setBounds(0, 0, width, height)
        draw(canvas)
        return bitmap
    }

    private fun cacheFile(context: Context, site: String): File? {
        val name = cacheFileName(site) ?: return null
        val directory = File(context.filesDir, "site-icons")
        if (!directory.exists() && !directory.mkdirs()) return null
        return File(directory, name)
    }

    private fun downloadBitmap(host: String, path: String, pinnedAddresses: List<java.net.InetAddress>): Bitmap? {
        return try {
            val response = PinnedHttps.get(
                host = host,
                path = path,
                pinnedAddresses = pinnedAddresses,
                maxBytes = MAX_DOWNLOAD_BYTES,
                accept = "image/png,image/jpeg,image/webp,image/x-icon,*/*;q=0.1",
                userAgent = "KeyNode-IconFetcher/1.0",
                timeoutMillis = CONNECT_TIMEOUT_MS
            ) ?: return null
            if (response.code != 200) return null
            val contentType = response.contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            if (!contentType.startsWith("image/") && contentType != "application/octet-stream") return null
            decodeImage(response.body)
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeImage(bytes: ByteArray): Bitmap? {
        decodeBoundedBitmap(bytes, 0, bytes.size)?.let { return it }
        return decodeIco(bytes)
    }

    private fun decodeBoundedBitmap(bytes: ByteArray, offset: Int, length: Int): Bitmap? {
        if (length <= 0 || offset < 0 || offset + length > bytes.size) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, offset, length, bounds)
        if (bounds.outWidth !in 1..MAX_IMAGE_DIMENSION || bounds.outHeight !in 1..MAX_IMAGE_DIMENSION) return null
        return BitmapFactory.decodeByteArray(bytes, offset, length)
    }

    private fun decodeIco(bytes: ByteArray): Bitmap? {
        if (bytes.size < 22 || u16(bytes, 0) != 0 || u16(bytes, 2) != 1) return null
        val count = u16(bytes, 4).coerceAtMost(64)
        if (count == 0 || 6 + count * 16 > bytes.size) return null
        val entries = (0 until count).mapNotNull { index ->
            val base = 6 + index * 16
            val width = (bytes[base].toInt() and 0xff).let { if (it == 0) 256 else it }
            val height = (bytes[base + 1].toInt() and 0xff).let { if (it == 0) 256 else it }
            val length = u32(bytes, base + 8)
            val offset = u32(bytes, base + 12)
            if (width !in 1..MAX_IMAGE_DIMENSION || height !in 1..MAX_IMAGE_DIMENSION ||
                length <= 0 || offset < 0 || offset + length > bytes.size) null
            else Triple(width * height, offset.toInt(), length.toInt())
        }.sortedByDescending { it.first }

        for ((_, offset, length) in entries) {
            val end = offset + length
            if (end > bytes.size || length < 8) continue
            if (bytes[offset] == 0x89.toByte() && bytes[offset + 1] == 0x50.toByte()) {
                val png = decodeBoundedBitmap(bytes, offset, length)
                if (png != null) return png
                continue
            }
            if (length < 40) continue
            val headerSize = u32(bytes, offset)
            if (headerSize !in 40..length.toLong()) continue
            val dibWidth = u32(bytes, offset + 4).toInt()
            val storedHeight = u32(bytes, offset + 8).toInt()
            val bitCount = u16(bytes, offset + 14)
            val compression = u32(bytes, offset + 16)
            val width = dibWidth
            val height = storedHeight / 2
            if (width !in 1..MAX_IMAGE_DIMENSION || height !in 1..MAX_IMAGE_DIMENSION ||
                storedHeight < height * 2 || bitCount !in setOf(24, 32) || compression != 0L) continue
            val xorStride = ((width * bitCount + 31) / 32) * 4
            val xorBytes = xorStride * height
            val maskStride = ((width + 31) / 32) * 4
            val maskOffset = offset + headerSize.toInt() + xorBytes
            if (offset + headerSize.toInt() + xorBytes > end) continue
            val maskAvailable = maskOffset + maskStride * height <= end
            val pixels = IntArray(width * height)
            var hasAlpha = false
            if (bitCount == 32) {
                for (y in 0 until height) for (x in 0 until width) {
                    val source = offset + headerSize.toInt() + (height - 1 - y) * xorStride + x * 4
                    if ((bytes[source + 3].toInt() and 0xff) != 0) hasAlpha = true
                }
            }
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val source = offset + headerSize.toInt() + (height - 1 - y) * xorStride + x * (bitCount / 8)
                    val blue = bytes[source].toInt() and 0xff
                    val green = bytes[source + 1].toInt() and 0xff
                    val red = bytes[source + 2].toInt() and 0xff
                    var alpha = if (bitCount == 32 && hasAlpha) bytes[source + 3].toInt() and 0xff else 255
                    if (!hasAlpha && maskAvailable) {
                        val maskByte = bytes[maskOffset + (height - 1 - y) * maskStride + (x / 8)].toInt() and 0xff
                        if ((maskByte and (0x80 shr (x % 8))) != 0) alpha = 0
                    }
                    pixels[y * width + x] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
                }
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }
        return null
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)

    private fun u32(data: ByteArray, offset: Int): Long =
        (data[offset].toLong() and 0xff) or
            ((data[offset + 1].toLong() and 0xff) shl 8) or
            ((data[offset + 2].toLong() and 0xff) shl 16) or
            ((data[offset + 3].toLong() and 0xff) shl 24)

    private fun savePngAtomically(bitmap: Bitmap, target: File): Boolean {
        val temporary = File(target.parentFile, "${target.name}.tmp")
        return try {
            temporary.outputStream().use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                stream.fd.sync()
            }
            if (target.exists()) target.delete()
            temporary.renameTo(target)
        } catch (_: Exception) {
            temporary.delete()
            false
        } finally {
            if (temporary.exists()) temporary.delete()
            bitmap.recycle()
        }
    }
}
