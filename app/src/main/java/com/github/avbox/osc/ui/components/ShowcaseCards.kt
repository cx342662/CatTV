package com.github.avbox.osc.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.github.avbox.osc.bean.Movie
import kotlin.math.abs

@Composable
internal fun ShowcaseCards(layout: Int, videos: List<Movie.Video>, edge: Dp,
    click: (Movie.Video) -> Unit, hold: (Movie.Video) -> Unit, active: (Movie.Video) -> Unit) {
    val loop = layout in 22..37 && videos.size > 2
    val start = if (loop) Int.MAX_VALUE / 2 / videos.size * videos.size else 0
    val pager = key(layout, videos.size) {
        rememberPagerState(initialPage = start) { if (loop) Int.MAX_VALUE else videos.size }
    }
    val prefs = LocalCardPresentation.current
    LaunchedEffect(pager.settledPage, videos) { videos.getOrNull(pager.settledPage % videos.size)?.let(active) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val space = (maxWidth - edge * 2).coerceAtLeast(1.dp)
        val wheel = layout in 22..37
        val width = when (layout) {
            20 -> minOf(space, minOf(space * .92f, 520.dp) * prefs.scale)
            21 -> minOf(space, 328.dp * prefs.scale)
            23 -> minOf(space * .42f, 155.dp) * prefs.scale
            25 -> minOf(space * .39f, 154.dp) * prefs.scale
            26 -> minOf(space * .48f, 194.dp) * prefs.scale
            28 -> minOf(space * .46f, 178.dp) * prefs.scale
            29 -> minOf(space * .72f, 356.dp) * prefs.scale
            30 -> minOf(space * .41f, 165.dp) * prefs.scale
            34, 36 -> minOf(space * .8f, 358.dp) * prefs.scale
            35 -> minOf(space * .48f, 188.dp) * prefs.scale
            37 -> minOf(space * .58f, 236.dp) * prefs.scale
            31, 32 -> minOf(space * .81f, 348.dp) * prefs.scale
            33 -> minOf(space * .55f, 218.dp) * prefs.scale
            27 -> minOf(space * .68f, 342.dp) * prefs.scale
            24 -> minOf(space * .92f, minOf(space * .79f, 390.dp) * prefs.scale)
            else -> minOf(space * .53f, 186.dp) * prefs.scale
        }
        val inset = if (wheel) (maxWidth-width)/2 else edge
        HorizontalPager(state = pager, pageSize = PageSize.Fixed(width),
            contentPadding = PaddingValues(horizontal = inset), pageSpacing = if (wheel) 0.dp else 12.dp,
            verticalAlignment = Alignment.CenterVertically) { page ->
            val movie = videos.getOrNull(page % videos.size) ?: return@HorizontalPager
            fun offset() = (page - pager.currentPage - pager.currentPageOffsetFraction).coerceIn(-1f,1f)
            val motion = Modifier.width(width).graphicsLayer {
                val delta = offset()
                val d = abs(delta)
                if (layout == 28) {
                    cameraDistance = 5f * size.width
                    rotationY = -delta * 54f
                    translationX = -delta * size.width * .12f
                    scaleY = 1f - .24f*d
                    alpha = 1f - .34f*d
                } else if (layout == 29) {
                    scaleX = .96f
                    scaleY = .96f - .22f*d
                    alpha = 1f - .5f*d
                } else if (layout == 30) {
                    rotationZ = -delta * 12f
                    translationY = -size.height * .055f*d
                    scaleX = .91f - .12f*d
                    scaleY = .91f - .2f*d
                    alpha = 1f - .23f*d
                } else if (layout in 31..37) {
                    scaleX = .96f
                    alpha = 1f - .36f*d
                } else if (layout == 25) {
                    scaleX = .95f - .1f*d
                    scaleY = 1f - .18f*d
                    translationY = size.height * .05f * d
                    alpha = 1f - .32f*d
                } else if (layout == 26) {
                    rotationZ = delta * -7f
                    scaleX = .91f - d * .09f
                    scaleY = .93f - d * .13f
                    translationY = size.height * .035f * d
                } else if (layout == 27) {
                    transformOrigin = TransformOrigin(if (delta < 0f) 1f else 0f, .5f)
                    cameraDistance = 4f * size.width
                    rotationY = delta * 49f
                    scaleY = 1f - d * .12f
                    alpha = 1f - d * .28f
                } else if (layout == 23) {
                    rotationZ = delta * 11f
                    translationY = size.height * .094f * d
                    scaleX = 1f - d * .21f
                    scaleY = 1f - d * .3f
                    alpha = 1f - d * .21f
                } else if (layout == 24) {
                    scaleX = .97f
                    scaleY = 1f - d * .14f
                } else if (wheel) {
                    rotationY = -delta * 34f
                    cameraDistance = density * 740f
                    translationX = -delta * size.width * .045f
                    scaleY = 1f - d * .18f
                    alpha = 1f - d * .20f
                } else scaleY = 1f - d * .04f
            }
            PressableCard({ click(movie) }, motion, RoundedCornerShape(if (layout == 21) 12.dp else 18.dp),
                onLongClick = { hold(movie) }) {
                when (layout) {
                    20 -> FeatureFrame(movie, width, page, videos.size)
                    21 -> AdmissionTicket(movie, width, page)
                    25, 28 -> MirrorPoster(movie, width)
                    29 -> Box(Modifier.fillMaxWidth().aspectRatio(1.8f)) {
                        Box(Modifier.matchParentSize().graphicsLayer {
                            scaleX = 1.22f
                            translationX = -offset() * size.width * .1f
                        }) { CardArtwork(movie, zoom = 1.22f) }
                        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                            listOf(Color(0xFF080D18), Color(0xCC080D18), Color.Transparent))))
                        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.58f).padding(16.dp)) {
                            Box(Modifier.width(26.dp).height(2.dp).background(Color(0xFFFFCB85)))
                            Spacer(Modifier.height(8.dp))
                            Caption(movie, Color.White, Color(0xFFFFCB85))
                        }
                        Box(Modifier.align(Alignment.CenterEnd).padding(end = 14.dp)
                            .fillMaxHeight(.82f).aspectRatio(2f/3f).graphicsLayer {
                                rotationZ = offset() * 9f
                            }.clip(RoundedCornerShape(8.dp))) { Cover(movie) }
                    }
                    in 34..37 -> CinemaEdition(layout, movie, ::offset)
                    31 -> Box(Modifier.fillMaxWidth().aspectRatio(1.65f).background(Color(0xFF241923))) {
                        Box(Modifier.align(Alignment.CenterEnd).padding(end=10.dp)
                            .fillMaxHeight(.85f).aspectRatio(1f).graphicsLayer {
                                rotationZ = offset() * 210f
                            }.clip(androidx.compose.foundation.shape.CircleShape)
                            .background(Brush.sweepGradient(listOf(Color.Black, Color.DarkGray, Color.Black, Color.DarkGray, Color.Black)))) {
                            Canvas(Modifier.fillMaxSize()) {
                                repeat(16) { drawCircle(Color.White.copy(alpha=.13f),size.width*(.25f+it*.015f),
                                    style=androidx.compose.ui.graphics.drawscope.Stroke(1f)) }
                            }
                            Box(Modifier.align(Alignment.Center).fillMaxSize(.45f).clip(androidx.compose.foundation.shape.CircleShape)) { Cover(movie) }
                            Box(Modifier.align(Alignment.Center).size(8.dp).background(Color.Black,androidx.compose.foundation.shape.CircleShape))
                        }
                        Box(Modifier.fillMaxWidth(.55f).fillMaxHeight().clip(RoundedCornerShape(6.dp))) {
                            Cover(movie)
                            Box(Modifier.matchParentSize().background(Brush.verticalGradient(.4f to Color.Transparent,1f to Color.Black)))
                            Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) { Caption(movie, Color.White, Color(0xFFFFD198)) }
                        }
                    }
                    32 -> Box(Modifier.fillMaxWidth().aspectRatio(1.78f).background(Color(0xFF101119))) {
                        Box(Modifier.matchParentSize().drawWithContent {
                            val step = size.width / 8
                            repeat(8) { i ->
                                val opening = (1f - abs(offset()) * (1.45f - i * .11f)).coerceIn(0f,1f)
                                clipRect(left=i*step, right=(i+opening)*step + .5f) { this@drawWithContent.drawContent() }
                            }
                        }) { Cover(movie) }
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(.42f to Color.Transparent,1f to Color.Black)))
                        Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) { Caption(movie, Color.White, Color(0xFFA5EBDD)) }
                    }
                    33 -> Box(Modifier.fillMaxWidth().aspectRatio(.9f).background(Color(0xFFF2E7BF)).padding(7.dp).clip(RoundedCornerShape(10.dp))) {
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            scaleX = 1.18f
                            scaleY = 1.18f
                            translationY = offset() * size.height * .08f
                        }.clip(RoundedCornerShape(12.dp))) { Cover(movie) }
                        Text("#" + (page % videos.size + 1).toString().padStart(2,'0'),
                            Modifier.padding(8.dp).background(Color(0xFFFFD843)).padding(horizontal=8.dp),
                            color=Color.Black, fontWeight=FontWeight.Black, fontFamily=FontFamily.Monospace)
                        if (prefs.title || prefs.year && movie.year > 0) Column(Modifier.align(Alignment.BottomStart)
                            .fillMaxWidth(.9f).graphicsLayer { rotationZ = -4f; translationX = offset()*size.width*.42f }
                            .background(Color(0xFFFFD843)).padding(8.dp)) {
                            Caption(movie, Color.Black, Color(0xFF75331B))
                        }
                    }
                    26 -> Column(Modifier.fillMaxWidth().background(Color(0xFFFFF8EA)).padding(8.dp)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))) { Cover(movie) }
                        Row(Modifier.fillMaxWidth().padding(vertical=9.dp, horizontal=4.dp),
                            verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                            if (prefs.title) Text(movie.name.orEmpty(),Modifier.weight(1f),color=Color(0xFF322820),
                                fontFamily=FontFamily.Serif,fontWeight=FontWeight.Bold,fontSize=14.sp,
                                maxLines=1,overflow=TextOverflow.Ellipsis)
                            if (prefs.year && movie.year > 0) Text(movie.year.toString(),color=Color(0xFF805436),
                                fontFamily=FontFamily.Monospace,fontSize=11.sp,maxLines=1)
                        }
                    }
                    27 -> Box(Modifier.fillMaxWidth().aspectRatio(1.65f)) {
                        Cover(movie)
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                            .28f to Color.Transparent, 1f to Color(0xED0B0912))))
                        Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                            Caption(movie, Color.White, Color(0xFFFFCA83))
                        }
                        Box(Modifier.matchParentSize().graphicsLayer { alpha = abs(offset()) }
                            .background(Brush.horizontalGradient(listOf(Color(0x99000000),Color.Transparent,Color(0x99000000)))))
                    }
                    24 -> Box(Modifier.fillMaxWidth().aspectRatio(1.94f)) {
                        Box(Modifier.matchParentSize().graphicsLayer {
                            scaleX = 1.24f
                            scaleY = 1.24f
                            translationX = -offset() * size.width * .115f
                        }) { CardArtwork(movie, zoom = 1.24f) }
                        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                            0f to Color(0xDD09111D), .84f to Color.Transparent)))
                        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(.8f)
                            .graphicsLayer { translationX = offset() * size.width * .13f }
                            .padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.size(26.dp, 3.dp).background(Color(0xFFFFCD87), RoundedCornerShape(50)))
                            Caption(movie, Color.White, Color(0xFFFFDBAC))
                        }
                    }
                    else -> Box(Modifier.fillMaxWidth().aspectRatio(2f/3f)) {
                        Cover(movie)
                        if (prefs.title || prefs.year && movie.year > 0) {
                            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                                .55f to Color.Transparent, 1f to Color(0xF5080B12))))
                            Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                                Caption(movie, Color.White, Color(0xFFB5E9E2))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MirrorPoster(movie: Movie.Video, width: Dp) {
    val height = width * 1.5f
    Box(Modifier.fillMaxWidth().height(height * 1.2f)) {
        Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(14.dp))) {
            Cover(movie)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                .56f to Color.Transparent, 1f to Color(0xEA09101B))))
            Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                Caption(movie, Color.White, Color(0xFFB8EEE6))
            }
        }
        Box(Modifier.fillMaxWidth().height(height*.2f).align(Alignment.BottomCenter)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha=.46f),Color.Transparent)),
                    blendMode=BlendMode.DstIn)
            }) {
            Box(Modifier.wrapContentHeight(Alignment.Top,unbounded=true).height(height)
                .fillMaxWidth().graphicsLayer { scaleY = -1f }.clip(RoundedCornerShape(14.dp))) { Cover(movie) }
        }
    }
}

@Composable
private fun Cover(movie: Movie.Video) {
    CardArtwork(movie)
}

@Composable
private fun Caption(movie: Movie.Video, ink: Color, accent: Color) {
    val prefs = LocalCardPresentation.current
    if (prefs.year && movie.year > 0) Text(movie.year.toString(),color=accent,fontSize=12.sp,
        fontFamily=FontFamily.Monospace,letterSpacing=1.sp,maxLines=1)
    if (prefs.title) Text(movie.name.orEmpty(),color=ink,fontSize=18.sp,lineHeight=23.sp,
        fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
}

@Composable
private fun FeatureFrame(movie: Movie.Video, w: Dp, page: Int, count: Int) {
    val ink = Color(0xFF091423)
    Box(Modifier.fillMaxWidth().background(ink)) {
        Box(Modifier.matchParentSize()) {
            Cover(movie)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to ink.copy(alpha=.08f), .36f to ink.copy(alpha=.4f), 1f to ink)))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=15.dp)
            .heightIn(min=w*.49f),verticalAlignment=Alignment.Bottom,
            horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Box(Modifier.width(w*.225f).aspectRatio(2f/3f).clip(RoundedCornerShape(8.dp))) { Cover(movie) }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Caption(movie, Color.White, Color(0xFFFED899))
                val text = remember(movie.des) { movie.des.orEmpty().replace(Regex("<[^>]*>"),"").trim() }
                if (text.isNotEmpty()) Text(text,color=Color.White.copy(alpha=.86f),fontSize=12.sp,
                    lineHeight=17.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f).height(2.dp).background(Color.White.copy(alpha=.2f))) {
                        Box(Modifier.fillMaxWidth((page+1f)/count).fillMaxHeight().background(Color(0xFFFED899)))
                    }
                    Text("${page+1} / $count",color=Color.White,fontSize=10.sp,fontFamily=FontFamily.Monospace)
                }
            }
        }
    }
}

private val TicketShape = androidx.compose.foundation.shape.GenericShape { size, _ ->
    val x = size.width*.81f
    val r = size.width*.024f
    val h = size.height
    moveTo(0f,0f)
    lineTo(x-r,0f)
    cubicTo(x-r,r*1.34f,x+r,r*1.34f,x+r,0f)
    lineTo(size.width,0f)
    lineTo(size.width,h)
    lineTo(x+r,h)
    cubicTo(x+r,h-r*1.34f,x-r,h-r*1.34f,x-r,h)
    lineTo(0f,h)
    close()
}

@Composable
private fun AdmissionTicket(movie: Movie.Video, w: Dp, page: Int) {
    val paper = listOf(Color(0xFFFFEDD0),Color(0xFFD3EAE5),Color(0xFFE7DFF6))[page%3]
    val ink = Color(0xFF231F22)
    Box(Modifier.fillMaxWidth().clip(TicketShape).background(paper)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.width(w*.30f).aspectRatio(2f/3f)) { Cover(movie) }
            Column(Modifier.width(w*.51f).padding(horizontal=12.dp,vertical=10.dp),
                verticalArrangement=Arrangement.spacedBy(5.dp)) {
                Text("CATTV   /   CINEMA",color=ink,fontSize=10.sp,fontWeight=FontWeight.Bold,
                    fontFamily=FontFamily.Monospace,maxLines=1)
                HorizontalDivider(color=ink.copy(alpha=.24f))
                Caption(movie, ink, Color(0xFF744D37))
                ratingBadgeText(movie.note)?.let {
                    Text(it,color=ink,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            Text((page+1).toString().padStart(2,'0'),Modifier.weight(1f).padding(bottom=w*.24f),
                textAlign=androidx.compose.ui.text.style.TextAlign.Center,color=ink,fontWeight=FontWeight.Bold,
                fontFamily=FontFamily.Monospace,fontSize=18.sp)
        }
        Canvas(Modifier.matchParentSize()) {
            val x = size.width*.81f
            drawLine(ink.copy(alpha=.4f),Offset(x,0f),Offset(x,size.height),1.dp.toPx(),
                pathEffect=PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(),3.dp.toPx())))
            val step = size.height*.44f/28
            repeat(28) { i ->
                val y = size.height*.42f+i*step
                drawLine(ink,Offset(size.width*.858f,y),Offset(size.width*.952f,y),
                    step * if ((i*7+page)%5<2) .85f else .36f)
            }
        }
    }
}


@Composable
private fun CinemaEdition(layout: Int, movie: Movie.Video, offset: () -> Float) {
    val gold = Color(0xFFFFDC94)
    val dark = Color(0xFF101322)
    val round = androidx.compose.foundation.shape.CircleShape
    val shade = Brush.verticalGradient(.38f to Color.Transparent, 1f to Color(0xF5050813))
    when (layout) {
        34 -> Box(Modifier.fillMaxWidth().aspectRatio(1.72f).background(dark)) {
            Box(Modifier.matchParentSize().drawWithContent {
                drawContent()
                val focus = Offset(size.width * (.55f - offset() * .45f), size.height * .38f)
                drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Transparent,
                    Color(0xCE05081B)), focus, size.width * (.77f - .42f * abs(offset()))))
                drawRect(shade)
            }) { Cover(movie) }
            Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                Caption(movie,Color.White,gold)
            }
            Canvas(Modifier.matchParentSize()) {
                val y = size.height - 5.dp.toPx()
                val x = size.width * (.5f - .44f * offset())
                drawLine(gold.copy(alpha=.42f), Offset(0f,y), Offset(size.width,y), 1.dp.toPx())
                drawCircle(gold, 3.dp.toPx(), Offset(x,y))
            }
        }
        35 -> Box(Modifier.fillMaxWidth().aspectRatio(.69f).background(Color(0xFFECDDBA))) {
            Column(Modifier.align(Alignment.Center).padding(14.dp)) { Caption(movie,dark,Color(0xFF80432C)) }
            Box(Modifier.matchParentSize().graphicsLayer {
                transformOrigin = TransformOrigin(0f,.5f)
                cameraDistance = size.width * 5
                rotationY = -abs(offset()) * 78f
                clip = true
                shape = RoundedCornerShape(10.dp)
            }) {
                Cover(movie)
                Box(Modifier.matchParentSize().background(shade))
                Box(Modifier.fillMaxHeight().width(13.dp).background(Brush.horizontalGradient(
                    listOf(Color.Black.copy(.7f), gold.copy(.35f),Color.Black.copy(.54f)))))
                Column(Modifier.align(Alignment.BottomStart).padding(start=20.dp,end=8.dp,bottom=16.dp)) {
                    Caption(movie,Color.White,gold)
                }
            }
        }
        36 -> Row(Modifier.fillMaxWidth().aspectRatio(1.56f).background(Color(0xFF966343)).padding(9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF201F20),RoundedCornerShape(18.dp))
                .padding(6.dp).clip(RoundedCornerShape(22.dp))) {
                Cover(movie)
                Canvas(Modifier.matchParentSize()) {
                    drawRect(shade)
                    val step = 3.dp.toPx()
                    repeat((size.height / step).toInt()) { i ->
                        drawLine(Color.Black.copy(.16f), Offset(0f,i*step), Offset(size.width,i*step),1.dp.toPx())
                    }
                    val y = size.height * (.5f + offset() * .55f)
                    drawLine(Color.White.copy(abs(offset())*.65f),Offset(0f,y),Offset(size.width,y),3.dp.toPx())
                }
                Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) { Caption(movie, Color.White,gold) }
            }
            Column(Modifier.padding(start=8.dp).width(30.dp),verticalArrangement=Arrangement.spacedBy(6.dp),
                horizontalAlignment=Alignment.CenterHorizontally) {
                repeat(2) {
                    Box(Modifier.size(24.dp).graphicsLayer { rotationZ = offset()*130f }
                        .background(dark, round),contentAlignment=Alignment.Center) {
                        Box(Modifier.width(2.dp).height(16.dp).background(gold))
                    }
                }
                repeat(5) { Box(Modifier.width(24.dp).height(2.dp).background(dark)) }
            }
        }
        37 -> Box(Modifier.fillMaxWidth().aspectRatio(.85f).background(Brush.verticalGradient(
            listOf(Color(0xFF35305D),Color(0xFF080F20))))) {
            Box(Modifier.align(Alignment.TopCenter).padding(top=14.dp).fillMaxWidth(.68f)
                .aspectRatio(1f).clip(round)) { Cover(movie) }
            Canvas(Modifier.matchParentSize()) {
                val center = Offset(size.width/2, size.width*.34f+14.dp.toPx())
                val radius = size.width*.38f
                drawCircle(gold.copy(.6f),radius,center,style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                val angle = offset()*4.5 + .4
                drawCircle(gold,4.dp.toPx(),center+Offset(kotlin.math.cos(angle).toFloat()*radius,
                    kotlin.math.sin(angle).toFloat()*radius))
            }
            Column(Modifier.align(Alignment.BottomCenter).padding(horizontal=10.dp,vertical=8.dp),
                horizontalAlignment=Alignment.CenterHorizontally) { Caption(movie, Color.White,gold) }
        }
    }
}
