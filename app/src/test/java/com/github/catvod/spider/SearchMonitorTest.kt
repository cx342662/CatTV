package com.github.catvod.spider

import com.github.avbox.osc.base.isInjectedSearchMonitor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class DanmakuSearchButton {
    fun startMonitoring() = Unit
}

class SearchMonitorTest {
    @Test fun onlyMonitorFromSamePluginIsRejected() {
        val name = "com.github.catvod.spider.Init\$1"
        val loader = javaClass.classLoader
        assertTrue(isInjectedSearchMonitor(name, loader))
        assertFalse(isInjectedSearchMonitor("com.github.catvod.spider.Init\$2", loader))
        assertFalse(isInjectedSearchMonitor(name, object : ClassLoader(loader) {}))
        assertFalse(isInjectedSearchMonitor(name, null))
    }
}
