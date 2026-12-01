package btm.m.auraplayer.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.catalog.catalogResult
import btm.m.auraplayer.data.CloudPlaylist
import btm.m.auraplayer.library.PlaylistCopyPreview
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun OfficialPlaylistCopyDialog(
    model: AuraViewModel,
    playlist: CloudPlaylist,
    close: () -> Unit,
    open: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var attempt by remember(playlist.id) { mutableIntStateOf(0) }
    var loading by remember(playlist.id) { mutableStateOf(true) }
    var saving by remember(playlist.id) { mutableStateOf(false) }
    var failure by remember(playlist.id) { mutableStateOf(false) }
    var preview by remember(playlist.id) { mutableStateOf<PlaylistCopyPreview?>(null) }
    var name by remember(playlist.id) { mutableStateOf(playlist.name.take(100)) }

    LaunchedEffect(playlist.id, attempt) {
        loading = true
        failure = false
        try {
            catalogResult { model.previewOfficialPlaylist(playlist) }.fold(
                onSuccess = { preview = it },
                onFailure = { failure = true },
            )
        } finally { loading = false }
    }
    val result = preview
    WindowDialog(true, title = tr("library_copy_official_playlist", "复制到独立音乐库"),
        titleTextAlign = TextAlign.Start, onDismissRequest = { if (!saving) close() }) {
        if (loading) Text(tr("library_copy_loading", "正在按原顺序读取完整歌单…"))
        if (failure) {
            Text(tr("library_copy_failed", "无法读取或保存歌单，请核对登录状态和网络"))
            if (result == null) Preference(tr("retry", "重试")) { attempt++ }
        }
        if (result != null) {
            Text(tr("library_copy_track_count", "将复制 %d 首歌曲").format(result.tracks.size))
            if (result.expected != null) Text(tr("library_copy_expected", "平台报告 %d 首").format(result.expected))
            if (result.duplicates > 0) Text(tr("library_copy_duplicates", "折叠 %d 首重复曲目").format(result.duplicates))
            if (result.incomplete) Text(
                tr("library_copy_incomplete", "来源未返回完整列表。至少 %d 项无法导入，继续后将复制已读取的曲目。")
                    .format(result.omitted),
            )
            AuraTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth().padding(top = 8.dp),
                label = tr("playlist_name", "歌单名称"), singleLine = true, enabled = !saving)
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassDialogButton(close, Modifier.weight(1f), enabled = !saving) { Text(tr("cancel", "取消")) }
            if (result != null) GlassDialogButton(
                onClick = {
                    saving = true
                    scope.launch {
                        try {
                            catalogResult { model.personalLibrary.createPlaylist(name, result.tracks) }.fold(
                                onSuccess = { id ->
                                    Toast.makeText(context, tr("library_copy_success", "歌单已复制到独立音乐库"), Toast.LENGTH_SHORT).show()
                                    close()
                                    open("$PERSONAL_COLLECTION_ROUTE:$id")
                                },
                                onFailure = { failure = true },
                            )
                        } finally { saving = false }
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = !loading && !saving && name.isNotBlank() && (result.tracks.isNotEmpty() || !result.incomplete),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) { Text(tr("library_copy_confirm", "确认复制")) }
        }
    }
}
