package com.github.avbox.osc.sync

import android.app.Application
import com.github.avbox.osc.data.MobileBackup
import com.github.avbox.osc.data.PortableBackup
import com.github.avbox.osc.data.TvSync
import com.github.avbox.osc.util.MD5
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class LanPairTest {
    private class Side(val source: String, val title: String) : LanMirror.Store {
        var starred = true
        var created = 100L
        override fun allFavoriteKeys() = if (starred) setOf(LanMirror.key(LanPair.source(source), "local", "123")) else emptySet()
        override fun removeFavorite(original: JSONObject) { if (original.getLong("updatedAt")==created) starred=false }
        var exact = -1
        var incoming = JSONArray()
        override fun sources() = setOf(LanPair.source(source))
        override fun exportRows(): JSONArray {
            if (!starred) return JSONArray()
            val p = JSONObject().put("url", LanPair.source(source)).put("site", "local").put("vodId", "123")
                .put("name", title).put("pic", "")
            return JSONArray().put(PortableBackup.row("favorites", p, created, "device"))
        }
        override fun watchRows() = JSONArray().put(RemoteWatch.Item(title, "第3集", 105000, 1800000, 100, false).json())
        override fun merge(rows: JSONArray, watch: JSONArray): Int {
            incoming = watch
            exact = rows.length()
            return exact
        }
    }

    @Test fun sharingIsExplicitAndRejectsCredentials() {
        assertEquals("", LanSettings.outgoing())
        assertEquals("", LanSettings.draft("https://example.org/source?token=private", arrayOf("A")))
        assertEquals("", LanSettings.draft("https://user@example.org/list", arrayOf("A")))
        val draft = LanSettings.draft("https://example.org/list", arrayOf("A","B"))
        LanSettings.accept("",draft)
        assertEquals("https://example.org/list",LanSettings.url(LanSettings.latest()))
        assertEquals(listOf("A","B"),LanSettings.keys(LanSettings.latest()).toList())
        LanSettings.clear()
        assertEquals("",LanSettings.latest())
    }

    @Test fun unpairClearsTheStoredCredential() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val app = activity.get().application
        val file = File(app.noBackupFilesDir, "cattv-pair-v2")
        LanAuto.install(activity.get(),false) { Side("https://example.org","A") }
        val pair = LanPair.parse("cattv://sync/v1/192.168.0.5/34000/" + "a".repeat(64))
        LanAuto.save(pair)
        assertTrue(LanAuto.linked())
        assertEquals(pair.service(), LanPair.parse(file.readText()).service())
        LanAuto.forget()
        assertFalse(LanAuto.linked())
        assertFalse(file.exists())
        activity.pause().stop().destroy()
    }

    @Test fun bindAndReconnect() {
        val app = RuntimeEnvironment.getApplication()
        val ip = InetAddress.getByName("192.168.1.14")
        val subnet = android.net.LinkAddress::class.java.getConstructor(InetAddress::class.java, Int::class.javaPrimitiveType).newInstance(ip,24)
        assertTrue(LanAuto.local(subnet,InetAddress.getByName("192.168.1.73")))
        assertFalse(LanAuto.local(subnet,InetAddress.getByName("192.168.2.73")))
        val a = Side("https://example.org/one","Phone")
        val b = Side("https://example.org/one","TV")
        ServerSocket(0,1,InetAddress.getByName("127.0.0.1")).use { server ->
            val tv = LanPair.create(server).at(ip,server.localPort).remember()
            val phone = LanPair.parse(tv.qr())
            assertTrue(phone.binding())
            fun round(host:LanPair, client:LanPair, left:LanPair.Library, right:LanPair.Library) {
                val job = FutureTask { server.accept().use { host.serve(it,right) {} } }
                Thread(job).start()
                Socket(server.inetAddress,server.localPort).use { client.connect(it,left) }
                assertEquals(1,job.get(5,TimeUnit.SECONDS).shared)
            }
            round(tv,phone,a,b)
            val saved = LanPair.parse(phone.remembered().qr())
            assertEquals(saved.service(),tv.remembered().service())
            assertNotEquals(tv.service(),saved.service())
            assertFalse(saved.binding())
            fun auto() = round(tv.remembered(),saved,LanMirror(app,"a",a){true},LanMirror(app,"b",b){true})
            auto()
            a.starred=false
            auto()
            assertFalse(b.starred)
            assertEquals(0,a.exact)
            a.starred=true
            b.starred=true
            auto()
            b.starred=false
            a.created=110L
            auto()
            assertTrue(a.starred)
            assertEquals(1,b.exact)
            LanMirror.clear(app,"a")
            LanMirror.clear(app,"b")
            assertTrue(runCatching { round(tv.remembered(),phone,a,b) }.isFailure)
        }
    }

    private fun transfer(phone: Side, tv: Side, mismatch: Boolean = false) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val pair = LanPair.create(server)
            var auth = false
            val task = FutureTask {
                server.accept().use { pair.serve(it, tv) { auth = true } }
            }
            Thread(task).start()
            val client = if (mismatch) LanPair.create(server) else pair
            val result = runCatching { Socket().use { client.connect(it, phone) } }
            val peer = runCatching { task.get(5, TimeUnit.SECONDS) }
            if (mismatch) {
                assertFalse(auth)
                assertTrue(result.isFailure && peer.isFailure)
                assertEquals(-1, tv.exact)
                assertEquals(-1, phone.exact)
            } else {
                assertEquals(1, result.getOrThrow().available)
                assertEquals(1, peer.getOrThrow().available)
                assertTrue(auth)
                assertEquals(phone.title, tv.incoming.getJSONObject(0).getString("title"))
                assertEquals(tv.title, phone.incoming.getJSONObject(0).getString("title"))
                assertEquals(105000L, phone.incoming.getJSONObject(0).getLong("positionMs"))
            }
        }
    }

    @Test fun noCommonSiteStillExchangesPlaybackInBothDirections() {
        val phone = Side("https://phone.example/a?token=hidden", "Film A")
        val tv = Side("http://192.168.0.3/private", "Film B")
        transfer(phone, tv)
        assertEquals(0, phone.exact)
        assertEquals(0, tv.exact)
        assertFalse(tv.incoming.toString().contains("hidden"))
    }

    @Test fun sharedSourceAlsoMergesNativeDataAndWrongCodeCannotExchange() {
        val phone = Side("https://vod.example/a", "A")
        val tv = Side(phone.source, "B")
        transfer(phone, tv)
        assertEquals(1, tv.exact)
        assertEquals(1, phone.exact)
        transfer(Side(phone.source, "A"), Side(phone.source, "B"), true)
    }

    @Test fun qrOnlyAcceptsPrivateLiteralIpv4AndFullSession() {
        val key = "ab".repeat(32)
        fun parse(ip: String, port: Int = 5001, secret: String = key) = LanPair.parse("cattv://sync/v1/$ip/$port/$secret")
        assertEquals("192.168.1.2", parse("192.168.1.2").address())
        listOf("127.0.0.1", "8.8.8.8", "localhost", "192.168.1.001", "192.168.0.2@x", "169.254.10.22").forEach {
            assertTrue(runCatching { parse(it) }.isFailure)
        }
        assertTrue(runCatching { parse("10.0.0.2", 80) }.isFailure)
        assertTrue(runCatching { parse("10.0.0.2", secret = "abcd") }.isFailure)
    }

    @Test fun realPlayerKeyAndLegacyBackupRoundTrip() {
        val old = PortableBackup.read(File("../docs/sync/examples/tv-writer.cattvbackup"))
        val snapshot = MobileBackup.fromRows(old)
        val rows = MobileBackup.toRows(snapshot, "phone", true).first
        val url = snapshot.history.single().cid.orEmpty()
        val sources = mapOf(LanPair.source(url) to url)
        val native = MobileBackup.fromRows(rows, sources)
        assertEquals(1200000L, native.positions[MD5.string2MD5("demo123A9第10集")])
        assertEquals(url, native.history.single().cid)
        for (s in listOf(native, snapshot)) {
            val watch = TvSync.watchRows(s)
            assertEquals(1200000L, (0 until watch.length()).map(watch::getJSONObject)
                .first { !it.getBoolean("favorite") }.getLong("positionMs"))
            val outgoing = MobileBackup.toRows(s, "phone", true).first
            assertTrue(outgoing.any { it.getString("recordType") == "progress" })
            assertFalse(outgoing.any { it.getString("recordType") == "subscriptions" })
            assertTrue(TvSync.localUpdates(JSONArray(outgoing), native, sources).isEmpty())
        }
    }

    @Test fun phoneAdapterKeepsOffSiteHistoryOutOfNativeSources() {
        val context = RuntimeEnvironment.getApplication()
        RemoteWatch.clear(context)
        val fixture = PortableBackup.read(File("../docs/sync/examples/tv-writer.cattvbackup"))
        val source = MobileBackup.fromRows(fixture)
        val phone = TvSync.PhoneLibrary(context, source)
        val tv = Side("https://different.example/vod", "Another film")
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val pair = LanPair.create(server)
            val peer = FutureTask { server.accept().use { pair.serve(it, tv) {} } }
            Thread(peer).start()
            val received = Socket().use { pair.connect(it, phone) }
            assertEquals(0, received.shared)
            assertEquals(0, received.imported)
            assertEquals(0, peer.get(5, TimeUnit.SECONDS).imported)
        }
        assertEquals(1, RemoteWatch.list(context).size)
        val record = RemoteWatch.parseItem(RemoteWatch.list(context).single().json().toString())
        assertEquals("Another film", record.title)
        assertTrue(RemoteWatch.matches(record, "Another film", "EP03", 1800000L))
        assertTrue((0 until tv.incoming.length()).any { tv.incoming.getJSONObject(it).getLong("positionMs") == 1200000L })
        RemoteWatch.clear(context)
    }

    @Test fun noBlindSeekOrCredentialTextAndNewerProgressWins() {
        val c = RuntimeEnvironment.getApplication()
        RemoteWatch.clear(c)
        val item = RemoteWatch.Item("Film S2", "第3集", 123000L, 1800000L, 400L, false)
        RemoteWatch.save(c, JSONArray().put(item.json()).put(item.json().put("title", "https://example.org/token=secret")))
        RemoteWatch.save(c, JSONArray().put(item.json().put("updatedAt", 100).put("positionMs", 9000L)))
        val saved = RemoteWatch.list(c).single()
        assertEquals(item.positionMs, saved.positionMs)
        assertTrue(RemoteWatch.matches(saved, "film S2", "EP03", 1800100L))
        assertFalse(RemoteWatch.matches(saved, "film S1", "EP03", 1800100L))
        assertFalse(RemoteWatch.matches(saved, "film S2", "EP04", 1800100L))
        assertFalse(RemoteWatch.matches(saved, "film S2", "EP03", 2200000L))
        RemoteWatch.clear(c)
        assertTrue(RemoteWatch.list(c).isEmpty())
    }
}
