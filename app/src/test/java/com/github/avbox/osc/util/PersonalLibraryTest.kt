package com.github.avbox.osc.util

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner
import com.github.avbox.osc.testing.TestApplication
import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.FutureTask

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApplication::class)
class PersonalLibraryTest {
    @Test fun clientVersionFollowsInstalledVersion() {
        val version = com.github.avbox.osc.BuildConfig.VERSION_NAME
        assertTrue(PersonalLibrary.authorization("test").endsWith("Version=\"$version\""))
    }

    @Test fun foldersAndVideosOnly() {
        val xml = """<d:multistatus xmlns:d="DAV:">
            <d:response><d:href>/dav/</d:href></d:response>
            <d:response><d:href>/dav/show</d:href><d:collection/></d:response>
            <d:response><d:href>/dav/My%20Film.mkv</d:href></d:response>
            <d:response><d:href>/dav/note.txt</d:href></d:response>
            <d:response><d:href>https://other.test/dav/a.mp4</d:href></d:response>
            </d:multistatus>"""
        val files = PersonalLibrary.dav(xml,"https://host.test/dav/")
        assertEquals(listOf("show","My Film.mkv"), files.map { it.title })
        assertEquals("https://host.test/dav/show/",files.first().path)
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
            val acc = PersonalLibrary.login("http://127.0.0.1:"+server.localPort+"/","demo","test",true)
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
