package btm.m.auraplayer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.library.LibraryBackup
import btm.m.auraplayer.library.LibraryBookmark
import btm.m.auraplayer.library.LibraryImportPreview
import btm.m.auraplayer.library.LibraryTrack
import btm.m.auraplayer.library.PersonalLibrarySnapshot
import btm.m.auraplayer.library.PersonalPlaylist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text

internal const val PERSONAL_LIBRARY_ROUTE = "personal_library"
internal const val PERSONAL_COLLECTION_ROUTE = "personal_collection"
private const val FAVORITES = "favorites"
private const val RECENT = "recent"
private const val BOOKMARKS = "bookmarks"

@Composable
internal fun rememberPersonalSnapshot(model: AuraViewModel): Pair<PersonalLibrarySnapshot?, Boolean> {
    val revision by model.personalLibrary.revision.collectAsState()
    var retry by remember { mutableStateOf(0) }
    val result by produceState<Pair<PersonalLibrarySnapshot?, Boolean>>(null to false, revision, retry) {
        try {
            value = model.personalLibrary.snapshot() to false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (retry < 1) retry++
            else value = value.first to true
        }
    }
    return result
}

@Composable
internal fun rememberPlayableLibraryTracks(model: AuraViewModel, tracks: List<LibraryTrack>): List<Pair<String, Song>> {
    val localSongs = model.songs
    val hasLocalTracks = tracks.any { it.ref.platform == MusicPlatform.LOCAL }
    val lookup = remember(localSongs, hasLocalTracks) {
        if (hasLocalTracks) localSongs.associateBy { it.uri.substringBefore('?').substringBefore('#') } else emptyMap()
    }
    val cloudEnabled = model.cloudEnabled
    return remember(tracks, lookup, cloudEnabled) {
        tracks.mapNotNull { track ->
            if (!cloudEnabled && track.ref.platform != MusicPlatform.LOCAL) return@mapNotNull null
            val song = if (track.ref.platform == MusicPlatform.LOCAL) lookup[track.ref.id]?.takeIf(track::sameLocalMedia)
                else track.song()
            song?.let { track.key to model.standaloneSong(it) }
        }
    }
}

@Composable
internal fun PersonalLibraryPage(model: AuraViewModel, padding: PaddingValues, open: (String) -> Unit) {
    val (snapshot, loadFailed) = rememberPersonalSnapshot(model)
    val library = model.personalLibrary
    val backup = remember { LibraryBackup(model.app) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var automatic by remember { mutableStateOf(backup.automatic) }
    var hasLocal by remember { mutableStateOf(backup.hasLocalBackup) }
    var preview by remember { mutableStateOf<LibraryImportPreview?>(null) }

    fun perform(block: suspend () -> String) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try { status = block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = tr("library_action_failed", "操作失败，请检查文件或重试") }
            finally { busy = false }
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) perform {
            backup.write(uri, library.snapshot())
            tr("library_export_done", "已导出曲库备份")
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) perform { preview = backup.read(uri); "" }
    }

    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Group(tr("personal_library", "独立音乐库")) {
                Preference(tr("personal_favorites", "我喜欢的音乐"), snapshot?.favorites?.size?.let(::trackCount)) {
                    open("$PERSONAL_COLLECTION_ROUTE:$FAVORITES")
                }
                Preference(tr("recently_played", "最近播放"), snapshot?.history?.size?.let(::trackCount)) {
                    open("$PERSONAL_COLLECTION_ROUTE:$RECENT")
                }
                Preference(tr("library_bookmarks", "收藏的歌手、专辑与歌单"), snapshot?.bookmarks?.size?.toString()) {
                    open("$PERSONAL_COLLECTION_ROUTE:$BOOKMARKS")
                }
            }
        }
        item {
            Group(tr("personal_playlists", "自建歌单")) {
                Preference(tr("new_playlist", "新建歌单"), enabled = !busy) { name = ""; creating = true }
            }
        }
        items(snapshot?.playlists.orEmpty(), key = PersonalPlaylist::id) { list ->
            Preference(list.name, trackCount(list.tracks.size)) { open("$PERSONAL_COLLECTION_ROUTE:${list.id}") }
        }
        item {
            Group(tr("library_backup", "曲库备份")) {
                SwitchPreference(tr("library_auto_backup", "每日自动本地备份"),
                    summary = tr("library_auto_backup_summary", "在应用私有目录保留最近一份备份"),
                    checked = automatic, enabled = !busy,
                ) { next -> perform {
                    backup.setAutomatic(next)
                    automatic = next
                    ""
                } }
                Preference(tr("library_local_backup", "立即备份到本机"), enabled = !busy) {
                    perform {
                        backup.writeLocal(library.snapshot())
                        hasLocal = true
                        tr("library_backup_done", "已保存本机备份")
                    }
                }
                Preference(tr("library_local_restore", "恢复本机备份"), enabled = hasLocal && !busy) {
                    perform { preview = LibraryImportPreview(backup.readLocal()); "" }
                }
                Preference(tr("library_export", "导出备份文件"), enabled = !busy) { export.launch("OhMyMusic-library.json") }
                Preference(tr("library_import", "从文件导入"), enabled = !busy) { import.launch(arrayOf("*/*")) }
            }
        }
        if (loadFailed || busy || status.isNotBlank()) item {
            Text(when {
                busy -> tr("loading", "加载中…")
                status.isNotBlank() -> status
                else -> tr("library_load_failed", "读取曲库失败")
            }, Modifier.padding(horizontal = 16.dp))
        }
    }
    LibraryNameDialog(creating, tr("new_playlist", "新建歌单"), name, { name = it }, { creating = false }) {
        creating = false
        perform {
            val id = library.createPlaylist(name)
            open("$PERSONAL_COLLECTION_ROUTE:$id")
            ""
        }
    }
    val pending = preview
    LibraryConfirmDialog(
        pending != null, tr("library_import_preview", "预览备份"),
        pending?.let {
            val data = it.snapshot
            val counts = tr("library_import_summary", "%d 首收藏、%d 个歌单、%d 条播放记录、%d 个目录收藏").format(
                data.favorites.size, data.playlists.size, data.history.size, data.bookmarks.size,
            )
            if (it.skipped == 0 && it.metadataOnly == 0) counts else counts + "\n" +
                tr("library_import_lx_omitted", "跳过 %d 个无效项目，%d 首仅保留曲目资料").format(it.skipped, it.metadataOnly)
        },
        { preview = null },
    ) {
        preview = null
        if (pending != null) perform {
            library.merge(pending.snapshot)
            tr("library_import_done", "已合并到独立曲库")
        }
    }
}

@Composable
internal fun PersonalCollectionPage(
    model: AuraViewModel,
    section: String,
    padding: PaddingValues,
    onBack: () -> Unit,
    open: (String) -> Unit,
) {
    val (snapshot, loadFailed) = rememberPersonalSnapshot(model)
    val playlist = snapshot?.playlists?.firstOrNull { it.id == section }
    val library = model.personalLibrary
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var editing by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var row by remember { mutableStateOf<LibraryTrack?>(null) }
    var destinationOpen by remember { mutableStateOf(false) }
    var bookmarkToRemove by remember { mutableStateOf<LibraryBookmark?>(null) }

    val tracks = when (section) {
        FAVORITES -> snapshot?.favorites.orEmpty()
        RECENT -> snapshot?.history.orEmpty().map { it.track }
        else -> playlist?.tracks.orEmpty()
    }
    val shown = remember(tracks, query) {
        if (query.isBlank()) tracks else tracks.filter {
            it.title.contains(query, true) || it.artist.contains(query, true) || it.album.contains(query, true)
        }
    }
    val playable = rememberPlayableLibraryTracks(model, shown)
    val byKey = remember(playable) { playable.toMap() }

    fun apply(block: suspend () -> Unit) {
        if (working) return
        status = ""
        working = true
        scope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = tr("library_action_failed", "操作失败，请检查文件或重试") }
            finally { working = false }
        }
    }

    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (playlist != null) item {
            Group(playlist.name) {
                Preference(tr("library_rename", "重命名歌单"), enabled = !working) { name = playlist.name; editing = "rename" }
                Preference(tr("library_move_up", "上移歌单"), enabled = !working) { apply { library.movePlaylist(playlist.id, -1) } }
                Preference(tr("library_move_down", "下移歌单"), enabled = !working) { apply { library.movePlaylist(playlist.id, 1) } }
                Preference(tr("library_delete_list", "删除歌单"), enabled = !working) { editing = "delete" }
            }
        }
        if (section == BOOKMARKS) {
            val bookmarks = snapshot?.bookmarks.orEmpty()
            items(bookmarks, key = LibraryBookmark::key) { mark ->
                Preference(mark.name, mark.label()) { bookmarkToRemove = mark }
            }
            if (snapshot != null && bookmarks.isEmpty()) item { LibraryEmpty(tr("library_bookmarks_empty", "暂无目录收藏")) }
        } else {
            if (snapshot != null) item {
                AuraTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    singleLine = true, label = tr("library_track_search", "在曲目中搜索"))
            }
            if (playlist != null && tracks.isNotEmpty()) item {
                Group(tr("library_track_actions", "曲目操作")) {
                    Preference(if (selecting) tr("library_done_select", "退出选择") else tr("library_select", "批量选择")) {
                        selecting = !selecting; selected = emptySet()
                    }
                    if (selecting) {
                        Preference(tr("library_select_visible", "选择搜索结果"), trackCount(shown.size)) { selected = shown.mapTo(hashSetOf()) { it.key } }
                        Preference(tr("library_move_tracks", "移动选中曲目"), trackCount(selected.size),
                            enabled = selected.isNotEmpty() && snapshot.playlists.size > 1 && !working) { destinationOpen = true }
                        Preference(tr("library_remove_tracks", "移除选中曲目"), trackCount(selected.size),
                            enabled = selected.isNotEmpty() && !working) { editing = "remove" }
                    }
                }
            }
            items(shown, key = LibraryTrack::key) { track ->
                val song = byKey[track.key]
                val click = {
                    if (selecting) selected = if (track.key in selected) selected - track.key else selected + track.key
                    else if (song != null) {
                        model.play(playable.map { it.second }, playable.indexOfFirst { it.first == track.key })
                    } else row = track
                }
                if (song == null) {
                    Preference(track.title, listOf(track.artist, platformName(track.ref.platform)).filter(String::isNotBlank).joinToString(" · "),
                        onClick = click)
                } else {
                    SongRow(song, model, click, onLongAction = playlist?.let { { row = track } },
                        selectionMode = selecting, selected = track.key in selected, onLongPress = playlist?.let { { row = track } })
                }
            }
            if (snapshot != null && shown.isEmpty()) item {
                LibraryEmpty(if (query.isEmpty()) tr("library_tracks_empty", "暂无曲目") else tr("library_tracks_no_search", "没有匹配的曲目"))
            }
        }
        if (loadFailed || snapshot == null || status.isNotBlank()) item {
            LibraryEmpty(when {
                status.isNotBlank() -> status
                loadFailed -> tr("library_load_failed", "读取曲库失败")
                else -> tr("loading", "加载中…")
            })
        }
    }
    LibraryNameDialog(editing == "rename", tr("library_rename", "重命名歌单"), name, { name = it }, { editing = "" }) {
        editing = ""
        if (playlist != null) apply { library.renamePlaylist(playlist.id, name) }
    }
    LibraryConfirmDialog(editing == "delete", tr("library_delete_list", "删除歌单"), playlist?.name, { editing = "" }) {
        editing = ""
        if (playlist != null) apply { library.removePlaylist(playlist.id); onBack() }
    }
    LibraryConfirmDialog(editing == "remove", tr("library_remove_tracks", "移除选中曲目"), trackCount(selected.size), { editing = "" }) {
        editing = ""
        if (playlist != null) apply { library.removeTracks(playlist.id, selected); selected = emptySet(); selecting = false }
    }
    val track = row
    WindowDialog(track != null, title = track?.title, onDismissRequest = { row = null }) {
        if (track != null && playlist != null) {
            Preference(tr("library_move_up", "上移"), enabled = !working) { apply { library.moveTrack(playlist.id, track.key, -1); row = null } }
            Preference(tr("library_move_down", "下移"), enabled = !working) { apply { library.moveTrack(playlist.id, track.key, 1); row = null } }
            Preference(tr("remove_from_playlist", "从歌单移除"), enabled = !working) {
                selected = setOf(track.key)
                row = null
                editing = "remove"
            }
        } else if (track != null) {
            LibraryEmpty(tr("library_track_unavailable", "当前无法播放，曲目资料仍保留在曲库中"))
        }
    }
    WindowDialog(destinationOpen, title = tr("library_move_tracks", "移动选中曲目"), onDismissRequest = { destinationOpen = false }) {
        androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) {
            snapshot?.playlists.orEmpty().filter { it.id != playlist?.id }.forEach { target ->
                Preference(target.name, enabled = !working) {
                    destinationOpen = false
                    if (playlist != null) apply {
                        library.moveTracks(playlist.id, target.id, tracks.filter { it.key in selected })
                        selected = emptySet(); selecting = false
                    }
                }
            }
        }
    }
    val bookmark = bookmarkToRemove
    WindowDialog(bookmark != null, title = bookmark?.name, onDismissRequest = { bookmarkToRemove = null }) {
        if (bookmark != null) {
            val entry = bookmark.catalogEntry()
            if (entry != null && model.cloudEnabled) Preference(tr("library_open_bookmark", "浏览目录")) {
                bookmarkToRemove = null
                open(entry.route())
            }
            Preference(tr("library_delete_bookmark", "取消独立目录收藏"), enabled = !working) {
                bookmarkToRemove = null
                apply { library.removeBookmark(bookmark.key) }
            }
        }
    }
}

@Composable
internal fun PersonalPlaylistPicker(model: AuraViewModel, tracks: List<LibraryTrack>, show: Boolean, close: () -> Unit) {
    val (snapshot, failed) = rememberPersonalSnapshot(model)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var create by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }

    fun save(block: suspend () -> Unit) {
        if (busy || tracks.isEmpty()) return
        busy = true
        error = false
        scope.launch {
            try { block(); close() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }

    WindowDialog(show && !create, title = tr("library_add_playlist", "添加到独立歌单"), onDismissRequest = { if (!busy) close() }) {
        androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) {
            Preference(tr("new_playlist", "新建歌单"), enabled = !busy && tracks.isNotEmpty()) { name = ""; create = true }
            snapshot?.playlists.orEmpty().forEach { list ->
                Preference(list.name, trackCount(list.tracks.size), enabled = !busy && tracks.isNotEmpty()) {
                    save { model.personalLibrary.addTracks(list.id, tracks) }
                }
            }
            if (error || failed || tracks.isEmpty()) LibraryEmpty(tr("library_playlist_error", "无法添加曲目，请重试"))
        }
    }
    LibraryNameDialog(show && create, tr("new_playlist", "新建歌单"), name, { name = it }, { create = false }) {
        create = false
        save { model.personalLibrary.createPlaylist(name, tracks) }
    }
}

@Composable
internal fun LibraryNameDialog(
    show: Boolean,
    title: String,
    name: String,
    change: (String) -> Unit,
    close: () -> Unit,
    confirm: () -> Unit,
) {
    WindowDialog(show, title = title, titleTextAlign = TextAlign.Start, onDismissRequest = close) {
        AuraTextField(name, { change(it.take(100)) }, Modifier.fillMaxWidth(), singleLine = true, label = tr("playlist_name", "歌单名称"))
        LibraryDialogButtons(close, confirm, enabled = name.isNotBlank())
    }
}

@Composable
internal fun LibraryConfirmDialog(show: Boolean, title: String, summary: String?, close: () -> Unit, confirm: () -> Unit) {
    WindowDialog(show, title = title, summary = summary, titleTextAlign = TextAlign.Start, summaryTextAlign = TextAlign.Start, onDismissRequest = close) {
        LibraryDialogButtons(close, confirm)
    }
}

@Composable
private fun LibraryDialogButtons(close: () -> Unit, confirm: () -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassDialogButton(close, Modifier.weight(1f)) { Text(tr("cancel", "取消")) }
        GlassDialogButton(confirm, Modifier.weight(1f), enabled, ButtonDefaults.buttonColorsPrimary()) { Text(tr("confirm", "确定")) }
    }
}

@Composable
private fun LibraryEmpty(text: String) {
    Text(text, Modifier.padding(horizontal = 18.dp, vertical = 12.dp))
}

internal fun trackCount(size: Int): String = tr("library_track_count", "%d 首歌曲").format(size)

internal fun platformName(platform: MusicPlatform): String = when (platform) {
    MusicPlatform.NETEASE -> tr("netease", "网易云音乐")
    MusicPlatform.QQ -> tr("qq_music", "QQ音乐")
    MusicPlatform.KUGOU -> tr("kugou", "酷狗音乐")
    MusicPlatform.KUWO -> tr("kuwo", "酷我音乐")
    MusicPlatform.MIGU -> tr("migu", "咪咕音乐")
    MusicPlatform.LOCAL -> tr("local", "本地")
}

private fun LibraryBookmark.label() = when (type) {
    "artist" -> tr("artist", "艺术家")
    "album" -> tr("album", "专辑")
    else -> tr("playlist", "歌单")
} + (MusicPlatform.fromLxId(platform)?.let { " · " + platformName(it) }).orEmpty()
