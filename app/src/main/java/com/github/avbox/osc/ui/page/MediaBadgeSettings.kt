package com.github.avbox.osc.ui.page

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.github.avbox.osc.R
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.components.*

import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
private fun Group(title:String,content:@Composable ColumnScope.()->Unit){
    Text(title,Modifier.padding(start=8.dp,top=14.dp,bottom=6.dp),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
    Surface(shape=RoundedCornerShape(22.dp),color=MaterialTheme.colorScheme.surfaceContainerLow){
        Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=6.dp),content=content)
    }
}

@Composable
internal fun MediaBadgeSettings(onDismiss:()->Unit) {
    val display=MediaBadges.display
    val epoch=BadgeShelf.epoch
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    var page by remember { mutableStateOf("影视徽章") }
    var source by remember { mutableStateOf(BadgeShelf.opt("source")) }
    var busy by remember { mutableStateOf(false) }
    var cache by remember { mutableLongStateOf(0L) }
    var current by remember { mutableStateOf(MediaBadges.packUrl) }
    val entries=remember(epoch){BadgeShelf.entries()}
    fun name(url:String)=if(url.isEmpty()) "内置基础包" else entries.find { it.url==url }?.title ?: url.substringBefore('?').substringAfterLast('/')
    fun runAction(block:suspend ()->String){
        if(busy)return
        busy=true
        scope.launch {
            try {
                val message=block()
                android.widget.Toast.makeText(context,message,android.widget.Toast.LENGTH_SHORT).show()
            }catch(e:CancellationException){ throw e }
            catch(_:Exception){ android.widget.Toast.makeText(context,"操作失败，请检查网络和 JSON 格式",android.widget.Toast.LENGTH_LONG).show() }
            finally {busy=false}
        }
    }
    var selectedGroup by remember { mutableStateOf("") }
    val selection=remember(current,epoch){BadgeShelf.selection(current)}
    val groups by produceState(emptyMap<String,List<MediaBadgeRule>>(),current,MediaBadges.revision,page=="徽章分组" || page=="分组详情"){
        value=emptyMap()
        if(page=="徽章分组" || page=="分组详情") {
            value=runCatching { BadgeShelf.rules(current).groupBy { it.group } }.getOrDefault(emptyMap())
        }
    }
    fun back(){if(page=="分组详情")page="徽章分组" else if(page=="影视徽章")onDismiss() else page="影视徽章"}
    LaunchedEffect(page,epoch){cache=withContext(Dispatchers.IO){BadgeShelf.bytes()}}
    androidx.compose.ui.window.Dialog(onDismissRequest={back()},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().widthIn(max=680.dp).fillMaxWidth().padding(horizontal=16.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton({back()}){Text("‹ 返回")}
                    Text(page,style=MaterialTheme.typography.titleLarge)
                }
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                key(page) { LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=48.dp)) {
                    when(page){
                        "影视徽章" -> {
                            item { Group("基础设置"){
                                SettingsSwitchRow("启用影视徽章",display.enabled,{MediaBadges.update(display.copy(enabled=it))})
                                SettingsSwitchRow("播放器展示",display.player,{MediaBadges.update(display.copy(player=it))})
                                SettingsSwitchRow("跟随播放控件",display.followControls,{MediaBadges.update(display.copy(followControls=it))})
                            } }
                            item { Group("徽章包管理"){
                                SettingsRow("当前徽章包",valueText=name(MediaBadges.packUrl),onClick={page="已安装徽章包"})
                                listOf("徽章商店","已安装徽章包","自定义徽章源","徽章预览").forEach { label ->
                                    SettingsRow(label,onClick={current=MediaBadges.packUrl;page=label})
                                }
                                SettingsSwitchRow("多包匹配",BadgeShelf.flag("merge",false),{BadgeShelf.set("merge",it)},subtitle="当前包优先，其他已安装包补充")
                            } }
                            item { Group("识别与展示"){
                                BadgeShelf.activePacks().forEach { url ->
                                    SettingsRow("分组与单枚开关",valueText=name(url),onClick={current=url;page="徽章分组"})
                                }
                                SettingsSwitchRow("显示 18+ 及发行组徽章",!display.hidePartial,{MediaBadges.update(display.copy(hidePartial=!it))})
                                var height by remember { mutableIntStateOf(BadgeShelf.opt("height","22").toIntOrNull()?.coerceIn(16,36) ?: 22) }
                                var count by remember { mutableIntStateOf(BadgeShelf.pageSize) }
                                var scale by remember { mutableIntStateOf(BadgeShelf.opt("studioScale","80").toIntOrNull()?.coerceIn(50,100) ?: 80) }
                                val preview by produceState(emptyList<MediaBadgeRule>(),MediaBadges.revision,epoch) {
                                    value=BadgeShelf.match(BadgeFacts(companies=mapOf("2" to "Walt Disney Pictures"),stream="4K HEVC")).take(4)
                                }
                                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal=14.dp),
                                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    preview.take(count).forEach { FilmImage(it,height,false,studioScale=scale) }
                                }
                                Text("播放页徽章大小   $height dp",Modifier.padding(start=14.dp))
                                Slider(height.toFloat(),{ height=Math.round(it) },Modifier.padding(horizontal=14.dp),
                                    valueRange=16f..36f,steps=19,onValueChangeFinished={BadgeShelf.set("height",height)})
                                Text("电影公司图标   $scale% · ${studioHeight(height,scale)} dp",Modifier.padding(start=14.dp))
                                Slider(scale.toFloat(),{ scale=Math.round(it) },Modifier.padding(horizontal=14.dp),
                                    valueRange=50f..100f,steps=9,onValueChangeFinished={BadgeShelf.set("studioScale",scale)})
                                SettingsSwitchRow("双排显示",BadgeShelf.flag("doubleRow"),{BadgeShelf.set("doubleRow",it)},
                                    subtitle=stringResource(R.string.badges_per_row_cap, BadgeShelf.MAX_PER_PAGE / 2))
                                SettingsSwitchRow("自动轮播",BadgeShelf.autoRotate,{BadgeShelf.set("autoRotate",it)},
                                    subtitle="多页时每 2 秒切换，关闭后可点按徽章翻页")
                                Text(stringResource(R.string.badges_page_count, count),Modifier.padding(start=14.dp))
                                Slider(count.toFloat(),{ count=Math.round(it) },Modifier.padding(horizontal=14.dp),
                                    valueRange=1f..BadgeShelf.MAX_PER_PAGE.toFloat(), steps=BadgeShelf.MAX_PER_PAGE-2,onValueChangeFinished={BadgeShelf.set("count",count)})
                            } }
                            item { Group("下载与缓存"){
                                SettingsSwitchRow("按需下载",BadgeShelf.flag("download"),{BadgeShelf.set("download",it)},subtitle="关闭后播放页仅使用已缓存图片")
                                SettingsSwitchRow("自动更新",BadgeShelf.flag("auto",false),{BadgeShelf.set("auto",it)},subtitle="使用徽章时每天检查一次已安装包")
                                SettingsRow("清空图片缓存",valueText="${cache/1024} KB",onClick={runAction {
                                    withContext(Dispatchers.IO){BadgeShelf.clear()};"已清空图片缓存"
                                }})
                            } }
                        }
                        "徽章分组" -> {
                            item { Text(name(current),Modifier.padding(12.dp),style=MaterialTheme.typography.titleMedium) }
                            if(groups.isEmpty()) item { Text("暂无可读取的分组") }
                            items(groups.entries.sortedBy { if(it.key==selection.first) 0 else 1 },key={it.key}) { (id,list) ->
                                val title=badgeGroupTitle(list.first())
                                Surface(color=MaterialTheme.colorScheme.surfaceContainerLow){
                                    Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.padding(horizontal=10.dp)){
                                        Column(Modifier.weight(1f)){
                                            TextButton({selectedGroup=id;page="分组详情"}){Text("$title  ·  ${list.size} 枚  ›")}
                                            if(display.hidePartial && hiddenMediaBadgeGroup(id)) Text("受 18+ 及发行组总开关限制",style=MaterialTheme.typography.labelSmall)
                                        }
                                        TextButton({selection.pin(if(selection.first==id) "" else id)}){Text(if(selection.first==id)"取消置顶" else "置顶")}
                                        Switch(selection.group(id),{selection.setGroup(id,it)})
                                    }
                                }
                            }
                        }
                        "分组详情" -> {
                            val list=groups[selectedGroup].orEmpty()
                            item { Group(list.firstOrNull()?.let(::badgeGroupTitle).orEmpty()){
                                SettingsSwitchRow("显示本组",selection.group(selectedGroup),{selection.setGroup(selectedGroup,it)})
                            } }
                            items(list){ rule ->
                                Surface(color=MaterialTheme.colorScheme.surfaceContainerLow){
                                    Row(Modifier.padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
                                        if(rule.image!=null && !(display.hidePartial && hiddenMediaBadgeGroup(rule.group)))
                                            Surface(color=androidx.compose.ui.graphics.Color(0xff343844),shape=RoundedCornerShape(8.dp)){
                                                Box(Modifier.padding(5.dp)){FilmImage(rule,20)}
                                            }
                                        SettingsSwitchRow(rule.label,selection.item(rule),{selection.setItem(rule,it)},modifier=Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        "自定义徽章源" -> item { Group("HTTPS 目录或徽章包 JSON"){
                            OutlinedTextField(source,{source=it},Modifier.fillMaxWidth(),placeholder={Text("https://…/index.json")})
                            Row {
                                TextButton({ runAction { BadgeShelf.sync(source.trim());page="徽章商店";"已同步目录" } }) { Text("同步到商店") }
                                TextButton({ runAction { MediaBadges.importPack(source);page="已安装徽章包";"已安装并切换" } }) { Text("直接安装") }
                            }
                            TextButton({source="";BadgeShelf.set("source","");BadgeShelf.set("catalog","[]")}){Text("移除自定义目录")}
                        } }
                        "徽章预览" -> item {
                            val rules by produceState(emptyList<MediaBadgeRule>(),current,MediaBadges.revision){
                                value=runCatching{BadgeShelf.rules(current)}.getOrDefault(emptyList())
                            }
                            var query by remember {mutableStateOf("")}
                            var n by remember {mutableIntStateOf(30)}
                            OutlinedTextField(query,{query=it;n=30},Modifier.fillMaxWidth(),label={Text("搜索名称或分组")})
                            val visible=rules.filter{(!display.hidePartial||!hiddenMediaBadgeGroup(it.group)) && (it.label.contains(query,true)||it.group.contains(query,true))}
                            Group(name(current)+" · "+visible.size){
                                FlowRow(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                                    visible.take(n).forEach { FilmImage(it,BadgeShelf.opt("height","22").toInt()) }
                                }
                                if(n<visible.size)TextButton({n+=30}){Text("加载更多")}
                            }
                        }
                        else -> {
                            val store=page=="徽章商店"
                            if(store) item { TextButton({page="自定义徽章源"}){Text("添加仓库或 JSON 地址")} }
                            val packs=if(store) entries else (listOf("")+MediaBadges.packUrls).map {PackEntry(name(it),it)}
                            items(packs,key={it.url}) { entry ->
                                val url=entry.url
                                val local=url.isEmpty()||url in MediaBadges.packUrls
                                var retry by remember {mutableIntStateOf(0)}
                                var error by remember {mutableStateOf(false)}
                                val info by produceState<Pair<List<MediaBadgeRule>,String>?>(null,url,MediaBadges.revision,retry) {
                                    error=false
                                    try { value=withContext(Dispatchers.IO){
                                        val raw=if(local)MediaBadges.readPack(url) else BadgeShelf.index(url)
                                        val parsed=if(local)BadgeShelf.rules(url) else MediaBadgePackParser.parse(raw,url)
                                        require(parsed.isNotEmpty())
                                        val obj=runCatching{org.json.JSONObject(raw)}.getOrNull()
                                        val extra=listOf("name","description","version","author").mapNotNull { obj?.optString(it)?.takeIf { v->v.isNotBlank() } }
                                        parsed to (extra+listOf("${parsed.size} 条规则",if(raw.isEmpty())"本地" else "索引 ${raw.toByteArray().size/1024} KB")).joinToString(" · ")
                                    }}catch(e:CancellationException){throw e}catch(_:Exception){error=true}
                                }
                                Group(entry.title+"   "+when{url==MediaBadges.packUrl->"使用中";local->"已安装";else->"可安装"}){
                                    if(entry.summary.isNotBlank())Text(entry.summary)
                                    if(error)TextButton({retry++}){Text("读取失败 · 重试")}
                                    info?.let { (rules,summary)->
                                        Text(summary,style=MaterialTheme.typography.bodySmall)
                                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.padding(vertical=14.dp)){
                                            rules.filter { it.image!=null && !hiddenMediaBadgeGroup(it.group) }.take(5).forEach { FilmImage(it) }
                                        }
                                    }
                                    FlowRow {
                                        if(!local)TextButton({runAction {MediaBadges.importPack(url);"已安装并切换"}},enabled=!busy){Text("安装并使用")}
                                        else {
                                            if(url!=MediaBadges.packUrl)TextButton({runAction {MediaBadges.selectPack(url);"已切换"}}){Text("使用")}
                                            TextButton({current=url;page="徽章预览"}){Text("预览")}
                                            if(url.isNotEmpty()){
                                                TextButton({runAction {if(MediaBadges.refreshPack(url))"已更新" else "已是最新"}}){Text("更新")}
                                                TextButton({MediaBadges.deletePack(url)},enabled=!busy){Text("卸载")}
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } }
            }
        }
    }
}

private fun badgeGroupTitle(rule:MediaBadgeRule)=when(rule.group){
    "resolution" -> "分辨率"
    "source" -> "片源"
    "video-tech" -> "视频技术"
    "video-codec" -> "视频编码"
    "audio-tech" -> "音频格式"
    "dv-profile" -> "杜比视界规格"
    "bit-depth" -> "色彩位深"
    "audio-channels" -> "音频声道"
    "epx-fps" -> "帧率"
    else -> rule.groupName.ifBlank { rule.group }
}
