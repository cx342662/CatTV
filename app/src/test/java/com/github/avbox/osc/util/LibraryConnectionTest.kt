package com.github.avbox.osc.util

import com.github.avbox.osc.testing.TestApplication
import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.FutureTask
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApplication::class)
class LibraryConnectionTest {
    private fun serve(vararg responses: Pair<Int,String>, action: (String) -> Unit): List<List<String>> {
        ServerSocket(0,8,InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val task = FutureTask {
                responses.map { (code, body) ->
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = socket.getInputStream().bufferedReader()
                        val headers = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                        val length = headers.firstOrNull { it.startsWith("Content-Length:",true) }?.substringAfter(":")?.trim()?.toInt() ?: 0
                        repeat(length) { input.read() }
                        val extra = if (code == 302) "Location: $body\r\n" else ""
                        socket.getOutputStream().write(("HTTP/1.1 $code Result\r\n"+extra+"Connection: close\r\nContent-Length: "+body.toByteArray().size+"\r\n\r\n"+body).toByteArray())
                        headers
                    }
                }
            }
            Thread(task).start()
            action("http://127.0.0.1:"+server.localPort+"/")
            return task.get()
        }
    }

    @Test fun prefixFallbackPaginationAndPlayback() {
        val calls = serve(404 to "",200 to """{"User":{"Id":"a"},"AccessToken":"example"}""",
            200 to """{"TotalRecordCount":2,"Items":[{"Id":"s","Name":"Season","Type":"Season"}]}""",
            200 to """{"TotalRecordCount":2,"Items":[{"Id":"v","Name":"Pilot","Type":"Episode"}]}""",
            200 to """{"PlaySessionId":"p","MediaSources":[{"Id":"a/b"},{"Id":"alt"}]}""",
            206 to "media") { url ->
            val account = PersonalLibrary.login(url+"proxy","test","test")
            val items = PersonalLibrary.list(account,"s")
            assertTrue(items.first().folder)
            val urls = PersonalLibrary.streams(account,items.last())
            assertEquals(3,urls.size)
            assertTrue(urls.first().contains("MediaSourceId=a%2Fb"))
            account.client(true).newCall(Request.Builder().url(urls.first()).header("Range","bytes=0-4").build()).execute().use {
                assertEquals("media",it.body!!.string())
            }
        }
        assertTrue(calls[1].first().contains("/proxy/Users/AuthenticateByName"))
        assertTrue(calls[3].first().contains("StartIndex=1"))
        assertTrue(calls.last().contains("X-Emby-Token: example"))
        assertTrue(calls.last().contains("Range: bytes=0-4"))
    }

    @Test fun embyCredentialsStayAtTheOriginalServer() {
        val credentials = listOf("Authorization:", "X-Emby-Authorization:", "X-Emby-Token:")
        val target = serve(200 to "video") { cdn ->
            val calls = serve(302 to cdn + "video") { url ->
                val account = LibraryAccount(url, "demo", "user", "device", "local-token")
                val request = Request.Builder().url(url + "Videos/v/stream").build()
                account.client(true).newCall(request).execute().use {
                    assertEquals("video", it.body.string())
                }
            }
            for (header in credentials) {
                assertTrue(calls.single().any { it.startsWith(header, true) })
            }
        }
        for (header in credentials) {
            assertFalse(target.single().any { it.startsWith(header, true) })
        }
    }

    @Test fun homeRowsAndSearchUseRealUserData() {
        val calls = serve(
            200 to """{"Items":[{"Id":"a","Name":"Film","Type":"Movie","RunTimeTicks":900000000,"UserData":{"PlaybackPositionTicks":250000000},"BackdropImageTags":["b"]}]}""",
            200 to """{"Items":[{"Id":"b","Name":"Show","Type":"Series","ProductionYear":2025,"CommunityRating":8.2}],"TotalRecordCount":3}""",
            200 to """{"Items":[]}""",200 to """{"Items":[]}"""
        ) { url ->
            val account = LibraryAccount(url,"demo","U","device","test")
            val resume = PersonalLibrary.page(account,Shelf.RESUME).items.single()
            assertEquals(25000L,resume.resumeMs)
            assertEquals(90000L,resume.durationMs)
            assertEquals("a",resume.backdrop)
            assertEquals(0L,resume.copy(positionMs=90000).resumeMs)
            val latest = PersonalLibrary.page(account,Shelf.RECENT,"A/B")
            assertEquals(1,latest.next)
            assertTrue(latest.items.single().folder)
            assertEquals("2025",latest.items.single().year)
            assertEquals(8.2,latest.items.single().rating!!,0.01)
            PersonalLibrary.page(account,Shelf.SEARCH,query="a&b")
            PersonalLibrary.page(account,Shelf.FAVORITES)
        }
        assertTrue(calls[0].first().contains("/Users/U/Items/Resume?"))
        assertTrue(calls[1].first().contains("ParentId=A%2FB"))
        assertTrue(calls[2].first().contains("SearchTerm=a%26b"))
        assertTrue(calls[3].first().contains("Filters=IsFavorite"))
        assertTrue(calls.all { it.contains("X-Emby-Token: test") })
    }

    @Test fun embyScopeSearchAndNativeDetail() {
        val data = """{"Id":"11","Name":"A & B","Type":"Movie","ProductionYear":2024,"Overview":"Story","Genres":["Drama"],"ProviderIds":{"Tmdb":"123"},"People":[{"Type":"Director","Name":"Author"}]}"""
        val calls = serve(200 to """{"Items":[$data],"TotalRecordCount":1}""", 200 to data) { url ->
            val account = LibraryAccount(url, "u", "viewer", "device", "local-test", "My library")
            try {
                val home = LibrarySources.register(account)
                val public = com.github.avbox.osc.bean.SourceBean().apply { key = "site"; searchable = 1 }
                val off = com.github.avbox.osc.bean.SourceBean().apply { key = "off"; searchable = 1 }
                val normal = com.github.avbox.osc.api.SearchSourcesState.Ui(listOf(public, off), setOf("site"))
                val active = normal.withActiveLibrary(home)
                assertEquals(listOf(home, public, off), active.sources)
                assertEquals(setOf(home.key, "site"), active.pickedKeys)
                assertEquals(setOf("site"), normal.withActiveLibrary(home, setOf("site")).pickedKeys)
                assertEquals(setOf(home.key), normal.withActiveLibrary(home, setOf(home.key.orEmpty())).pickedKeys)
                assertSame(normal, normal.withActiveLibrary(public))
                assertEquals(setOf("site"), normal.pickedKeys)
                val source = requireNotNull(LibrarySources.spider(home.key))
                val search = source.searchContent(" A & B ", false)
                assertFalse(search.contains("local-test"))
                val row = org.json.JSONObject(search).getJSONArray("list").getJSONObject(0)
                assertEquals("A & B", row.getString("vod_name"))
                assertTrue(row.getString("vod_pic").startsWith("https://library.cattv.invalid/"))
                val detail = source.detailContent(listOf(row.getString("vod_id")))
                val video = requireNotNull(com.google.gson.Gson().fromJson(detail, com.github.avbox.osc.bean.AbsJson::class.java).list).single().toXmlVideo()
                assertEquals("Story", video.des)
                assertEquals("Author", video.director)
                assertEquals("Drama", video.type)
                assertEquals(123, com.github.avbox.osc.api.TmdbPoster.libraryHint(home.key, video.skipMetadata, video.name, video.year)?.id)
                assertNull(com.github.avbox.osc.api.TmdbPoster.libraryHint("site", video.skipMetadata, video.name, video.year))
            } finally {
                LibrarySources.remove(account)
            }
        }
        assertTrue(calls[0].first().contains("/Users/viewer/Items?"))
        assertTrue(calls[0].first().contains("Recursive=true"))
        assertTrue(calls[0].first().contains("SearchTerm=A%20%26%20B"))
        assertTrue(calls[1].first().contains("/Items/11"))
    }

    @Test fun nativeEmbySource() {
        AppContextHolder.install(org.robolectric.RuntimeEnvironment.getApplication())
        val series = """{"Id":"s","Type":"Series","Name":"Series"}"""
        val calls = serve(200 to """{"Items":[{"Id":"v","Name":"Library"}]}""",
            200 to """{"Items":[$series]}""",200 to series,
            200 to """{"Items":[{"Name":"Pilot","Type":"Episode","Id":"p"}]}""",
            200 to """{"MediaSources":[{"Id":"src"}]}""",206 to "ok") { url ->
            val a = LibraryAccount(url,"u","u","d","token-private")
            val source = LibrarySources.spider(LibrarySources.register(a).key)!!
            val home = org.json.JSONObject(source.homeContent(true))
            assertTrue(home.getJSONArray("class").toString().contains("Library"))
            val id = home.getJSONArray("list").getJSONObject(0).getString("vod_id")
            val detail = org.json.JSONObject(source.detailContent(listOf(id))).getJSONArray("list").getJSONObject(0)
            val link = source.playerContent("",detail.getString("vod_play_url").substringAfter('$'),null)
            assertFalse(link.contains("token-private"))
            val req = Request.Builder().url(org.json.JSONObject(link).getString("url")).header("Range","bytes=0-1").build()
            repeat(4100) { LibrarySources.ticket(source,url + "image/$it","cover.jpg") }
            LibrarySources.call(req)!!.execute().use { assertEquals(206,it.code) }
            LibrarySources.remove(a)
            assertThrows(java.io.IOException::class.java) { LibrarySources.call(req) }
        }
        assertTrue(calls.last().any { it.contains("bytes=0-1") })
    }

    @Test fun restoredEmbyDetailReadsOnce() {
        serve(200 to """{"Name":"Film","Type":"Movie","Id":"m"}""") { url ->
            val account = LibraryAccount(url,"name","u","d","secret")
            val source = LibrarySources.spider(LibrarySources.register(account).key)!!
            val code = android.util.Base64.encodeToString("m".toByteArray(),11)
            val detail = source.detailContent(listOf(code))
            assertTrue(detail.contains("Film"))
            assertFalse(detail.contains("secret"))
            LibrarySources.remove(account)
        }
    }
}
