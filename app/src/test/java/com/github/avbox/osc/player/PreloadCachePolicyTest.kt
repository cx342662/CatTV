package com.github.avbox.osc.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreloadCachePolicyTest {

    @Test
    fun freshEntryNotExpired() {
        assertFalse(PreloadCachePolicy.isExpired(nowMs = 1_000L, cachedAtMs = 0L))
    }

    @Test
    fun boundaryAtTtlStillValid() {
        assertFalse(PreloadCachePolicy.isExpired(PreloadCachePolicy.TTL_MS, 0L))
    }

    @Test
    fun beyondTtlExpired() {
        assertTrue(PreloadCachePolicy.isExpired(PreloadCachePolicy.TTL_MS + 1, 0L))
    }

    @Test
    fun capacityBoundary() {
        assertFalse(PreloadCachePolicy.sizeExceeded(PreloadCachePolicy.MAX_ENTRIES))
        assertTrue(PreloadCachePolicy.sizeExceeded(PreloadCachePolicy.MAX_ENTRIES + 1))
    }

    @Test fun signedUrlMayExpireBeforeGeneralTtl() {
        val now = 1_800_000_000_000L
        assertTrue(PreloadCachePolicy.urlExpiresSoon("https://video.example/a?Expires=1799999999", now))
        assertTrue(PreloadCachePolicy.urlExpiresSoon("https://video.example/a?v=1&exp=1800000003000#x", now))
        assertFalse(PreloadCachePolicy.urlExpiresSoon("https://video.example/a?exp=1800000020", now))
        assertFalse(PreloadCachePolicy.urlExpiresSoon("https://video.example/a?exp=3600", now))
        assertFalse(PreloadCachePolicy.urlExpiresSoon("https://video.example/a?expires=invalid", now))
        assertFalse(PreloadCachePolicy.urlExpiresSoon("https://video.example/a#?Expires=1799999999", now))
    }
}
