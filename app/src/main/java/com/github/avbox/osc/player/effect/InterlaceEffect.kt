package com.github.avbox.osc.player.effect

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.util.Size
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/** One instance per renderer, shared only between its playback and GL threads. */
internal class VideoFilterLoad {
    @Volatile var speed = 1f
    @Volatile var overloaded = false
        private set
    private var startMs = 0L
    private var drops = 0

    fun reset() {
        overloaded = false
        startMs = 0
        drops = 0
    }

    fun dropped(count: Int, nowMs: Long) {
        if (nowMs - startMs > 2_000) {
            startMs = nowMs
            drops = 0
        }
        drops += count
        if (drops >= 8) overloaded = true
    }
}

internal class InterlaceEffect(private val load: VideoFilterLoad, private val lowRam: Boolean) : GlEffect {
    @Volatile var permitted = false
    private var thermalLimit = false
    private var nextCheckMs = 0L

    fun accepts(format: Format): Boolean =
        format.drmInitData == null && format.rotationDegrees == 0 && !ColorInfo.isTransferHdr(format.colorInfo) &&
            format.codecs?.startsWith("dv", ignoreCase = true) != true &&
            InterlacePolicy.eligible(format.width, format.height, format.frameRate, lowRam) &&
            InterlacePolicy.interlaced(format.sampleMimeType, format.initializationData)

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
        !InterlacePolicy.eligible(inputWidth, inputHeight, -1f, lowRam)

    private fun active(context: Context): Boolean {
        if (!permitted || load.overloaded || load.speed > 1.25f || thermalLimit) return false
        if (Build.VERSION.SDK_INT >= 29 && SystemClock.elapsedRealtime() >= nextCheckMs) {
            nextCheckMs = SystemClock.elapsedRealtime() + 3_000
            thermalLimit = try {
                val power = context.getSystemService(PowerManager::class.java)
                (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE
            } catch (_: RuntimeException) {
                false
            }
        }
        return !thermalLimit
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        object : VideoAdjustShaderProgram(useHdr, FRAGMENT) {
            private var height = 0f
            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                height = if (isNoOp(inputWidth, inputHeight)) 0f else inputHeight.toFloat()
                return super.configure(inputWidth, inputHeight)
            }

            override fun bindUniforms() {
                glProgram.setFloatUniform("uHeight", if (active(context)) height else 0f)
            }
        }

    private companion object {
        // Single-rate spatial deinterlacing. Preserve one field and reconstruct only
        // alternating pixels whose two same-field neighbours support a comb pattern.
        const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform float uHeight;
            varying vec2 vTexSamplingCoord;
            const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
            void main() {
              vec2 uv = vTexSamplingCoord;
              vec4 center = texture2D(uTexSampler, uv);
              float row = floor(uv.y * uHeight);
              if (row < 2.0 || row >= uHeight - 2.0 || mod(row, 2.0) < 1.0) {
                gl_FragColor = center;
                return;
              }
              vec2 dy = vec2(0.0, 1.0 / uHeight);
              vec3 a = texture2D(uTexSampler, uv - dy).rgb;
              vec3 b = texture2D(uTexSampler, uv + dy).rgb;
              float y = dot(center.rgb, LUMA);
              float da = y - dot(a, LUMA);
              float db = y - dot(b, LUMA);
              float sameA = y - dot(texture2D(uTexSampler, uv - 2.0 * dy).rgb, LUMA);
              float sameB = y - dot(texture2D(uTexSampler, uv + 2.0 * dy).rgb, LUMA);
              float evidence = min(abs(da), abs(db)) - max(abs(sameA), abs(sameB));
              float weight = da * db > 0.0 ? smoothstep(0.035, 0.115, evidence) : 0.0;
              gl_FragColor = vec4(mix(center.rgb, (a + b) * 0.5, weight), center.a);
            }
        """
    }
}
