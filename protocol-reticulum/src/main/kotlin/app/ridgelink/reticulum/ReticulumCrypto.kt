package app.ridgelink.reticulum

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.security.SecureRandom

data class ReticulumIdentity(
    val encryptionPrivate: ByteArray,
    val encryptionPublic: ByteArray,
    val signingPrivate: ByteArray,
    val signingPublic: ByteArray,
) {
    val publicKey: ByteArray = encryptionPublic + signingPublic
    val hash: ByteArray = sha256(publicKey).copyOf(16)
    val hashHex: String = hash.joinToString("") { "%02x".format(it) }

    fun sign(data: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(signingPrivate, 0))
        signer.update(data, 0, data.size)
        return signer.generateSignature()
    }

    fun verify(publicSigning: ByteArray, data: ByteArray, signature: ByteArray): Boolean {
        val signer = Ed25519Signer()
        signer.init(false, Ed25519PublicKeyParameters(publicSigning, 0))
        signer.update(data, 0, data.size)
        return signer.verifySignature(signature)
    }

    companion object {
        fun generate(random: SecureRandom = SecureRandom()): ReticulumIdentity {
            val enc = X25519PrivateKeyParameters(random)
            val sig = Ed25519PrivateKeyParameters(random)
            return ReticulumIdentity(
                encryptionPrivate = enc.encoded,
                encryptionPublic = enc.generatePublicKey().encoded,
                signingPrivate = sig.encoded,
                signingPublic = sig.generatePublicKey().encoded,
            )
        }

        fun fromPublic(publicKey: ByteArray): Pair<ByteArray, ByteArray> {
            require(publicKey.size == 64) { "Reticulum public key must be 64 bytes" }
            return publicKey.copyOfRange(0, 32) to publicKey.copyOfRange(32, 64)
        }

        fun destinationHash(identityHash: ByteArray, appName: String, aspects: String): ByteArray {
            val nameHash = sha256("$appName.$aspects".toByteArray()).copyOf(10)
            return sha256(nameHash + identityHash).copyOf(16)
        }

        fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

        fun sharedSecret(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
            val agreement = X25519Agreement()
            agreement.init(X25519PrivateKeyParameters(privateKey, 0))
            val out = ByteArray(32)
            agreement.calculateAgreement(X25519PublicKeyParameters(publicKey, 0), out, 0)
            return out
        }
    }
}

object ReticulumHdlc {
    const val FLAG = 0x7E
    const val ESC = 0x7D
    const val MASK = 0x20

    fun encode(payload: ByteArray): ByteArray {
        val out = ArrayList<Byte>(payload.size + 4)
        out += FLAG.toByte()
        payload.forEach { byte ->
            val value = byte.toInt() and 0xFF
            if (value == FLAG || value == ESC) {
                out += ESC.toByte()
                out += (value xor MASK).toByte()
            } else {
                out += byte
            }
        }
        out += FLAG.toByte()
        return out.toByteArray()
    }

    class Decoder {
        private val buf = ArrayList<Byte>()
        private var escaped = false
        private var started = false

        fun offer(bytes: ByteArray): List<ByteArray> {
            val frames = mutableListOf<ByteArray>()
            bytes.forEach { byte ->
                val value = byte.toInt() and 0xFF
                when {
                    value == FLAG -> {
                        if (started && buf.isNotEmpty()) frames += buf.toByteArray()
                        buf.clear()
                        started = true
                        escaped = false
                    }
                    !started -> Unit
                    escaped -> {
                        buf += (value xor MASK).toByte()
                        escaped = false
                    }
                    value == ESC -> escaped = true
                    else -> buf += byte
                }
            }
            return frames
        }
    }
}
