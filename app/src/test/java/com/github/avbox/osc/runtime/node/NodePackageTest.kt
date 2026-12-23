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
import okhttp3.ResponseBody.Companion.toResponseBody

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

    @Test fun interruptedDownloadResumesOrRestartsWhenRangesAreIgnored() {
        val partial = File(c.cacheDir, "download.part")
        val data = "{}\n1234567890"
        val transfer = NodeDownload(partial, 10) {}
        fun answer(text: String, range: String? = null) = okhttp3.Response.Builder()
            .request(okhttp3.Request.Builder().url(NodePackage.base).build())
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(if (range == null) 200 else 206)
            .apply { if (range != null) header("Content-Range", range) }
            .message("test").body(text.toResponseBody()).build()
        assertThrows(java.io.EOFException::class.java) {
            transfer.receive { assertEquals(0L, it); answer(data.take(8)) }
        }
        assertEquals(8L, partial.length())
        transfer.receive { assertEquals(8L, it); answer(data.drop(8), "bytes 8-12/13") }
        assertEquals(data, partial.readText())
        transfer.receive { error("No need to redownload") }
        partial.writeText(data.take(8))
        transfer.receive { assertEquals(8L, it); answer(data) }
        assertEquals(data, partial.readText())
        partial.writeText(data.take(8))
        assertThrows(java.io.IOException::class.java) {
            transfer.receive { answer(data.drop(7), "bytes 7-12/13") }
        }
        assertFalse(partial.exists())
        assertThrows(java.io.IOException::class.java) { transfer.receive { answer(data + "bad") } }
        assertFalse(partial.exists())
    }

    @Test fun largeDownloadUsesTwoRangesAndStillWorksWithThePrimaryAlone() {
        val size = 8 * 1024 * 1024
        val payload = ByteArray(size) { (it % 251).toByte() }
        "{}\n".toByteArray().copyInto(payload)
        val partial = File(c.cacheDir, "range.part")
        for (supported in listOf(true, false)) {
            val offsets = java.util.concurrent.CopyOnWriteArrayList<Long>()
            val updates = mutableListOf<Int>()
            NodeDownload(partial, (size - 3).toLong(), updates::add).receive { offset ->
                offsets.add(offset)
                if (offset > 0 && !supported) throw java.io.IOException("second connection failed")
                val builder = okhttp3.Response.Builder()
                    .request(okhttp3.Request.Builder().url(NodePackage.base).build())
                    .protocol(okhttp3.Protocol.HTTP_1_1).header("Accept-Ranges", "bytes").message("test")
                if (offset == 0L) {
                    builder.code(200).body(payload.toResponseBody()).build()
                } else {
                    builder.code(206).header("Content-Range", "bytes " + offset + "-" + (size - 1) + "/" + size)
                        .body(payload.copyOfRange(offset.toInt(), size).toResponseBody()).build()
                }
            }
            assertEquals(listOf(0L, size / 2L), offsets)
            assertTrue(updates.zipWithNext().all { (a, b) -> a < b })
            assertArrayEquals(payload, partial.readBytes())
            partial.delete()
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
