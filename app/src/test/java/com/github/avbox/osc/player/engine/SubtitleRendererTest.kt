package com.github.avbox.osc.player.engine

import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.source.EmptySampleStream
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.video.VideoRendererEventListener
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class SubtitleRendererTest {
    @Test fun hlsWebVttTrackIsReadyForTheDefaultRendererOnStartAndSourceChange() {
        val extractor = HlsTsExtractorFactory(HlsEndList()).experimentalParseSubtitlesDuringExtraction(true)
        val factory = EngineRenderersFactory(
            RuntimeEnvironment.getApplication(), { 0L }, mutableListOf(), mutableListOf(), false, null,
        )
        val renderers = factory.createRenderers(
            Handler(Looper.getMainLooper()), object : VideoRendererEventListener {},
            object : AudioRendererEventListener {}, {}, {},
        )
        val text = renderers.single { it.trackType == C.TRACK_TYPE_TEXT }
        for (language in listOf("zh", "en")) {
            val track = Format.Builder().setSampleMimeType(MimeTypes.TEXT_VTT).setLanguage(language).build()
            val format = extractor.getOutputTextFormat(track)
            text.enable(
                RendererConfiguration.DEFAULT, arrayOf(format), EmptySampleStream(),
                0L, false, true, 0L, 0L, MediaPeriodId(language),
            )
            assertEquals(MimeTypes.APPLICATION_MEDIA3_CUES, format.sampleMimeType)
            assertEquals(language, format.language)
            text.disable()
        }
        renderers.forEach { it.release() }
    }

    @Test fun passthroughDoesNotRelabelSubtitlesWhenExtractionIsOff() {
        val extractor = HlsTsExtractorFactory(HlsEndList()).experimentalParseSubtitlesDuringExtraction(false)
        val track = Format.Builder().setSampleMimeType(MimeTypes.TEXT_VTT).build()
        assertEquals(track, extractor.getOutputTextFormat(track))
    }
}
