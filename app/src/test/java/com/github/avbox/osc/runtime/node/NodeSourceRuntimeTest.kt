package com.github.avbox.osc.runtime.node

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class NodeSourceRuntimeTest {
    @Test fun recognizesChecksumWithoutTreatingOrdinaryJsAsNode() {
        val hash = "97ef55fda60bb81cde44413eca8affd4"
        assertTrue(NodeSourceRuntime.isChecksumSource("https://example.test/index.js.md5?version=1", hash))
        assertTrue(NodeSourceRuntime.isChecksumSource("https://example.test/index.JS.MD5#name", "\uFEFF" + hash.uppercase() + "\n"))
        assertFalse(NodeSourceRuntime.isChecksumSource("https://example.test/index.js?name=.js.md5", hash))
        assertFalse(NodeSourceRuntime.isChecksumSource("https://example.test/index.js.md5", hash + "extra"))
        assertEquals("https://example.test/index.js?file=backup.md5",
            NodeScriptStore.scriptUrl("https://example.test/index.js.md5?file=backup.md5#name"))
        assertEquals("https://example.test/index.js", NodeScriptStore.scriptUrl("https://example.test/index.js.md5;pk;option"))
        assertFalse(NodeSourceRuntime.isChecksumSource("https://example.test/index.js", hash))
        assertFalse(NodeSourceRuntime.isChecksumSource("https://example.test/index.js.md5", "not a checksum"))
    }

    @Test fun convertsVideoSitesWithoutLosingMetadata() {
        val site = JSONObject().put("key", "nodejs_test").put("name", "Test").put("type", 0)
            .put("api", "/spider/test/0").put("searchable", 1).put("ext", "original")
        val root = JSONObject().put("video", JSONObject().put("sites", JSONArray().put(site)))
        val normalized = NodeSourceRuntime.normalizeConfig(root, 22000).getJSONArray("sites").getJSONObject(0)
        assertEquals(3, normalized.getInt("type"))
        assertEquals("cattv-node://127.0.0.1:22000/spider/test/0", normalized.getString("api"))
        assertEquals("original", normalized.getString("ext"))
        assertEquals(0, site.getInt("type"))
    }

    @Test(expected = java.io.IOException::class)
    fun rejectsEndpointsOutsideTheRuntime() {
        val root = JSONObject().put("sites", JSONArray().put(JSONObject().put("api", "https://example.test/spider/a")))
        NodeSourceRuntime.normalizeConfig(root, 22000)
    }
}
