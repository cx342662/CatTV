package com.github.avbox.osc.ui.page

import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.github.avbox.osc.R
import kotlinx.coroutines.*

@Composable
internal fun SupportEntry(prominent: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    val content: @Composable RowScope.() -> Unit = {
        val tint = LocalContentColor.current
        Canvas(Modifier.size(20.dp)) {
            val w = size.width
            val path = Path().apply {
                moveTo(.5f*w,.88f*w)
                cubicTo(-.37f*w,.28f*w,.24f*w,-.1f*w,.5f*w,.27f*w)
                cubicTo(.76f*w,-.1f*w,1.37f*w,.28f*w,.5f*w,.88f*w)
                close()
            }
            if (prominent) drawPath(path, tint)
            else drawPath(path, tint, style = Stroke(1.6.dp.toPx()))
        }
        Spacer(Modifier.width(8.dp))
        Text(stringResource(if (prominent) R.string.cattv_tip else R.string.cattv_support_dev))
    }
    if (prominent) {
        Button(onClick = { open = true },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC42850), contentColor = Color.White),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            content = content)
    } else {
        TextButton(onClick = { open = true }, content = content)
    }
    if (open) Dialog({ open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        SupportPage(R.drawable.cattv_wechat_support) { open = false }
    }
}

@Composable
internal fun SupportPage(code: Int, close: () -> Unit) {
    val config = LocalConfiguration.current
    val tv = (config.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    context.resources.openRawResource(code).use { input ->
                        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { input.copyTo(it) > 0 }
                    }
                } catch (_: java.io.IOException) { false }
                  catch (_: SecurityException) { false }
                  catch (_: IllegalArgumentException) { false }
            }
            Toast.makeText(context, if (ok) "图片已保存" else "保存失败，请更换位置", Toast.LENGTH_SHORT).show()
        }
    }
    var zoom by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
            if (!zoom) {
                Image(painterResource(R.drawable.cattv_launcher_foreground), "CatTV", Modifier.size(if (tv) 40.dp else 60.dp))
                Text("支持 CatTV", style = MaterialTheme.typography.headlineSmall)
                Text("免费 · 开源 · 自愿赞赏", color = colors.onSurfaceVariant)
            }
            Image(painterResource(code), "微信赞赏码", Modifier
                .size(if (zoom) minOf(config.screenWidthDp - 36, config.screenHeightDp - 96).coerceAtLeast(160).dp
                    else if (tv) 380.dp else if (config.screenWidthDp >= 600) 320.dp else 264.dp)
                .focusRequester(focus).onFocusChanged { focused = it.isFocused }
                .border(2.dp, if (focused) colors.primary else colors.outlineVariant, RoundedCornerShape(20.dp))
                .background(Color.White, RoundedCornerShape(20.dp))
                .combinedClickable(onClickLabel = if (zoom) "缩小" else "放大", onClick = { zoom = !zoom },
                    onLongClickLabel = "保存赞赏码", onLongClick = if (tv) null else ({ save.launch("CatTV-WeChat.jpg") }))
                .padding(12.dp))
            if (!zoom) {
                Text("微信扫码，自愿赞赏", style = MaterialTheme.typography.titleMedium)
                if (!tv) Text("点击放大 · 长按保存", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Column(Modifier.widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("如果你喜欢 CatTV，欢迎通过自愿赞赏支持项目的持续开发与维护。每一份支持，都是我们继续完善 CatTV 的动力。",
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                    HorizontalDivider(color = colors.outlineVariant)
                    Text("赞赏完全自愿，不影响任何功能的使用，不提供任何影视资源、第三方接口或额外权益。",
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Text("感谢每一位用户的理解与支持。", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                }
            }
            TextButton(onClick = { if (zoom) zoom = false else close() }) { Text(if (zoom) "缩小" else "返回") }
        }
    }
    val mode = LocalInputModeManager.current
    LaunchedEffect(tv) {
        if (tv) {
            mode.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            withFrameNanos { }
            focus.requestFocus()
        }
    }
}
