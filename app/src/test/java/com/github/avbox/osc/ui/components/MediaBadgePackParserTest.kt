package com.github.avbox.osc.ui.components

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.github.avbox.osc.util.kvcodec.KVDecoder
import com.github.avbox.osc.util.kv.KVKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35])
class MediaBadgePackParserTest {
    @Test fun supportsLookaroundRulesUsedByExternalPacks() {
        val rule = MediaBadgePackParser.parse("""{"filters":[{"name":"HEVC","pattern":"(?i)(?<![a-z0-9])(?:hevc|h[ ._-]?265)(?![a-z0-9])"}]}""").single()
        assertTrue(rule.pattern.matcher("Movie.2160p.H.265.HDR10").find())
        assertFalse(rule.pattern.matcher("xhevcx").find())
    }

    @Test(timeout = 1000) fun boundsPathologicalBacktracking() {
        assertFalse(BadgePattern.compile("(a+)+$").matcher("a".repeat(4000) + "!").find())
    }

    @Test fun acceptsArrayAndAlternativeFieldNames() {
        val rule = MediaBadgePackParser.parse("""[{"label":"HDR","regex":"hdr","imageUrl":"https://example.com/hdr.svg"}]""").single()
        assertEquals("HDR", rule.label)
        assertEquals("https://example.com/hdr.svg", rule.image)
        assertTrue(rule.pattern.matcher("HDR10").find())
    }

    @Test fun acceptsWrappedRules() {
        for (key in listOf("filters", "rules", "badges")) {
            assertEquals(1, MediaBadgePackParser.parse("""{"$key":[{"name":"4K","pattern":"2160"}]}""").size)
        }
    }

    @Test fun savedLibraryAndTogglesRoundTripThroughExistingCodec() {
        val codec = KVDecoder().apply { setRegistry(KVKeySpec()) }
        val saved = """{"urls":["https://example.com/badges.json"],"selected":"https://example.com/badges.json"}"""
        val encoded = codec.encode(saved)
        assertEquals(saved, codec.decode<String>("media_badges_library", encoded, null))
        assertEquals(saved, codec.decode<String>("media_badges_saved:https://example.com/badges.json", encoded, null))
        assertEquals("1306612", codec.decode<String>("douban_title_binding_example", codec.encode("1306612"), null))
        assertEquals("1306612", codec.decode<String>("douban_binding_example", codec.encode("1306612"), null))
        assertEquals(false, codec.decode<Boolean>("media_badges_enabled", codec.encode(false), true))
        assertEquals(true, codec.decode<Boolean>("background_playback", codec.encode(true), false))
    }

    @Test fun rejectsDisabledAndInvalidRules() {
        val rules = MediaBadgePackParser.parse("""{"filters":[{"name":"disabled","pattern":".*","isEnabled":false},{"name":"broken","pattern":"["},{"name":"valid","pattern":"4k","imageURL":"http://example.com/a.svg"}]}""")
        assertEquals(1, rules.size)
        assertNull(rules.single().image)
    }
}
