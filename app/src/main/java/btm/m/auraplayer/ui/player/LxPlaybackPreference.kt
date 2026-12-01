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
import btm.m.auraplayer.sources.AccountPlayback
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import btm.m.auraplayer.ui.label
import btm.m.auraplayer.ui.tr
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.AppRecording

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
    val actual = routes[ref]
    val searchScope = rememberCoroutineScope()
    var matches by remember(ref) { mutableStateOf<List<CatalogMatch>?>(null) }
    var finding by remember(ref) { mutableStateOf(false) }
    var confirmed by remember(ref) { mutableStateOf(manager.confirmedAlternate(ref)) }
    val original = ref.platform.label()
    val summary = if (actual == null) original
    else listOfNotNull(original, actual.platform.label().takeIf { it != original }, actual.sourceName,
        tr("lx_actual_account", "账号权益").takeIf { actual.accountBacked }).joinToString(" · ")
    val accountAvailable = model.hasLxPlaybackAccount(ref.platform)
    SheetDropdown(
        MiuixIcons.Regular.AppRecording,
        tr("lx_playback_source", "播放来源"),
        summary,
        backdrop,
        DropdownEntry(buildList {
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
                            try { matches = model.app.publicCatalog.findOtherPlatforms(recording) }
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
            if (!options.strictQuality) {
                sources.filter { it.enabled && ref.platform in it.capabilities.qualities }.forEach { source ->
                    add(DropdownItem(source.metadata.name, onClick = { model.selectLxPlaybackSource(song, source.id) }))
                }
            }
        }), expressive = expressive,
    )
}
