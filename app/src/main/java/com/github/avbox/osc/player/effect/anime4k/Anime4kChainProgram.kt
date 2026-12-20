package com.github.avbox.osc.player.effect.anime4k

import android.app.ActivityManager
import android.content.Context
import android.opengl.GLES20
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import com.github.avbox.osc.player.core.EffectCanvas
import com.github.avbox.osc.player.effect.VideoFilterLoad
import com.github.avbox.osc.util.AppLog

internal class Anime4kChainProgram(
    private val context: Context,
    private val tier: Anime4kTier?,
    hdr: Boolean,
    private val load: VideoFilterLoad,
) : BaseGlShaderProgram(hdr, if (hdr) 1 else Anime4kBudget.OUTPUT_POOL_SIZE) {

    private val passes = ArrayList<CompiledPass>()
    private val targets = ArrayList<Target>()
    private var copyProgram: GlProgram? = null
    private var outputWidth = 0
    private var outputHeight = 0
    private var failed = hdr || tier == null
    private var firstFrameLogged = false
    private val previousFramebuffer = IntArray(1)
    private val previousViewport = IntArray(4)
    private val sharpen = FloatArray(1)
    private var nextThermalCheck = 0L

    private fun overheated(): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val now = SystemClock.elapsedRealtime()
        if (now < nextThermalCheck) return false
        nextThermalCheck = now + 3_000
        val power = context.getSystemService(PowerManager::class.java) ?: return false
        return try {
            power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        releaseGl()
        firstFrameLogged = false
        outputWidth = inputWidth
        outputHeight = inputHeight
        if (!failed && overheated()) bypassForHeat()
        if (!failed) {
            try {
                build(requireNotNull(tier), inputWidth, inputHeight)
                Anime4kStatus.onBuildSucceeded()
            } catch (e: Exception) {
                failed = true
                releaseGl()
                Anime4kStatus.onBuildFailed()
                AppLog.e(
                    "Anime4kChain",
                    "echo-anime4k chain build failed, fallback to passthrough: " +
                        "${e.javaClass.simpleName}: ${e.message}",
                    e,
                )
            }
        }
        return Size(outputWidth, outputHeight)
    }

    private fun bypassForHeat() {
        failed = true
        releaseGl()
        Anime4kStatus.onBuildFailed()
        AppLog.i("echo-anime4k thermal limit, bypass until player restart")
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            if (!failed && overheated()) bypassForHeat()
            if (failed || load.overloaded || load.speed > 1.25f || Anime4kStatus.bypass()) {
                drawCopy(inputTexId)
                logFirstFrame()
                return
            }
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, previousFramebuffer, 0)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, previousViewport, 0)
            passes.forEachIndexed { index, compiled ->
                try {
                    if (compiled.writesScreen) {
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, previousFramebuffer[0])
                        GLES20.glViewport(
                            previousViewport[0],
                            previousViewport[1],
                            previousViewport[2],
                            previousViewport[3],
                        )
                    } else {
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, compiled.targetFramebuffer)
                        GLES20.glViewport(0, 0, compiled.width, compiled.height)
                    }
                    val program = compiled.program
                    program.use()
                    compiled.bindings.forEachIndexed { unit, binding ->
                        val textureId = if (binding.isInput) inputTexId else binding.textureId
                        if (binding.sampler) {
                            try {
                                program.setSamplerTexIdUniform(binding.uniform, textureId, unit)
                            } catch (e: RuntimeException) {
                                binding.sampler = false
                            }
                        }
                    }
                    if (compiled.writesScreen) {
                        sharpen[0] = Anime4kSettings.sharpen()
                        program.setFloatsUniformIfPresent("uSharpen", sharpen)
                    }
                    program.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                } catch (e: RuntimeException) {
                    AppLog.e("Anime4kChain", "echo-anime4k draw failed at pass #${index + 1}/${passes.size}", e)
                    throw e
                }
            }
            logFirstFrame()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        releaseGl()
    }

    private fun build(tier: Anime4kTier, inputWidth: Int, inputHeight: Int) {
        fun load(asset: String): List<Anime4kPass> = Anime4kShader.parse(
            context.assets.open(ANIME4K_ASSET_DIR + asset).bufferedReader().use { it.readText() },
        )

        val canvas = EffectCanvas.get()
        val clamp = load(ANIME4K_CLAMP_HIGHLIGHTS)
        val restore = tier.restore?.let { load(it) }.orEmpty()
        val upscale = tier.upscale?.let { load(it) }.orEmpty()
        val deblurOn = Anime4kSettings.deblur()
        val deblur = if (deblurOn) load(ANIME4K_DEBLUR_DOG) else emptyList()
        val composed = Anime4kShader.compose(restore, upscale, deblur, clamp, inputWidth, canvas, deblurOn)
        val memory = context.getSystemService(ActivityManager::class.java)
        val maxTexture = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexture, 0)
        val budget = Anime4kBudget(memory?.memoryClass ?: 128, memory?.isLowRamDevice == true, maxTexture[0])
        fun plan(count: Int): List<Anime4kPassIo> {
            val steps = composed.passes.dropLast((composed.upscaleCount - count) * upscale.size)
            return Anime4kShader.assignTargets(Anime4kShader.planPasses(steps, inputWidth, inputHeight, canvas))
        }
        val (upscaleCount, pipeline) = budget.select(composed.upscaleCount, ::plan)
            ?: error("texture budget exceeded for ${inputWidth}x$inputHeight, tier=${tier.name}")
        val last = pipeline.last().planned
        check(last.pass.save == Anime4kShader.MAIN) { "last pass must SAVE MAIN: ${last.pass.name}" }
        val byTarget = HashMap<Int, Target>()
        pipeline.forEach { item ->
            val plannedPass = item.planned
            val targetFramebuffer: Int
            if (item.outputTarget == Anime4kShader.SCREEN_TARGET) {
                targetFramebuffer = 0
            } else {
                val target = byTarget[item.outputTarget]
                    ?: newTarget(plannedPass.width, plannedPass.height).also { byTarget[item.outputTarget] = it }
                targetFramebuffer = target.framebuffer
            }
            val program = GlProgram(VERTEX_SHADER, plannedPass.pass.fragmentShader)
            val bindings = item.bindings.map { binding ->
                val target = byTarget[binding.target]
                BoundBinding("uTex${binding.name}", target?.texture ?: 0, target == null)
            }
            passes.add(
                CompiledPass(
                    program = program,
                    bindings = bindings,
                    targetFramebuffer = targetFramebuffer,
                    width = plannedPass.width,
                    height = plannedPass.height,
                    writesScreen = plannedPass.writesScreen,
                ),
            )
            program.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
            // Texture dimensions only change on configure, not between frames.
            for (binding in item.bindings) {
                program.setFloatsUniformIfPresent("uPt${binding.name}", floatArrayOf(1f / binding.width, 1f / binding.height))
                program.setFloatsUniformIfPresent("uSize${binding.name}", floatArrayOf(binding.width.toFloat(), binding.height.toFloat()))
            }
        }
        outputWidth = last.width
        outputHeight = last.height
        AppLog.i(
            "echo-anime4k chain: tier=${tier.name} passes=${passes.size}" +
                " in=${inputWidth}x$inputHeight out=${outputWidth}x$outputHeight" +
                " canvas=${canvas?.get(0)}x${canvas?.get(1)}" +
                " clamp=${clamp.size} restore=${restore.size}" +
                " deblur=${deblur.size} upscale=${upscale.size}x$upscaleCount" +
                " targets=${targets.size}",
        )
    }

    private fun logFirstFrame() {
        if (firstFrameLogged) return
        firstFrameLogged = true
        AppLog.i(
            "echo-anime4k draw: tier=${tier?.name ?: "off"} passes=${passes.size}" +
                " out=${outputWidth}x$outputHeight" + if (failed) " (passthrough)" else "",
        )
    }

    private fun newTarget(width: Int, height: Int): Target {
        val texture = GlUtil.createTexture(width, height, false)
        val framebuffer = try {
            createFramebuffer(texture)
        } catch (e: Exception) {
            GlUtil.deleteTexture(texture)
            throw e
        }
        val target = Target(texture, framebuffer, width, height)
        targets.add(target)
        return target
    }

    private fun drawCopy(inputTexId: Int) {
        val program = copyProgram ?: GlProgram(VERTEX_SHADER, COPY_SHADER).also {
            it.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
            copyProgram = it
        }
        program.use()
        program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun createFramebuffer(textureId: Int): Int {
        val ids = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, previousFramebuffer, 0)
        GLES20.glGenFramebuffers(1, ids, 0)
        check(ids[0] != 0) { "Unable to allocate framebuffer" }
        try {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ids[0])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, textureId, 0,
            )
            check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                "Incomplete Anime4K framebuffer"
            }
            return ids[0]
        } catch (e: Exception) {
            deleteFramebuffer(ids[0])
            throw e
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, previousFramebuffer[0])
        }
    }

    private fun deleteFramebuffer(id: Int) {
        GLES20.glDeleteFramebuffers(1, intArrayOf(id), 0)
    }

    private fun releaseTargets() {
        targets.forEach { target ->
            try {
                GlUtil.deleteTexture(target.texture)
            } catch (e: GlUtil.GlException) {
                AppLog.e("Anime4kChain", "delete target texture failed", e)
            }
            deleteFramebuffer(target.framebuffer)
        }
        targets.clear()
    }

    private fun releaseGl() {
        fun delete(program: GlProgram) {
            try {
                program.delete()
            } catch (e: GlUtil.GlException) {
                AppLog.e("Anime4kChain", "release program failed", e)
            }
        }
        passes.forEach { delete(it.program) }
        copyProgram?.let(::delete)
        passes.clear()
        releaseTargets()
        copyProgram = null
    }

    private class Target(val texture: Int, val framebuffer: Int, val width: Int, val height: Int)

    private class BoundBinding(
        val uniform: String,
        val textureId: Int,
        val isInput: Boolean,
    ) {
        var sampler = true
    }

    private class CompiledPass(
        val program: GlProgram,
        val bindings: List<BoundBinding>,
        val targetFramebuffer: Int,
        val width: Int,
        val height: Int,
        val writesScreen: Boolean,
    )

    private companion object {

        const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            varying vec2 vTexCoord;
            void main() {
              gl_Position = aFramePosition;
              vTexCoord = aFramePosition.xy * 0.5 + 0.5;
            }
            """

        const val COPY_SHADER = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            varying vec2 vTexCoord;
            void main() {
              gl_FragColor = texture2D(uTexSampler, vTexCoord);
            }
            """
    }
}
