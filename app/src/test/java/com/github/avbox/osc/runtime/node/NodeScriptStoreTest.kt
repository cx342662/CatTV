package com.github.avbox.osc.runtime.node

import android.app.Application
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class NodeScriptStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val address = "https://example.test/index.js.md5?v=2"
    private val digest = "900150983cd24fb0d6963f7d28e17f72"
    private var requests = 0
    private var data = "abc"
    private val client by lazy {
        OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            assertEquals("https://example.test/index.js?v=2", chain.request().url.toString())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(data.toResponseBody()).build()
        }.build()
    }

    @Test fun rejectsBytesBeyondTheLimitWithASpecificError() {
        assertEquals(digest, NodeScriptStore.copyAndDigest("abc".byteInputStream(), null, 3))
        assertThrows(NodeScriptStore.SizeLimitExceeded::class.java) {
            NodeScriptStore.copyAndDigest("abcd".byteInputStream(), null, 3)
        }
    }

    @Test fun checksCachedBytesAndOnlyDownloadsOnMissOrCorruption() {
        val file = NodeScriptStore.prepare(folder.root, address, digest, client)
        assertEquals(data, file.readText())
        assertEquals(file, NodeScriptStore.prepare(folder.root, address, digest, client))
        assertEquals(1, requests)
        file.writeText("truncated")
        assertEquals(data, NodeScriptStore.prepare(folder.root, address, digest, client).readText())
        assertEquals(2, requests)
    }

    @Test fun mismatchedOrCancelledDownloadIsNeverInstalled() {
        data = "unexpected response"
        assertTrue(runCatching { NodeScriptStore.prepare(folder.root, address, digest, client) }.exceptionOrNull() is IOException)
        assertTrue(folder.root.listFiles().orEmpty().isEmpty())
        data = "abc"
        assertTrue(runCatching {
            NodeScriptStore.prepare(folder.root, address, digest, client) { it.cancel() }
        }.exceptionOrNull() is IOException)
        assertTrue(folder.root.listFiles().orEmpty().isEmpty())
    }
}
