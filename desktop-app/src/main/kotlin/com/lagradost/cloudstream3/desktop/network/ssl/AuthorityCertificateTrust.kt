package com.lagradost.cloudstream3.desktop.network.ssl

import com.lagradost.common.logging.AppLogger
import com.lagradost.common.net.PrivateAddresses
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.Socket
import java.net.UnknownHostException
import java.net.URI
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * Resolves incomplete X.509 certificate chains via RFC 5280 Authority Information Access (AIA).
 * Automatically retrieves missing intermediate certificates emitted by modern certificate authorities.
 */
object AuthorityCertificateTrust {
    private const val TAG = "AuthorityCertTrust"
    private const val CA_ISSUERS_OID = "1.3.6.1.5.5.7.48.2"
    private const val AIA_SYNTAX_OID = "1.3.6.1.5.5.7.1.1"
    private const val CACHE_EXPIRY_MS = 600_000L // 10 minutes
    private const val MAX_AIA_CERT_BYTES = 512 * 1024

    private data class CachedIssuer(val certificates: List<X509Certificate>, val timestamp: Long)

    private val certCache = ConcurrentHashMap<String, CachedIssuer>()
    private val certFactory = CertificateFactory.getInstance("X.509")

    @Volatile
    private var cachedSocketFactory: javax.net.ssl.SSLSocketFactory? = null

    @Volatile
    private var cachedTrustManager: X509TrustManager? = null
    private val initLock = Any()

    fun install(builder: OkHttpClient.Builder) {
        try {
            var trustManager = cachedTrustManager
            var socketFactory = cachedSocketFactory

            if (trustManager == null || socketFactory == null) {
                synchronized(initLock) {
                    trustManager = cachedTrustManager
                    socketFactory = cachedSocketFactory
                    if (trustManager == null || socketFactory == null) {
                        val tmf = runCatching {
                            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm(), "Conscrypt")
                        }.getOrElse {
                            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                        }
                        tmf.init(null as KeyStore?)
                        val systemTrustManager = tmf.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull() ?: return
                        val resilientTrustManager = wrap(systemTrustManager)

                        val sslContext = runCatching {
                            SSLContext.getInstance("TLS", "Conscrypt")
                        }.getOrElse {
                            SSLContext.getInstance("TLS")
                        }
                        sslContext.init(null, arrayOf(resilientTrustManager), null)
                        socketFactory = sslContext.socketFactory
                        trustManager = resilientTrustManager
                        cachedSocketFactory = socketFactory
                        cachedTrustManager = trustManager
                        AppLogger.i("$TAG: Successfully installed RFC 5280 intermediate certificate resolver.")
                    }
                }
            }

            if (socketFactory != null && trustManager != null) {
                builder.sslSocketFactory(socketFactory, trustManager)
            }
        } catch (t: Throwable) {
            AppLogger.w("$TAG: Failed to install AIA certificate resolver: ${t.message}")
        }
    }

    internal fun wrap(base: X509TrustManager): X509ExtendedTrustManager = object : X509ExtendedTrustManager() {
        fun normalizeAuthType(chain: Array<X509Certificate>?, authType: String?): String {
            if (authType == null || authType.equals("GENERIC", ignoreCase = true) || authType.isBlank()) {
                val alg = chain?.firstOrNull()?.publicKey?.algorithm
                return when {
                    alg.equals("EC", ignoreCase = true) || alg.equals("ECDSA", ignoreCase = true) -> "ECDSA"
                    alg.equals("RSA", ignoreCase = true) -> "RSA"
                    alg.equals("DSA", ignoreCase = true) -> "DSA"
                    !alg.isNullOrBlank() -> alg
                    else -> "UNKNOWN"
                }
            }
            return authType
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {
            val nonNullChain = chain ?: emptyArray()
            base.checkClientTrusted(nonNullChain, normalizeAuthType(nonNullChain, authType))
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?, socket: Socket?) {
            val nonNullChain = chain ?: emptyArray()
            val eff = normalizeAuthType(nonNullChain, authType)
            if (base is X509ExtendedTrustManager) {
                base.checkClientTrusted(nonNullChain, eff, socket)
            } else {
                base.checkClientTrusted(nonNullChain, eff)
            }
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?, engine: SSLEngine?) {
            val nonNullChain = chain ?: emptyArray()
            val eff = normalizeAuthType(nonNullChain, authType)
            if (base is X509ExtendedTrustManager) {
                base.checkClientTrusted(nonNullChain, eff, engine)
            } else {
                base.checkClientTrusted(nonNullChain, eff)
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = base.acceptedIssuers

        override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {
            val nonNullChain = chain ?: emptyArray()
            val eff = normalizeAuthType(nonNullChain, authType)
            try {
                base.checkServerTrusted(nonNullChain, eff)
            } catch (initialException: CertificateException) {
                val completedChain = resolveMissingIntermediates(nonNullChain) ?: throw initialException
                try {
                    base.checkServerTrusted(completedChain, eff)
                    AppLogger.i("$TAG: Successfully verified ${nonNullChain.firstOrNull()?.subjectX500Principal?.name} after resolving ${completedChain.size - nonNullChain.size} intermediate certificate(s).")
                } catch (_: CertificateException) {
                    throw initialException
                }
            }
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?, socket: Socket?) {
            val nonNullChain = chain ?: emptyArray()
            val eff = normalizeAuthType(nonNullChain, authType)
            try {
                if (base is X509ExtendedTrustManager) {
                    base.checkServerTrusted(nonNullChain, eff, socket)
                } else {
                    base.checkServerTrusted(nonNullChain, eff)
                }
            } catch (initialException: CertificateException) {
                val completedChain = resolveMissingIntermediates(nonNullChain) ?: throw initialException
                try {
                    if (base is X509ExtendedTrustManager) {
                        base.checkServerTrusted(completedChain, eff, socket)
                    } else {
                        base.checkServerTrusted(completedChain, eff)
                    }
                    AppLogger.i("$TAG: Successfully verified ${nonNullChain.firstOrNull()?.subjectX500Principal?.name} after resolving ${completedChain.size - nonNullChain.size} intermediate certificate(s).")
                } catch (_: CertificateException) {
                    throw initialException
                }
            }
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?, engine: SSLEngine?) {
            val nonNullChain = chain ?: emptyArray()
            val eff = normalizeAuthType(nonNullChain, authType)
            try {
                if (base is X509ExtendedTrustManager) {
                    base.checkServerTrusted(nonNullChain, eff, engine)
                } else {
                    base.checkServerTrusted(nonNullChain, eff)
                }
            } catch (initialException: CertificateException) {
                val completedChain = resolveMissingIntermediates(nonNullChain) ?: throw initialException
                try {
                    if (base is X509ExtendedTrustManager) {
                        base.checkServerTrusted(completedChain, eff, engine)
                    } else {
                        base.checkServerTrusted(completedChain, eff)
                    }
                    AppLogger.i("$TAG: Successfully verified ${nonNullChain.firstOrNull()?.subjectX500Principal?.name} after resolving ${completedChain.size - nonNullChain.size} intermediate certificate(s).")
                } catch (_: CertificateException) {
                    throw initialException
                }
            }
        }
    }

    private fun resolveMissingIntermediates(chain: Array<X509Certificate>): Array<X509Certificate>? {
        val workingChain = chain.toMutableList()
        repeat(3) {
            val lastCert = workingChain.last()
            // If self-signed or root reached, stop
            if (lastCert.subjectX500Principal == lastCert.issuerX500Principal) {
                return if (workingChain.size > chain.size) workingChain.toTypedArray() else null
            }

            val nextIssuer = fetchIssuer(lastCert) ?: return if (workingChain.size > chain.size) workingChain.toTypedArray() else null
            workingChain.add(nextIssuer)
        }
        return if (workingChain.size > chain.size) workingChain.toTypedArray() else null
    }

    private fun fetchIssuer(cert: X509Certificate): X509Certificate? {
        val urls = extractCaIssuerUrls(cert)
        for (url in urls) {
            val downloadedCerts = downloadCertificates(url)
            for (candidate in downloadedCerts) {
                if (candidate.subjectX500Principal != cert.issuerX500Principal) continue
                if (runCatching { cert.verify(candidate.publicKey) }.isSuccess) {
                    return candidate
                }
            }
        }
        return null
    }

    private fun extractCaIssuerUrls(cert: X509Certificate): List<String> {
        val extBytes = cert.getExtensionValue(AIA_SYNTAX_OID) ?: return emptyList()
        val urls = mutableListOf<String>()

        try {
            // Scan raw DER octet string for embedded http/https URI strings
            val ascii = String(extBytes, Charsets.ISO_8859_1)
            val regex = Regex("""http[s]?://[^\u0000-\u001F\s"<>]+""")
            regex.findAll(ascii).forEach { match ->
                val candidate = match.value.trim()
                if (candidate.endsWith(".crt", ignoreCase = true) || candidate.endsWith(".cer", ignoreCase = true) || candidate.contains("ca", ignoreCase = true)) {
                    urls.add(candidate)
                }
            }
        } catch (e: Exception) {
            AppLogger.d("$TAG: Failed to extract AIA URLs from certificate extension: ${e.message}")
        }

        return urls
    }

    internal fun isAllowedAiaUrl(urlStr: String): Boolean {
        val uri = try {
            URI(urlStr)
        } catch (_: Exception) {
            return false
        }
        // RFC 5280 AIA URLs are commonly plain http (for example DigiCert's cacerts.digicert.com).
        // The downloaded cert still has to match the issuer and verify against a trusted root.
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return false
        val host = uri.host?.lowercase()?.trim()?.trimEnd('.')?.trim('[', ']') ?: return false
        if (host.isBlank() || host == "localhost" || host == "0.0.0.0" || host == "::1" ||
            host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".lan") ||
            host.endsWith(".home") || host.endsWith(".arpa")
        ) {
            return false
        }
        return try {
            resolvePublicAddresses(host).isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    // Used as the OkHttp Dns resolver for AIA downloads, so the checked addresses are the exact ones used to connect.
    internal fun resolvePublicAddresses(hostname: String): List<InetAddress> {
        val addresses = InetAddress.getAllByName(hostname).toList()
        if (addresses.isEmpty() || addresses.any { PrivateAddresses.isPrivateOrReserved(it) }) {
            throw UnknownHostException("Blocked private address for $hostname")
        }
        return addresses
    }

    private val aiaClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = resolvePublicAddresses(hostname)
            })
            .build()
    }

    internal fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray? {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun downloadCertificates(urlStr: String): List<X509Certificate> {
        val now = System.currentTimeMillis()
        certCache[urlStr]?.let { cached ->
            if (cached.certificates.isNotEmpty() || now - cached.timestamp < CACHE_EXPIRY_MS) {
                return cached.certificates
            }
        }

        return try {
            if (!isAllowedAiaUrl(urlStr)) {
                certCache[urlStr] = CachedIssuer(emptyList(), now)
                return emptyList()
            }
            aiaClient.newCall(Request.Builder().url(urlStr).build()).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val body = response.body
                if (body.contentLength() > MAX_AIA_CERT_BYTES) return emptyList()
                val bytes = body.byteStream().use { readBoundedBytes(it, MAX_AIA_CERT_BYTES) }
                    ?: return emptyList()
                val certs = certFactory.generateCertificates(ByteArrayInputStream(bytes))
                    .filterIsInstance<X509Certificate>()

                certCache[urlStr] = CachedIssuer(certs, now)
                return certs
            }
        } catch (e: Exception) {
            certCache[urlStr] = CachedIssuer(emptyList(), now)
            emptyList()
        }
    }
}
