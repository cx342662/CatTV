package com.github.avbox.osc.sourcedata

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class PythonPlaybackTest {
    private val id = "xchg:|line|12|series|1080p|mock"
    private val media = "https://example.invalid/video.m3u8"
    private fun response(url: String) = JSONObject().put("parse", 0).put("url", url)
        .put("msg", "ready").put("header", JSONObject().put("User-Agent", "test"))

    @Test fun resolvedMediaWithAnInformationalMessageKeepsPlaybackMetadata() {
        val result = normalizePythonPlayback(response(media).put("danmaku", "local"), id)
        assertFalse(result.has("msg"))
        assertEquals(media, result.getString("url"))
        assertEquals("test", result.getJSONObject("header").getString("User-Agent"))
        assertEquals("local", result.getString("danmaku"))
    }

    @Test fun failedExchangeIsNeverOfferedToTheDecoder() {
        val unresolved = response(id).apply { remove("msg") }
        assertEquals("", normalizePythonPlayback(unresolved, id).getString("url"))
        assertEquals(id, normalizePythonPlayback(response(id).put("parse", 1), id).getString("url"))
    }

    @Test fun explicitFailuresMissingAddressesAndResolverInputsKeepTheirMessages() {
        for (original in listOf(response(""), response("https:///bad"), response(media).put("error","offline"),
            response(media).put("code",403), response(media).put("jx",1), response(media).put("parse",1),
            response(media).put("playUrl", "https://example.invalid/resolve"))) {
            assertEquals("ready", normalizePythonPlayback(original,id).getString("msg"))
        }
    }

    private val selection = requireNotNull(EpisodeSelection.from("7", "HD", "EP12", id))
    private val echo = response(id).apply { remove("msg") }.toString()
    private val updated = id + "2"
    private fun detail(episodes: String, flag: String = "HD", vod: String = "7") =
        JSONObject().put("list", org.json.JSONArray().put(JSONObject().put("vod_id", vod)
            .put("vod_play_from", flag).put("vod_play_url", episodes))).toString()

    @Test fun refreshUsesMatchingLineAndEpisodeEvenAfterReordering() {
        val retry = selection.refreshIfUnresolved(echo, id, { true }, {
            assertEquals("7", it)
            detail("EP12\$xchg:other\$\$\$EP13\$xchg:wrong#EP12\$$updated", "SD\$\$\$HD")
        }, {
            assertEquals(updated, it)
            response(media).toString()
        })
        assertEquals(media, normalizePythonPlayback(JSONObject(retry), id).getString("url"))
    }

    @Test fun noRefreshOnServerErrorsSuccessOrParserInput() {
        for (item in listOf(response(id), response(media), JSONObject(echo).put("error", "denied"),
            JSONObject(echo).put("code", 403), JSONObject(echo).put("parse", 1),
            JSONObject(echo).put("jx", 1), JSONObject(echo).put("message", "offline"))) {
            val first = item.toString()
            assertEquals(first, selection.refreshIfUnresolved(first, id, { true },
                { error("unexpected refresh") }, { error("unexpected playback") }))
        }
        assertNull(EpisodeSelection.from(null, "HD", "EP12", id))
        assertNull(EpisodeSelection.from("7", "HD", "EP12", media))
    }

    @Test fun missingUnchangedOrAmbiguousEpisodeCannotCauseASecondPlay() {
        val entry = "EP12\$$updated"
        for (raw in listOf(detail(entry, vod = "8"), detail(entry, "SD"), detail("EP12\$$id"),
            detail("$entry#$entry"), detail("$entry\$\$\$$entry", "HD\$\$\$HD"),
            detail("EP13\$$updated"), detail("EP12\$$media"), detail(entry, "HD\$\$\$SD"), "{}")) {
            assertEquals(echo, selection.refreshIfUnresolved(echo, id, { true }, { raw },
                { error("unexpected retry") }))
        }
    }

    @Test fun switchingEpisodeDuringDetailInvalidatesRetry() {
        var current = true
        assertEquals(echo, selection.refreshIfUnresolved(echo, id, { current }, {
            current = false
            detail("EP12\$$updated")
        }, { error("stale play") }))
    }

    @Test fun aSecondEchoStopsWithoutOpeningAnOpaqueId() {
        var attempts = 0
        val retry = selection.refreshIfUnresolved(echo, id, { true }, { detail("EP12\$$updated") }, {
            attempts++
            JSONObject(echo).put("url", it).toString()
        })
        assertEquals(1, attempts)
        assertEquals("", normalizePythonPlayback(JSONObject(retry), id).getString("url"))
    }
}
