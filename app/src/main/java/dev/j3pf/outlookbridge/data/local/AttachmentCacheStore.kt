package dev.j3pf.outlookbridge.data.local

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

class AttachmentCacheStore(context: Context) {
    private val attachmentsDirectory = File(context.cacheDir, "attachments")

    fun resolveByBlob(blobId: String, fileName: String): File? =
        cachedFile(blobDirectory(blobId), fileName).takeIf(File::isFile)

    fun resolveByMailAttachment(mailKey: String, attachmentId: String): File? =
        mailAttachmentDirectory(mailKey, attachmentId)
            .listFiles { file -> file.isFile && !file.name.endsWith(TEMP_SUFFIX) }
            ?.sortedBy(File::getName)
            ?.firstOrNull()

    fun existsByBlob(blobId: String, fileName: String): Boolean =
        resolveByBlob(blobId, fileName) != null

    fun existsByMailAttachment(mailKey: String, attachmentId: String): Boolean =
        resolveByMailAttachment(mailKey, attachmentId) != null

    fun store(
        input: InputStream,
        fileName: String,
        blobId: String? = null,
        mailKey: String? = null,
        attachmentId: String? = null,
    ): File {
        val directory = when {
            !blobId.isNullOrBlank() -> blobDirectory(blobId)
            !mailKey.isNullOrBlank() && !attachmentId.isNullOrBlank() ->
                mailAttachmentDirectory(mailKey, attachmentId)
            else -> throw IllegalArgumentException("A blob ID or mail and attachment identity is required.")
        }
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Unable to create attachment cache directory.")
        }
        val destination = cachedFile(directory, fileName)
        val temporary = File(directory, ".${destination.name}.${UUID.randomUUID()}$TEMP_SUFFIX")
        try {
            input.use { source ->
                FileOutputStream(temporary).use { output ->
                    source.copyTo(output)
                    output.fd.sync()
                }
            }
            Files.move(
                temporary.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            directory.listFiles()
                ?.filter { it != destination && !it.name.endsWith(TEMP_SUFFIX) }
                ?.forEach(File::delete)
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        return destination
    }

    fun clearByBlob(blobId: String, fileName: String): Boolean =
        resolveByBlob(blobId, fileName)?.delete() ?: true

    fun clearByMailAttachment(mailKey: String, attachmentId: String): Boolean {
        val directory = mailAttachmentDirectory(mailKey, attachmentId)
        val cleared = directory.listFiles()?.all(File::delete) ?: true
        return (directory.delete() || !directory.exists()) && cleared
    }

    fun clearAll(): Boolean = !attachmentsDirectory.exists() || attachmentsDirectory.deleteRecursively()

    private fun blobDirectory(blobId: String): File = directoryFor("blob", blobId)

    private fun mailAttachmentDirectory(mailKey: String, attachmentId: String): File =
        directoryFor("mail", "$mailKey\u0000$attachmentId")

    private fun directoryFor(kind: String, identity: String): File =
        File(attachmentsDirectory, "$kind-${identity.sha256()}")

    private fun cachedFile(directory: File, fileName: String): File =
        File(directory, sanitizeFileName(fileName))

    private fun sanitizeFileName(fileName: String): String {
        val leaf = fileName.replace('\\', '/').substringAfterLast('/').trim().trim('.')
        val safe = leaf.replace(UNSAFE_FILE_NAME_CHARACTERS, "_").take(MAX_FILE_NAME_LENGTH)
        return safe.ifBlank { DEFAULT_FILE_NAME }
    }

    private fun String.sha256(): String = MessageDigest.getInstance("SHA-256")
        .digest(toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }

    private companion object {
        const val TEMP_SUFFIX = ".tmp"
        const val MAX_FILE_NAME_LENGTH = 120
        const val DEFAULT_FILE_NAME = "attachment"
        val UNSAFE_FILE_NAME_CHARACTERS = Regex("[^A-Za-z0-9._-]")
    }
}
