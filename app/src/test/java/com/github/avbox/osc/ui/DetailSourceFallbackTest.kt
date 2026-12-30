package com.github.avbox.osc.ui

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.Movie.Video.UrlBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers

@Implements(value = KV::class, isInAndroidSdk = false)
class IncognitoDetailDefaults {
    companion object {
        @JvmStatic @Implementation fun get(key: String): Any? = null
        @JvmStatic @Implementation fun get(key: String, defaultValue: Any?): Any? =
            if (key == KVKeys.INCOGNITO) true else defaultValue
        @JvmStatic @Implementation fun put(key: String, value: Any?) = true
    }
}

@RunWith(AndroidJUnit4::class)
@Config(
    sdk = [35], application = TestApplication::class,
    shadows = [IncognitoDetailDefaults::class], instrumentedPackages = ["com.github.avbox.osc.util"],
)
class DetailSourceFallbackTest {
    private val vm = DetailViewModel()

    @After fun cleanup() = vm.viewModelScope.cancel()

    private fun pendingFallback() {
        val info = VodInfo(
            id = "a", name = "Fixture", sourceKey = "first", playFlag = "default", playIndex = 1,
            seriesMap = linkedMapOf("default" to mutableListOf(
                VodInfo.VodSeries("01", "old1"), VodInfo.VodSeries("02", "old2"),
            )),
        )
        ReflectionHelpers.setField(vm, "vodInfo", info)
        ReflectionHelpers.setField(vm, "sourceKey", "first")
        ReflectionHelpers.setField(vm, "vodId", "a")
        vm.onPlayRequested(DetailPlaybackEntry.Inline)
        val searching = ReflectionHelpers.getField<MutableStateFlow<Boolean>>(vm, "_sourcesSearching")
        searching.value = true
        assertTrue(vm.startFallbackAfterLinesExhausted())
        // Simulate an asynchronous search hit without a live site or a network request.
        ReflectionHelpers.setField(vm, "sourceKey", "backup")
        ReflectionHelpers.setField(vm, "vodId", "b")
        ReflectionHelpers.setField(vm, "fallbackLoadingCandidate", true)
        searching.value = false
    }

    @Test fun backupPublishesSameEpisodeAndRequestsOneNewPlayback() {
        pendingFallback()
        val line = UrlBean.UrlInfo().apply {
            flag = "new"
            beanList = mutableListOf(UrlBean.UrlInfo.InfoBean("02", "new2"), UrlBean.UrlInfo.InfoBean("01", "new1"))
        }
        val video = Movie.Video().apply {
            sourceKey = "backup"
            name = "Fixture"
            urlBean = UrlBean().apply { infoList = mutableListOf(line) }
        }
        vm.onDetailResult(AbsXml().apply {
            sourceKey = "backup"
            movie = Movie().apply { videoList = mutableListOf(video) }
        })
        val main = shadowOf(Looper.getMainLooper())
        val limit = System.nanoTime() + 3_000_000_000L
        while (vm.playSignal.value < 2 && System.nanoTime() < limit) {
            main.idle()
            Thread.sleep(10)
        }
        assertEquals(2, vm.playSignal.value)
        val next = requireNotNull(vm.preparePlaySession()?.vod())
        assertEquals("backup", next.sourceKey)
        assertEquals("new2", next.seriesMap?.get(next.playFlag)?.get(next.playIndex)?.url)
        assertTrue(vm.inlinePlayback.value)
    }

    @Test fun exhaustedBackupRestoresOriginalWithoutLooping() {
        pendingFallback()
        vm.onDetailResult(null)
        assertEquals("first", vm.sourceKey)
        assertEquals("a", vm.vodId)
        assertEquals(1, vm.playSignal.value)
    }

    @Test fun manualEpisodeChoiceSupersedesLateBackup() {
        pendingFallback()
        vm.onEpisodeClick(0)
        vm.onDetailResult(AbsXml().apply { sourceKey = "backup" })
        assertEquals("first", vm.sourceKey)
        assertEquals(0, vm.preparePlaySession()?.vod()?.playIndex)
        assertEquals(2, vm.playSignal.value)
    }
}
