package dev.j3pf.outlookbridge.data.local.security

import android.content.Context
import dev.j3pf.outlookbridge.domain.ports.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

class KeystoreTokenStore(
    context: Context,
    private val cipherProvider: CipherProvider = AndroidKeystoreCipherProvider(),
    fileName: String = TOKEN_FILE_NAME,
) : TokenStore {
    private val tokenFile: File
    private val mutex = Mutex()

    init {
        require(fileName.isNotBlank() && File(fileName).name == fileName) {
            "Token file name must be a file name in the private app directory."
        }
        tokenFile = File(context.applicationContext.filesDir, fileName)
    }

    override suspend fun getToken(): String? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!tokenFile.isFile) return@withContext null
            val blob = try {
                FileInputStream(tokenFile).use { input -> decode(input.readBytes()) }
            } catch (_: IllegalArgumentException) {
                return@withContext null
            } catch (_: IOException) {
                return@withContext null
            }
            val plaintext = cipherProvider.decrypt(blob)
            try {
                plaintext.toString(Charsets.UTF_8)
            } finally {
                plaintext.fill(0)
            }
        }
    }

    override suspend fun saveToken(token: String): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            val plaintext = token.toByteArray(Charsets.UTF_8)
            val tmpFile = File(tokenFile.parentFile, "$TOKEN_FILE_NAME.tmp")
            try {
                val encoded = encode(cipherProvider.encrypt(plaintext))
                FileOutputStream(tmpFile).use { output ->
                    output.write(encoded)
                    output.fd.sync()
                }
                if (!tmpFile.renameTo(tokenFile)) {
                    FileOutputStream(tokenFile).use { output ->
                        output.write(encoded)
                        output.fd.sync()
                    }
                    tmpFile.delete()
                }
            } finally {
                plaintext.fill(0)
                if (tmpFile.exists()) tmpFile.delete()
            }
            Unit
        }
    }

    override suspend fun clearToken() = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (tokenFile.exists() && !tokenFile.delete()) {
                throw IOException("Unable to clear the encrypted mobile token file.")
            }
        }
    }

    private fun encode(blob: EncryptedTokenBlob): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(FILE_MAGIC)
            output.writeInt(FILE_VERSION)
            output.writeInt(blob.iv.size)
            output.write(blob.iv)
            output.writeInt(blob.ciphertext.size)
            output.write(blob.ciphertext)
        }
        bytes.toByteArray()
    }

    private fun decode(bytes: ByteArray): EncryptedTokenBlob = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        require(input.readInt() == FILE_MAGIC) { "Encrypted token file has an invalid header." }
        require(input.readInt() == FILE_VERSION) { "Encrypted token file version is unsupported." }
        val ivSize = input.readInt()
        require(ivSize in MIN_IV_SIZE..MAX_BLOB_SIZE && ivSize <= input.available()) {
            "Encrypted token file has an invalid IV."
        }
        val iv = ByteArray(ivSize).also(input::readFully)
        val ciphertextSize = input.readInt()
        require(ciphertextSize in MIN_CIPHERTEXT_SIZE..MAX_BLOB_SIZE && ciphertextSize == input.available()) {
            "Encrypted token file has an invalid ciphertext."
        }
        val ciphertext = ByteArray(ciphertextSize).also(input::readFully)
        EncryptedTokenBlob(iv = iv, ciphertext = ciphertext)
    }

    companion object {
        private const val TOKEN_FILE_NAME = "mobile_token.enc"
        private const val FILE_MAGIC = 0x4F42544B
        private const val FILE_VERSION = 1
        private const val MIN_IV_SIZE = 12
        private const val MIN_CIPHERTEXT_SIZE = 16
        private const val MAX_BLOB_SIZE = 1_048_576
    }
}
