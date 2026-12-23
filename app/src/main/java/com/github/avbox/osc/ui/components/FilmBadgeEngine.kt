package com.github.avbox.osc.ui.components

import androidx.compose.runtime.*
import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.util.net.Http
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import java.io.File
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.*

internal val categories = listOf("厂牌","平台","奖项","画质","音频格式","影视类型")
internal data class BadgeFacts(val companies:Map<String,String> = emptyMap(), val networks:Map<String,String> = emptyMap(),
    val genres:List<String> = emptyList(),val movie:Int=0,val stream:String="",val release:String="",val hidePartial:Boolean=true,val companyLogos:Map<String,String> = emptyMap())
internal data class PackEntry(val title:String,val url:String,val summary:String="")
internal class BadgeSelection(url:String) {
    private val prefix="pack."+java.util.UUID.nameUUIDFromBytes(url.toByteArray())+"."
    val first get()=BadgeShelf.opt(prefix+"first")
    fun pin(group:String)=BadgeShelf.set(prefix+"first",group)
    private fun category(id:String)=when {
        id.startsWith("audio")->"音频格式"
        id in setOf("film-studio","studio","company","厂牌")->"厂牌"
        id in setOf("source","platform","network","平台")->"平台"
        id in setOf("genre","type","影视类型")->"影视类型"
        id in setOf("award-icons","festival-special","honors","wheat","awards","tvprize")->"奖项"
        else->"画质"
    }
    private val groups=mutableMapOf<String,Boolean>()
    fun group(id:String)=groups.getOrPut(id){BadgeShelf.flag(prefix+"group."+id,BadgeShelf.flag(category(id)))}
    fun setGroup(id:String,on:Boolean){groups[id]=on;BadgeShelf.set(prefix+"group."+id,on)}
    private fun key(rule:MediaBadgeRule)=prefix+"item."+rule.group.length+"."+rule.group+rule.id
    fun item(rule:MediaBadgeRule)=BadgeShelf.flag(key(rule),rule.enabledByDefault)
    fun setItem(rule:MediaBadgeRule,on:Boolean)=BadgeShelf.set(key(rule),on)
    fun enabled(rule:MediaBadgeRule)=group(rule.group) && item(rule)
}
internal object BadgeShelf {
    const val MAX_PER_PAGE = 20
    val pageSize: Int get() = opt("count", "8").toIntOrNull()?.coerceIn(1, MAX_PER_PAGE) ?: 8
    private val prefs by lazy { requireNotNull(AppContextHolder.context()).getSharedPreferences("film_badges",0) }
    var epoch by mutableIntStateOf(0)
    fun opt(k:String,default:String="") = prefs.getString(k,default) ?: default
    val autoRotate get() = flag("autoRotate", false)
    fun flag(k:String,default:Boolean=true) = opt(k,default.toString()).toBoolean()
    fun set(k:String,v:Any) { prefs.edit().putString(k,v.toString()).apply();epoch++ }
    fun order() = (opt("order").split("|").filter { it in categories }+categories).distinct()
    val official = listOf("Classic","Xin","Colorful").map { PackEntry(it,"https://cx342662.github.io/huizhang/"+it.lowercase()+".json") }
    fun catalog(raw:String,url:String):List<PackEntry> {
        val a = if(raw.trimStart().startsWith("[")) JSONArray(raw) else JSONObject(raw).optJSONArray("packs")
        val base = requireNotNull(url.toHttpUrlOrNull())
        val rows = (0 until minOf(100,a?.length() ?: 0)).mapNotNull { i ->
            val obj=a?.optJSONObject(i) ?: return@mapNotNull null
            val path=obj.optString("url").ifBlank { obj.optString("json") }
            if(path.isBlank()) return@mapNotNull null
            val link=base.resolve(path)?.takeIf { it.isHttps } ?: return@mapNotNull null
            PackEntry(obj.optString("name").ifBlank { link.pathSegments.last() },link.toString(),
                listOf("description","version","author","size").map { obj.optString(it) }.filter { it.isNotBlank() }.joinToString(" · "))
        }
        if(rows.isNotEmpty()) return rows
        require(MediaBadges.parsePack(raw).isNotEmpty())
        return listOf(PackEntry(base.pathSegments.last().ifBlank { "自定义包" },url))
    }
    fun entries():List<PackEntry> = (official + runCatching {
        val a=JSONArray(opt("catalog","[]"))
        List(a.length()){ val row=a.getJSONObject(it);PackEntry(row.getString("name"),row.getString("url"),row.optString("description")) }
    }.getOrDefault(emptyList())).distinctBy { it.url }
    private val indexes=android.util.LruCache<String,Pair<Long,String>>(5)
    private val indexLocks=List(16){Mutex()}
    suspend fun index(url:String,refresh:Boolean=false):String {
        require(url.toHttpUrlOrNull()?.isHttps==true)
        val start=android.os.SystemClock.elapsedRealtime()
        return indexLocks[url.hashCode() and 15].withLock {
            val old=indexes.get(url)
            if(old!=null && (old.first>=start || (!refresh && start-old.first<300000))) return@withLock old.second
            val raw=try { Http.getLimitedUtf8(url,2000000,refresh) }
                catch(e:java.io.IOException){ delay(400);Http.getLimitedUtf8(url,2000000,true) }
            indexes.put(url,android.os.SystemClock.elapsedRealtime() to raw)
            raw
        }
    }
    suspend fun sync(url:String) {
        require(url.toHttpUrlOrNull()?.isHttps==true)
        val raw=index(url,true)
        val list=withContext(Dispatchers.Default){catalog(raw,url)}
        set("catalog",JSONArray().apply { list.forEach { put(JSONObject().put("name",it.title).put("url",it.url).put("description",it.summary)) } })
        set("source",url)
    }
    private val jobs=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val syncLock=Mutex()
    fun auto() {
        if(!flag("auto",false) || !syncLock.tryLock()) return
        jobs.launch {
            try {
                if(System.currentTimeMillis()-prefs.getLong("checked",0)<86400000) return@launch
                val source=opt("source")
                if(source.isNotBlank()) runCatching { sync(source) }
                for(url in MediaBadges.packUrls) runCatching { MediaBadges.refreshPack(url) }
                prefs.edit().putLong("checked",System.currentTimeMillis()).apply()
            } finally { syncLock.unlock() }
        }
    }
    private val locks=List(32){Mutex()}
    private val slots=Semaphore(4)
    // A cancelled image request may finish on the IO pool after the host was detached.
    private val folder get()=AppContextHolder.context()?.cacheDir?.let { File(it,"film-badges") }
    fun bytes()=folder?.listFiles()?.sumOf { it.length() } ?: 0L
    fun clear() { folder?.listFiles()?.filter { it.isFile }?.forEach { it.delete() }; indexes.evictAll(); results.evictAll(); epoch++ }
    suspend fun image(url:String,force:Boolean=false,cacheOnly:Boolean=false):File? = withContext(Dispatchers.IO) {
        val folder = this@BadgeShelf.folder ?: return@withContext null
        val key=MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        locks[(url.hashCode() and Int.MAX_VALUE)%locks.size].withLock {
            val file=File(folder,key)
            if(file.exists() && (!flag("download") || System.currentTimeMillis()-file.lastModified()<604800000)) return@withLock file
            if(cacheOnly || (!force && !flag("download"))) return@withLock null
            slots.withPermit {
                repeat(2) { attempt ->
                    try {
                        val bytes=Http.badgeBytes(url)
                        require(!bytes.take(100).toByteArray().decodeToString().contains("<html",true))
                        folder.mkdirs()
                        val temp=File(folder,"$key.tmp")
                        temp.writeBytes(bytes)
                        check(temp.renameTo(file))
                        if(BadgeShelf.bytes()>64L*1024*1024) folder.listFiles()?.sortedBy { it.lastModified() }?.take(32)?.filter { it!=file && it.name.length==64 }?.forEach { it.delete() }
                        return@withPermit file
                    } catch(e:CancellationException){throw e}
                    catch(_:Exception){if(attempt==0) delay(400)}
                }
                file.takeIf { it.exists() }
            }
        }
    }
    private val results=android.util.LruCache<Triple<BadgeFacts,Int,Int>,List<MediaBadgeRule>>(96)
    private val compileLock=Mutex()
    private var revision=-1
    private val parsed=android.util.LruCache<String,List<MediaBadgeRule>>(6)
    suspend fun rules(url:String):List<MediaBadgeRule> = withContext(Dispatchers.Default) {
        compileLock.withLock {
            if(revision!=MediaBadges.revision){parsed.evictAll();revision=MediaBadges.revision}
            parsed.get(url) ?: run {
                val own=if(url.isEmpty()) MediaBadges.localRules(url) else MediaBadgePackParser.parse(MediaBadges.readPack(url),url,true)
                val combined=if(url.isNotEmpty() && own.none { it.group in studioGroups || it.ids.isNotEmpty() })
                    own + MediaBadges.localRules("").filter { it.group=="film-studio" }
                else own
                parsed.put(url,combined)
                combined
            }
        }
    }
    fun activePacks()=(listOf(MediaBadges.packUrl)+if(flag("merge",false)) MediaBadges.packUrls else emptyList()).distinct()
    fun selection(url:String)=BadgeSelection(url)
    suspend fun match(f:BadgeFacts):List<MediaBadgeRule> = withContext(Dispatchers.Default) {
        val key=Triple(f,MediaBadges.revision,epoch)
        results.get(key)?.let { return@withContext it }
        val packs=activePacks()
        val blocked=mutableSetOf<String>()
        val disabledGenres=mutableSetOf<String>()
        val all=packs.flatMap { url ->
            val selection=selection(url)
            runCatching { rules(url) }.getOrDefault(emptyList()).filter { rule ->
                selection.enabled(rule).also { enabled ->
                    if (!enabled) {
                        blocked.add(rule.label.lowercase())
                        if (rule.group in setOf("genre","type","影视类型")) {
                            disabledGenres.add(rule.label.lowercase())
                            rule.aliases.mapTo(disabledGenres) { it.trim().lowercase() }
                        }
                    }
                }
            }
        }
        val primary=selection(packs.first())
        val matched=recognize(f,all,order()).filter { rule ->
            if(rule.group=="厂牌" && rule.label.lowercase() in blocked) return@filter false
            when(rule.group){
                "厂牌" -> primary.group("film-studio")
                "genre" -> rule in all || primary.group("genre") && rule.label.trim().lowercase() !in disabledGenres
                else -> true
            }
        }
        matched.sortedBy { if(it.group==primary.first) 0 else 1 }.also { results.put(key,it) }
    }
}

// Best Picture records: https://www.oscars.org/oscars/ceremonies/{2024,2023,2020}
internal val studioGroups=setOf("film-studio","company","studio","厂牌")
private fun studioKey(value:String)=value.lowercase(java.util.Locale.ROOT)
    .replace("&","and").filter { it.isLetterOrDigit() }
private val studios=mapOf("521" to "DreamWorks Animation","10342" to "Studio Ghibli","1" to "Lucasfilm","5" to "Columbia Pictures","25" to "20th Century Studios","8411" to "Metro-Goldwyn-Mayer","9993" to "Legendary Pictures","420" to "Marvel Studios","3" to "Pixar Animation Studios","174" to "Warner Bros. Pictures","41077" to "A24","2" to "Walt Disney Pictures","33" to "Universal Pictures","4" to "Paramount Pictures")
private val platforms=mapOf("213" to "Netflix","2739" to "Disney+","1024" to "Prime Video","49" to "HBO","453" to "Hulu","2552" to "Apple TV+")
private val aliases=mapOf("华纳兄弟影业" to "Warner Bros. Pictures","迪士尼" to "Walt Disney Pictures","迪士尼影业" to "Walt Disney Pictures","梦工厂动画" to "DreamWorks Animation","吉卜力工作室" to "Studio Ghibli","环球影业" to "Universal Pictures","派拉蒙影业" to "Paramount Pictures","二十世纪福克斯" to "20th Century Studios","20th Century Fox" to "20th Century Studios","皮克斯动画工作室" to "Pixar Animation Studios","漫威" to "Marvel Studios","亚马逊视频" to "Prime Video","爱奇艺" to "iQIYI","腾讯视频" to "WeTV","哔哩哔哩" to "bilibili","优酷" to "Youku","漫威影业" to "Marvel Studios","皮克斯" to "Pixar Animation Studios","华纳兄弟" to "Warner Bros.","奈飞" to "Netflix","网飞" to "Netflix","Science Fiction" to "科幻","Animation" to "动画","Drama" to "剧情","Action" to "动作")
internal fun recognize(f:BadgeFacts,rules:List<MediaBadgeRule>,order:List<String>):List<MediaBadgeRule>{
    val output=mutableListOf<MediaBadgeRule>()
    for(category in order) {
        val pool=rules.filter { r ->
            when(category) {
                "厂牌" -> r.group in listOf("film-studio","studio","company","厂牌") || r.ids.isNotEmpty()
                "平台" -> r.group in listOf("source","platform","network","平台","film-studio")
                "影视类型" -> r.group in listOf("genre","type","影视类型")
                "奖项" -> r.label=="奥斯卡 获奖" && r.group in listOf("award-icons","festival-special","honors","wheat","awards")
                "音频格式" -> r.group.startsWith("audio") || r.group=="音频格式"
                else -> r.group in listOf("subtitle","language","misc","edition") ||
                    (!f.hidePartial && hiddenMediaBadgeGroup(r.group)) || r.group in listOf("resolution","video-tech","video-codec","dv-profile","bit-depth","epx-fps","画质") || r.group==r.label
            }
        }
        when(category){
            "奖项" -> if(f.movie in setOf(872585,545611,496243)) pool.firstOrNull()?.let(output::add)
            "画质","音频格式" -> {
                val stream = f.stream.take(512)
                val release = f.release.take(512).replace('_',' ')
                val combined = "$stream $release"
                output += pool.filter {
                    val input = when {
                        hiddenMediaBadgeGroup(it.group) -> release
                        it.group in listOf("subtitle","language","misc","edition") || it.label in listOf("WEB-DL","BluRay","REMUX") -> combined
                        else -> stream
                    }
                    input.isNotBlank() && it.pattern.matcher(input).find()
                }.sortedBy {
                    when {
                        it.group=="subtitle" && it.label in listOf("简中","繁中","无字幕","中英") -> 0
                        it.group=="subtitle" && it.label=="中字" -> 2
                        else -> 1
                    }
                }.distinctBy { when { it.group!="misc" -> it.group; it.label in listOf("MP4","MKV") -> "container"; else -> it.id } }
                if ("1440p" in stream && output.none { it.group=="resolution" })
                    output += MediaBadgeRule("1440P",BadgePattern.compile("(?!)"),group="resolution")
            }
            else -> {
                if(category=="平台" && f.release.isNotBlank()) {
                    output+=pool.filter { it.group=="source" && it.pattern.matcher(f.release.take(512).replace('_',' ')).find() }.distinctBy { it.group }
                }
                if(f.movie>0) output+=pool.filter { f.movie.toString() in it.movies }
                val data=when(category){"厂牌"->f.companies;"平台"->f.networks;else->f.genres.associateBy { it }}
                for((id,name) in data){
                    val standard=when(category){"厂牌"->studios[id];"平台"->platforms[id];else->null}
                    val names=listOfNotNull(standard,aliases[name.trim()],name.trim()).filter { it.isNotBlank() }
                    val logo=if(category=="厂牌") f.companyLogos[id]?.takeIf { it.startsWith("/") }?.let {
                        com.github.avbox.osc.util.TmdbImages.companyBadgeUrl(it)
                    } else null
                    val keys=if(category=="厂牌") names.map(::studioKey).filter { it.length>=3 }.toSet() else emptySet()
                    val winner=pool.firstOrNull { (category=="厂牌" && id in it.ids) || (category=="平台" && id in it.networks) } ?: pool.firstOrNull { r-> names.any { n-> r.label.equals(n,true) || r.aliases.any { it.equals(n,true) } } }
                        ?: (if(keys.isEmpty()) null else pool.firstOrNull { r ->
                            studioKey(r.label) in keys || r.aliases.any { studioKey(it) in keys }
                        })
                        ?: pool.firstOrNull { r->names.any { n->r.pattern.matcher(n.take(128)).find() } }
                    if(winner!=null) output+=when {
                        logo==null || winner.image==logo -> winner
                        winner.image==null -> winner.copy(image=logo)
                        else -> winner.copy(alternateLogo=logo)
                    }
                    else if(category=="平台" || category=="厂牌") {
                        val fallback=rules.firstOrNull { r->r.group=="release-group" && names.any { r.label.equals(it,true) } }
                        if(fallback!=null) output+=fallback
                        else if(names.isNotEmpty()) {
                            output+=MediaBadgeRule(names.first().take(40),BadgePattern.compile("(?!)"),image=logo,group=category)
                        }
                    }
                    else if(category=="影视类型" && name.isNotBlank()) output+=MediaBadgeRule(aliases[name] ?: name,BadgePattern.compile("(?!)"),group="genre")
                }
            }
        }
    }
    if (!f.hidePartial && "画质" in order && Regex("""(?i)(?<![0-9])18[+＋]|限制[級级]""").containsMatchIn(f.release)
        && output.none { it.label=="18+" }) {
        output.add(0,MediaBadgeRule("18+",BadgePattern.compile("(?!)"),group="age"))
    }
    // Package-specific groups can supply explicit film IDs or release-name rules.
    val protectedGroups=setOf("wheat","honors","award-icons","festival-special","tvprize","awards","ratings","collection")
    val reserved=setOf("resolution","source","video-tech","video-codec","dv-profile","bit-depth","epx-fps",
        "subtitle","language","misc","edition","film-studio","company","studio","genre","type","network","platform")
    if("画质" in order) {
        val release=f.release.take(512).replace('_',' ')
        val custom=rules.filter { r ->
            !hiddenMediaBadgeGroup(r.group) && !r.group.startsWith("audio") && r.group !in reserved &&
                r.group !in categories && r.group!=r.label && r.ids.isEmpty() && r.networks.isEmpty() &&
                ((f.movie>0 && f.movie.toString() in r.movies) ||
                    (r.group !in protectedGroups && r.movies.isEmpty() && release.isNotBlank() && r.pattern.matcher(release).find()))
        }
        output+=custom
    }
    val ordered = if (order==categories && f.stream.isNotBlank())
        output.sortedBy { when(it.group) {
            "age" -> -1
            "resolution" -> 0
            "film-studio","studio","company","厂牌","平台","network","platform","release-group" -> 1
            "source" -> 1
            "video-tech" -> 2
            "video-codec" -> 3
            "audio-tech" -> 4
            "subtitle" -> 5
            "misc" -> 6
            else -> 7
        } } else output
    return ordered.distinctBy { it.id.lowercase() }.distinctBy { it.label.lowercase() }.take(36)
}
