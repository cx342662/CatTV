package com.github.avbox.osc.player.engine.iso

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import com.github.avbox.osc.player.engine.MediaSources
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BdmvDirectoryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyMarkedDocumentTreesAreRoutedToTheDirectoryReader() {
        val tree = DocumentsContract.buildTreeDocumentUri("test.disc", "primary:Films/BDMV")
        assertTrue(MediaSources.isIsoUri(BdmvDirectory.playbackUri(tree)))
        assertFalse(MediaSources.isIsoUri(tree.toString()))
        assertFalse(BdmvDirectory.isPlaybackUri("https://example.com/tree/test?cattv_bdmv=1"))
        assertFalse(BdmvDirectory.isPlaybackUri("content://test.disc/document/movie?cattv_bdmv=1"))
    }

    @Test fun selectedTreeOpensTheLargestStreamAndReadsAtRequestedOffset() {
        val context = RuntimeEnvironment.getApplication()
        val file = temp.newFile("00001.m2ts")
        val bytes = ByteArray(192 * 6) { it.toByte() }
        file.writeBytes(bytes)
        val provider = LocalTree(file)
        val authority = "test.local.disc"
        provider.attachInfo(context, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        val uri = BdmvDirectory.playbackUri(DocumentsContract.buildTreeDocumentUri(authority, "primary:BDMV"))
        val factory = IsoDataSource.Factory(
            DefaultDataSource.Factory(context),
            directory = { BdmvDirectory.fromTree(context.contentResolver, uri) },
        )
        val source = factory.createDataSource()
        try {
            val spec = DataSpec.Builder().setUri(uri).setPosition(192L).setLength(24L).build()
            assertEquals(24L, source.open(spec))
            val result = ByteArray(24)
            assertEquals(24, source.read(result, 0, result.size))
            assertArrayEquals(bytes.copyOfRange(192, 216), result)
            assertEquals("film", provider.opened)
        } finally {
            source.close()
            IsoPlaylistState.reset()
        }
    }

    private class LocalTree(private val file: File) : ContentProvider() {
        var opened: String? = null

        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val rows = MatrixCursor(arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE))
            when (DocumentsContract.getDocumentId(uri)) {
                "primary:BDMV" -> rows.addRow(arrayOf<Any>("dir", "STREAM", Document.MIME_TYPE_DIR, 0L))
                "dir" -> {
                    rows.addRow(arrayOf<Any>("small", "00000.m2ts", "video/mp2t", 192L))
                    rows.addRow(arrayOf<Any>("film", file.name, "video/mp2t", file.length()))
                }
            }
            return rows
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            opened = DocumentsContract.getDocumentId(uri)
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun getType(uri: Uri) = "video/mp2t"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
