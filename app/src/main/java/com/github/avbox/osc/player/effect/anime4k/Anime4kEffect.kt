package com.github.avbox.osc.player.effect.anime4k

import android.content.Context
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.github.avbox.osc.player.effect.VideoFilterLoad

internal class Anime4kEffect(private val load: VideoFilterLoad = VideoFilterLoad()) : GlEffect {

    @Volatile
    var tier: Anime4kTier? = null

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        Anime4kChainProgram(context, tier, useHdr, load)

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = tier == null
}
