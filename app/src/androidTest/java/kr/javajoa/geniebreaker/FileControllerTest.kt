package kr.javajoa.geniebreaker

import androidx.test.platform.app.InstrumentationRegistry
import android.content.Intent
import android.database.CursorWrapper
import android.database.MatrixCursor
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FileControllerTest {
    @Test fun explorerCopiesMovesAndRefusesOverwriteTraversalAndRootDeletion() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java).putExtra("ui_preview", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val browser = FileController(activity) {}
        val root = File(activity.filesDir, "browser")
        val fixture = File(root, "file-test-${java.util.UUID.randomUUID()}").apply { mkdirs() }
        val base = "local:${fixture.name}"
        try {
            assertTrue(FileController.isLocalDocument(android.net.Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADownload")))
            assertFalse(FileController.isLocalDocument(android.net.Uri.parse("content://cloud.example.documents/tree/private")))
            browser.listing(""); browser.listing("local:")
            File(fixture, "source.txt").writeText("exact contents")
            browser.listing(base)
            browser.mutate(mapOf("action" to "mkdir", "path" to base, "name" to "destination"))
            browser.mutate(mapOf("action" to "copy", "path" to "$base/source.txt"))
            browser.mutate(mapOf("action" to "paste", "path" to "$base/destination"))
            assertEquals("exact contents", File(fixture, "destination/source.txt").readText())
            assertTrue(File(fixture, "source.txt").exists())
            assertThrows(IllegalArgumentException::class.java) { browser.mutate(mapOf("action" to "paste", "path" to "$base/destination")) }
            assertEquals("exact contents", File(fixture, "destination/source.txt").readText())
            browser.mutate(mapOf("action" to "rename", "path" to "$base/source.txt", "parent" to base, "name" to "moved.txt"))
            browser.mutate(mapOf("action" to "cut", "path" to "$base/moved.txt"))
            browser.mutate(mapOf("action" to "paste", "path" to "$base/destination"))
            assertFalse(File(fixture, "moved.txt").exists())
            assertEquals("exact contents", File(fixture, "destination/moved.txt").readText())
            assertThrows(IllegalArgumentException::class.java) { browser.local("local:../../outside") }
            assertThrows(IllegalArgumentException::class.java) { browser.mutate(mapOf("action" to "delete", "path" to "local:")) }
            assertThrows(IllegalArgumentException::class.java) { browser.mutate(mapOf("action" to "mkdir", "path" to base, "name" to "../escape")) }
            browser.listing(base)
            browser.mutate(mapOf("action" to "copy", "path" to "$base/destination"))
            assertThrows(IllegalArgumentException::class.java) { browser.mutate(mapOf("action" to "paste", "path" to "$base/destination")) }
        } finally { fixture.deleteRecursively(); browser.close(); instrumentation.runOnMainSync { activity.finish() } }
    }

    private fun transferCursor() = MatrixCursor(arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE
    ))

    @Test fun transferListingDistinguishesCompleteEmptyAndPartialResults() {
        assertTrue(readTransferRows(transferCursor(), 10).isEmpty())
        val complete = transferCursor().apply { addRow(arrayOf("id", "owned.txt", "text/plain")) }
        assertEquals(listOf(TransferRow("id", "owned.txt", "text/plain")), readTransferRows(complete, 10))
        assertTrue(complete.isClosed)
        assertThrows(IOException::class.java) { readTransferRows(null, 10) }

        val partial = transferCursor().apply {
            addRow(arrayOf("first", "first.txt", "text/plain"))
            addRow(arrayOf("second", "second.txt", "text/plain"))
        }
        val interrupted = object : CursorWrapper(partial) {
            override fun moveToNext(): Boolean {
                if (position == 0) throw IllegalStateException("test provider interrupted")
                return super.moveToNext()
            }
        }
        assertThrows(IllegalStateException::class.java) { readTransferRows(interrupted, 10) }
        assertTrue(partial.isClosed)

        val loading = transferCursor().apply {
            extras = Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
        }
        assertThrows(IOException::class.java) { readTransferRows(loading, 10) }
        assertTrue(loading.isClosed)
    }

    @Test fun explorerMovesNestedFolderAndKeepsSourceOnIncompleteCapture() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .putExtra("ui_preview", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val browser = FileController(activity) {}
        val fixture = File(activity.filesDir, "browser/folder-test-${java.util.UUID.randomUUID()}").apply { mkdirs() }
        val base = "local:${fixture.name}"
        try {
            val source = File(fixture, "source").apply { mkdir() }
            val nested = File(source, "nested").apply { mkdir() }
            File(source, "empty").mkdir()
            File(source, "first.txt").writeText("first")
            val invalid = File(nested, "invalid\nname.txt").apply { writeText("keep me") }
            val destination = File(fixture, "destination").apply { mkdir() }

            browser.listing("")
            browser.listing("local:")
            browser.listing(base)
            browser.mutate(mapOf("action" to "cut", "path" to "$base/source"))
            val paste = mapOf("action" to "paste", "path" to "$base/destination")
            assertThrows(IllegalArgumentException::class.java) { browser.mutate(paste) }
            assertEquals("keep me", invalid.readText())
            assertEquals("first", File(source, "first.txt").readText())
            assertFalse(File(destination, "source").exists())

            assertTrue(invalid.renameTo(File(nested, "valid.txt")))
            browser.mutate(paste)
            assertFalse(source.exists())
            assertEquals("first", File(destination, "source/first.txt").readText())
            assertEquals("keep me", File(destination, "source/nested/valid.txt").readText())
            assertTrue(File(destination, "source/empty").isDirectory)
        } finally {
            fixture.deleteRecursively()
            browser.close()
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
