package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextOverflow
import com.github.avbox.osc.ui.ConfigManageActivity

@Composable
internal fun MixedPanel(vm:ConfigManageViewModel, activity:ConfigManageActivity) {
    val busy = vm.mixedBusy.value
    val rows = vm.mixed
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({ vm.openMixed() }, Modifier.weight(1f), enabled = !busy) {
            Text(androidx.compose.ui.res.stringResource(com.github.avbox.osc.R.string.local_mixed_title))
        }
        FilledTonalButton(activity::pickPythonFiles, enabled = !busy) {
            Text(androidx.compose.ui.res.stringResource(com.github.avbox.osc.R.string.python_import_title))
        }
    }
    if (!vm.mixedOpen.value) return
    var kind by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val importedKey = vm.importedMixedKey.value
    LaunchedEffect(importedKey) {
        if (importedKey != null) {
            kind = ""
            val index = rows.indexOfFirst { it.key == importedKey }
            if (index >= 0) listState.scrollToItem(index)
            vm.importedMixedKey.value = null
        }
    }
    var editing by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    Dialog({ if(!busy) vm.mixedOpen.value=false },properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.widthIn(max=620.dp).fillMaxWidth(.95f).fillMaxHeight(.86f),shape=MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("自定义站源", Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    FilledTonalButton({activity.pickMixedFiles()},enabled=!busy){ Text("＋ 导入") }
                }
                Text("可多选 .py 和 .js，仅导入可信脚本。点击名称编辑。",style=MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("","py","js").forEach { t ->
                        FilterChip(kind==t,{kind=t},{Text((if(t=="") "全部" else t.uppercase())+" "+rows.count{ t=="" || it.ext==t })})
                    }
                }
                if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f), state = listState) {
                    if(rows.isEmpty()) item { Text("点击右上角导入本地脚本",Modifier.padding(vertical=28.dp)) }
                    items(rows.filter { kind=="" || it.ext==kind },key={it.key}) { site ->
                        val i=rows.indexOf(site)
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(site.ext.uppercase(), color=MaterialTheme.colorScheme.primary)
                            TextButton({editing=site.key;title=site.name},Modifier.weight(1f),enabled=!busy) {
                                Text(site.name,Modifier.fillMaxWidth(),maxLines=2,overflow=TextOverflow.Ellipsis)
                            }

                            IconButton({
                                val j=(i-1 downTo 0).firstOrNull { kind=="" || rows[it].ext==kind }
                                if(j!=null) rows.add(j,rows.removeAt(i))
                            },enabled=!busy && i>0){ Text("↑",style=MaterialTheme.typography.titleLarge) }
                            Switch(site.enabled,{rows[i]=site.copy(enabled=it)},enabled=!busy)
                        }
                        HorizontalDivider()
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton({vm.mixedOpen.value=false},enabled=!busy){Text("取消")}
                    Button({vm.useMixed()},enabled=!busy && rows.any{it.enabled}) {Text("保存并使用 · "+rows.count{it.enabled})}
                }
            }
        }
    }
    val index=rows.indexOfFirst { it.key==editing }
    if(index>=0) AlertDialog(onDismissRequest={editing=""},title={Text("编辑站点")},
        text={OutlinedTextField(title,{title=it},singleLine=true)},
        confirmButton={TextButton({rows[index]=rows[index].copy(name=title.trim());editing=""},enabled=title.isNotBlank()){Text("确定")}},
        dismissButton={TextButton({rows.removeAt(index);editing=""}){Text("移出列表")}})
}
