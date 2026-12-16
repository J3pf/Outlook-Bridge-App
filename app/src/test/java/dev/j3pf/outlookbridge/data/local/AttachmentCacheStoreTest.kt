package dev.j3pf.outlookbridge.data.local

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AttachmentCacheStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun cacheSanitizesFileNamesAndResolvesByBlobKey() {
        val store = AttachmentCacheStore(context)
        val cached = store.store(
            input = ByteArrayInputStream("attachment bytes".toByteArray()),
            fileName = "../../private/report?.txt",
            blobId = "../blob/1",
        )

        assertEquals("report_.txt", cached.name)
        val cacheRoot = File(context.cacheDir, "attachments").canonicalPath + File.separator
        assertTrue(cached.canonicalPath.startsWith(cacheRoot))
        assertEquals("attachment bytes", cached.readText())
        assertEquals(cached, store.resolveByBlob("../blob/1", "../../private/report?.txt"))
        assertTrue(store.existsByBlob("../blob/1", "../../private/report?.txt"))
        assertNull(store.resolveByBlob("missing-blob", "missing.txt"))
    }

    @Test
    fun cacheResolvesByMailAndAttachmentAndCanClearTheCachedFile() {
        val store = AttachmentCacheStore(context)
        val cached = store.store(
            input = ByteArrayInputStream(byteArrayOf(1, 2, 3)),
            fileName = "document.pdf",
            mailKey = "mail/../key",
            attachmentId = "attachment/1",
        )

        assertNotNull(store.resolveByMailAttachment("mail/../key", "attachment/1"))
        assertTrue(store.existsByMailAttachment("mail/../key", "attachment/1"))
        assertTrue(store.clearByMailAttachment("mail/../key", "attachment/1"))
        assertFalse(cached.exists())
        assertNull(store.resolveByMailAttachment("mail/../key", "attachment/1"))
    }
}
