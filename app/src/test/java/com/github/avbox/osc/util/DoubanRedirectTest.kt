package com.github.avbox.osc.util

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DoubanRedirectTest {
    private val original = Request.Builder().url("http://api.douban.com/v2/example?start=0")
        .header("Host", "frodo.douban.com")
        .header("User-Agent", "client")
        .header("Accept", "application/json")
        .header("Referer", "https://m.douban.com/")
        .header("Origin", "https://m.douban.com")
        .header("Cookie", "session=private")
        .header("Authorization", "Bearer private")
        .header("X-Session", "private")
        .build()

    private val destination = "https://frodo.douban.com/v2/example?start=0"

    @Test fun declaredDoubanHostKeepsOnlyItsExistingRefererOnHttpsUpgrade() {
        val redirected = original.newBuilder().url(destination).build()
        val sent = RedirectHeaders.sanitize(original, redirected)
        assertEquals(original.header("Referer"), sent.header("Referer"))
        assertEquals(redirected.url, sent.url)
        assertEquals("client", sent.header("User-Agent"))
        for (name in listOf("Cookie", "Authorization", "X-Session", "Origin")) {
            assertNull(name, sent.header(name))
        }
        checkIsolation(original, "https://cdn.invalid/v2/example?start=0")
    }

    @Test fun missingChangedOrRepeatedRefererIsNotForwarded() {
        val without = original.newBuilder().removeHeader("Referer").build()
        checkIsolation(without, destination)
        val changed = original.newBuilder().url(destination).header("referer", "https://other.invalid/").build()
        assertNull(RedirectHeaders.sanitize(original, changed).header("Referer"))
        checkIsolation(original.newBuilder().addHeader("Referer", "https://other.invalid/").build(), destination)
    }

    @Test fun onlyTheDeclaredHttpGetMayUpgrade() {
        checkIsolation(original.newBuilder().removeHeader("Host").build(), destination)
        checkIsolation(original.newBuilder().header("Host", "other.invalid").build(), destination)
        checkIsolation(original.newBuilder().addHeader("Host", "frodo.douban.com").build(), destination)
        checkIsolation(original.newBuilder().head().build(), destination)
        for (url in listOf(
            "http://api.douban.com:8080/v2/example",
            "https://api.douban.com/v2/example",
            "http://api.douban.com.invalid/v2/example",
        )) checkIsolation(original.newBuilder().url(url).build(), destination)
    }

    private fun checkIsolation(first: Request, url: String) {
        val target = first.newBuilder().url(url).build()
        val sent = RedirectHeaders.sanitize(first, target)
        assertEquals(target.url, sent.url)
        assertEquals("client", sent.header("User-Agent"))
        assertEquals("application/json", sent.header("Accept"))
        for (name in listOf("Cookie", "Authorization", "X-Session", "Origin", "Referer")) {
            assertNull("$url $name", sent.header(name))
        }
    }

    @Test fun unrelatedRedirectsStillDropOriginalHeaders() {
        for (url in listOf(
            "https://frodo.douban.com.invalid/v2/example?start=0",
            "http://frodo.douban.com/v2/example?start=0",
            "https://frodo.douban.com:8443/v2/example?start=0",
            "https://frodo.douban.com/other",
            "https://douban.com/v2/example?start=0",
            "https://api.douban.com:8443/v2/example?start=0",
            "http://api.douban.com:8080/v2/example?start=0",
        )) checkIsolation(original, url)
        checkIsolation(original.newBuilder().url("https://api.douban.com/").build(), original.url.toString())
        checkIsolation(original.newBuilder().url("http://other.invalid/").build(), "https://api.douban.com/")
    }
}
