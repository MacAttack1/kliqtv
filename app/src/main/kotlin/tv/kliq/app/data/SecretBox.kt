package tv.kliq.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts playlist addresses and accounts at rest. */
interface SecretBox {
    fun seal(text: String): ByteArray
    /** Null when the key is gone, for example after restoring to another device. */
    fun open(sealed: ByteArray): String?
}

/** AES-256-GCM with a key that never leaves the Android Keystore. Layout: IV length, IV, ciphertext. */
class KeystoreSecretBox : SecretBox {
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build(),
            )
            generateKey()
        }
    }

    override fun seal(text: String): ByteArray = AesGcm.seal(key, text)
    override fun open(sealed: ByteArray): String? = runCatching { AesGcm.open(key, sealed) }.getOrNull()

    private companion object { const val PROVIDER = "AndroidKeyStore"; const val ALIAS = "kliq.secrets.v1" }
}

internal object AesGcm {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    fun seal(key: SecretKey, text: String): ByteArray = Cipher.getInstance(TRANSFORMATION).run {
        init(Cipher.ENCRYPT_MODE, key)
        val body = doFinal(text.toByteArray())
        byteArrayOf(iv.size.toByte()) + iv + body
    }
    fun open(key: SecretKey, sealed: ByteArray): String = Cipher.getInstance(TRANSFORMATION).run {
        val ivLength = sealed[0].toInt()
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 1, ivLength))
        String(doFinal(sealed, 1 + ivLength, sealed.size - 1 - ivLength))
    }
}
