package com.github.avbox.osc.ui

import com.github.avbox.osc.ui.components.*
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.ui.page.MediaBadgeSettings
import kotlinx.coroutines.runBlocking
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.player.state.ParamsChoice
import com.github.avbox.osc.player.state.SelectDialogState
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.components.LocalCardPreviewMode
import com.github.avbox.osc.ui.components.localCardPreviewVideos
import com.github.avbox.osc.ui.player.PlayerAspectPanel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w420dp-h933dp-xxhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilmBadgeEngineTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private val previous=AppContextHolder.context()
    @org.junit.After fun restoreContext(){
        AppContextHolder::class.java.getDeclaredField("appContext").apply { isAccessible=true }.set(null,previous)
    }
    private fun screen(){
        AppContextHolder.install(compose.activity)
        compose.setContent { MaterialTheme { MediaBadgeSettings {} } }
        compose.onNodeWithText("启用影视徽章").assertIsDisplayed()
        compose.onNodeWithText("详情页展示").assertDoesNotExist()
        compose.onNodeWithText("徽章商店").assertIsDisplayed()
        compose.onNodeWithText("当前徽章包").assertIsDisplayed()
    }
    @Test fun sliderKeepsPreviousSettingAndCanSelectTwenty() {
        AppContextHolder.install(compose.activity)
        val previous = BadgeShelf.opt("count", "8")
        try {
            BadgeShelf.set("count", 12)
            screen()
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(2)
            val label = com.github.avbox.osc.R.string.badges_page_count
            compose.onNodeWithText(compose.activity.getString(label, 12)).performScrollTo().assertIsDisplayed()
            val slider = compose.onNode(hasProgressBarRangeInfo(
                androidx.compose.ui.semantics.ProgressBarRangeInfo(12f, 1f..20f, 18)))
            slider.performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(20f) }
            compose.onNodeWithText(compose.activity.getString(label, 20)).assertIsDisplayed()
            compose.runOnIdle { assertEquals(20, BadgeShelf.pageSize) }
            System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { dir ->
                compose.mainClock.advanceTimeBy(500)
                File(dir, "badges-20.png").outputStream().use {
                    compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
                        .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        } finally {
            BadgeShelf.set("count", previous)
        }
    }
    @Test fun phone()=screen()
    @Config(qualifiers="zh-rCN-w1280dp-h800dp-xhdpi")
    @Test fun tablet()=screen()
    private fun strip(){
        AppContextHolder.install(compose.activity)
        val movie=com.github.avbox.osc.bean.TmdbDetail(overview="",rating=0.0,genres=List(9){"类型$it"},cast=emptyList(),seasons=emptyList())
        compose.setContent { MaterialTheme { MediaBadgeRow("",Modifier,onVideo=true,detail=movie) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("类型0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("类型8",useUnmergedTree=true).assertIsNotDisplayed()
        compose.onNodeWithText("类型0").performClick()
        compose.onNodeWithText("类型0",useUnmergedTree=true).assertIsNotDisplayed()
        compose.onNodeWithText("收起").assertDoesNotExist()
    }
    @Test fun phoneStrip()=strip()
    @Config(qualifiers="zh-rCN-w1280dp-h800dp-xhdpi")
    @Test fun tabletStrip()=strip()
    @Test fun compactCompanyLogos(){
        assertEquals(16,studioHeight(20,80))
        assertEquals(20,studioHeight(20,100))
        val file=File.createTempFile("badge",".png")
        val bitmap=android.graphics.Bitmap.createBitmap(10,10,android.graphics.Bitmap.Config.ARGB_8888)
        try {
            for(color in listOf(android.graphics.Color.BLACK,android.graphics.Color.RED,android.graphics.Color.WHITE)){
                for(y in 2..7) for(x in 2..7) bitmap.setPixel(x,y,color)
                file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                assertEquals(color==android.graphics.Color.BLACK,darkStudioLogo(file))
            }
        } finally { bitmap.recycle();file.delete() }
    }
    @Test fun companyLogoFallback(){
        AppContextHolder.install(compose.activity)
        val detail=com.github.avbox.osc.api.TmdbApi.parseDetail("""{"production_companies":[{"id":2,"name":"Walt Disney Pictures","logo_path":"/disney.png"}]}""")!!
        val facts=BadgeFacts(companies=detail.badgeCompanies.orEmpty(),companyLogos=detail.badgeCompanyLogos.orEmpty())
        val disney=recognize(facts,MediaBadges.localRules(""),categories).single()
        assertEquals("Walt Disney Pictures",disney.label)
        assertEquals(true,disney.alternateLogo?.endsWith("/w185/disney.png"))
        val custom=MediaBadgeRule("Test & Co.",BadgePattern.compile("(?!)"),group="studio")
        assertEquals(custom,recognize(BadgeFacts(companies=mapOf("999999" to "Test and Co")),listOf(custom),categories).single())
    }
    @Test fun playbackRespectsSelections(){
        AppContextHolder.install(compose.activity)
        runBlocking {
            val facts=BadgeFacts(stream="1080p HEVC")
            val selection=BadgeSelection(MediaBadges.packUrl)
            val resolution=BadgeShelf.match(facts).first { it.group=="resolution" }
            try {
                selection.setGroup("resolution",false)
                val filtered=BadgeShelf.match(facts)
                assertEquals(false,filtered.any { it.group=="resolution" })
                assertEquals(true,filtered.any { it.group=="video-codec" })
                selection.setGroup("resolution",true)
                assertEquals(true,BadgeShelf.match(facts).any { it.id==resolution.id })
                selection.setItem(resolution,false)
                assertEquals(false,BadgeShelf.match(facts).any { it.id==resolution.id })
            } finally {
                selection.setItem(resolution,true)
                selection.setGroup("resolution",true)
            }
        }
    }
    @Test fun groupChoices(){
        AppContextHolder.install(compose.activity)
        val json="""{"groups":[{"id":"custom","name":"自定义"}],"filters":[{"id":"r","groupId":"custom","name":"A","pattern":"abc","isEnabled":false}]}"""
        val rule=MediaBadgePackParser.parse(json,includeDisabled=true).single()
        assertEquals("自定义",rule.groupName)
        val a=BadgeSelection("test-a")
        a.setItem(rule,true)
        a.setGroup("custom",false)
        assertEquals(false,BadgeSelection("test-a").enabled(rule))
        a.setGroup("custom",true)
        assertEquals(true,BadgeSelection("test-a").enabled(rule))
        assertEquals(false,BadgeSelection("test-b").enabled(rule))
    }
    @Test fun manualSingleRow(){
        AppContextHolder.install(compose.activity)
        BadgeShelf.set("doubleRow",false)
        assertEquals(false, BadgeShelf.autoRotate)
        try {
            strip()
            compose.mainClock.advanceTimeBy(2500)
            compose.onNodeWithText("类型0",useUnmergedTree=true).assertIsNotDisplayed()
        } finally {
            BadgeShelf.set("doubleRow",true)
            assertEquals(false, BadgeShelf.autoRotate)
        }
    }
    @Test fun twentyBadgesFitOnePageAndWrapOnNarrowScreens() {
        val widths = List(23) { 40 }
        assertEquals(listOf(10, 10), badgePages(widths, 1200, 6, 20).first().map { it.size })
        assertEquals(listOf(20, 3), badgePages(widths, 1200, 6, 20, 1).map { it.single().size })
        assertEquals(listOf(7, 6), badgePages(widths, 1200, 6, 13).first().map { it.size })
        val narrow = badgePages(widths, 224, 6, 20)
        assertEquals(listOf(5, 5), narrow.first().map { it.size })
        assertEquals(widths.indices.toList(), narrow.flatten().flatten())
    }
    @Test fun twoRowsAndScope(){
        val wide = badgePages(List(15){40},1200,6,12,2)
        assertEquals(listOf(6,6),wide.first().map { it.size })
        assertEquals(listOf(3),wide.last().map { it.size })
        assertEquals((0..14).toList(),wide.flatten().flatten())
        assertEquals(12,badgePages(List(12){40},1200,6,12,1).single().single().size)
        val single=badgePages(List(13){40},224,6,12,1)
        assertEquals(listOf(5,5,3),single.map { it.single().size })
        val pages=badgePages(List(13){40},224,6,12)
        assertEquals(listOf(5,5),pages.first().map { it.size })
        assertEquals((0..12).toList(),pages.flatten().flatten())
        assertEquals("1080P",com.github.avbox.osc.player.state.VideoSizeGate.qualityTag(1920,800))
        assertEquals("720P",com.github.avbox.osc.player.state.VideoSizeGate.qualityTag(1280,720))
    }
    @Test fun batchesKeepEveryBadge() {
        val batches=badgeBatches(List(17){40},1000,6,12)
        assertEquals(listOf(12,5),batches.map { it.size })
        assertEquals((0..16).toList(),batches.flatten())
        assertEquals(listOf(listOf(0,1),listOf(2,3)),badgeBatches(listOf(40,50,40,50),96,6,12))
    }
    @Test fun facts(){
        AppContextHolder.install(compose.activity)
        val base="https://example.org/store/list.json"
        assertEquals("https://example.org/store/x.json",BadgeShelf.catalog("""{"packs":[{"url":"x.json"}]}""",base).single().url)
        val custom=MediaBadgePackParser.parse("""[{"name":"A","category":"studio","companyIds":[213],"image":"a.png"},{"name":"B","category":"platform","networkIds":[213]},{"name":"C","category":"studio","tmdbIds":[234]}]""",base)
        assertEquals("https://example.org/store/a.png",custom.first().image)
        assertEquals(listOf("C","B"),recognize(BadgeFacts(networks=mapOf("213" to ""),movie=234),custom+custom,categories).map{it.label})
        assertEquals(listOf("Marvel Studios","Pixar Animation Studios"),
            recognize(BadgeFacts(companies=mapOf("420" to "漫威","3" to "皮克斯")),emptyList(),categories).map { it.label })
        val f=BadgeFacts(mapOf("420" to ""),mapOf("213" to ""),listOf("动作"),872585,"4K HEVC H.265 HDR AAC")
        val dir=File("build/badge-samples")
        dir.mkdirs()
        val report=File(dir,"metrics.txt")
        report.writeText("")
        for(name in listOf("classic","xin","colorful")){
            val file=File(dir,"$name.json")
            if(!file.exists()) continue
            val rules=MediaBadgePackParser.parse(file.readText())
            if(name=="classic"){
                val tags=BadgeFacts(stream="4K SDR HEVC H.265 AAC 简中 CHS MP4",release="光阴之外.WEB-DL.1080p")
                val actual=recognize(tags,rules,categories).map { it.label }
                report.appendText("wide $actual\n")
                check(actual.containsAll(listOf("4K Ultra HD","WEB-DL","HEVC","AAC","简中","MP4")) && actual.none { it.startsWith("1080") }) { actual }
                val adult=tags.copy(release="18+ WEB-DL")
                check(recognize(adult,rules,categories).none { it.label=="18+" })
                check(recognize(adult.copy(hidePartial=false),rules,categories).first().label=="18+")
            }
            val start=System.nanoTime()
            val rows=recognize(f,rules+rules,categories).map{it.label}
            report.appendText("$name ${rules.size} ${(System.nanoTime()-start)/1000000}ms $rows\n")
            assertEquals(rows.distinct(),rows)
            check(rows.containsAll(listOf("Netflix","HEVC","AAC","HDR","奥斯卡 获奖")))
            check(recognize(f.copy(movie=0,stream=""),rules,categories).none { it.label in listOf("HEVC","AAC","HDR","奥斯卡 获奖") })
            check(recognize(BadgeFacts(),rules,categories).isEmpty())
        }
        runBlocking {
            val a=BadgeShelf.match(f)
            val start=System.nanoTime()
            val b=BadgeShelf.match(f)
            report.appendText("cached ${(System.nanoTime()-start)/1000}us ${b.map{it.label}}")
            check(a===b && a.isNotEmpty())
        }
    }
}
