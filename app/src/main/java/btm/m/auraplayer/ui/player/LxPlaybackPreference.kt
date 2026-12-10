package btm.m.auraplayer.ui.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.catalog.CatalogMatch
import btm.m.auraplayer.catalog.RecordingMatch
import btm.m.auraplayer.catalog.recording
import btm.m.auraplayer.catalog.trackRef
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.playback.ACCOUNT_AUDIO
import btm.m.auraplayer.playback.ORIGINAL_AUDIO
import btm.m.auraplayer.playback.RouteReason
import btm.m.auraplayer.playback.SourceRouteIssue
import btm.m.auraplayer.playback.SourceRouteIssueKind
import btm.m.auraplayer.playback.playbackSessionId
import btm.m.auraplayer.ui.GlassDialogButton
import btm.m.auraplayer.ui.WindowDialog
import btm.m.auraplayer.ui.copyToClipboard
import top.yukonga.miuix.kmp.basic.Text
import btm.m.auraplayer.sources.AccountPlayback
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import btm.m.auraplayer.ui.label
import btm.m.auraplayer.ui.tr
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.icon.symbol.AppRecording

@Composable
internal fun LxPlaybackPreference(
    model: AuraViewModel,
    song: Song,
    backdrop: Backdrop?,
    expressive: PlayerExpressiveColors?,
) {
    if (!song.cloud || !model.cloudEnabled) return
    val ref = song.trackRef() ?: return
    val manager = model.app.lxSources
    val sources by manager.sources.collectAsState()
    val options by manager.options.collectAsState()
    val routes by manager.activeRoutes.collectAsState()
    val uri = model.playbackRouteUri.takeIf { model.current?.key == song.key }
    val route = uri?.let(routes::get)
    val traces by manager.diagnostics.history.collectAsState()
    val playbackSession = uri?.playbackSessionId()
    var selectedTrace by remember { mutableStateOf<Long?>(null) }
    val actual = route?.origin
    val searchScope = rememberCoroutineScope()
    var matches by remember(ref) { mutableStateOf<List<CatalogMatch>?>(null) }
    var finding by remember(ref) { mutableStateOf(false) }
    var confirmed by remember(ref) { mutableStateOf(manager.confirmedAlternate(ref)) }
    val original = ref.platform.label()
    val issue = route?.issue?.display()
    val originalLabel = tr("lx_original_platform", "原曲平台 %s").format(original)
    val actualLabel = actual?.let {
        val name = it.sourceName?.let { name -> "$name (${it.platform.label()})" } ?: it.platform.label()
        tr("lx_actual_playback", "实际播放 %s").format(name) +
            if (it.accountBacked) " · " + tr("lx_actual_account", "账号权益") else ""
    }
    val requested = actual?.requestedLxQuality?.let {
        tr("lx_requested_format", "取链请求 %s").format(it.code)
    }
    val verifiedAudio = if (actual?.requestedLxQuality != null) {
        playbackSession?.let(traces::get)?.events?.lastOrNull { event ->
            event.attempt == actual.diagnosticAttempt?.number && event.audio != null
        }?.audio?.let { tr("lx_actual_format", "实播格式 %s").format(it.label()) }
    } else null
    val pending = route == null && uri?.getQueryParameter("sourceRevision") != null
    val summary = listOfNotNull(
        actualLabel,
        requested,
        verifiedAudio,
        if (pending) tr("lx_resolving_source", "正在连接播放来源…") else null,
        issue,
        originalLabel,
    ).joinToString(" · ")
    val accountAvailable = model.hasLxPlaybackAccount(ref.platform)
    SheetDropdown(
        MiuixIcons.Symbol.AppRecording.toImageVector(),
        tr("lx_playback_source", "播放来源"),
        summary,
        backdrop,
        DropdownEntry(buildList {
            if (issue != null) add(DropdownItem(issue, enabled = false))
            if (traces.isNotEmpty()) add(DropdownItem(tr("lx_attempt_history", "音源尝试记录"), onClick = {
                selectedTrace = playbackSession?.takeIf(traces::containsKey) ?: traces.keys.last()
            }))
            add(DropdownItem(tr("lx_automatic", "按播放策略"), onClick = { model.selectLxPlaybackSource(song, null) }))
            add(DropdownItem(original, onClick = { model.selectLxPlaybackSource(song, ORIGINAL_AUDIO) }))
            if (confirmed != null) add(DropdownItem(tr("lx_revoke_match", "撤销已确认的同曲关联"), onClick = {
                manager.revokeAlternate(ref)
                confirmed = null
            }))
            if (accountAvailable && options.accountPlayback != AccountPlayback.ANONYMOUS) {
                add(DropdownItem(tr("lx_use_existing_account", "使用官方账号权益"), onClick = {
                    model.selectLxPlaybackSource(song, ACCOUNT_AUDIO)
                }))
            }
            when {
                finding -> add(DropdownItem(tr("loading", "加载中…"), enabled = false))
                matches == null -> add(DropdownItem(tr("lx_find_alternate", "查找其他平台版本"), onClick = {
                    val recording = song.recording()
                    if (recording != null && !finding) {
                        finding = true
                        searchScope.launch {
                            try { matches = model.app.playbackCatalog.findOtherPlatforms(recording).matches }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { matches = emptyList() }
                            finally { finding = false }
                        }
                    }
                }))
                matches.orEmpty().isEmpty() -> add(DropdownItem(tr("lx_no_match", "无可核对的其他平台版本"), enabled = false))
                else -> matches.orEmpty().forEach { match ->
                    val details = match.recording
                    val suffix = if (match.confidence == RecordingMatch.REVIEW) tr("lx_verify_version", "请核对版本") else ""
                    val label = listOf(details.ref.platform.label(), details.album, (details.durationMs / 1000).toString() + "s", suffix)
                        .filter(String::isNotBlank).joinToString(" · ")
                    add(DropdownItem(label, onClick = {
                        model.selectLxPlaybackSource(song, match.choice)
                        confirmed = match.choice
                    }))
                    if (options.accountPlayback == AccountPlayback.MANUAL && model.hasLxPlaybackAccount(details.ref.platform)) {
                        add(DropdownItem(label + " · " + tr("lx_use_existing_account", "使用官方账号权益"), onClick = {
                            model.selectLxPlaybackSource(song, match.choice.replaceFirst("alternate:", "alternate-account:"))
                            confirmed = match.choice
                        }))
                    }
                }
            }
            val platformSources = sources.filter { it.enabled && it.capabilities.qualities.isNotEmpty() }
            if (options.strictQuality && platformSources.isNotEmpty() && route?.issue?.kind != SourceRouteIssueKind.STRICT_QUALITY) {
                add(DropdownItem(SourceRouteIssue(SourceRouteIssueKind.STRICT_QUALITY).display(), enabled = false))
            }
            platformSources.forEach { source ->
                add(DropdownItem(source.metadata.name, enabled = !options.strictQuality,
                    onClick = { model.selectLxPlaybackSource(song, source.id) }))
            }
        }), expressive = expressive,
    )
    val session = selectedTrace
    val trace = session?.let(traces::get)
    if (session != null && trace != null) {
        val title = tr("lx_attempt_history", "音源尝试记录")
        val context = LocalContext.current
        val summaryText = trace.summary(session)
        WindowDialog(show = true, title = title, onDismissRequest = { selectedTrace = null }) {
            Column(Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                Text(summaryText)
            }
            SheetDropdown(
                MiuixIcons.Symbol.AppRecording.toImageVector(),
                tr("lx_recent_playbacks", "最近的播放尝试"),
                "#$session · ${trace.platform.label()}",
                backdrop,
                DropdownEntry(traces.entries.toList().asReversed().map { (id, entry) ->
                    DropdownItem("#$id · ${entry.platform.label()}", selected = id == session, onClick = { selectedTrace = id })
                }),
                expressive = expressive,
            )
            GlassDialogButton(onClick = { copyToClipboard(context, title, summaryText) }, modifier = Modifier.fillMaxWidth()) {
                Text(tr("lx_copy_diagnostics", "复制脱敏诊断"))
            }
        }
    }
}

private fun SourceRouteIssue.display(): String {
    val reason = when (kind) {
        SourceRouteIssueKind.SOURCE_UNAVAILABLE -> tr("lx_issue_source_disabled", "音源已停用或已移除")
        SourceRouteIssueKind.STRICT_QUALITY -> tr("lx_issue_strict", "严格音质下无法核实自定义音源的音质")
        SourceRouteIssueKind.QUALITY_UNAVAILABLE -> tr("lx_issue_quality", "音源不支持授权范围内的所选音质")
        SourceRouteIssueKind.AUTHORIZATION -> tr("lx_issue_authorization", "原平台未确认完整播放，此音源也未确认独立授权")
        SourceRouteIssueKind.SCRIPT -> tr("lx_issue_script", "音源脚本取链失败")
        SourceRouteIssueKind.STREAM -> tr("lx_issue_stream", "音源媒体连接或解码失败")
        SourceRouteIssueKind.TIMEOUT -> tr("lx_issue_timeout", "自定义音源连接超时")
        SourceRouteIssueKind.BYTE_OFFSET -> tr("lx_issue_byte_offset", "从现有字节位置续读时无法切换音源")
        SourceRouteIssueKind.METADATA -> tr("lx_issue_metadata", "缺少音源取链所需的歌曲资料")
    }
    val detail = when (this.reason) {
        RouteReason.CLIENT_RESTRICTED -> tr("lx_issue_client_restricted", "音源服务商限制当前客户端访问")
        RouteReason.HTTPS_REQUIRED -> tr("lx_issue_https_required", "此音源需要 HTTPS")
        RouteReason.INVALID_URL, RouteReason.URL_CREDENTIALS, RouteReason.ADDRESS_BLOCKED,
        RouteReason.INVALID_REDIRECT, RouteReason.REDIRECT_LIMIT, RouteReason.REDIRECT_BODY ->
            tr("lx_issue_unsafe_url", "音源地址安全校验失败")
        else -> null
    }
    return listOfNotNull(sourceName, reason, detail).joinToString(" · ")
}
