package btm.m.auraplayer.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.catalog.CatalogMatch
import btm.m.auraplayer.catalog.RecordingMatch
import btm.m.auraplayer.catalog.recording
import btm.m.auraplayer.catalog.trackRef
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.playback.ACCOUNT_AUDIO
import btm.m.auraplayer.playback.ORIGINAL_AUDIO
import btm.m.auraplayer.playback.SourceRouteIssue
import btm.m.auraplayer.playback.SourceRouteIssueKind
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
    val pending = route == null && uri?.getQueryParameter("sourceRevision") != null
    val summary = listOfNotNull(
        actualLabel,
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
                            try { matches = model.app.playbackCatalog.findOtherPlatforms(recording) }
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
    val unmatched = unmatchedPlatforms.takeIf { it.isNotEmpty() }?.let { platforms ->
        tr("lx_issue_match_missing", "未匹配到可自动换源的 %s 版本").format(platforms.joinToString("、") { it.label() })
    }
    return listOfNotNull(sourceName, reason, detail, unmatched).joinToString(" · ")
}
