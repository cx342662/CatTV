package com.github.avbox.osc.ui.page

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, manifest = Config.NONE, sdk = [35])
class SubscriptionKindTest {
    @Test fun localScriptWrappers() {
        assertEquals(SubscriptionKind.PY, subscriptionKind("wrapper.json", """{"sites":[{"api":"./spider.py"}]}"""))
        assertEquals(SubscriptionKind.JS, subscriptionKind("wrapper.json", """{"sites":[{"api":"./spider.js?rev=1"}]}"""))
    }
    @Test fun unrecognizedContentIsNotBox() {
        assertEquals(SubscriptionKind.UNKNOWN, subscriptionKind("a.txt", "offline"))
        assertEquals(SubscriptionKind.BOX, subscriptionKind("a.txt", """{"sites":[{"api":"csp_Demo"}]}"""))
    }
    @Test fun classifySubscriptions() {
        assertEquals(SubscriptionKind.CAT, subscriptionKindHint("https://example.test/index.js.md5"))
        assertEquals(SubscriptionKind.JS, subscriptionKindHint("https://example.test/index.js"))
        assertEquals(SubscriptionKind.UNKNOWN, subscriptionKind("index.js.md5", "upstream error"))
        assertEquals(SubscriptionKind.CAT, subscriptionKind("index.js.md5", "a".repeat(32)))
        assertEquals(SubscriptionKind.UNKNOWN, subscriptionKind("index.js.md5", ""))
        assertEquals(SubscriptionKind.PY, subscriptionKind("a.json", "", listOf("./a.py")))
        assertEquals(SubscriptionKind.JS, subscriptionKind("a.js?v=1", ""))
        assertEquals(SubscriptionKind.BOX, subscriptionKind("a.txt", """{"sites":[{"api":"a.py"},{"api":"b.js"}]}"""))
        assertEquals(SubscriptionKind.CAT, subscriptionKind("a.txt", "", listOf("cattv-node://local")))
    }
}
