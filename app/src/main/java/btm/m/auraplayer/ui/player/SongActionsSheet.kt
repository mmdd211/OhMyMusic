package btm.m.auraplayer.ui.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.catalog.CatalogKind
import btm.m.auraplayer.catalog.catalogEntry
import btm.m.auraplayer.data.*
import btm.m.auraplayer.library.LibraryTrack
import btm.m.auraplayer.ui.*
import com.kyant.backdrop.Backdrop
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Album2
import top.yukonga.miuix.kmp.icon.symbol.AddFolder
import top.yukonga.miuix.kmp.icon.symbol.Album2
import top.yukonga.miuix.kmp.icon.symbol.ContactsCircle
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Favorites
import top.yukonga.miuix.kmp.icon.symbol.FavoritesFill
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.Merge
import top.yukonga.miuix.kmp.icon.symbol.Playlist
import top.yukonga.miuix.kmp.icon.symbol.UploadCloud
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.preference.ArrowPreference
import java.util.UUID

internal data class SongActionRequest(val song: Song, val backdrop: Backdrop?, val remove: (() -> Unit)? = null)
internal val LocalSongActions = staticCompositionLocalOf<(SongActionRequest) -> Unit> { {} }
internal val LocalOpenTagEditor = staticCompositionLocalOf<(Song) -> Unit> { {} }

@Composable
internal fun SongActionsSheet(model: AuraViewModel, request: SongActionRequest, show: Boolean,
                              dismiss: () -> Unit, onDismissFinished: () -> Unit,
                              openPage: (String) -> Unit = {}) {
    val song = request.song
    val showCloudUpload = !song.cloud && model.showLocalCloudUpload
    val editTags = LocalOpenTagEditor.current
    val foreground = sheetForeground()
    val expressive = if (LocalAppUiStyle.current == AppUiStyle.MATERIAL) {
        LocalAuraExpressiveScheme.current?.toPlayerExpressiveColors()
    } else null
    var artists by remember(song.key) { mutableStateOf(song.creditedArtists()) }
    var personalPicker by remember(song.key) { mutableStateOf(false) }
    var playlistOpen by remember(song.key) { mutableStateOf(false) }
    var playlistMounted by remember(song.key) { mutableStateOf(false) }
    var audioInfoOpen by remember(song.key) { mutableStateOf(false) }
    var blockConfirmOpen by remember(song.key) { mutableStateOf(false) }
    LaunchedEffect(show) {
        if (!show) {
            audioInfoOpen = false
            blockConfirmOpen = false
        }
    }
    LaunchedEffect(song.key) { artists = model.resolveSongArtists(song) }
    val favorite = model.isFavorite(song)
    val personalFavorite = model.isPersonalFavorite(song)
    val officialFavorite = model.isOfficialFavorite(song)
    val isOneUi = expressive == null && LocalAppUiStyle.current == AppUiStyle.ONE
    @Composable fun action(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, summary: String? = null,
                            enabled: Boolean = true, position: SheetItemPosition = SheetItemPosition.SINGLE, onClick: () -> Unit) {
        if (expressive != null || isOneUi) {
            SheetActionRow(icon, title, summary, enabled, expressive = expressive, position = position, onClick = onClick)
        } else {
            ArrowPreference(title, summary = summary,
                titleColor = BasicComponentColors(foreground, foreground.copy(alpha = .35f)),
                summaryColor = BasicComponentColors(foreground.copy(alpha = .68f), foreground.copy(alpha = .3f)),
                startAction = { Image(icon, null, Modifier.padding(end = 14.dp).size(24.dp), colorFilter = ColorFilter.tint(foreground)) },
                insideMargin = PaddingValues(horizontal = 20.dp, vertical = 12.dp), enabled = enabled, onClick = onClick)
        }
    }
    @Composable fun divider() {
        when {
            isOneUi -> HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), thickness = 0.75.dp, color = androidx.compose.ui.graphics.Color(rememberActiveOneUiPalette().divider))
            expressive == null -> HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = foreground.copy(alpha = .14f))
            else -> Spacer(Modifier.height(10.dp))
        }
    }
    val sheetModifier = if (expressive != null) {
        val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Modifier.clip(sheetShape).background(expressive.surfaceContainerLow, sheetShape)
    } else {
        Modifier.neutralSheetMaterial(request.backdrop)
    }
    OverlayBottomSheet(show = show, onDismissRequest = dismiss, onDismissFinished = onDismissFinished,
        modifier = sheetModifier, backgroundColor = androidx.compose.ui.graphics.Color.Transparent,
        insideMargin = DpSize(0.dp, 0.dp), dragHandleColor = expressive?.dragHandleColor ?: foreground.copy(alpha = .45f), allowDismiss = !model.downloadBusy) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            if (expressive != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(expressive.surfaceContainerHigh)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(song.artwork, Modifier.size(56.dp), cornerRadius = 16.dp)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(song.title, color = expressive.onSurface, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "), color = expressive.secondaryInk,
                            fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { model.toggleFavorite(song) }, modifier = Modifier.size(44.dp)) {
                        Image(if (favorite) MiuixIcons.Symbol.FavoritesFill.toImageVector() else MiuixIcons.Symbol.Favorites.toImageVector(),
                            if (favorite) tr("unfavorite", "取消收藏") else tr("favorite", "收藏"), Modifier.size(24.dp),
                            colorFilter = ColorFilter.tint(if (favorite) expressive.primary else expressive.onSurface))
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(song.artwork, Modifier.size(58.dp), cornerRadius = ListArtworkCornerRadius)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(song.title, color = foreground, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "), color = foreground.copy(alpha = .68f),
                            fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { model.toggleFavorite(song) }, modifier = Modifier.size(48.dp)) {
                        Image(if (favorite) MiuixIcons.Symbol.FavoritesFill.toImageVector() else MiuixIcons.Symbol.Favorites.toImageVector(),
                            if (favorite) tr("unfavorite", "取消收藏") else tr("favorite", "收藏"), Modifier.size(26.dp), colorFilter = ColorFilter.tint(foreground))
                    }
                }
            }
            divider()
            val groupModifier = if (expressive != null) Modifier.fillMaxWidth().padding(horizontal = 16.dp) else Modifier.fillMaxWidth()
            Column(groupModifier, verticalArrangement = Arrangement.spacedBy(if (expressive != null) 2.dp else 0.dp)) {
                LxPlaybackPreference(model, song, request.backdrop, expressive)
                if (song.netease) SongDownloadPreference(model, song, show, request.backdrop, expressive = expressive, position = SheetItemPosition.TOP)
                action(MiuixIcons.Symbol.Layers.toImageVector(), tr("play_next", "下一首播放"),
                    position = if (song.netease) SheetItemPosition.MIDDLE else SheetItemPosition.TOP) { model.enqueueNext(song); dismiss() }
                action(MiuixIcons.Symbol.Playlist.toImageVector(), tr("add_to_queue", "添加到播放队列"), position = SheetItemPosition.MIDDLE) { model.enqueue(song); dismiss() }
                action(MiuixIcons.Symbol.AddFolder.toImageVector(),
                    if (personalFavorite) tr("library_remove_favorite", "取消独立收藏") else tr("library_add_favorite", "添加到独立收藏"),
                    position = SheetItemPosition.MIDDLE) { model.togglePersonalFavorite(song) }
                action(MiuixIcons.Symbol.AddFolder.toImageVector(), tr("library_add_playlist", "添加到独立歌单"),
                    position = SheetItemPosition.MIDDLE) { personalPicker = true }
                if (song.cloud && model.cloudEnabled) {
                    action(MiuixIcons.Symbol.AddFolder.toImageVector(),
                        if (officialFavorite) tr("library_remove_official", "取消官方收藏") else tr("library_add_official", "添加到官方收藏"),
                        summary = if (song.isQq) tr("library_official_unavailable", "该平台的官方歌曲收藏不可用") else null,
                        enabled = song.netease, position = SheetItemPosition.MIDDLE) { model.toggleOfficialFavorite(song) }
                }
                if (!song.cloud || model.cloudEnabled) action(MiuixIcons.Symbol.AddFolder.toImageVector(),
                    if (song.cloud) tr("library_add_official_playlist", "添加到官方账号歌单") else tr("library_add_local_playlist", "添加到本地歌单"),
                    summary = if (song.isQq) tr("library_official_playlist_unavailable", "该平台暂不支持写入官方歌单") else null,
                    enabled = !song.isQq, position = if (showCloudUpload || request.remove != null) SheetItemPosition.MIDDLE else SheetItemPosition.BOTTOM) {
                    playlistMounted = true
                    playlistOpen = true
                }
                if (showCloudUpload) {
                    action(
                        MiuixIcons.Symbol.UploadCloud.toImageVector(),
                        tr("netease_cloud_upload", "上传到音乐云盘"),
                        enabled = model.neteaseCloudUploadProgress == null,
                        position = if (request.remove != null) SheetItemPosition.MIDDLE else SheetItemPosition.BOTTOM,
                    ) {
                        model.uploadLocalSongsToNetease(listOf(song))
                        dismiss()
                    }
                }
                request.remove?.let { remove ->
                    action(MiuixIcons.Symbol.Delete.toImageVector(), tr("remove_from_playlist", "从歌单移除"), position = SheetItemPosition.BOTTOM) { remove(); dismiss() }
                }
            }
            divider()
            Column(groupModifier, verticalArrangement = Arrangement.spacedBy(if (expressive != null) 2.dp else 0.dp)) {
                val fromPublicCatalog = song.standaloneCatalog
                val albumEntry = song.catalogEntry(CatalogKind.ALBUM).takeIf { (fromPublicCatalog || song.isQq) && model.cloudEnabled }
                val artistEntry = song.catalogEntry(CatalogKind.ARTIST).takeIf { (fromPublicCatalog || song.isQq) && model.cloudEnabled }
                action(MiuixIcons.Symbol.Album2.toImageVector(), tr("album", "专辑"), song.album, albumEntry != null || song.albumId > 0 || !song.cloud,
                    position = SheetItemPosition.TOP) {
                    dismiss()
                    if (albumEntry != null) openPage(albumEntry.route()) else model.openSongAlbum(song)
                }
                val artistPosition = SheetItemPosition.MIDDLE
                if (artistEntry != null) {
                    action(MiuixIcons.Symbol.ContactsCircle.toImageVector(), tr("artist", "艺术家"), artistEntry.title, position = artistPosition) {
                        dismiss()
                        openPage(artistEntry.route())
                    }
                } else if (artists.size > 1) SheetDropdown(MiuixIcons.Symbol.ContactsCircle.toImageVector(), tr("artist", "艺术家"), song.artist, request.backdrop,
                    DropdownEntry(artists.map { artist -> DropdownItem(artist.name, enabled = !song.cloud || artist.id > 0,
                        icon = { Artwork(artist.artwork, it.size(30.dp), circular = true) },
                        onClick = { model.openSongArtist(song, artist); dismiss() }) }), expressive = expressive, position = artistPosition)
                else action(MiuixIcons.Symbol.ContactsCircle.toImageVector(), tr("artist", "艺术家"), song.artist, song.artistId > 0 || !song.cloud,
                    position = artistPosition) { model.openSongArtist(song); dismiss() }
                if (song.cloud) {
                    action(
                        MiuixIcons.Symbol.Merge.toImageVector(),
                        tr("production_team", "制作团队"),
                        position = SheetItemPosition.BOTTOM,
                    ) {
                        model.rememberSongForCredits(song)
                        dismiss()
                        openPage(songCreditsRoute(song))
                    }
                } else {
                    action(MiuixIcons.Symbol.File.toImageVector(), tr("tag_editor", "标签编辑器"), position = SheetItemPosition.MIDDLE) { dismiss(); editTags(song) }
                    action(MiuixIcons.Symbol.Info.toImageVector(), tr("audio_info", "音频信息"), position = SheetItemPosition.BOTTOM) { audioInfoOpen = true }
                }
            }
            if (!song.cloud) {
                divider()
                Column(groupModifier) {
                    SheetActionRow(
                        icon = MiuixIcons.Symbol.Hide.toImageVector(),
                        title = tr("block_song", "屏蔽该歌曲"),
                        expressive = expressive,
                        position = SheetItemPosition.SINGLE,
                        destructive = true,
                        onClick = { blockConfirmOpen = true },
                    )
                }
            }
        }
    }
    if (personalPicker) PersonalPlaylistPicker(model, listOfNotNull(LibraryTrack.from(song)), true) { personalPicker = false }
    if (playlistMounted) SongPlaylistPicker(model, song, playlistOpen, request.backdrop,
        dismiss = { playlistOpen = false }, onDismissFinished = { playlistMounted = false })
    if (!song.cloud) {
        AudioInfoDialog(
            song = song,
            show = audioInfoOpen,
            playingFormat = model.audioFormat.takeIf { model.current?.key == song.key },
            onDismissRequest = { audioInfoOpen = false },
        )
        WindowDialog(
            show = blockConfirmOpen,
            title = tr("block_song_confirm_title", "屏蔽该歌曲？"),
            summary = tr(
                "block_song_confirm_summary",
                "屏蔽后，「%s」将不会在本地音乐库中显示，你可以在“设置 - 音频 - 扫描 - 已屏蔽的歌曲”中随时取消屏蔽。",
            ).format(song.title.ifBlank { tr("unknown_title", "未命名歌曲") }),
            titleTextAlign = TextAlign.Start,
            summaryTextAlign = TextAlign.Start,
            onDismissRequest = { blockConfirmOpen = false },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassDialogButton(
                    onClick = { blockConfirmOpen = false },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(tr("cancel", "取消"))
                }
                GlassDialogButton(
                    onClick = {
                        blockConfirmOpen = false
                        model.blockSong(song)
                        dismiss()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text(tr("block_song_confirm_action", "屏蔽"))
                }
            }
        }
    }
}

@Composable
private fun SongPlaylistPicker(model: AuraViewModel, song: Song, show: Boolean, backdrop: Backdrop?,
                               dismiss: () -> Unit, onDismissFinished: () -> Unit) {
    val foreground = sheetForeground()
    val revision = model.history.revision
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var createOpen by remember { mutableStateOf(false) }
    val cloud = model.cloudPlaylists.filter { it.creatorId == model.account?.userId && it.specialType != 5 }
    OverlayBottomSheet(show, title = tr("add_to_playlist", "收藏到歌单"), onDismissRequest = { if (!busy) dismiss() },
        onDismissFinished = onDismissFinished, modifier = Modifier.neutralSheetMaterial(backdrop),
        backgroundColor = androidx.compose.ui.graphics.Color.Transparent, insideMargin = DpSize(0.dp, 0.dp), allowDismiss = !busy,
        dragHandleColor = foreground.copy(alpha = .45f)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            if (song.cloud) {
                if (model.account == null) Text(tr("login_required", "请先登录网易云音乐"), Modifier.padding(20.dp), color = foreground)
                cloud.forEach { playlist ->
                    BasicComponent(title = playlist.name, summary = tr("cloud_playlist", "云端歌单"), enabled = !busy,
                        startAction = { Artwork(playlist.artwork, Modifier.padding(end = 12.dp).size(44.dp), cornerRadius = ListArtworkCornerRadius) },
                        onClick = { busy = true; failed = false; model.addSongToCloudPlaylist(playlist, song) { success ->
                            busy = false; failed = !success; if (success) dismiss()
                        } })
                }
                if (model.cloudPlaylistsHasMore || model.cloudPlaylistsLoading || model.cloudPlaylistsFailed)
                    CloudPagingFooter(model.cloudPlaylistsLoading, model.cloudPlaylistsFailed, model::loadMoreCloudPlaylists)
                if (model.account != null && cloud.isEmpty() && !model.cloudPlaylistsLoading)
                    Text(tr("no_playlists", "暂无可用歌单"), Modifier.padding(20.dp), color = foreground.copy(alpha = .68f))
            } else {
                model.history.playlists().forEach { playlist ->
                    BasicComponent(title = playlist.name, summary = tr("local_playlist", "本地歌单"), onClick = {
                        model.history.savePlaylists(model.history.playlists().map {
                            if (it.id == playlist.id) it.copy(songKeys = (it.songKeys + song.key).distinct()) else it
                        }); dismiss()
                    })
                }
                BasicComponent(title = tr("new_playlist", "新建歌单"), onClick = { createOpen = true })
            }
            if (busy) Text(tr("saving", "正在保存…"), Modifier.padding(20.dp), color = foreground)
            if (failed) Text(tr("playlist_add_failed", "添加失败，请点击歌单重试"), Modifier.padding(20.dp), color = foreground)
        }
    }
    WindowDialog(createOpen, title = tr("new_playlist", "新建歌单"), titleTextAlign = androidx.compose.ui.text.style.TextAlign.Start,
        onDismissRequest = { createOpen = false }) {
        AuraTextField(name, { name = it }, singleLine = true, label = tr("playlist_name", "歌单名称"), modifier = Modifier.fillMaxWidth())
        GlassDialogButton({ model.history.savePlaylists(model.history.playlists() + LocalPlaylist(UUID.randomUUID().toString(), name.trim(), listOf(song.key)))
            createOpen = false; dismiss()
        }, Modifier.fillMaxWidth().padding(top = 12.dp), enabled = name.isNotBlank()) { Text(tr("create", "创建")) }
    }
}
