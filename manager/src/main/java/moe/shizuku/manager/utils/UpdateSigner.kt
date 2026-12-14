package moe.shizuku.manager.utils

import com.android.apksig.ApkVerifier
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.security.cert.X509Certificate
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.utils.ApkUtils.ORIGINAL_PACKAGE_NAME

/**
 * Who this app's updates have to be signed by, for a copy that cannot leave that to the platform.
 *
 * An ordinary install is protected by Android: an update signed by anybody else is refused. A
 * hidden copy re-signs what it downloads with its own key, so to Android every download is genuine
 * by the time it is installed - and the check has to be made here, before that, against who signed
 * the app the copy was made from. That is written into the copy when it is made, and from there
 * into each update it makes of itself.
 */
object UpdateSigner {

    private const val NAME = "update-signer"

    /** Where the digest sits in a copy's APK. */
    const val ENTRY = "assets/$NAME"

    /**
     * The signer to expect, as the SHA-256 of its certificate.
     *
     * A copy made before this was recorded can still have updated itself to this version, and goes
     * by who signed the build its code came from. Null when that is not known either.
     */
    fun expected(): String? {
        val context = ShizukuApplication.appContext
        val recorded = try {
            context.assets.open(NAME).use { String(it.readAtMost(MAX_BYTES), Charsets.US_ASCII).trim() }
        } catch (e: FileNotFoundException) {
            null
        }
        if (recorded != null) return recorded.takeIf { DIGEST.matches(it) }

        return if (context.packageName == ORIGINAL_PACKAGE_NAME) {
            digestOf(ApkSigner.getAppCertificate())
        } else {
            BuildConfig.SIGNER_DIGEST.takeIf { DIGEST.matches(it) }
        }
    }

    /** Whether [apk] is whole and signed by [expected] and nobody else. */
    fun signed(apk: File, expected: String): Boolean {
        val result = ApkVerifier.Builder(apk).build().verify()
        return result.isVerified && result.signerCertificates.map(::digestOf) == listOf(expected)
    }

    internal fun digestOf(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString("") { "%02x".format(it) }

    private val DIGEST = Regex("^[0-9a-f]{64}$")
    private const val MAX_BYTES = 256
}
