package com.github.avbox.osc.player

import com.github.avbox.osc.player.core.PlayState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MpvPlayerContractTest {
    @Test fun commandsWithoutNativeInitializationAreSafe() {
        val player = MpvPlayer(RuntimeEnvironment.getApplication())
        assertFalse(player.start())
        assertFalse(player.pause())
        assertFalse(player.stop())
        assertEquals(0L, player.duration)
        assertEquals(0L, player.currentPosition)
        player.seekTo(1000)
        player.setSpeed(1.5f)
        assertEquals(1.5f, player.speed, 0f)
        player.release()
        player.release()
        assertEquals(PlayState.IDLE, player.playState)
    }
    @Test fun certificateBundleCanBeReadByNativeTls() {
        val file = com.github.avbox.osc.util.MpvCertificates.prepare(RuntimeEnvironment.getApplication())
        val certificates = file.inputStream().use { java.security.cert.CertificateFactory.getInstance("X.509").generateCertificates(it) }
        assertTrue(certificates.size > 100)
        assertEquals(file, com.github.avbox.osc.util.MpvCertificates.prepare(RuntimeEnvironment.getApplication()))
    }
    @Test fun defaultBadgeAndMpvKeysAreRegistered() {
        val registry = com.github.avbox.osc.util.kv.KVKeySpec()
        assertEquals(String::class.java, registry.typeOf("mpv_hwdec"))
        assertNotNull(registry.typeOf("mpv_cache_mb"))
    }
}
