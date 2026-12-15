package dev.j3pf.outlookbridge.data.local.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface CipherProvider {
    fun encrypt(plaintext: ByteArray): EncryptedTokenBlob
    fun decrypt(blob: EncryptedTokenBlob): ByteArray
}

data class EncryptedTokenBlob(
    val iv: ByteArray,
    val ciphertext: ByteArray,
)

interface TokenKeyStore {
    fun getOrCreateAesKey(): SecretKey
}

class AndroidKeystoreTokenKeyStore(
    private val alias: String = DEFAULT_KEY_ALIAS,
) : TokenKeyStore {
    override fun getOrCreateAesKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(AES_KEY_SIZE_BITS)
                    .build(),
            )
            generateKey()
        }
    }

    companion object {
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "outlook_bridge_mobile_token"
        private const val AES_KEY_SIZE_BITS = 256
    }
}

class AndroidKeystoreCipherProvider(
    private val keyStore: TokenKeyStore = AndroidKeystoreTokenKeyStore(),
) : CipherProvider {
    override fun encrypt(plaintext: ByteArray): EncryptedTokenBlob {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyStore.getOrCreateAesKey())
        return EncryptedTokenBlob(cipher.iv, cipher.doFinal(plaintext))
    }

    override fun decrypt(blob: EncryptedTokenBlob): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyStore.getOrCreateAesKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, blob.iv))
        return cipher.doFinal(blob.ciphertext)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
    }
}
