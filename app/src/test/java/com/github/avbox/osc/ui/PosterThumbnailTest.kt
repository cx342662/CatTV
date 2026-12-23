package com.github.avbox.osc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.components.PosterThumbnail
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class PosterThumbnailTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private val seen = CopyOnWriteArrayList<String>()
    private var loader: ImageLoader? = null
    private val site = "https://example.test/site.jpg"
    private val tmdb = "https://image.tmdb.org/t/p/w342/art.jpg"
    private var lookups = 0

    private fun render(pic: String?, preferred: Boolean, fail: String? = null) {
        loader = ImageLoader.Builder(compose.activity.applicationContext).components {
            add(Interceptor { chain ->
                val url = chain.request.data.toString()
                seen.add(url)
                if (url == fail) coil3.request.ErrorResult(
                    image = null, request = chain.request, throwable = java.io.IOException("HTTP 404"),
                ) else chain.withRequest(chain.request.newBuilder().data(R.drawable.card_sample_p3).build()).proceed()
            })
        }.build().also { SingletonImageLoader.setUnsafe(it) }
        val item = Movie.Video().apply { name = "Demo"; this.pic = pic }
        compose.setContent {
            Box(Modifier.size(100.dp, 150.dp)) {
                PosterThumbnail(item, null, preferred) { lookups++; tmdb }
            }
        }
        compose.waitUntil(5000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            seen.any { it != fail }
        }
        compose.waitForIdle()
    }

    @After fun reset() {
        SingletonImageLoader.reset()
        loader?.shutdown()
    }

    @Test fun normalCoverRequiresNoLookup() {
        render(site, false)
        Assert.assertEquals(0, lookups)
        Assert.assertEquals(listOf(site), seen)
    }

    @Test fun missingPosterUsesSmallTmdbEvenWithSwitchOff() {
        render(" ", false)
        Assert.assertEquals(listOf(tmdb), seen)
    }

    @Test fun brokenSiteStillGetsFallback() {
        render(site, false, site)
        Assert.assertEquals(listOf(site, tmdb), seen)
    }

    @Test fun preferredPosterDoesNotRemoveSiteWhenBroken() {
        render(site, true, tmdb)
        Assert.assertEquals(listOf(tmdb, site), seen)
    }
}
