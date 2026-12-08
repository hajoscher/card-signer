package dev.cardsigner

import android.content.Context
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.RSABlindedEngine
import org.bouncycastle.crypto.signers.PSSSigner
import org.bouncycastle.crypto.util.PrivateKeyFactory

/**
 * Demo mode (mocks DM1–DM5): CAN 000000 signs with this key in place of a card, so anyone can try
 * the app. The key is public (assets, tools/make-demo-key.sh) and its certificate says it is a
 * demo: these signatures are not valid. Signs a 32-byte hash with RSASSA-PSS, salt 32, as the card does.
 */
class DemoSigner(context: Context) {
    val certificate: ByteArray = context.assets.open("demo_signer.crt").use { it.readBytes() }
    private val key = PrivateKeyFactory.createKey(context.assets.open("demo_signer.pk8").use { it.readBytes() })

    fun sign(sha256: ByteArray): ByteArray {
        require(sha256.size == 32)
        val signer = PSSSigner.createRawSigner(RSABlindedEngine(), SHA256Digest(), SHA256Digest(), 32, PSSSigner.TRAILER_IMPLICIT)
        signer.init(true, key)
        signer.update(sha256, 0, sha256.size)
        return signer.generateSignature()
    }

    companion object {
        /** Not a valid CAN on any card, so it can't clash with a real one. */
        const val CAN = "000000"
    }
}
