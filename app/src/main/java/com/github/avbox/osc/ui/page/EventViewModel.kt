package com.github.avbox.osc.ui.page

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.BuildConfig
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.TimeUnit

internal data class Bulletin(
    val id: String, val title: String, val body: String, val start: Long, val end: Long,
    val popup: Boolean, val priority: Int, val image: String?, val effect: String,
    val icon: String, val color: String, val seconds: Int,
    val effectPush: Long = 0L, val noticePush: Long = 0L
) {
    val revision get() = org.json.JSONArray(listOf(id, start, title, body, effect, image)).toString()
    val pushKey = when {
        noticePush > 0 -> "$id:notice:$noticePush"
        effectPush > 0 -> "$id:effect:$effectPush"
        else -> revision
    }
    fun live(now: Long) = now in start until end
}

internal fun decodeBulletins(raw: String, build: Int): List<Bulletin> {
    val list = JSONObject(raw).getJSONArray("items")
    require(list.length() <= 100)
    return (0 until list.length()).mapNotNull { i ->
        val o = list.getJSONObject(i)
        val id = o.getString("id")
        val title = o.getString("title").trim()
        val start = o.optLong("start", 0)
        val end = o.getLong("end")
        require(start >= 0 && end <= 253402300799L)
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}")) && title.isNotEmpty() && end > start)
        if (build !in o.optInt("minCode", 0)..o.optInt("maxCode", Int.MAX_VALUE)) return@mapNotNull null
        Bulletin(id, title.take(120), o.optString("body").take(4000), start, end,
            o.optBoolean("popup"), o.optInt("priority", 0),
            o.optString("image").takeIf { it.startsWith("https://") },
            o.optString("effect"), o.optString("icon", "馃摙").take(12),
            o.optString("color"), o.optInt("seconds", 6).coerceIn(3, 60),
            o.optLong("effectPush", 0L), o.optLong("noticePush", 0L))
    }.distinctBy { it.id }.sortedByDescending { it.priority }
}

internal val LocalEvents = staticCompositionLocalOf<EventViewModel?> { null }

private val holidayEffects = setOf(
    "snow", "fireworks", "petals", "redpacket", "meteor", "lantern", "bubbles", "fireflies", "paws"
)

internal fun List<Bulletin>.holidayEffect(): String? = firstOrNull { it.effect in holidayEffects }?.effect

internal class EventViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("events", 0)
    private val client by lazy { OkHttpClient.Builder().callTimeout(9, TimeUnit.SECONDS)
        .followRedirects(false).build() }
    private var entries by mutableStateOf(emptyList<Bulletin>())
    var now by mutableLongStateOf(System.currentTimeMillis() / 1000)
        private set
    var enabled by mutableStateOf(prefs.getBoolean("effects", true))
        private set
    var banner by mutableStateOf(prefs.getBoolean("banner", true))
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var muted by mutableLongStateOf(prefs.getLong("muteUntil", 0))
    private var hidden by mutableStateOf(prefs.getStringSet("hiddenNotices", emptySet()).orEmpty().toSet())
    private var dismissed by mutableStateOf(prefs.getStringSet("dismissedPushes", emptySet()).orEmpty().toSet())
    var centerOpen by mutableStateOf(false)
        private set
    fun showCenter(open: Boolean) { centerOpen = open }
    fun dismiss(item: Bulletin) {
        dismissed = dismissed.intersect(entries.map { it.pushKey }.toSet()) + item.pushKey
        prefs.edit().putStringSet("dismissedPushes", dismissed).apply()
    }
    private var seen by mutableStateOf(prefs.getStringSet("seen", emptySet()).orEmpty().toSet())
    val archive get() = entries.filter { it.start <= now }
    val live get() = entries.filter { it.live(now) }
    internal fun visibleNotices(items: List<Bulletin>) = if (!banner) emptyList() else items.filter { it.pushKey !in dismissed && (it.noticePush > 0L || now >= muted || it.revision !in hidden) }
    val visible get() = visibleNotices(live)
    val display get() = banner && (now >= muted || visible.isNotEmpty())
    val offer get() = visible.firstOrNull { it.popup && it.pushKey !in seen && (it.noticePush > 0L || it.id !in seen) }
    fun read(item: Bulletin) {
        seen = (seen.intersect(entries.map { it.pushKey }.toSet()) + item.pushKey)
        prefs.edit().putStringSet("seen", seen).apply()
    }
    fun options(show: Boolean, effects: Boolean, today: Boolean = false, keepMute: Boolean = false, item: Bulletin? = null) {
        enabled = effects
        banner = show
        if (!keepMute) {
            val previous = if (now < muted) hidden.intersect(entries.map { it.revision }.toSet()) else emptySet()
            hidden = if (today) previous + listOfNotNull(item?.revision) else emptySet()
        }
        muted = if (keepMute) muted else if (today) Calendar.getInstance().apply {
            add(Calendar.DATE, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
        }.timeInMillis / 1000 else if (show) 0 else muted
        prefs.edit().putBoolean("effects", enabled).putBoolean("banner", banner).remove("mute").putLong("muteUntil", muted).putStringSet("hiddenNotices", hidden).apply()
    }
    // Remember pushes even when effects are already on, so a later manual dismissal sticks.
    internal fun applyEffectPushes(items: List<Bulletin>) {
        val fresh = items.filter {
            it.effectPush > 0L && it.effect in holidayEffects && it.live(now) &&
                it.effectPush > prefs.getLong("effectPush.${it.id}", 0L)
        }
        if (fresh.isEmpty()) return
        val edit = prefs.edit().putBoolean("effects", true)
        fresh.forEach { edit.putLong("effectPush.${it.id}", it.effectPush) }
        edit.apply()
        enabled = true
    }

    private var last = 0L
    private var cacheLoaded = false
    fun tick(force: Boolean = false) {
        now = System.currentTimeMillis() / 1000
        applyEffectPushes(entries)
        if (!shouldFetchEvents(now, last, busy, force)) return
        last = now
        busy = true
        viewModelScope.launch {
            try {
                if (!cacheLoaded) {
                    entries = withContext(Dispatchers.IO) {
                        runCatching { decodeBulletins(prefs.getString("feed", "").orEmpty(), BuildConfig.VERSION_CODE) }.getOrDefault(emptyList())
                    }
                    applyEffectPushes(entries)
                    cacheLoaded = true
                }
                entries = withContext(Dispatchers.IO) {
                    val request = Request.Builder().url("https://cattv-smile-king.netlify.app/events.json")
                        .header("Cache-Control", "no-cache").build()
                    client.newCall(request).execute().use {
                        check(it.code == 200)
                        val bytes = it.peekBody(131073).bytes()
                        require(bytes.size <= 131072)
                        val raw = bytes.toString(Charsets.UTF_8)
                        val result = decodeBulletins(raw, BuildConfig.VERSION_CODE)
                        if (prefs.getString("feed", null) != raw) prefs.edit().putString("feed", raw).apply()
                        result
                    }
                }
                applyEffectPushes(entries)
                failed = false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally { busy = false }
        }
    }
}

internal fun shouldFetchEvents(now: Long, last: Long, busy: Boolean, force: Boolean): Boolean =
    !busy && (force || last == 0L || now - last !in 0L until 30L)
