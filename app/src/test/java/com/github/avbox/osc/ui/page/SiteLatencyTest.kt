package com.github.avbox.osc.ui.page

import com.github.avbox.osc.bean.SourceBean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiteLatencyTest {
    private fun site(type: Int, api: String) = SourceBean().apply {
        this.type = type
        this.api = api
    }

    @Test fun ordinaryHttpSitesCanBeProbed() {
        for (type in listOf(0, 1, 4)) {
            for (url in listOf("http://example.test/xml", "https://example.test/api?v=1")) {
                assertEquals(url, site(type, url).passiveProbeUrl())
            }
        }
    }

    @Test fun pluginsNeverRunForLatencyEvenWithHttpAddresses() {
        for (api in listOf("csp_Drive", "cattv-node://drive", "https://example.test/drive.js")) {
            assertNull(site(3, api).passiveProbeUrl())
        }
        assertNull(site(1, "cattv-node://drive").passiveProbeUrl())
        assertNull(site(1, "csp_Drive").passiveProbeUrl())
        assertNull(site(2, "https://example.test/other").passiveProbeUrl())
    }

    @Test fun manualSitesAreSkippedEvenWithHttpAddresses() {
        val panel = site(1, "https://example.test/panel").apply { manualOnly = true }
        assertNull(panel.passiveProbeUrl())
    }
}
