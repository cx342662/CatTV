@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.github.avbox.osc.ui.page

import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.LocalPosterEffect
import com.github.avbox.osc.ui.rememberPosterEntrance
import com.github.avbox.osc.util.HomeCardSettings
import com.github.avbox.osc.util.HomeRow
import com.github.avbox.osc.util.orderedHomeRows
import com.github.avbox.osc.util.PosterMotion
import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.api.*
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.ShelfArea
import com.github.avbox.osc.ui.components.ImagePalette
import kotlinx.coroutines.*

private const val feedKey="brandCatalogHttps"
private const val historyKey="brandQueries"
private var catalog by mutableStateOf<Catalog?>(null)
private val colors=android.util.LruCache<String,Int>(128)
private fun image(path:String)="https://image.tmdb.org/t/p/"+(if(path.endsWith(".png"))"w300" else "w342")+path

@Composable private fun catalogState():Catalog? {
    val ctx=LocalContext.current.applicationContext
    LaunchedEffect(ctx){
        catalog=BrandStore.load(ctx)
        val url=KV.get(feedKey,"")
        if(url.isNotBlank() && System.currentTimeMillis()-KV.get("brandChecked",0L)>86400000L){
            KV.put("brandChecked",System.currentTimeMillis())
            try { catalog=BrandStore.load(ctx,url) } catch(e:CancellationException){throw e} catch(_:Exception){}
        }
    }
    return catalog
}

@Composable private fun BrandTile(vm:HomeViewModel,b:Brand, modifier:Modifier, banner:Boolean=false, open:()->Unit) {
    val lightText by com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState()
    val ink = if (lightText) Color.White else Color.Black
    val scope=rememberCoroutineScope()
    val cover=if(b.bg.isBlank()) siteFilm(vm,b.works.first(),0)?.pic else image(b.bg)
    var seed by remember(b.bg){mutableStateOf(colors.get(b.bg))}
    val tone by androidx.compose.animation.animateColorAsState(seed?.let{lerp(Color(b.color),Color(it),.55f)}?:Color(b.color),label="brand")
    val press=remember{androidx.compose.foundation.interaction.MutableInteractionSource()}
    val down by press.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if(down).97f else 1f,label="press")
    Box(modifier.graphicsLayer{scaleX=scale;scaleY=scale}.clip(RoundedCornerShape(22.dp)).background(tone)
        .then(if(banner)Modifier else Modifier.clickable(press,null,onClick=open))) {
        if(!cover.isNullOrBlank()) AsyncImage(cover,null,Modifier.fillMaxWidth().fillMaxHeight(.74f),contentScale=ContentScale.Crop,
            onSuccess={ state->if(seed==null && b.bg.isNotBlank())scope.launch{
                val found=withContext(Dispatchers.Default){ImagePalette.seedOf(state.result.image)}
                if(found!=null){colors.put(b.bg,found);seed=found}
            }})
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Black.copy(.16f),
            .38f to tone.copy(.26f),.73f to tone,1f to lerp(tone,Color.Black,.44f)))
            .background(Brush.verticalGradient(.27f to Color.Transparent,.66f to Color.Black.copy(.45f),1f to Color.Black.copy(.25f))))
        if (!lightText) Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            .18f to Color.White.copy(.13f), .59f to Color.White.copy(.82f), 1f to Color.White.copy(.96f))))
        Box(Modifier.fillMaxWidth().fillMaxHeight(.53f),contentAlignment=Alignment.Center){
            if(b.logo.isBlank()) Text(b.en,Modifier.padding(10.dp),color=ink,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis) else AsyncImage(image(b.logo),b.en,Modifier.fillMaxWidth(.58f).fillMaxHeight(.58f),
                contentScale=ContentScale.Fit,colorFilter=null)
        }
        Column(Modifier.align(Alignment.BottomStart).padding(12.dp)){
            Text(b.name,color=ink,fontSize=16.sp,lineHeight=19.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(b.desc,color=ink.copy(.81f),fontSize=11.sp,lineHeight=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(!banner)Text("精选 "+b.works.size+" 部",color=ink.copy(.72f),fontSize=10.sp,lineHeight=14.sp)
        }
    }
}

@Composable private fun Pills(labels:List<String>,selected:String,choose:(String)->Unit){
    val theme=MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val pillWidth = if(maxWidth >= (labels.size * 96).dp) (maxWidth - (labels.size*3+3).dp) / labels.size else 0.dp
    LazyRow(Modifier.fillMaxWidth().clip(CircleShape).background(theme.surfaceVariant.copy(.54f)).padding(3.dp),
        horizontalArrangement=Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)){
        items(labels,key={it}){ label->
            val tint by androidx.compose.animation.animateColorAsState(if(label==selected)theme.primaryContainer else Color.Transparent,label="category")
            Text(label,Modifier.widthIn(min=pillWidth).clip(CircleShape).background(tint).clickable{choose(label)}.padding(horizontal=13.dp,vertical=8.dp),
                textAlign=androidx.compose.ui.text.style.TextAlign.Center,color=if(label==selected)theme.onPrimaryContainer else theme.onSurface,fontSize=14.sp,maxLines=1)
        }
    }
}

}

@Composable internal fun BrandStrip(vm:HomeViewModel, openBrand:(String)->Unit, customTitle: String? = null){
    val data=catalogState()?:return
    Text(customTitle ?: androidx.compose.ui.res.stringResource(com.github.avbox.osc.R.string.home_brand_group_title),Modifier.padding(16.dp),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
    val limit = if (com.github.avbox.osc.ui.adaptive().tablet) 20 else 8
    LazyRow(contentPadding=PaddingValues(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
        items(data.items.distinctBy { it.id }.take(limit),key={it.id}){b->BrandTile(vm,b,Modifier.width(162.dp).aspectRatio(.94f)){openBrand(b.id)}}
    }

}

@Composable
internal fun BrandPage(
    vm: HomeViewModel, padding: PaddingValues, search: MutableState<Boolean>, active: Boolean,
    hidden: MutableState<Boolean>, brandId: MutableState<String>, homeBackground: State<HomeBackground?>,
) {
    val data=catalogState()?:return
    val source by vm.currentSource.collectAsState()
    val layout by HomeCardSettings.config.collectAsState()
    val effect = remember(source?.key, layout) {
        orderedHomeRows(layout, source?.key.orEmpty(), listOf(HomeRow(HomeRow.BRANDS))).first().motion
    }
    val theme=MaterialTheme.colorScheme
    val scope=rememberCoroutineScope()
    val ctx=LocalContext.current
    var config by remember{mutableStateOf(false)}
    var chart by rememberSaveable { mutableStateOf<ChartFeed?>(null) }
    chart?.let { feed ->
        homeBackground.value?.let { background ->
            CompositionLocalProvider(LocalPosterEffect provides effect) {
                ChartSheet(feed, vm, background, dismiss = { chart = null })
            }
        }
    }
    var url by remember{mutableStateOf(KV.get(feedKey,""))}
    var error by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var cat by rememberSaveable{mutableStateOf("全部")}
    var id by brandId
    var q by rememberSaveable{mutableStateOf("")}
    var searching by search
    val selected=data.items.find{it.id==id}
    val window=LocalConfiguration.current
    val threshold=with(LocalDensity.current){14.dp.toPx()}
    val scroll=remember(hidden,threshold,cat,id,searching,window.screenWidthDp,window.screenHeightDp){
        ChromeScroll(hidden, threshold)
    }
    LaunchedEffect(scroll,q){hidden.value=false}
    val safeBottom=WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottom by androidx.compose.animation.core.animateDpAsState(
        if(hidden.value) safeBottom+6.dp else padding.calculateBottomPadding()+6.dp,
        animationSpec=androidx.compose.animation.core.tween(190),label="brandEndInset")
    var history by remember{mutableStateOf(KV.get(historyKey,"").lines().filter{it.isNotBlank()})}
    fun exitSearch(){
        val key=q.trim()
        if(key.isNotEmpty()){history=(listOf(key)+history).distinct().take(10);KV.put(historyKey,history.joinToString("\n"))}
        searching=false;q=""
    }
    BackHandler(active && (selected!=null || searching)){if(selected!=null)id="" else exitSearch()}
    LaunchedEffect(searching){if(searching)id=""}
    val list=remember(data,cat,searching,q){data.items.filter{if(searching)it.matches(q) else cat=="全部"||cat in it.cats}}
    val grid=rememberLazyGridState()
    val results=rememberLazyGridState()
    LaunchedEffect(q){if(searching)results.scrollToItem(0)}
    val showCharts = !searching && cat == "全部"
    val firstBrand = (grid.firstVisibleItemIndex - if (showCharts) 1 else 0).coerceAtLeast(0)
    val bg by androidx.compose.animation.animateColorAsState(Color((selected?:list.getOrNull(firstBrand)?:data.items.first()).color),label="backdrop")
    Box(Modifier.fillMaxSize().background(theme.surface).background(Brush.verticalGradient(listOf(bg.copy(.32f),theme.surface)))
        .background(Brush.radialGradient(listOf(theme.primary.copy(.09f),Color.Transparent)))){
        val safeTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        Column(Modifier.fillMaxSize().nestedScroll(scroll).padding(
            start=padding.calculateStartPadding(LocalLayoutDirection.current)+14.dp,
            end=14.dp, top=if(searching || !hidden.value) safeTop else 0.dp)) {
                if (selected != null) CompositionLocalProvider(LocalPosterEffect provides effect) {
                    CollectionGrid(selected, vm, bottom, { hidden.value = false }) { id = "" }
                } else {
                    if(searching){
                        OutlinedTextField(q,{q=it.take(60)},Modifier.fillMaxWidth(),singleLine=true,placeholder={Text("搜索厂牌")},
                            trailingIcon={TextButton({if(q.isEmpty())exitSearch() else q=""}){Text(if(q.isEmpty())"取消" else "清空")}})
                        if(q.isEmpty()&&history.isNotEmpty())LazyRow{
                            items(history){TextButton({q=it}){Text(it)}}
                            item{TextButton({history=emptyList();KV.put(historyKey,"")}){Text("清除历史")}}
                        }
                        Spacer(Modifier.height(12.dp))
                    } else androidx.compose.animation.AnimatedVisibility(
                        visible = !hidden.value,
                        enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(190)),
                        exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(190))
                    ) {
                        Column(Modifier.fillMaxWidth().padding(bottom=10.dp)) {
                            Row(Modifier.fillMaxWidth(),
                                horizontalArrangement=Arrangement.spacedBy(8.dp), verticalAlignment=Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                    Pills(listOf("全部")+data.cats,cat){cat=it;scope.launch{grid.scrollToItem(0)}}
                                }
                                HomeMoreButton("厂牌配置",{config=true})
                            }
                        }
                    }
                    if(list.isEmpty())Text("未找到匹配的厂牌")
                    BoxWithConstraints(Modifier.fillMaxSize()){
                        val columns=if(maxWidth<540.dp)2 else (maxWidth.value/216).toInt().coerceAtLeast(3)
                        val ratio=(if(maxWidth>=800.dp)1.09f else .96f)/LocalDensity.current.fontScale.coerceAtLeast(1f)
                        LazyVerticalGrid(GridCells.Fixed(columns),state=if(searching)results else grid,contentPadding=PaddingValues(bottom=bottom),
                            verticalArrangement=Arrangement.spacedBy(if(columns>=3)16.dp else 12.dp),horizontalArrangement=Arrangement.spacedBy(if(columns>=3)16.dp else 12.dp)){
                            if (showCharts) {
                                item("popular-charts", span = { GridItemSpan(maxLineSpan) }) {
                                    DiscoveryShelf(vm, ChartFeed.allCharts, R.string.discovery_charts, ShelfArea.BRANDS,
                                        platformStart = ChartFeed.charts.size) { chart = it }
                                }
                            }
                            items(list,key={it.id}){b->BrandTile(vm,b,Modifier.fillMaxWidth().aspectRatio(ratio)){if(searching && q.isNotBlank()){history=(listOf(q.trim())+history).distinct().take(10);KV.put(historyKey,history.joinToString("\n"))};id=b.id}}
                        }
                    }
                }
        }
    }
    if(hidden.value && !searching) Box(Modifier.fillMaxWidth().height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
        .background(Brush.verticalGradient(listOf(theme.surface.copy(.85f), Color.Transparent))))
    if(config)AlertDialog(onDismissRequest={config=false},title={Text("厂牌配置 · v"+data.version)},text={
        Column{
            Text("资料与图片来自 TMDB · 与厂牌无官方合作关系", style=MaterialTheme.typography.bodySmall)
            Text("可选填 HTTPS 配置地址，更新失败保留上次数据。")
            OutlinedTextField(url,{url=it.trim()},singleLine=true,label={Text("厂牌 JSON 地址")})
            Text(error)
        }
    },confirmButton={TextButton(enabled=!busy,onClick={busy=true;scope.launch{
        try{catalog=BrandStore.load(ctx,url);KV.put(feedKey,url);cat="全部";config=false}
        catch(e:CancellationException){throw e}catch(_:Exception){error="更新失败，请检查地址、格式和版本"}finally{busy=false}
    }}){Text(if(busy)"更新中" else "保存并更新")}},dismissButton={TextButton({config=false}){Text("取消")}})
}

@Composable private fun siteFilm(vm:HomeViewModel,f:Film,refresh:Int):com.github.avbox.osc.bean.Movie.Video? {
    val sources by vm.sources.collectAsState()
    return produceState<com.github.avbox.osc.bean.Movie.Video?>(null,f,sources,refresh){
        value=null
        delay(350)
        value=try{withTimeoutOrNull(10000){vm.brandMatch(f)}}catch(e:CancellationException){throw e}catch(_:Exception){null}
    }.value
}

@Composable private fun CollectionGrid(b:Brand,vm:HomeViewModel,bottom:androidx.compose.ui.unit.Dp=8.dp,showNav:()->Unit={},back:()->Unit){
    val ctx=LocalContext.current
    var type by rememberSaveable(b.id){mutableStateOf("全部")}
    var sort by rememberSaveable(b.id){mutableStateOf("热度")}
    var year by rememberSaveable(b.id){mutableStateOf("不限年份")}
    LaunchedEffect(type,sort,year){showNav()}
    var page by remember(b.id,type,sort,year){mutableIntStateOf(1)}
    var refresh by remember{mutableIntStateOf(0)}
    var live by remember(b.id,type,sort,year){mutableStateOf(emptyList<Film>())}
    var busy by remember{mutableStateOf(false)}
    var more by remember(b.id,type,sort,year){mutableStateOf(false)}
    var failed by remember(b.id,type,sort,year){mutableStateOf(false)}
    val worksGrid=rememberLazyGridState()
    LaunchedEffect(b.id,type,sort,year){ worksGrid.scrollToItem(0) }
    val scope=rememberCoroutineScope()
    var resolving by remember{mutableStateOf(false)}
    val configured=com.github.avbox.osc.util.TmdbImages.apiKey().isNotBlank()
    val types=when(type){"电影"->listOf("movie");"剧集"->listOf("tv");else->listOf("movie","tv")}
    val local=b.works.filter{it.type in types && (year.toIntOrNull()==null || it.year.toString()==year)}
    LaunchedEffect(b,type,sort,year,page,refresh){
        busy=true
        more=false
        failed=false
        try{
            val fresh=types.flatMap{ t->
                val order=when(sort){"评分"->"vote_average";"最新"->if(t=="movie")"primary_release_date" else "first_air_date";else->"popularity"}
                try {
                    withTimeoutOrNull(9000){BrandStore.discover(b,t,page,order,year.toIntOrNull()?:0,refresh>0)}
                        ?: error("timeout")
                } catch(e:kotlinx.coroutines.CancellationException){ throw e }
                catch(e:Exception){ failed=true; emptyList<Film>() }
            }
            val joined=((if(page==1)emptyList() else live)+fresh).distinctBy{it.type to it.id}
            more=fresh.isNotEmpty() && (page==1 || joined.size>live.size) && page<500
            live=joined
        }finally{busy=false}
    }
    val films=if(live.isEmpty()) {
        if(sort=="最新")local.sortedByDescending{it.year} else local
    } else when(sort){
        "最新"->live.sortedByDescending{it.date}
        "评分"->live.sortedByDescending{it.score}
        else->live.sortedByDescending{it.popularity}
    }
    val nearEnd by remember(worksGrid) { derivedStateOf {
        val info=worksGrid.layoutInfo
        info.totalItemsCount>1 && (info.visibleItemsInfo.lastOrNull()?.index ?: -1)>=info.totalItemsCount-4
    } }
    LaunchedEffect(nearEnd,more,busy,failed){
        if(nearEnd && more && !busy && !failed){ more=false; page++ }
    }
    val entrance = rememberPosterEntrance(PosterMotion.Cascade)
    val animation = entrance.bind(worksGrid, films.size)
    PullToRefreshBox(busy && page==1,{page=1;refresh++},Modifier.fillMaxSize()){
        LazyVerticalGrid(GridCells.Adaptive(100.dp),modifier=animation?.backdrop() ?: Modifier,state=worksGrid,contentPadding=PaddingValues(bottom=bottom),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            item(span={GridItemSpan(maxLineSpan)}){
                Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                    TextButton(back){Text("‹ 返回厂牌")}
                    BrandTile(vm,b,Modifier.fillMaxWidth().height(188.dp),true){}
                    Pills(if(configured) listOf("全部","电影","剧集") else listOf("全部")+b.works.map{if(it.type=="movie")"电影" else "剧集"}.distinct(),type){type=it}
                    Pills(listOf("不限年份")+(b.works+live).map{it.year}.plus(listOfNotNull(year.toIntOrNull())).distinct().sortedDescending().map{it.toString()},year){year=it}
                    if(configured && live.isNotEmpty())Pills(listOf("热度","评分","最新"),sort){sort=it}
                    else TextButton({sort=if(sort=="最新")"精选" else "最新"}){Text(if(sort=="最新")"恢复精选顺序" else "按最新上映排序")}
                    Text(if(resolving)"正在匹配站点…" else if(live.isEmpty())"TMDB · 精选 "+films.size+" 部" else "TMDB · 已加载 "+films.size+" 部")
                    if(films.isEmpty()&&!busy)Text("当前条件下没有作品")
                }
            }
            itemsIndexed(films,key={_, f -> f.type+f.id}){index, f->
                val caption = animation?.caption(index) ?: Modifier
                val site=if(live.isEmpty() || f.poster.isBlank()) siteFilm(vm,f,refresh) else null
                Column((animation?.card(index) ?: Modifier).clickable(enabled=!resolving){
                    resolving=true
                    scope.launch{
                        try{
                            val match=site ?: try { withTimeoutOrNull(7500){vm.brandMatch(f)} } catch(e:CancellationException){throw e} catch(_:Exception){null}
                            if(match!=null && ApiConfig.get().getSource(match.sourceKey)?.isIndexSource==false)ctx.jumpToDetail(match.id,match.sourceKey,match.name,match.pic,false,match.doubanScore,match.doubanId)
                            else ctx.jumpToSourcePicker(f.title)
                        }finally{resolving=false}
                    }
                }){
                    Box(Modifier.fillMaxWidth().aspectRatio(.67f).clip(RoundedCornerShape(12.dp)).background(Color(b.color)),contentAlignment=Alignment.Center){
                        Text(f.title,Modifier.padding(8.dp),color=Color.White,maxLines=3,overflow=TextOverflow.Ellipsis)
                        val pic=if(f.poster.startsWith("/"))image(f.poster) else site?.pic
                        if(!pic.isNullOrBlank())AsyncImage(pic,f.title,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                    }
                    site?.doubanScore?.takeIf{it>0 && it<=10}?.let{Text("豆瓣 "+it,caption,style=MaterialTheme.typography.labelSmall)}
                    Text(f.title,caption,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium)
                    Text(f.year.toString()+if(f.score>0)" · TMDB "+("%.1f".format(f.score)) else "",caption,style=MaterialTheme.typography.labelSmall)
                }
            }
            if(busy && page>1)item(span={GridItemSpan(maxLineSpan)}){LinearProgressIndicator(Modifier.fillMaxWidth())}
            else if(failed)item(span={GridItemSpan(maxLineSpan)}){TextButton({refresh++}){Text("加载失败，点此重试")}}
        }
    }
}

internal class ChromeScroll(private val hidden: MutableState<Boolean>, private val threshold: Float) : NestedScrollConnection {
            var travel=0f
            override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset{
                if(source!=NestedScrollSource.UserInput)return Offset.Zero
                if(available.y>0f){
                    hidden.value=false
                    travel=0f
                } else if(consumed.y!=0f){
                    if(travel*consumed.y<0f)travel=0f
                    travel+=consumed.y
                    if(kotlin.math.abs(travel)>=threshold){
                        hidden.value=travel<0f
                        travel=0f
                    }
                }
                return Offset.Zero
            }
        }
