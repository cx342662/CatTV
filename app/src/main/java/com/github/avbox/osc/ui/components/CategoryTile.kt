package com.github.avbox.osc.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.asPainter
import com.github.avbox.osc.R
import com.github.avbox.osc.util.CategoryStyle

private val hues = listOf(Color(0xFF405489), Color(0xFF226761), Color(0xFF84506B), Color(0xFF865032), Color(0xFF604B92))

@Composable
internal fun CategoryTile(style: CategoryStyle, title: String, images: List<String>, index: Int,
                          width: Dp, onOpen: () -> Unit) {
    if (style.gallerySize > 0 || style == CategoryStyle.Classic || style == CategoryStyle.Auto) {
        Column(Modifier.width(width).clip(RoundedCornerShape(10.dp)).clickable { onOpen() },
            horizontalAlignment=Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().aspectRatio(1.82f).clip(RoundedCornerShape(10.dp))
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(
                    MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.surfaceVariant)))) {
                if(images.isEmpty()) {
                    Icon(painterResource(R.drawable.ic_config_tmdb),null,Modifier.align(Alignment.Center).size(26.dp))
                } else {
                    val reflected = Modifier.fillMaxWidth().height(width*.395f).drawWithContent {
                        drawContent()
                        scale(1f,-1f,pivot=androidx.compose.ui.geometry.Offset(0f,size.height)) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    if (style.gallerySize > 0 && images.size > 1) {
                        PosterComposition(style, images, width, reflected)
                    } else {
                        Row(reflected, horizontalArrangement=Arrangement.spacedBy(1.dp)) {
                            images.forEach { TileArtwork(it, Modifier.weight(1f).fillMaxHeight()) }
                        }
                    }
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to Color.Transparent,.64f to Color.Transparent,.72f to Color.Black.copy(alpha=.32f),
                        .73f to Color.Black.copy(alpha=.58f),1f to Color(0xFF14151B))))
                }
            }
            Text(title,Modifier.padding(top=6.dp),maxLines=1,overflow=TextOverflow.Ellipsis,
                style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.Medium)
        }
        return
    }
    val tint = hues[index % hues.size]
    val compact = style == CategoryStyle.Index
    val size = if (compact) width else width * 1.34f
    val shape = RoundedCornerShape(if (compact) 28.dp else 16.dp)
    Box(Modifier.width(size).height(if (compact) 48.dp else size * .62f)
        .clip(shape).background(Brush.linearGradient(listOf(tint, Color(0xFF13182A))))
        .clickable(onClick = onOpen)) {
        when (style) {
            CategoryStyle.Arcade -> {
                Row(Modifier.fillMaxSize().padding(horizontal=8.dp,vertical=6.dp),
                    horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    images.take(3).forEachIndexed { i,url ->
                        TileArtwork(url,Modifier.weight(1f).padding(top=if (i==1) 0.dp else 10.dp)
                            .fillMaxHeight().clip(RoundedCornerShape(50,50,0,0)))
                    }
                }
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(.32f to Color.Transparent,1f to Color(0xFF161127))))
                TileTitle(title,Modifier.align(Alignment.BottomCenter).padding(bottom=7.dp),true)
            }
            CategoryStyle.Folder -> {
                Row(Modifier.fillMaxSize().padding(8.dp),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                    images.take(3).forEach { TileArtwork(it,Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp))) }
                }
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(.52f).fillMaxHeight(.48f)
                    .background(Color(0xFFF3BE64),RoundedCornerShape(topEnd=18.dp)))
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.39f)
                    .background(Color(0xFFFFDA93)).padding(horizontal=9.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f),color=Color(0xFF3C2519),fontWeight=FontWeight.Bold,
                        fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Box(Modifier.size(7.dp).background(Color(0xFF8C4A25),androidx.compose.foundation.shape.CircleShape))
                }
            }
            CategoryStyle.Compass -> {
                images.firstOrNull()?.let { TileArtwork(it,Modifier.fillMaxSize()) }
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                    listOf(Color(0xF306111D),Color.Transparent))))
                Canvas(Modifier.matchParentSize()) {
                    val c = androidx.compose.ui.geometry.Offset(this.size.width*.73f,this.size.height*.5f)
                    val r = this.size.height*.37f
                    repeat(32) { i ->
                        val a = i * Math.PI / 16
                        val v = androidx.compose.ui.geometry.Offset(kotlin.math.cos(a).toFloat(),kotlin.math.sin(a).toFloat())
                        drawLine(Color.White.copy(.85f),c+v*r,c+v*(r+if(i%4==0) 6.dp.toPx() else 2.dp.toPx()),1.dp.toPx())
                    }
                }
                TileTitle(title,Modifier.align(Alignment.CenterStart).padding(start=10.dp).width(36.dp),true)
            }
            CategoryStyle.Ribbon -> {
                images.firstOrNull()?.let { TileArtwork(it,Modifier.fillMaxSize()) }
                Box(Modifier.matchParentSize().background(Color.Black.copy(.22f)))
                Row(Modifier.align(Alignment.Center).graphicsLayer { rotationZ = -9f; scaleX=1.13f }
                    .fillMaxWidth().background(Color(0xFFB8F757)).padding(vertical=4.dp),
                    horizontalArrangement=Arrangement.Center, verticalAlignment=Alignment.CenterVertically) {
                    Text("//  ",color=Color(0xFF324514),fontWeight=FontWeight.Black)
                    Text(title,color=Color(0xFF111A0A),maxLines=1,fontWeight=FontWeight.Black,fontSize=13.sp,
                        modifier=Modifier.widthIn(max=size*.65f),overflow=TextOverflow.Ellipsis)
                    Text("  //",color=Color(0xFF324514),fontWeight=FontWeight.Black)
                }
            }
            CategoryStyle.Bubbles -> {
                repeat(minOf(3, images.size)) { i ->
                    TileArtwork(images[i], Modifier.align(Alignment.CenterEnd)
                        .offset(x = -(i*15+6).dp, y = ((i-1)*8).dp).size(size*.39f)
                        .border(2.dp,Color.White.copy(alpha=.75f),androidx.compose.foundation.shape.CircleShape)
                        .clip(androidx.compose.foundation.shape.CircleShape))
                }
                TileTitle(title, Modifier.align(Alignment.CenterStart).fillMaxWidth(.46f).padding(start=9.dp), true)
            }
            CategoryStyle.Stamp -> {
                images.firstOrNull()?.let { TileArtwork(it,Modifier.fillMaxSize()) }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color(0xEA051226)))))
                Canvas(Modifier.fillMaxSize()) {
                    for (y in listOf(0f, this.size.height)) repeat(12) {
                        drawCircle(Color(0xFFF7E9C6),this.size.width/45f,androidx.compose.ui.geometry.Offset((it+.5f)*this.size.width/12f,y))
                    }
                }
                Text("Nº " + (index+1).toString().padStart(2,'0'), Modifier.padding(9.dp)
                    .background(Color(0xFFF7E9C6)).padding(horizontal=5.dp), color=Color.Black, fontSize=10.sp)
                TileTitle(title, Modifier.align(Alignment.BottomStart).padding(10.dp))
            }
            CategoryStyle.Capsules -> {
                Row(Modifier.fillMaxSize().background(Color(0xFF121321)).padding(5.dp), horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    images.take(4).forEachIndexed { i,url ->
                        TileArtwork(url,Modifier.weight(1f).fillMaxHeight(if (i%2==0) .84f else 1f)
                            .align(Alignment.CenterVertically).clip(RoundedCornerShape(50)))
                    }
                }
                TileTitle(title,Modifier.align(Alignment.Center).background(Color(0xDE0E101B),RoundedCornerShape(50))
                    .padding(horizontal=10.dp,vertical=4.dp),true)
            }
            CategoryStyle.Index -> Row(Modifier.align(Alignment.Center).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text((index + 1).toString().padStart(2, '0'), color = Color.White.copy(alpha = .72f),
                    style = MaterialTheme.typography.labelSmall)
                TileTitle(title, Modifier, true)
            }
            CategoryStyle.Fan -> {
                PosterFan(images, Modifier.align(Alignment.CenterEnd).width(size * .47f).fillMaxHeight().padding(vertical = 10.dp))
                TileTitle(title, Modifier.align(Alignment.CenterStart).fillMaxWidth(.56f).padding(start = 12.dp), true)
            }
            else -> {
                if (style == CategoryStyle.Mosaic && images.size >= 3) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TileArtwork(images[0], Modifier.weight(1.25f).fillMaxHeight())
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            TileArtwork(images[1], Modifier.fillMaxWidth().weight(1f))
                            TileArtwork(images[2], Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                } else images.firstOrNull()?.let { TileArtwork(it, Modifier.fillMaxSize()) }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDB090E19)))))
                TileTitle(title, Modifier.align(Alignment.BottomStart).padding(12.dp))
                if (style == CategoryStyle.Cinema) Box(Modifier.align(Alignment.TopStart).padding(11.dp)
                    .size(20.dp, 3.dp).background(Color.White, RoundedCornerShape(3.dp)))
            }
        }
    }
}

@Composable
private fun TileTitle(title: String, modifier: Modifier, small: Boolean = false) {
    Text(title, modifier, color = Color.White, maxLines = if (small) 2 else 1, overflow = TextOverflow.Ellipsis,
        style = if (small) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun TileArtwork(url: String, modifier: Modifier) {
    val artwork = LocalAnimeArtwork.current[url]
    if (LocalCardPreviewMode.current) LocalCardPreviewArtwork(url, modifier)
    else if (artwork != null) {
        val context = androidx.compose.ui.platform.LocalContext.current
        Image(remember(context, artwork) { artwork.asPainter(context) }, null, modifier,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    } else if (url.isBlank()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(24.dp))
        }
    } else {
        val local = url.startsWith("cattv-local-category:")
        val cover = painterResource(categoryPlaceholder(url.hashCode()))
        if (local) {
            Image(cover, null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        } else {
            coil3.compose.AsyncImage(
                model = url, contentDescription = null, modifier = modifier,
                placeholder = cover, error = cover, fallback = cover,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            )
        }
    }
}

@Composable
internal fun PosterFan(images: List<String>, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(7.dp)
        for (i in minOf(2, images.lastIndex) downTo 0) {
            val shift = i - minOf(2, images.lastIndex) / 2f
            TileArtwork(images[i], Modifier.fillMaxHeight(.88f).aspectRatio(2f / 3)
                .graphicsLayer { rotationZ = shift * 10f; translationX = shift * size.width * .29f }
                .clip(shape).border(1.dp, Color.White.copy(alpha = .5f), shape))
        }
    }
}

// Clip the artwork before mirroring it so angled edges stay inside the photo.
@Composable
private fun PosterComposition(style: CategoryStyle, images: List<String>, w: Dp, modifier: Modifier) {
    val h = w * .395f
    Box(modifier.clip(RectangleShape).background(Color(0xFF101116))) {
        @Composable
        fun poster(i: Int, x: Float, width: Float, y: Float = 0f, angle: Float = 0f,
                   light: Float = 1f, radius: Dp = 0.dp) {
            TileArtwork(images[i % images.size], Modifier.offset(w*x,h*y)
                .size(w*width,h).graphicsLayer {
                    rotationZ = angle
                    alpha = light
                    if (angle != 0f) scaleY = 1.24f
                }.clip(RoundedCornerShape(radius)))
        }
        when (style) {
            CategoryStyle.Wings -> {
                poster(1, -.06f, .47f, angle = -12f, light = .78f)
                poster(2, .59f, .47f, angle = 12f, light = .78f)
                poster(0, .30f, .40f, radius = 4.dp)
            }
            CategoryStyle.Crown -> {
                for (level in 2 downTo 1) {
                    for (side in listOf(-1, 1)) {
                        poster(level * 2 - if (side < 0) 1 else 0,
                            .34f + side * level * .19f, .32f, y = level * .12f,
                            angle = side * level * 6f, light = 1f - level * .18f, radius = 3.dp)
                    }
                }
                poster(0, .34f, .32f, radius = 3.dp)
            }
            CategoryStyle.Cascade -> {
                for (i in 3 downTo 0) {
                    poster(i, i * .208f, .38f, y = i * .055f, angle = -7f,
                        light = 1f - i * .11f, radius = 4.dp)
                }
            }
            CategoryStyle.Gallery -> repeat(5) {
                poster(it, it*.233f-.078f, .224f, angle=11f)
            }
            CategoryStyle.Midnight -> {
                poster(2,0f,.34f,light=.64f)
                poster(1,.66f,.34f,light=.64f)
                poster(0,.32f,.36f,radius=3.dp)
            }
            CategoryStyle.Duo -> {
                poster(1,.42f,.62f,angle=10f)
                poster(0,-.06f,.56f,angle=10f)
            }
            CategoryStyle.Steps -> repeat(3) {
                poster(it,it*.336f,.327f,y=(2-it)*.095f,radius=3.dp)
            }
            CategoryStyle.Panorama -> {
                poster(1,0f,.23f)
                poster(0,.24f,.52f)
                poster(2,.77f,.23f)
            }
            CategoryStyle.Filmstrip -> {
                repeat(4) { poster(it,it*.25f+.006f,.238f) }
                for (edge in listOf(Alignment.TopCenter,Alignment.BottomCenter)) {
                    Row(Modifier.align(edge).fillMaxWidth().background(Color(0xFF121214))
                        .padding(vertical=1.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
                        repeat(14) {
                            Spacer(Modifier.size(w*.032f,w*.017f)
                                .background(Color(0xFFBEBBB2),RoundedCornerShape(.5.dp)))
                        }
                    }
                }
            }
            else -> Unit
        }
    }
}
