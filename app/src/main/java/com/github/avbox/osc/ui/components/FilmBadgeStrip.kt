package com.github.avbox.osc.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.layout.Layout
import kotlinx.coroutines.delay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import com.github.avbox.osc.bean.TmdbDetail

@Composable
internal fun MediaBadgeRow(value:String,modifier:Modifier=Modifier,onVideo:Boolean=false,release:String="",detail:TmdbDetail?=null) {
    if(!MediaBadges.display.enabled || !MediaBadges.display.player) return
    RenderFacts(BadgeFacts(detail?.badgeCompanies.orEmpty(), detail?.badgeNetworks.orEmpty(),
        detail?.genres.orEmpty(), detail?.takeIf { it.mediaType=="movie" }?.tmdbId ?: 0,
        value, release, MediaBadges.display.hidePartial,detail?.badgeCompanyLogos.orEmpty()),modifier,onVideo)
}

@Composable
private fun RenderFacts(facts:BadgeFacts,modifier:Modifier,video:Boolean) {
    val epoch=BadgeShelf.epoch
    LaunchedEffect(epoch){BadgeShelf.auto()}
    key(facts,MediaBadges.revision,epoch) {
        val rows by produceState(emptyList<MediaBadgeRule>()) {
            value=BadgeShelf.match(facts)
        }
        if(rows.isNotEmpty()) {
            val h=BadgeShelf.opt("height","22").toIntOrNull()?.coerceIn(16,36) ?: 22
            val count=BadgeShelf.pageSize
            var page by remember { mutableIntStateOf(0) }
            var pages by remember { mutableIntStateOf(1) }
            val doubleRow=BadgeShelf.flag("doubleRow")
            val autoRotate=BadgeShelf.autoRotate
            LaunchedEffect(page,pages,autoRotate) {
                if(autoRotate && pages>1) {
                    delay(2000)
                    page=(page+1)%pages
                }
            }
            val shown=page.coerceAtMost(pages-1)
            val tap=if(pages>1) Modifier.clickable(onClickLabel="下一批徽章"){ page=(shown+1)%pages } else Modifier
            Row(modifier.fillMaxWidth().then(tap),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Layout(content={
                    rows.forEach { rule -> key(rule.id) { FilmImage(rule,h,false,video) } }
                },modifier=Modifier.weight(1f)) { items, constraints ->
                    val line=h.dp.roundToPx()
                    val spacing=4.dp.roundToPx()
                    val cells=items.map { it.measure(constraints.copy(minWidth=0,minHeight=0,maxHeight=minOf(line,constraints.maxHeight))) }
                    val gap=6.dp.roundToPx()
                    val batches=badgePages(cells.map { it.width },constraints.maxWidth,gap,count,
                        if(doubleRow && constraints.maxHeight>=2*line+spacing) 2 else 1)
                    pages=batches.size.coerceAtLeast(1)
                    val visible=batches.getOrNull(shown) ?: batches.firstOrNull().orEmpty()
                    val lines=batches.maxOfOrNull { it.size } ?: 0
                    val height=(lines*(line+spacing)-spacing).coerceIn(constraints.minHeight,constraints.maxHeight)
                    layout(constraints.maxWidth,height){
                        visible.forEachIndexed { row,indices ->
                            var x=0
                            for(i in indices){
                                cells[i].placeRelative(x,row*(line+spacing)+(line-cells[i].height)/2)
                                x+=cells[i].width+gap
                            }
                        }
                    }
                }
                if(pages>1) Text("${shown+1}/$pages",Modifier.padding(start=4.dp),
                    color=androidx.compose.ui.graphics.Color.White.copy(alpha=0.75f),fontSize=10.sp,maxLines=1)
            }
        }
    }
}

internal fun badgePages(widths:List<Int>,available:Int,gap:Int,count:Int,lines:Int=2):List<List<List<Int>>> {
    val pages=mutableListOf<List<List<Int>>>()
    val indices=widths.indices.filter { widths[it]>0 }
    val limit = count.coerceIn(1, BadgeShelf.MAX_PER_PAGE)
    val lineLimit = if (lines == 2) maxOf(6, (limit + 1) / 2) else limit
    var start=0
    while(start<indices.size){
        val candidates=indices.drop(start).take(limit)
        val page=badgeBatches(candidates.map { widths[it] },available,gap,lineLimit)
            .take(lines).map { row -> row.map { candidates[it] } }
        pages.add(page)
        start+=page.sumOf { it.size }
    }
    return pages
}

internal fun badgeBatches(widths:List<Int>,available:Int,gap:Int,count:Int):List<List<Int>> {
    val batches=mutableListOf<MutableList<Int>>()
    var used=0
    widths.forEachIndexed { index,width ->
        if(width<=0) return@forEachIndexed
        if(batches.isEmpty() || batches.last().size>=count || used+gap+width>available) {
            batches.add(mutableListOf())
            used=0
        }
        batches.last().add(index)
        used+=width+if(used>0) gap else 0
    }
    return batches
}

internal fun studioHeight(height:Int,percent:Int)=(height*percent.coerceIn(50,100)+50)/100

// Only tint dark monochrome artwork with a transparent background.
internal fun darkStudioLogo(file:java.io.File):Boolean {
    val options=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
    android.graphics.BitmapFactory.decodeFile(file.path,options)
    if(options.outWidth<=0 || options.outHeight<=0) return false
    options.inJustDecodeBounds=false
    while(maxOf(options.outWidth,options.outHeight)/options.inSampleSize.coerceAtLeast(1)>128)
        options.inSampleSize=options.inSampleSize.coerceAtLeast(1)*2
    val bitmap=android.graphics.BitmapFactory.decodeFile(file.path,options) ?: return false
    try {
        var clear=0
        var ink=0
        var dark=0
        for(y in 0 until bitmap.height) for(x in 0 until bitmap.width){
            val pixel=bitmap.getPixel(x,y)
            if(pixel ushr 24 < 24) clear++
            if(pixel ushr 24 < 96) continue
            val r=pixel shr 16 and 255
            val g=pixel shr 8 and 255
            val b=pixel and 255
            if(maxOf(r,g,b)-minOf(r,g,b)>32) return false
            ink++
            if(maxOf(r,g,b)<100) dark++
        }
        return clear>bitmap.width*bitmap.height/20 && ink>0 && dark*10>=ink*9
    } finally { bitmap.recycle() }
}

@Composable
internal fun FilmImage(rule:MediaBadgeRule,h:Int=24,preview:Boolean=true,video:Boolean=false,studioScale:Int?=null) {
    var useAlternate by remember(rule.image,rule.alternateLogo,BadgeShelf.epoch){mutableStateOf(false)}
    val url=if(useAlternate) rule.alternateLogo else rule.image
    val studio=rule.group in studioGroups || rule.ids.isNotEmpty()
    val size=if(studio && !preview) studioHeight(h,studioScale ?: BadgeShelf.opt("studioScale","80").toIntOrNull() ?: 80) else h
    val shape=Modifier.height(size.dp).widthIn(max=(size*4).dp)
    if (url == null && rule.group == "genre") {
        Surface(modifier = shape, shape = androidx.compose.foundation.shape.RoundedCornerShape(28),
            color = if (video) androidx.compose.ui.graphics.Color.Black.copy(alpha = .52f) else MaterialTheme.colorScheme.secondaryContainer,
            contentColor = if (video) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.onSecondaryContainer) {
            Box(Modifier.padding(horizontal = (h * .28f).dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                Text(rule.label, fontSize = (h * .52f).sp, lineHeight = (h * .68f).sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        return
    }
    if(url==null) {
        if(!preview && rule.group in listOf("厂牌","平台","studio","film-studio","company","network","platform")) return
        Text(rule.label,shape,style=MaterialTheme.typography.labelMedium,fontSize=(h*0.55f).sp,lineHeight=(h*0.75f).sp,maxLines=1,overflow=TextOverflow.Ellipsis,
            color=if(video) androidx.compose.ui.graphics.Color.White else LocalContentColor.current)
        return
    }
    val context=LocalContext.current
    key(url,BadgeShelf.epoch,MediaBadges.revision) {
        var failed by remember { mutableStateOf(false) }
        var lighten by remember { mutableStateOf(false) }
        val file by produceState<java.io.File?>(null) {
            val backup=rule.alternateLogo
            val loaded=if(!preview && !useAlternate && backup!=null) {
                val cached=BadgeShelf.image(url,cacheOnly=true)
                when {
                    cached!=null -> cached
                    BadgeShelf.image(backup,cacheOnly=true)!=null -> null
                    else -> kotlinx.coroutines.withTimeoutOrNull(1200L){BadgeShelf.image(url)}
                }
            } else BadgeShelf.image(url,preview)
            if(loaded!=null && studio && video && !url.substringBefore('?').endsWith(".svg",true)){
                lighten=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){darkStudioLogo(loaded)}
            }
            value=loaded
            if(loaded==null) failed=true
        }
        if(failed && !useAlternate && rule.alternateLogo!=null) {
            LaunchedEffect(url){useAlternate=true}
        }
        if(!failed && file!=null) {
            val request=remember(file) {
                ImageRequest.Builder(context).data(file).apply {
                    if(url.substringBefore('?').endsWith(".svg",true)) decoderFactory(SvgDecoder.Factory())
                }.build()
            }
            AsyncImage(request,rule.label,shape,colorFilter=if(lighten) androidx.compose.ui.graphics.ColorFilter.tint(androidx.compose.ui.graphics.Color.White) else null,contentScale=ContentScale.Fit,onError={failed=true})
        }
    }
}
