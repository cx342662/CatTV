package com.github.avbox.osc.runtime.node

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class NodeCommentsTest {
    @Test fun reserveOnlyWhenLocalServiceEnabled() {
        val boot = File("bootstrap.cjs")
        val script = File("source.cjs")
        val plain = listOf("node", boot.absolutePath, script.absolutePath, "31001")
        assertEquals(plain, NodeService.arguments(boot, script, 31001, false).toList())
        assertEquals(plain + "--host-comments", NodeService.arguments(boot, script, 31001, true).toList())
    }
}
