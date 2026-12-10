package mp.android.candelum.hub

import android.annotation.SuppressLint
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

object Tls {
    fun parseCa(pem: String): X509Certificate {
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(pem.toByteArray())) as X509Certificate
        require(cert.basicConstraints >= 0) { "Not a CA certificate"}
        return cert
    }

    fun fingerprint(pem: String): String =
        MessageDigest.getInstance("SHA-256").digest(parseCa(pem).encoded)
            .joinToString(":") { "%02X".format(it) }

    fun trustManagerFactory(caPem: String): TrustManagerFactory {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("candelum-ca", parseCa(caPem))
        }
        return TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
    }

    fun sslContext(caPem: String): SSLContext =
        SSLContext.getInstance("TLS").apply { init(null, trustManagerFactory(caPem).trustManagers, null) }

    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    fun trustAllContext(): SSLContext {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), null) }
    }
}