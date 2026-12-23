package com.github.avbox.osc.ui.page

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SubscriptionIconsTest {
    @Test fun iconCacheClearKeepsImportsCatalogAndPosterFiles() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val kept = listOf(
            java.io.File(context.filesDir, "subscription-icons/picture"),
            java.io.File(context.filesDir, "icon-feed.json"),
            java.io.File(context.cacheDir, "posters/sample"),
        )
        kept.forEach { it.parentFile?.mkdirs(); it.writeText("keep") }
        val cache = requireNotNull(IconFeed.images(context).diskCache)
        val editor = requireNotNull(cache.openEditor("test-icon"))
        cache.fileSystem.write(editor.data) { writeUtf8("image") }
        editor.commit()
        kotlinx.coroutines.runBlocking {
            assertEquals(true, IconFeed.imageCacheBytes(context) > 0L)
            IconFeed.clearImageCache(context)
            assertEquals(0L, IconFeed.imageCacheBytes(context))
            assertEquals(null, cache.openSnapshot("test-icon"))
            IconFeed.clearImageCache(context)
        }
        kept.forEach { assertEquals("keep", it.readText()) }
    }

    @Test fun importsListsAndRejectsLocalPaths() {
        val json = """{"icons":[{"name":"A","icon":"https://example.org/a.png"},"https://example.org/a.png","file:///private","content://provider/path"]}"""
        assertEquals(listOf(LibraryIcon("A", "https://example.org/a.png")), SubscriptionIcons.parse(json))
    }
    @Test fun resolvesRelativeUrlsFromOnlineLibraries() {
        assertEquals(listOf(LibraryIcon("B", "https://example.org/img/b.png")),
            SubscriptionIcons.parse("""{"B":"img/b.png"}""", java.net.URL("https://example.org/icons.json")))
    }
    @Test fun fullFeedAndDailyCheck() {
        val data = (1..8622).joinToString(",", "[", "]") { "\"https://example.org/$it.png\"" }
        val pages = SubscriptionIcons.parse(data).chunked(IconFeed.PAGE)
        assertEquals(180, pages.size)
        assertEquals(48, pages.first().size)
        assertEquals(30, pages.last().size)
        assertEquals(false, IconFeed.due(1, 86400000))
        assertEquals(true, IconFeed.due(1, 86400001))
        assertEquals(true, IconFeed.due(100, 1))
    }
}
