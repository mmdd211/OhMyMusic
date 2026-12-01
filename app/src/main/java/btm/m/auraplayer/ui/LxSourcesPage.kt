package btm.m.auraplayer.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.sources.AccountPlayback
import btm.m.auraplayer.sources.LxSource
import btm.m.auraplayer.sources.PlaybackSourceOrder
import btm.m.auraplayer.sources.sourceMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun LxSourcesPage(model: AuraViewModel, padding: PaddingValues) {
    val manager = model.app.lxSources
    val sources by manager.sources.collectAsState()
    val options by manager.options.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var details by remember { mutableStateOf<String?>(null) }
    var replaceFile by remember { mutableStateOf<LxSource?>(null) }
    var waitingFile by remember { mutableStateOf<Uri?>(null) }
    var remote by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var privateImport by remember { mutableStateOf(false) }
    var authorization by remember { mutableStateOf<LxSource?>(null) }
    var independentConfirmation by remember { mutableStateOf<LxSource?>(null) }
    var privateUrl by remember { mutableStateOf("") }
    var allowPlain by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<LxSource?>(null) }
    val source = sources.firstOrNull { it.id == details }

    fun perform(block: suspend () -> String) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try { status = block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { status = sourceMessage(failure) }
            finally { busy = false }
        }
    }

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected == null) replaceFile = null else waitingFile = selected
    }

    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Group(tr("lx_playback_strategy", "播放来源")) {
                GlassDropdownPreference(
                    tr("lx_playback_order", "来源优先级"),
                    PlaybackSourceOrder.entries.map { order ->
                        when (order) {
                            PlaybackSourceOrder.ORIGINAL_FIRST -> tr("lx_original_first", "原平台优先")
                            PlaybackSourceOrder.ACCOUNT_FIRST -> tr("lx_account_first", "账号权益优先")
                            PlaybackSourceOrder.CUSTOM_FIRST -> tr("lx_custom_first", "自定义音源优先")
                            PlaybackSourceOrder.MANUAL -> tr("lx_manual", "手动选择")
                        }
                    },
                    options.order.ordinal, backdrop = LocalToolbarBackdrop.current,
                ) { index -> manager.updateOptions { it.copy(order = PlaybackSourceOrder.entries[index]) } }
                GlassDropdownPreference(
                    tr("lx_account_mode", "跨模式账号权益"),
                    listOf(tr("lx_anonymous", "保持匿名"), tr("lx_account_manual", "手动使用"), tr("lx_account_auto", "自动使用")),
                    options.accountPlayback.ordinal, backdrop = LocalToolbarBackdrop.current,
                ) { index -> manager.updateOptions { it.copy(accountPlayback = AccountPlayback.entries[index]) } }
                SwitchPreference(
                    tr("lx_strict_quality", "严格音质"),
                    summary = tr("lx_strict_quality_description", "只接受能够核实为指定音质的播放地址"),
                    checked = options.strictQuality,
                ) { value -> manager.updateOptions { it.copy(strictQuality = value) } }
            }
        }
        item {
            Group(tr("lx_import", "导入音源")) {
                Preference(tr("lx_import_file", "从本地选择 JS"), enabled = !busy) {
                    replaceFile = null
                    documentPicker.launch(arrayOf("*/*"))
                }
                Preference(tr("lx_import_url", "从 HTTPS 地址导入"), enabled = !busy) {
                    url = ""
                    privateImport = false
                    remote = true
                }
            }
        }
        val message = if (busy) tr("loading", "加载中…") else status.ifEmpty { manager.storageError.orEmpty() }
        if (message.isNotBlank()) {
            item {
                Text(message, modifier = Modifier.padding(horizontal = 16.dp), style = MiuixTheme.textStyles.body2)
            }
        }
        items(sources, key = { it.id }) { entry ->
            Group(entry.metadata.name) {
                SwitchPreference(tr("lx_enabled", "启用"), checked = entry.enabled) { enabled ->
                    perform { manager.enable(entry.id, enabled); "" }
                }
                Preference(
                    tr("lx_source_details", "详细信息"),
                    summary = listOf(entry.metadata.author, entry.metadata.version, sourcePlatforms(entry)).filter(String::isNotBlank).joinToString(" · "),
                ) { details = entry.id }
            }
        }
        if (sources.isEmpty()) {
            item {
                Text(tr("lx_no_sources", "已导入的音源将在这里显示。"), modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }

    ImportSourceDialog(
        show = remote,
        title = tr("lx_import_url", "从 HTTPS 地址导入"),
        onDismiss = { remote = false },
        onConfirm = {
            val input = url
            val allowPrivate = privateImport
            remote = false
            perform {
                val added = manager.importUrl(input, allowPrivate)
                tr("lx_import_success", "已导入") + " · " + added.metadata.name
            }
        },
    ) {
        AuraTextField(url, { url = it }, Modifier.fillMaxWidth(), label = "HTTPS", singleLine = true)
        SwitchPreference(tr("lx_private_https", "授权此自建 HTTPS 服务"), checked = privateImport) { privateImport = it }
        Text(tr("lx_import_notice", "请确认来源和授权。音源运行后可请求网络获取播放地址。"))
    }
    ImportSourceDialog(
        show = waitingFile != null,
        title = tr("lx_import_file", "从本地选择 JS"),
        onDismiss = { waitingFile = null; replaceFile = null },
        onConfirm = {
            val file = waitingFile
            val replacing = replaceFile
            waitingFile = null
            replaceFile = null
            if (file != null) perform {
                val imported = manager.importFile(file, replacing)
                tr("lx_import_success", "已导入") + " · " + imported.metadata.name
            }
        },
    ) {
        Text(tr("lx_import_notice", "请确认来源和授权。音源运行后可请求网络获取播放地址。"))
    }
    WindowDialog(
        show = source != null && authorization == null && removing == null && independentConfirmation == null,
        title = source?.metadata?.name.orEmpty(),
        titleTextAlign = TextAlign.Start,
        onDismissRequest = { details = null },
    ) {
        source?.let { entry ->
            val priority = sources.indexOf(entry)
            val metadata = entry.metadata
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val note = listOfNotNull(metadata.description.takeIf(String::isNotBlank), entry.remoteUrl, sourcePlatforms(entry))
                    .filter(String::isNotBlank).joinToString("\n")
                if (note.isNotBlank()) Text(note, style = MiuixTheme.textStyles.body2)
                Preference(tr("lx_check", "检测可用性"), enabled = !busy) {
                    details = null
                    perform {
                        val result = manager.check(entry)
                        listOfNotNull(tr("lx_initialized", "初始化通过，尚未验证音频"), result.updateNote).joinToString(" · ")
                    }
                }
                SwitchPreference(
                    tr("lx_independent_playback", "独立播放授权"),
                    summary = tr("lx_independent_summary", "原平台无法完整播放时，允许此音源独立取流"),
                    checked = entry.independentPlayback,
                    enabled = !busy,
                ) { confirmed ->
                    if (confirmed) independentConfirmation = entry
                    else perform { manager.confirmIndependentPlayback(entry, false); "" }
                }
                Preference(tr("lx_network_permission", "网络授权"), enabled = !busy) {
                    allowPlain = entry.permission.publicHttp
                    privateUrl = entry.permission.privateHttps?.let { origin ->
                        val host = if (':' in origin.host) "[${origin.host}]" else origin.host
                        "https://$host:${origin.port}"
                    }.orEmpty()
                    authorization = entry
                }
                if (entry.remoteUrl != null) {
                    Preference(tr("lx_update", "从原地址更新"), enabled = !busy) {
                        details = null
                        perform {
                            manager.importUrl(entry.remoteUrl, replacing = entry)
                            tr("lx_updated", "音源已更新")
                        }
                    }
                }
                Preference(tr("lx_update_file", "选择新版 JS 文件"), enabled = !busy) {
                    details = null
                    replaceFile = entry
                    documentPicker.launch(arrayOf("*/*"))
                }
                Preference(tr("move_up", "上移"), enabled = priority > 0 && !busy) {
                    perform { manager.move(entry.id, -1); "" }
                }
                Preference(tr("move_down", "下移"), enabled = priority < sources.lastIndex && !busy) {
                    perform { manager.move(entry.id, 1); "" }
                }
                Preference(tr("delete", "删除"), enabled = !busy) { removing = entry }
            }
        }
    }
    ImportSourceDialog(
        show = independentConfirmation != null,
        title = tr("lx_independent_playback", "独立播放授权"),
        onDismiss = { independentConfirmation = null },
        onConfirm = {
            val entry = independentConfirmation
            independentConfirmation = null
            if (entry != null) perform { manager.confirmIndependentPlayback(entry, true); "" }
        },
    ) {
        Text(independentConfirmation?.metadata?.name.orEmpty())
        Text(tr("lx_independent_confirm", "请确认你有权通过此音源播放它提供的歌曲。授权仅适用于当前脚本版本。"))
    }
    ImportSourceDialog(
        show = authorization != null,
        title = tr("lx_network_permission", "网络授权"),
        onDismiss = { authorization = null },
        onConfirm = {
            val entry = authorization
            val origin = privateUrl
            val http = allowPlain
            authorization = null
            details = null
            if (entry != null) perform {
                manager.replacePermission(entry, http, origin)
                tr("lx_permission_saved", "已保存音源的网络授权")
            }
        },
    ) {
        SwitchPreference(tr("lx_allow_public_http", "允许此音源使用公网 HTTP"), checked = allowPlain) { allowPlain = it }
        AuraTextField(privateUrl, { privateUrl = it }, Modifier.fillMaxWidth(),
            label = tr("lx_private_https_origin", "授权的内网 HTTPS 地址（可留空）"), singleLine = true)
    }
    ImportSourceDialog(
        show = removing != null,
        title = tr("lx_remove", "删除音源"),
        onDismiss = { removing = null },
        onConfirm = {
            val entry = removing
            removing = null
            details = null
            if (entry != null) perform { manager.delete(entry.id); "" }
        },
    ) { Text(removing?.metadata?.name.orEmpty()) }
}

@Composable
private fun ImportSourceDialog(
    show: Boolean,
    title: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable () -> Unit,
) {
    WindowDialog(show = show, title = title, titleTextAlign = TextAlign.Start, onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassDialogButton(onDismiss, Modifier.weight(1f)) { Text(tr("cancel", "取消")) }
                GlassDialogButton(onConfirm, Modifier.weight(1f)) { Text(tr("confirm", "确认")) }
            }
        }
    }
}

internal fun MusicPlatform.label(): String = when (this) {
    MusicPlatform.NETEASE -> "网易云音乐"
    MusicPlatform.QQ -> "QQ 音乐"
    MusicPlatform.KUGOU -> "酷狗音乐"
    MusicPlatform.KUWO -> "酷我音乐"
    MusicPlatform.MIGU -> "咪咕音乐"
    MusicPlatform.LOCAL -> "本地音乐"
}

private fun sourcePlatforms(source: LxSource): String = source.capabilities.qualities.entries.joinToString(" / ") { (platform, quality) ->
    platform.label() + " " + quality.joinToString(", ") { it.code }
}
