package com.github.avbox.osc.player

import android.content.res.Configuration
import com.github.avbox.osc.R
import com.github.avbox.osc.player.core.RetryPolicy.Transport
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlayerErrorTipTextTest {

    @Test
    fun simplified_embedsStatusCode() {
        assertEquals(
            "片源播放失败（HTTP 403），请切换线路或更换片源",
            format(R.string.player_error_play_http, "zh-CN", 403),
        )
    }

    @Test
    fun english_embedsStatusCode() {
        assertEquals(
            "Source playback failed (HTTP 403). Try another line or source.",
            format(R.string.player_error_play_http, "en", 403),
        )
    }

    @Test
    fun simplified_prefixesSiteName() {
        assertEquals(
            "咕噜：Parse Failed",
            format(R.string.player_site_failed, "zh-CN", "咕噜", "Parse Failed"),
        )
    }

    @Test
    fun english_prefixesSiteName() {
        assertEquals(
            "Gulu: Parse Failed",
            format(R.string.player_site_failed, "en", "Gulu", "Parse Failed"),
        )
    }

    @Test
    fun traditional_embedsStatusCode() {
        assertEquals(
            "片源播放失敗（HTTP 403），請切換線路或更換片源",
            format(R.string.player_error_play_http, "zh-TW", 403),
        )
    }

    @Test
    fun hongKong_embedsStatusCode() {
        assertEquals(
            "片源播放失敗（HTTP 403），請切換線路或更換片源",
            format(R.string.player_error_play_http, "zh-HK", 403),
        )
    }

    @Test
    fun traditional_prefixesSiteName() {
        assertEquals(
            "咕嚕：Parse Failed",
            format(R.string.player_site_failed, "zh-TW", "咕嚕", "Parse Failed"),
        )
    }

    @Test fun terminalStatusExplainsTheHttpResponse() {
        assertEquals("片源跳转失败，请刷新播放地址（HTTP 302）", format(httpFailureHint(302), "zh-CN", 302))
        for (locale in listOf("zh-CN", "zh-HK", "zh-TW", "en")) {
            for (status in listOf(302, 401, 403, 404, 410, 416, 429, 503, 418)) {
                org.junit.Assert.assertTrue(format(httpFailureHint(status), locale, status).contains("HTTP $status"))
            }
        }
    }

    @Test fun safeHintsDistinguishNetworkDecodeAndOutputFailures() {
        val code = "ERROR_CODE_DECODING_FAILED"
        assertEquals(R.string.playback_dns, playbackFailureHint(null, 0, Transport.DNS))
        assertEquals(R.string.playback_timeout, playbackFailureHint(null, 0, Transport.TIMEOUT))
        assertEquals(R.string.playback_audio_decode, playbackFailureHint(code, ExoPlayer.ERROR_TRACK_AUDIO, Transport.OTHER))
        assertEquals(R.string.playback_video_decode, playbackFailureHint(code, ExoPlayer.ERROR_TRACK_VIDEO, Transport.OTHER))
        assertEquals(R.string.playback_audio_output, playbackFailureHint("ERROR_CODE_AUDIO_TRACK_WRITE_FAILED", 1, Transport.OTHER))
        assertEquals(0, playbackFailureHint("untrusted input", 0, Transport.OTHER))
        val previous = PlaybackAttemptState(lastFailureHint = R.string.playback_timeout, lastHttpStatus = 404)
        assertEquals(0, previous.beginNewPlay().lastFailureHint)
        assertEquals(0, previous.beginSession().lastFailureHint)
    }

    private fun format(resId: Int, languageTag: String, vararg args: Any): String {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration)
        config.setLocale(Locale.forLanguageTag(languageTag))
        return app.createConfigurationContext(config).getString(resId, *args)
    }
}
