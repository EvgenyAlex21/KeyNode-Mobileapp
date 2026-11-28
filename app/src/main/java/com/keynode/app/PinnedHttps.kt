package com.keynode.app

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

internal object PinnedHttps {
    data class Response(val code: Int, val contentType: String?, val body: ByteArray)

    fun resolvePublicAddresses(host: String): List<InetAddress>? {
        val normalized = host.trim().lowercase(java.util.Locale.ROOT)
        if (!FaviconUrlPolicy.isAllowedHostSyntax(normalized)) return null
        return try {
            val addresses = InetAddress.getAllByName(normalized).toList()
            addresses.takeIf { it.isNotEmpty() && it.all(FaviconUrlPolicy::isPublicResolvedAddress) }
        } catch (_: Exception) {
            null
        }
    }

    @Throws(IOException::class)
    fun get(
        host: String,
        path: String,
        pinnedAddresses: List<InetAddress>,
        maxBytes: Int,
        accept: String,
        userAgent: String,
        timeoutMillis: Int
    ): Response? {
        require(path.startsWith('/') && !path.startsWith("//")) { "Invalid HTTPS request path" }
        require(pinnedAddresses.isNotEmpty() && pinnedAddresses.all(FaviconUrlPolicy::isPublicResolvedAddress)) {
            "Refusing an unpinned or non-public destination"
        }
        require(maxBytes > 0)

        val normalizedHost = host.trim().lowercase(java.util.Locale.ROOT)
        require(FaviconUrlPolicy.isAllowedHostSyntax(normalizedHost)) { "Invalid HTTPS hostname" }
        val fixedAddresses = pinnedAddresses.toList()
        val dns = object : Dns {
            @Throws(UnknownHostException::class)
            override fun lookup(hostname: String): List<InetAddress> {
                if (!hostname.equals(normalizedHost, ignoreCase = true)) {
                    throw UnknownHostException("Unexpected host in pinned HTTPS request")
                }
                return fixedAddresses
            }
        }
        val client = OkHttpClient.Builder()
            .dns(dns)
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(timeoutMillis.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMillis.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout((timeoutMillis * 2L).coerceAtMost(15_000L), TimeUnit.MILLISECONDS)
            .build()
        val request = Request.Builder()
            .url("https://$normalizedHost$path")
            .header("Accept", accept)
            .header("User-Agent", userAgent)
            .header("Cache-Control", "no-cache")
            .get()
            .build()

        return client.newCall(request).execute().use { response ->
            if (response.code != 200) return Response(response.code, response.body?.contentType()?.toString(), ByteArray(0))
            val body = response.body
            if (body == null) return Response(response.code, null, ByteArray(0))
            val contentLength = body.contentLength()
            if (contentLength > maxBytes) return null
            val bytes = body.byteStream().use { input ->
                val output = ByteArrayOutputStream(minOf(maxBytes, 8_192))
                val buffer = ByteArray(8_192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > maxBytes) throw IOException("HTTPS response exceeds size limit")
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            Response(response.code, body.contentType()?.toString(), bytes)
        }
    }
}
