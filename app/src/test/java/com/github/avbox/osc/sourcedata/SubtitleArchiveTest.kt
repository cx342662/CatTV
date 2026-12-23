package com.github.avbox.osc.sourcedata

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SubtitleArchiveTest {
    @get:Rule val tmp = TemporaryFolder()
    private val base = "https://assrt.net/sub/test"
    @Test fun recognizesFlexibleFileLists() {
        val html = """<div onclick="return onthefly( 123, '4', 'A+B%20字幕.SRT', 1)"></div>
            <a id="btn_download" href="/whole.zip"></a>"""
        val sub = SubtitleArchive.parse(html, base) { error("unnecessary") }.single()
        assertEquals("A+B 字幕.SRT", sub.name)
        assertTrue(sub.url.orEmpty().contains("/123/-/4/"))
    }

    @Test fun opensWholeZipWithoutUsingEntryPaths() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for (path in listOf("readme.txt", "../test.srt", "folder/字幕.ass")) {
                zip.putNextEntry(ZipEntry(path))
                zip.write("test".toByteArray())
                zip.closeEntry()
            }
        }
        val files = SubtitleArchive.parse("""<a id="btn_download" href="/whole.zip?d=1"></a>""", base) {
            assertEquals("https://assrt.net/whole.zip?d=1", it)
            SubtitleArchive.extract(bytes.toByteArray().inputStream(), tmp.root)
        }
        assertEquals(listOf("test.srt", "字幕.ass"), files.map { it.name })
        files.forEach {
            val file = File(requireNotNull(it.url))
            assertEquals(File(tmp.root, "online-subs"), file.parentFile)
            assertEquals("test", file.readText())
        }
    }
}
