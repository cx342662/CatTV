package com.github.avbox.osc.ui

import com.github.avbox.osc.api.TmdbApi
import com.github.avbox.osc.bean.VodInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetailMetadataTest {
    @Test fun movieAndSeriesRuntimeComeFromMetadataOnly() {
        assertEquals(112, TmdbApi.parseDetail("""{"runtime":112}""")?.runtimeMinutes)
        assertEquals(45, TmdbApi.parseDetail("""{"episode_run_time":[45,45]}""")?.runtimeMinutes)
        assertNull(TmdbApi.parseDetail("""{"runtime":0,"episode_run_time":[38,52]}""")?.runtimeMinutes)
        assertNull(TmdbApi.parseDetail("""{"episode_run_time":[null,"",0,-3]}""")?.runtimeMinutes)
        assertNull(TmdbApi.parseDetail("{}")?.runtimeMinutes)
    }

    @Test fun metadataUsesOrderedNonemptyFields() {
        val info = VodInfo(year = 2024, type = "剧情，犯罪", area = " 西班牙 ")
        assertEquals(listOf("2024", "西班牙", "剧情,犯罪"), detailFields(null, info))
        val detail = TmdbApi.parseDetail("""{"release_date":"2026-12-11","genres":[{"name":"悬疑"},{"name":"惊悚"}]}""")
        assertEquals(listOf("2026/12/11", "西班牙", "悬疑,惊悚"), detailFields(detail, info))
        assertEquals(emptyList<String>(), detailFields(null, VodInfo()))
    }

    @Test fun streamLabelsPreferTheSelectedEpisodeAndDoNotInventSpecifications() {
        assertEquals(listOf("3.4 GB", "1080P", "SDR", "HEVC"),
            detailMediaTags("正片 3.4 GB 1080P SDR HEVC", "4K"))
        assertEquals(listOf("4K", "HDR10+", "H.265"), detailMediaTags("第2集", "4K HDR10+ H.265"))
        assertEquals(emptyList<String>(), detailMediaTags("第2集", "蓝光-2【推荐】"))
        assertEquals(emptyList<String>(), detailMediaTags(null, "4K / 1080P"))
    }
}
