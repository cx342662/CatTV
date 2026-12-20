package com.github.avbox.osc.ui.page

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.github.avbox.osc.R
import com.github.avbox.osc.player.engine.iso.BdmvDirectory
import com.github.avbox.osc.ui.DetailActivity
import com.github.avbox.osc.ui.components.SettingsRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BdmvFolderPicker() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val url = BdmvDirectory.playbackUri(tree)
                val readable = withContext(Dispatchers.IO) {
                    val volume = BdmvDirectory.fromTree(context.contentResolver, url)
                    val folder = volume.find(volume.root(), "BDMV") ?: return@withContext false
                    val stream = volume.find(folder, "STREAM") ?: return@withContext false
                    stream.directory && volume.list(stream).any {
                        !it.directory && it.length > 0 && it.name.endsWith(".m2ts", true)
                    }
                }
                if (!readable) {
                    Toast.makeText(context, R.string.bdmv_folder_invalid, Toast.LENGTH_LONG).show()
                    return@launch
                }
                context.startActivity(Intent(context, DetailActivity::class.java)
                    .putExtra("id", url).putExtra("sourceKey", "push_fallback")
                    .setData(tree).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, R.string.bdmv_folder_invalid, Toast.LENGTH_LONG).show()
            }
        }
    }
    SettingsRow(
        title = stringResource(R.string.bdmv_folder_play),
        subtitle = stringResource(R.string.bdmv_folder_hint),
        onClick = {
            try {
                picker.launch(null)
            } catch (_: Exception) {
                Toast.makeText(context, R.string.toast_file_picker_unavailable, Toast.LENGTH_SHORT).show()
            }
        },
    )
}
