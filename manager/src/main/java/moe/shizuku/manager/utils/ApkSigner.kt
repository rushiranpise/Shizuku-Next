package moe.shizuku.manager.utils

import android.content.pm.PackageManager
import android.os.Build
import com.android.apksig.ApkSigner
import java.io.File
import java.math.BigInteger
import java.security.*
import java.security.KeyStore.PrivateKeyEntry
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.*
import moe.shizuku.manager.ShizukuApplication
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

private val appContext = ShizukuApplication.appContext

object ApkSigner {

    private const val KEY_ALIAS = "key"
    private const val KEY_PASS = "keypass"
    private const val KEYSTORE_NAME = "signing-key.bks"
    private const val KEYSTORE_PASS = "storepass"

    init {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null)
            Security.addProvider(BouncyCastleProvider())
    }

    fun sign(input: File, output: File, key: PrivateKeyEntry) {
        val cert = key.certificate as X509Certificate

        ApkSigner.Builder(
            listOf(
                ApkSigner.SignerConfig.Builder(
                    "ShizukuSigner",
                    key.privateKey,
                    listOf(cert)
                ).build()
            )
        )
            .setInputApk(input)
            .setOutputApk(output)
            .setV1SigningEnabled(false)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(false)
            .build()
            .sign()
    }

    fun getSigningKey(createIfNeeded: Boolean = false): PrivateKeyEntry {
        if (!keystoreFile.exists()) {
            check(createIfNeeded) { "Signing key does not exist" }
            return createSigningKey()
        }
        val key = loadKey()
        return if (createIfNeeded && keyIsPublic && key.matchesAppCert()) createSigningKey() else key
    }

    /**
     * Whether this app's own APK carries the key it was signed with, as copies made by older
     * versions do. Any app can read an APK, so a key found there is no longer a secret and is not
     * used for anything new.
     */
    private val keyIsPublic by lazy {
        runCatching { appContext.assets.open(KEYSTORE_NAME).close() }.isSuccess
    }

    /** Whether the stored key is the one this app is signed with, so an update can be too. */
    fun hasOwnKey(): Boolean =
        keystoreFile.exists() && runCatching { loadKey().matchesAppCert() }.getOrDefault(false)

    /** Stores the keystore in [bytes] when the key in it is this app's own. */
    fun importOwnKey(bytes: ByteArray): Boolean {
        val tempFile = File(appContext.filesDir, "$KEYSTORE_NAME.tmp")
        return try {
            tempFile.writeBytes(bytes)
            loadKey(tempFile).matchesAppCert() && tempFile.renameTo(keystoreFile)
        } catch (e: Exception) {
            Diag.warn("ApkSigner", "not a signing key this app can use", e)
            false
        } finally {
            tempFile.delete()
        }
    }

    private fun createSigningKey(): PrivateKeyEntry {
        val keystoreParameters = generatePrivateKeyAndCert()
        writeKeyStore(keystoreParameters)
        return loadKey()
    }

    val keystoreFile by lazy {
        File(appContext.filesDir, KEYSTORE_NAME)
    }

    private fun generatePrivateKeyAndCert(): PrivateKeyCertificatePair {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048)
        }.generateKeyPair()

        val now = Date()
        val validUntil = Date(now.time + 3650L * 24 * 60 * 60 * 1000)

        val name = X500Name("CN=Shizuku")
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)
        val certHolder = X509v3CertificateBuilder(
            name,
            serial,
            now,
            validUntil,
            Locale.ENGLISH,
            name,
            SubjectPublicKeyInfo.getInstance(keyPair.public.encoded)
        ).build(
            JcaContentSignerBuilder("SHA256withRSA")
                .build(keyPair.private)
        )

        val cert = JcaX509CertificateConverter().getCertificate(certHolder)

        return PrivateKeyCertificatePair(keyPair.private, cert)
    }

    private fun writeKeyStore(pair: PrivateKeyCertificatePair) {
        val ks = KeyStore.getInstance("BKS", BouncyCastleProvider.PROVIDER_NAME).apply {
            load(null)
            setKeyEntry(
                KEY_ALIAS,
                pair.privateKey,
                KEY_PASS.toCharArray(),
                arrayOf(pair.certificate)
            )
        }

        keystoreFile.outputStream().use {
            ks.store(it, KEYSTORE_PASS.toCharArray())
        }
    }

    private fun loadKey(file: File = keystoreFile): PrivateKeyEntry {
        val ks = KeyStore.getInstance("BKS", BouncyCastleProvider.PROVIDER_NAME).apply {
            file.inputStream().use { input ->
                load(input, KEYSTORE_PASS.toCharArray())
            }
        }

        return ks.getEntry(KEY_ALIAS, KeyStore.PasswordProtection(KEY_PASS.toCharArray()))
            as PrivateKeyEntry
    }

    private data class PrivateKeyCertificatePair(
        val privateKey: PrivateKey,
        val certificate: X509Certificate
    )

    @Suppress("DEPRECATION")
    internal fun getAppCertificate(): X509Certificate {
        // `signingInfo` and GET_SIGNING_CERTIFICATES both arrived with Android 9 (API 28);
        // reading the field on an older platform is a NoSuchFieldError, not a null. The
        // deprecated `signatures` is the same certificate the newer field reports - this app
        // has never been through a signing-key rotation - so it is the correct fallback.
        val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.P
        val info = appContext.packageManager.getPackageInfo(
            appContext.packageName,
            if (legacy) PackageManager.GET_SIGNATURES else PackageManager.GET_SIGNING_CERTIFICATES
        )

        val signers = if (legacy) {
            info.signatures ?: emptyArray()
        } else {
            info.signingInfo?.apkContentsSigners ?: emptyArray()
        }
        require(signers.isNotEmpty()) { "No signing certificates found" }

        val certBytes = signers[0].toByteArray()

        val factory = CertificateFactory.getInstance("X.509")
        return factory.generateCertificate(certBytes.inputStream()) as X509Certificate
    }

    private fun PrivateKeyEntry.matchesAppCert(): Boolean {
        val appCert = getAppCertificate()
        val keyCert = this.certificate as X509Certificate
        return appCert.publicKey.encoded.contentEquals(keyCert.publicKey.encoded)
    }

}