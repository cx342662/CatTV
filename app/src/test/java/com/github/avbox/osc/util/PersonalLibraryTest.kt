package com.github.avbox.osc.util

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner
import com.github.avbox.osc.testing.TestApplication
import java.net.ServerSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.FutureTask

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApplication::class)
class PersonalLibraryTest {
    @Test fun clientVersionFollowsInstalledVersion() {
        val version = com.github.avbox.osc.BuildConfig.VERSION_NAME
        assertTrue(PersonalLibrary.authorization("test").endsWith("Version=\"$version\""))
    }

    @Test fun onlyEmbyAccountsAreVisibleAndKeepTheirSourceKey() {
        val base = "https://host.test/"
        val rows = JSONArray()
            .put(JSONArray(listOf(base, "demo", "", "", "legacy", "drive")))
            .put(JSONArray(listOf(base, "demo", "user", "device", "token", "library")))
        val account = PersonalLibrary.accounts(rows).single()
        assertEquals("user", account.userId)
        assertEquals("library", account.note)
        val originalId = UUID.nameUUIDFromBytes(JSONArray(listOf(base, "demo", true)).toString().toByteArray())
        assertEquals("cattv_private_$originalId", LibrarySources.key(account))
    }

    @Test fun updatingAndRemovingEmbyPreservesSameNameLegacyRow() {
        fun JSONArray.rowStrings() = (0 until length()).map { getJSONArray(it).toString() }.toSet()
        val base = "https://host.test/"
        val legacy = JSONArray(listOf(base, "demo", "", "", "legacy", "drive", "extra"))
        val other = JSONArray(listOf(base, "other", "other-id", "device", "token", "other"))
        val originals = setOf(legacy.toString(), other.toString())
        val rows = JSONArray().put(legacy).put(other)
            .put(JSONArray(listOf(base, "demo", "user", "device", "token", "before")))
        val account = LibraryAccount(base, "demo", "user", "device", "new-token", "after")
        val replacement = JSONArray(listOf(base, "demo", "user", "device", "new-token", "after"))
        val updated = PersonalLibrary.updatedRows(rows, account, remove = false)
        assertEquals(3, updated.length())
        assertEquals(originals + replacement.toString(), updated.rowStrings())

        val removed = PersonalLibrary.updatedRows(updated, account, remove = true)
        assertEquals(2, removed.length())
        assertEquals(originals, removed.rowStrings())
        assertEquals("other-id", PersonalLibrary.accounts(removed).single().userId)
    }

    @Test fun embyLoginViewsItemsLogout() {
        ServerSocket(0,8,InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 6000
            val task = FutureTask {
                listOf("""{"User":{"Id":"abc"},"AccessToken":"example"}""",
                    """{"Items":[{"Name":"Shows","Id":"1"}]}""",
                    """{"Items":[{"Name":"Pilot","Id":"3","Type":"Episode","IndexNumber":1}]}""","{}").map { body ->
                    server.accept().use { socket ->
                        socket.soTimeout = 6000
                        val reader = socket.getInputStream().bufferedReader()
                        val headers = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                        val length = headers.firstOrNull { it.startsWith("Content-Length:",true) }?.substringAfter(":")?.trim()?.toInt() ?: 0
                        repeat(length) { reader.read() }
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: "+body.length+"\r\n\r\n"+body).toByteArray())
                        headers
                    }
                }
            }
            Thread(task).start()
            val acc = PersonalLibrary.login("http://127.0.0.1:"+server.localPort+"/","demo","test")
            val view = PersonalLibrary.list(acc,"").single()
            assertTrue(view.folder)
            assertTrue(PersonalLibrary.list(acc,view.path).single().path.endsWith("/Videos/3/stream?Static=true"))
            PersonalLibrary.logout(acc)
            val requests = task.get()
            assertTrue(requests.first().first().contains("/emby/Users/AuthenticateByName"))
            assertTrue(requests.drop(1).all { it.contains("X-Emby-Token: example") })
        }
    }
}
