package com.github.avbox.osc.runtime.node

import android.app.Application
import com.github.avbox.osc.BuildConfig
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class NodePackageTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private fun manifest() = JSONObject(javaClass.getResourceAsStream("/node-v1.json")!!.bufferedReader().use { it.readText() })

    @Test fun signedVersionSupportsArm64AndRejectsTampering() {
        val arm = listOf("arm64-v8a")
        for (sdk in 34..37) NodePackage.verify(c, manifest(), sdk, arm)
        assertTrue(runCatching { NodePackage.verify(c, manifest(), 23, arm) }.isFailure)
        assertTrue(runCatching { NodePackage.verify(c, manifest(), 35, listOf("x86_64")) }.isFailure)
        for (key in listOf("version", "sha256", "url", "jni", "elfSize", "notes", "signature", "elfSha256", "maxCatTV")) {
            assertTrue(runCatching { NodePackage.verify(c, manifest().put(key, "../bad"), 35, arm) }.isFailure)
        }
    }

    @Test fun installedFileSurvivesShortDownloadAndRunningLock() {
        val path = System.getenv("CATTV_NODE_TEST_FILE")
        assumeTrue(!BuildConfig.BUNDLED_NODE && path != null)
        ReflectionHelpers.setStaticField(android.os.Build::class.java, "SUPPORTED_64_BIT_ABIS", arrayOf("arm64-v8a"))
        val pkg = File(requireNotNull(path))
        assertNull(NodePackage.active(c))
        fun install() = pkg.inputStream().buffered().use { NodePackage.install(c, it, null) {} }
        install()
        val file = NodePackage.checked(c)
        assertEquals(manifest().getLong("elfSize"), file.length())
        assertFalse(NodePackage.needsDownload(c, manifest()))
        val old = NodePackage.pointer(c).readText()
        val short = pkg.inputStream().use { input -> ByteArray(2048).also { input.read(it) } }
        assertTrue(runCatching { NodePackage.install(c, short.inputStream(), null) {} }.isFailure)
        assertEquals(old, NodePackage.pointer(c).readText())
        assertFalse(NodePackage.root(c).listFiles().orEmpty().any { it.name.endsWith(".part") })
        assertEquals(file, NodePackage.checked(c))
        NodePackage.lock(c).use { lock ->
            lock.channel.lock().use { assertTrue(runCatching { NodePackage.remove(c) }.isFailure) }
        }
        assertTrue(file.setWritable(true))
        java.io.RandomAccessFile(file, "rw").use { it.writeByte(0) }
        assertTrue(runCatching { NodePackage.checked(c) }.isFailure)
        assertTrue(NodePackage.needsDownload(c, manifest()))
        install()
        assertEquals(file, NodePackage.checked(c))
        NodePackage.remove(c)
        assertFalse(file.exists())
        assertNull(NodePackage.active(c))
    }
}
