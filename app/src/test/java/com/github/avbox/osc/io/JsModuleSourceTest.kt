package com.github.avbox.osc.io

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

class JsModuleSourceTest {
    private fun call(text: String, status: Int = 200, policy: String = "public") =
        OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture").header("Cache-Control", policy)
                .body(text.toResponseBody()).build()
        }.build().newCall(Request.Builder().url("https://example.invalid/module?v=1").build())

    @Test fun exactBuiltInNameAndExtensionlessUrls() {
        assertEquals("cat.js", JsModuleSource.resolve("https://example.invalid/lib/cat.js?v=1"))
        assertEquals("模板.js", JsModuleSource.resolve("clan://localhost/模板.js"))
        for (name in listOf("bobcat.js", "file:///custom.mjs", "https://example.invalid/api?file=cat.js")) {
            assertEquals(name, JsModuleSource.resolve(name))
        }
    }

    @Test fun successfulModuleIsCachedUnlessProhibited() {
        val saved = mutableListOf<String>()
        val module = "export default {}"
        val request = call("\uFEFF" + module)
        assertEquals(module, JsModuleSource.fetch(request) { saved.add(it) })
        assertEquals(TimeUnit.SECONDS.toNanos(20), request.timeout().timeoutNanos())
        for (policy in listOf("no-store", "no-cache")) {
            assertEquals(module, JsModuleSource.fetch(call(module, policy = policy)) { saved.add(it) })
        }
        assertEquals(listOf(module), saved)
    }

    @Test fun rejectsErrorPagesOversizeAndPartialDownloads() {
        for (request in listOf(
            call("missing", 404), call("partial", 206), call("\uFEFF   <html>error"),
            call("Not Found"), call(" "), call("x".repeat(8 * 1024 * 1024 + 1)),
        )) {
            val failure = runCatching { JsModuleSource.fetch(request) { fail("invalid module persisted") } }.exceptionOrNull()
            assertTrue(failure is IOException)
        }
    }
}
