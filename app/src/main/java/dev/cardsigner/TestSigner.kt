package dev.cardsigner

import android.content.Context
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.RSABlindedEngine
import org.bouncycastle.crypto.signers.PSSSigner
import org.bouncycastle.crypto.util.PrivateKeyFactory

/**
 * Debug builds only: a made-up test key in place of the card (debug assets; release builds
 * don't have them). Signs a 32-byte hash with RSASSA-PSS, salt 32, as the card does.
 */
class TestSigner(context: Context) {
    val certificate: ByteArray = context.assets.open("test_signer.crt").use { it.readBytes() }
    private val key = PrivateKeyFactory.createKey(context.assets.open("test_signer.pk8").use { it.readBytes() })

    fun sign(sha256: ByteArray): ByteArray {
        require(sha256.size == 32)
        val signer = PSSSigner.createRawSigner(RSABlindedEngine(), SHA256Digest(), SHA256Digest(), 32, PSSSigner.TRAILER_IMPLICIT)
        signer.init(true, key)
        signer.update(sha256, 0, sha256.size)
        return signer.generateSignature()
    }

    companion object {
        fun available(context: Context) = BuildConfig.DEBUG && runCatching { context.assets.open("test_signer.crt").close() }.isSuccess
    }
}
