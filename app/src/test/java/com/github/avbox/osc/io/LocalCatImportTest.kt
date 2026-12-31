package com.github.avbox.osc.io

import android.app.Application
import android.net.Uri
import com.github.avbox.osc.runtime.node.LocalCatPackage
import com.github.avbox.osc.runtime.node.NodeScriptStore
import com.github.avbox.osc.runtime.node.NodeSourceRuntime
import com.github.avbox.osc.ui.page.SubscriptionKind
import com.github.avbox.osc.ui.page.subscriptionKindHint
import com.github.avbox.osc.util.AppContextHolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LocalCatImportTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val directory get() = File(context.filesDir, "catnode")
    private val js = "module.exports.start = () => {}"
    private val digest = NodeScriptStore.copyAndDigest(js.byteInputStream(), null)

    private fun file(name: String, text: String): Uri =
        Uri.fromFile(File(context.cacheDir, name).apply { writeText(text) })

    private fun archive(vararg entries: Pair<String, String>) = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { zip ->
            entries.forEach { (name, contents) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(contents.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray().inputStream()

    @Test fun documentPickerChoosesQuickJsOrNodeAndRestoresWithoutTheOriginalDocument() {
        val uri = Uri.parse("content://test.files/本地猫源.JS")
        shadowOf(context.contentResolver).registerInputStream(uri, js.byteInputStream())
        assertEquals(LocalInput.ChooseJs(uri), importLocalDocuments(context, listOf(uri), false))
        val ready = importLocalDocuments(context, listOf(uri), true) as LocalInput.Ready
        assertEquals("本地猫源", ready.name)
        assertEquals(SubscriptionKind.CAT, subscriptionKindHint(ready.api))
        assertTrue(NodeSourceRuntime.isChecksumSource(ready.api, digest))
        assertEquals(digest, NodeScriptStore.localDigest(ready.api))
        val script = NodeScriptStore.prepare(directory, ready.api, digest) { fail("No download") }
        assertTrue(NodeScriptStore.isLocalEntry(directory, script))
        assertEquals(js, script.readText())
        assertNull(NodeScriptStore.localFile(directory, ready.api + "/../index.js"))
        script.writeText("changed")
        assertThrows(NodeScriptStore.ChecksumMismatch::class.java) {
            NodeScriptStore.prepare(directory, ready.api, digest) { fail("No download") }
        }
    }

    @Test fun acceptsPairOrChecksumFirstAndNeverTreatsDigestAloneAsSource() {
        val uri = file("site.js", js)
        val md5 = file("site.js.md5", "\uFEFF" + digest.uppercase() + "  site.js\n")
        val next = importLocalDocuments(context, listOf(md5), true) as LocalInput.NeedScript
        val direct = importLocalDocuments(context, listOf(md5, uri), false)
        assertEquals(direct, importLocalDocuments(context, listOf(uri), true, next.digest))
        assertThrows(NodeScriptStore.ChecksumMismatch::class.java) {
            importLocalDocuments(context, listOf(uri, file("bad.md5", "0".repeat(32))), true)
        }
        assertThrows(LocalCatPackage.InvalidChecksum::class.java) {
            importLocalDocuments(context, listOf(file("bad.md5", "invalid")), true)
        }
    }

    @Test fun zipKeepsRelativeFilesAndUsesOneEntryInsideAnOuterFolder() {
        val zip = archive("bundle/index.js" to js, "bundle/index.js.md5" to digest,
            "bundle/node_modules/demo/index.js" to "exports.ok=true", "bundle/data/list.json" to "[]")
        val url = LocalCatPackage.install(directory, zip, true)
        val entry = NodeScriptStore.prepare(directory, url, digest) { fail("No download") }
        assertEquals("[]", File(entry.parentFile, "data/list.json").readText())
        assertTrue(File(entry.parentFile, "node_modules/demo/index.js").isFile)
        assertEquals(js, entry.readText())
        AppContextHolder.install(context)
        assertTrue(removeLocalCopy(url))
        assertFalse(entry.exists())
    }

    @Test fun importsLargeMainScriptAndChecksItAgainAfterReopening() {
        val zip = File(context.cacheDir, "大包.zip")
        val block = ByteArray(64 * 1024) { 32 }
        ZipOutputStream(zip.outputStream()).use { output ->
            output.putNextEntry(ZipEntry("猫源/猫源/index.js"))
            repeat(322) { output.write(block) }
            output.closeEntry()
            output.putNextEntry(ZipEntry("猫源/猫源/index.config.js"))
            output.write("module.exports = {}".toByteArray())
            output.closeEntry()
        }
        val ready = importLocalDocuments(context, listOf(Uri.fromFile(zip)), true) as LocalInput.Ready
        val hash = requireNotNull(NodeScriptStore.localDigest(ready.api))
        assertTrue(zip.delete())
        val entry = NodeScriptStore.prepare(directory, ready.api, hash) { fail("No download") }
        assertEquals(322L * block.size, entry.length())
        assertEquals("module.exports = {}", File(entry.parentFile, "index.config.js").readText())
        val standalone = entry.inputStream().use { LocalCatPackage.install(directory, it, false) }
        assertEquals(hash, NodeScriptStore.localDigest(standalone))
        assertEquals(entry.length(), NodeScriptStore.prepare(directory, standalone, hash).length())
    }

    @Test fun mainAndConfigDocumentsUseSeparateChecksumsAndDistinctInstallations() {
        val config = "module.exports = {default: {mode: 1}}"
        val main = file("index.js", js)
        val settings = file("index.config.js", config)
        val mainMd5 = file("index.js.md5", digest)
        val settingsMd5 = file("index.config.js.md5", NodeScriptStore.copyAndDigest(config.byteInputStream(), null))
        val first = importLocalDocuments(context, listOf(settingsMd5, main, mainMd5, settings), true) as LocalInput.Ready
        val entry = NodeScriptStore.prepare(directory, first.api, digest)
        assertEquals(config, File(entry.parentFile, "index.config.js").readText())
        assertEquals(first, importLocalDocuments(context, listOf(main, settings), false))
        assertThrows(LocalCatPackage.InvalidPackage::class.java) {
            importLocalDocuments(context, listOf(settings), true)
        }
        file("index.config.js", "module.exports = {}")
        assertThrows(NodeScriptStore.ChecksumMismatch::class.java) {
            importLocalDocuments(context, listOf(settings, settingsMd5, main), true)
        }
        val changed = importLocalDocuments(context, listOf(settings, main), true) as LocalInput.Ready
        assertNotEquals(first.api, changed.api)
        assertEquals(config, File(entry.parentFile, "index.config.js").readText())
    }

    @Test fun acceptsRelativeAndWindowsZipFoldersAndChecksConfigDigest() {
        val zip = archive(".\\文件夹\\index.js" to js, ".\\文件夹\\index.config.js" to "{}")
        val url = LocalCatPackage.install(directory, zip, true)
        assertTrue(File(NodeScriptStore.prepare(directory, url, digest).parentFile, "index.config.js").isFile)
        val bad = archive("index.js" to js, "index.config.js" to "{}", "index.config.js.md5" to digest)
        assertThrows(NodeScriptStore.ChecksumMismatch::class.java) { LocalCatPackage.install(directory, bad, true) }
    }

    @Test fun rejectsBrokenOrAmbiguousArchivesBeforePublishing() {
        for (bad in listOf(
            archive("index.js" to js, "../oops" to "oops"),
            archive("index.js" to js, "..\\oops" to "oops"),
            archive("index.js" to js, "./index.js" to js),
            archive("a/index.js" to js, "b/index.js" to js),
            archive("index.js.md5" to digest),
            archive("index.js" to js, "index.md5" to "0".repeat(32)),
            archive("test/index.js" to ""),
        )) {
            assertThrows(Exception::class.java) { LocalCatPackage.install(directory, bad, true) }
            assertTrue(File(directory, "local").listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun mixedSubscriptionReopensAndAppendsWithoutLosingExistingChoices() {
        AppContextHolder.install(context)
        val storage = requireNotNull(context.getExternalFilesDir(null)?.parentFile)
        org.robolectric.shadows.ShadowEnvironment.setExternalStorageDirectory(storage.toPath())
        val first = MixedSources.add(context, file("first.py", "old")).copy(name = "renamed")
        val disabled = MixedSources.add(context, file("disabled.js", js)).copy(enabled = false)
        val url = MixedSources.save(listOf(first, disabled))
        val second = MixedSources.add(context, file("next.js", js))
        val third = MixedSources.add(context, file("third.py", "third"))
        val updated = MixedSources.load() + listOf(second, third)
        assertEquals(url, MixedSources.save(updated))
        assertEquals(listOf(first, disabled, second, third), MixedSources.load())
        val config = File(storage, url.removePrefix("clan://localhost/"))
        val sites = org.json.JSONObject(config.readText()).getJSONArray("sites")
        assertEquals(listOf(first.key, second.key, third.key), (0 until sites.length()).map {
            sites.getJSONObject(it).getString("key")
        })
        assertEquals(first.key, MixedSources.add(context, file("first.py", "updated")).key)
        assertEquals("updated", File(config.parentFile, first.key + ".py").readText())
    }

    @Test fun importsStandalonePythonWithoutStartingNodeAndRefreshesSameDocument() {
        AppContextHolder.install(context)
        val storage = requireNotNull(context.getExternalFilesDir(null)?.parentFile)
        org.robolectric.shadows.ShadowEnvironment.setExternalStorageDirectory(storage.toPath())
        val uri = Uri.parse("content://test.files/本地测试4K.py")
        shadowOf(context.contentResolver).registerInputStream(uri, "class Spider: pass".byteInputStream())
        val ready = importLocalDocuments(context, listOf(uri), true) as LocalInput.Ready
        assertEquals("本地测试4K", ready.name)
        assertTrue(ready.api.endsWith(".json"))
        assertFalse(NodeScriptStore.isChecksumUrl(ready.api))
        val folder = File(FileUtils.externalFilesPath(), "config")
        val script = folder.walk().single { it.extension == "py" }
        assertEquals("class Spider: pass", script.readText())
        val update = "class Spider:\n    def init(self, extend=''): pass"
        shadowOf(context.contentResolver).registerInputStream(uri, update.byteInputStream())
        assertEquals(ready, importLocalDocuments(context, listOf(uri), false))
        assertEquals(update, script.readText())
    }

    @Test fun regularConfigsKeepTheirExistingImporter() {
        val uri = file("盒子.json", "{}")
        assertEquals(LocalInput.Regular(uri), importLocalDocuments(context, listOf(uri), false))
        assertThrows(LocalCatPackage.InvalidPackage::class.java) {
            importLocalDocuments(context, listOf(uri), true)
        }
    }
}
