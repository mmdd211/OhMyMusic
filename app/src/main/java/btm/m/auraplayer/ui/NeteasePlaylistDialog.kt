package btm.m.auraplayer.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.data.CloudApiException
import btm.m.auraplayer.data.CloudPlaylistContent
import btm.m.auraplayer.data.NETEASE_PLAYLIST_NAME_LIMIT
import btm.m.auraplayer.data.PlaylistWriteUnconfirmed
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text

internal enum class NeteasePlaylistAction { CREATE, RENAME, DELETE }

@Composable
internal fun NeteasePlaylistDialog(
    model: AuraViewModel,
    accountId: Long,
    action: NeteasePlaylistAction,
    dismiss: () -> Unit,
    content: CloudPlaylistContent? = null,
) {
    val context = LocalContext.current
    val playlist = content?.playlist
    var name by remember(accountId, playlist?.id, action) { mutableStateOf(playlist?.name.orEmpty()) }
    var privatePlaylist by remember(accountId, action) { mutableStateOf(true) }
    var saving by remember(accountId, playlist?.id, action) { mutableStateOf(false) }
    var failure by remember(accountId, playlist?.id, action) { mutableStateOf<Throwable?>(null) }
    val unconfirmed = failure is PlaylistWriteUnconfirmed
    val deleting = action == NeteasePlaylistAction.DELETE
    val title = when (action) {
        NeteasePlaylistAction.CREATE -> tr("netease_playlist_create", "新建网易云歌单")
        NeteasePlaylistAction.RENAME -> tr("netease_playlist_rename", "重命名网易云歌单")
        NeteasePlaylistAction.DELETE -> tr("netease_playlist_delete", "删除网易云歌单")
    }
    val successMessage = when (action) {
        NeteasePlaylistAction.CREATE -> tr("netease_playlist_created", "已创建网易云歌单")
        NeteasePlaylistAction.RENAME -> tr("netease_playlist_renamed", "网易云歌单名称已更新")
        NeteasePlaylistAction.DELETE -> tr("netease_playlist_deleted", "已删除网易云歌单")
    }
    val summary = if (deleting && playlist != null) {
        tr("netease_playlist_delete_notice", "将从网易云账号删除「%s」。此操作无法撤销。").format(playlist.name)
    } else null
    val complete: (Result<Unit>) -> Unit = { result ->
        saving = false
        result.fold(
            onSuccess = {
                Toast.makeText(context, successMessage, Toast.LENGTH_SHORT).show()
                dismiss()
            },
            onFailure = { failure = it },
        )
    }
    WindowDialog(
        show = true, title = title, summary = summary, titleTextAlign = TextAlign.Start,
        summaryTextAlign = TextAlign.Start, onDismissRequest = { if (!saving) dismiss() },
    ) {
        if (!deleting) {
            AuraTextField(
                name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = tr("playlist_name", "歌单名称"), enabled = !saving && !unconfirmed,
            )
            if (name.trim().length > NETEASE_PLAYLIST_NAME_LIMIT) {
                Text(tr("netease_playlist_name_limit", "歌单名称最多 %d 个字符").format(NETEASE_PLAYLIST_NAME_LIMIT))
            }
            if (action == NeteasePlaylistAction.CREATE) {
                SwitchPreference(
                    tr("netease_playlist_private", "设为私密歌单"),
                    checked = privatePlaylist, enabled = !saving && !unconfirmed,
                ) { privatePlaylist = it }
            }
        }
        failure?.let { error ->
            val message = when {
                unconfirmed -> tr("netease_playlist_unconfirmed", "暂未确认服务器结果，请关闭此窗口并刷新歌单后核对。")
                error is CloudApiException -> tr("cloud_request_failed", "网易云请求失败") + " (${error.status})"
                else -> tr("netease_playlist_failed", "歌单操作失败，请检查网络后重试。")
            }
            Text(message)
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassDialogButton(dismiss, Modifier.weight(1f), enabled = !saving) {
                Text(if (unconfirmed) tr("close", "关闭") else tr("cancel", "取消"))
            }
            val validName = name.trim().length in 1..NETEASE_PLAYLIST_NAME_LIMIT
            GlassDialogButton(
                onClick = {
                    saving = true
                    failure = null
                    when (action) {
                        NeteasePlaylistAction.CREATE -> model.createNeteasePlaylist(accountId, name, privatePlaylist, complete)
                        NeteasePlaylistAction.RENAME -> model.renameNeteasePlaylist(accountId, requireNotNull(content), name, complete)
                        NeteasePlaylistAction.DELETE -> model.deleteNeteasePlaylist(accountId, requireNotNull(content), complete)
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = !saving && !unconfirmed && (deleting || validName),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(when {
                    saving -> tr("saving", "正在保存…")
                    deleting -> tr("delete", "删除")
                    action == NeteasePlaylistAction.CREATE -> tr("create", "创建")
                    else -> tr("save", "保存")
                })
            }
        }
    }
}
