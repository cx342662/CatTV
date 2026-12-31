package com.github.avbox.osc.runtime.node

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LogVarPackageTest {
    @Test fun upgradeInstallsBundledWorkerAndReusesItOnRestart() {
        val app = RuntimeEnvironment.getApplication()
        val old = File(app.noBackupFilesDir, "logvar-1.21.3-r3")
        old.mkdirs()
        File(old, "installed").writeText("1.21.3")
        val root = LogVarService.install(app)
        assertNotEquals(old, root)
        val version = File(root, "installed").readText()
        assertEquals("1.23.0", version)
        assertTrue(File(root, "danmu_api/configs/globals.js").readText().contains("VERSION: '$version'"))
        assertTrue(File(root, "moonbit-dist/full/dan-any-full.wasm").isFile)
        assertTrue(File(root, "moonbit-dist/lite/dan-any-lite.wasm").isFile)
        val worker = File(root, "danmu_api/worker.mjs")
        val contents = worker.readText()
        assertTrue(contents.isNotBlank())
        worker.appendText("\n// cached")
        assertEquals(root, LogVarService.install(app))
        assertTrue(worker.readText().endsWith("// cached"))
        assertTrue(worker.delete())
        assertEquals(contents, File(LogVarService.install(app), "danmu_api/worker.mjs").readText())
    }
}
