package com.github.avbox.osc.sourcedata

import org.junit.Assert.*
import org.junit.Test

class ThunderInputTest {
    @Test fun invalidTorrentIndexReturnsParseFailure() = checkInvalidIndex("tvbox-torrent:")
    @Test fun invalidOtherIndexReturnsParseFailure() = checkInvalidIndex("tvbox-oth:")

    private fun checkInvalidIndex(prefix: String) {
        for (value in listOf("", "invalid", "99999999999999", "-1")) {
            val codes = mutableListOf<Int>()
            assertTrue(Thunder.play(prefix + value, object : Thunder.ThunderCallback {
                override fun status(code: Int, info: String) { codes.add(code) }
                override fun list(urlMap: MutableMap<Int, String>) = fail("Unexpected list")
                override fun play(url: String) = fail("Invalid playback")
            }))
            assertEquals(listOf(-1), codes)
        }
    }
}
