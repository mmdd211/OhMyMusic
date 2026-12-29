# 架构与接口

## 已核对的上游实现

| 职责 | 入口 | 数据与调用 |
| --- | --- | --- |
| 应用初始化和会话 | AuraApplication、SecureSession、QqSession | 官方 Cookie 及按账号隔离的会话、元数据和音频缓存 |
| 元数据及账号 API | NeteaseApi、QqMusicApi、OfficialNeteaseClient、OfficialQqClient | 搜索、歌单、专辑、歌手、账号等请求，及原平台取链 |
| 曲目和播放队列 | Song、AuraViewModel、PlaybackService | 本地 content URI、网易云数字 ID、QQ MID。队列保留稳定的 `aura://netease`、`aura://qqmusic` URI |
| 音频渲染与流 | Media3、PlaybackStreams、PlaybackAudioCache | 在 DataSource 取链，原平台缓存按账号及音质区分，网易云试播单独处理 |
| 现行本机资料 | LibraryHistory、HomeLibrary | `aura.library` SharedPreferences 保存本机收藏、最近播放、计数及歌单歌曲键 |
| 页面 | AuraRoot、SettingsPages、LibraryPages、PlayerHost | Compose、MIUIX、Backdrop，播放器及账号登录复用 |

上游官方歌单、独立库与实际播放来源是不同对象。QQ 歌曲收藏当前走本机存储，已有 QQ 专辑收藏写入路径。网易云已有部分账号写入。各项同步能力需验证服务器回读。

## 已确认的增量边界

以下为设计，实施状态见 [PROGRESS.md](PROGRESS.md)。

- **目录**提供公开搜索、详情、榜单和分页。一个曲目保有平台、原生 ID、标题、歌手、专辑、版本和时长，ISRC 可选。公开调用与官方账号调用的凭证和缓存作用域分开。
- **官方账号**负责真实登录、退出、权益和授权的数据读写。向播放协调器返回可播性、音质和候选结果，账号凭证由官方客户端持有。
- **独立曲库**使用私有 SQLite，包含曲目、歌单、有序成员、我喜欢、收藏、历史和同曲关联。原始平台 ID 保持稳定，文件有效性和播放链接是独立状态。
- **音源运行**使用权限受限的隔离 Service，只接受 LX 脚本和允许传输的曲目信息。宿主按音源授权代理 HTTP，输入、输出和资源有上限。
- **工坊与洛雪音源**保持两套独立体系。上游工坊负责插件仓库、固定协议和结构化音源；洛雪兼容由 `LxSourceStore`、QuickJS 隔离 Service 和 `SourceRoutingDataSource` 实现，两者不互相替代。
- **匹配与取链**从原曲关联一个候选录音，再决定真实线路和音质。播放器只替换流或当前条目的内部解析定位，保留原曲库身份和队列。
- **界面**沿用现有路由、面板及播放器，四种模式共享曲库、播放会话、音源和策略。关闭云端功能时本机和备份路径独立可用。

## 第一阶段代码

- 应用包名为 **btm.m.ohmymusic**。Kotlin namespace 保持原值。小组件动作和通知入口绑定实际 applicationId，FileProvider 和 Shizuku authority 使用 manifest 的 applicationId。
- 目录入口为 PublicCatalog。聚合浏览使用匿名网易云及 QQ 客户端和独立元数据缓存。QQ 桌面歌曲搜索返回空列表时改读 QQ 网页曲库，沿用分页参数。MusicPlatform、TrackRef 和 Recording 分别表示平台、曲目标识与匹配数据。匹配比较歌名、歌手、专辑、时长、版本及可用 ISRC。
- LxSourceStore 用 AtomicFile 提交脚本及元数据索引。LxSandboxClient 通过 Binder Messenger 和只读 SharedMemory 将脚本传给 LxSandboxService。Service 在独立 UID 运行。按音源、内容摘要和权限复用 QuickJS，每个实例串行执行，最多绑定两个实例，空闲 60 秒后关闭。绑定实例名使用无连字符的随机 UUID，符合 Android 的实例名字符约束。
- SourceNetwork 负责 LX 请求和外部音频 URL，验证 URL、每次重定向、DNS 与实际路由地址。脚本请求支持 JSON、表单和带二进制分段的 multipart，主机端限制请求体和字段数量；应用侧保留 Cookie 无关的 HTTP 客户端，官方授权 URL 及凭证留在原官方 API。
- SourceRoutingDataSource 包装原 Media3 DataSource。确认独立授权的音源以用户所选音质为上限，取链时可直接向音源请求。其他脚本使用原平台已确认的完整流音质约束。已识别为试听的原平台流可在独立线路失败后继续沿用。也可用其他平台自己的官方接口尝试同曲。播放器服务用新的内部媒体 URI 重新开流，再按时间恢复位置。同一 DataSource 的续读固定使用已打开的流。界面按当前媒体 URI 匹配实际线路和故障原因，歌词、曲目原始 ID、收藏和队列仍按原曲维护。
- 自动换源同时查询已接入的其他目录，每个平台只自动尝试一条无歧义的高可信录音，或用户确认的候选。匹配后可用候选平台的官方线路或 LX 脚本。脚本拿到的是候选平台自己的曲目 ID 及元数据，播放源同时保留实际平台和脚本名称。
- PlaybackService 在 Media3 报告终止性错误后先尝试剩余的同曲线路，再沿当前队列和随机播放顺序跳过失败曲目。PlaybackFailureSkips 在当前队列按位置记录连续失败的条目，在正常自动切歌或暂停后清除记录。单曲循环遇到失败时沿顺序向后找一首，列表循环则最多尝试一轮。播放服务负责短提示和后台推进。

## 第二阶段代码

- PersonalLibrary 管理 app 私有 SQLite v1。独立曲目用 LX 平台代号与平台原生 ID 组成主键；favorites、history 和 members 引用 tracks，members 另外保留顺序。bookmarks 表存储非曲目目录项，migrations 表记录逐项迁移。
- 旧的本机歌单与历史仍由 LibraryHistory 提供给既有页面。迁移在本地扫描到可确认的原 Song 后进行，迁移标记随目标写入提交。保留原偏好数据和未匹配曲目键，重复扫描可补充尚未识别的旧成员。
- 歌曲菜单和播放器连接统一独立收藏；官方收藏来自活跃账号。网易云写入后重新读取喜欢列表，独立写入成功而官方回读失败时显示分项结果。QQ 尚无可复用的官方歌曲收藏或歌单写入。
- 播放服务在 Media3 报告曲目开始播放时记录独立历史，同一曲目的音源切换不重复计数。个人曲库中的在线项目使用匿名目录的播放策略。
- LibraryBackupCodec 的版本 1 备份含收藏、歌单、历史和目录书签。合并按平台和 ID 去重，保密字段及 URL 查询不入备份。LibraryBackup 复用 WorkManager，每日可写一份私有原子备份，并与前台手工备份互斥。
- 公共媒体的新文件写入 `Music/OhMyMusic`、`Pictures/OhMyMusic` 和 `Movies/OhMyMusic`。下载记录用原 MediaStore URI 播放，旧记录缺少目录字段时按原目录读取。歌词分享从新旧字体目录查找字体，新导入的字体保存到 `Download/OhMyMusic/Fonts`。

## 第三阶段代码

- CatalogDirectory 将已有匿名客户端的搜索、推荐、排行、歌手及专辑返回统一为 CatalogEntry、CatalogSearchPage 和 CatalogDetail。QQ 歌手及专辑由歌曲搜索返回的 MID 关联，保留平台原始字段。
- QQ 官方和自定义 API 的歌手专辑列表共用 `QqMusicApi.parseAlbums`，从 `albumMid`、`albumMID` 等字段提取首个有效平台标识，用于专辑入口和缺省封面。
- 聚合首页复用 AppPage、Toolbar Backdrop 和上游分区标题、封面组件。首页和发现列表共用按平台加载和重试的发现结果。精选歌单按平台选取，剩余歌单交错展示，榜单和新发行沿用公开目录详情路由。
- 最近播放预览按独立曲库修订读取最新十八首，和完整历史共用排序与曲目解析。每列最多三首，横滑浏览其余列。点可播放条目用现有队列入口，标题打开完整历史。
- 应用内更新从 OhMyMusic 的 GitHub Releases 列表读取已发布版本，包含预发布。用标签的三段数字判断新旧，以对应版本的 `OhMyMusic-<版本>-arm64.apk` 为安装附件，更新说明读取 Release 正文。发布新版本时递增应用的 `versionName` 和 `versionCode`。
- 启动提醒和「软件更新」共用读取结果。安装前核对附件大小、GitHub 提供的摘要、包名、版本和当前安装的签名，再交给系统安装器。关闭云端功能时暂停检查并取消进行中的更新下载。
- 匿名搜索沿用 MIUIX、SongRow 和导航动画。每平台独立分页及记录失败状态，换词、分类或平台时取消上一组请求。
- AuraSettings 将启动模式与最近选中的模式分别存储。关闭云端时首页回落本地，并阻断匿名目录请求。聚合曲目携带播放上下文标记，原平台歌曲键及账号缓存范围沿用旧结构。

## 第四阶段代码

- LibraryImportCodec 识别原生 JSON v1 和原始或 GZIP 压缩的 LX 备份。已接入 playList_v2、playListPart_v2、allData_v2、playList、playListPart、allData 和旧版 defautlList。读取洛雪备份时只映射歌单与曲目资料。love 转入独立我喜欢，其他列表成为独立歌单。导入前预览跳过及仅留作资料的条目。
- 官方歌单复制由 collectOfficialPlaylist 汇总。QQ 官方读接口增加 song_begin 分页，网易云使用原目录偏移。按返回顺序收集，校验去重、计数、重复页及账号切换。只有确认后才写 SQLite。
- 网易云官方点赞、专辑收藏、歌单曲目增加、移除和排序使用官方读接口确认结果，并刷新列表及账号状态。QQ 已有专辑写入口校验内层响应码，记录按账号分开。当前 QQ 入口缺少独立的服务端状态回读。
- 网易云歌单管理沿用 `NeteaseApi` 和 `OfficialNeteaseClient`。创建、重命名和删除固定使用发起操作时的账号会话。改名和删除先从服务端核对普通自建歌单的归属。确认后刷新账号分区缓存、云端列表与打开的歌单页面。
- 播放地址打开后的读取和解码错误由 Media3 服务检查。恢复会携带本轮已试的线路，排除后按原时间位置继续尝试。过期请求按当前 MediaItem、位置索引和错误实例核对。临时换源标记排除在持久化队列之外。
- 原平台或替代平台提供的音质信息跟随当前路由。自定义线路显示请求音质，当前音轨的编解码、比特率、采样率及声道数来自 Media3 音频格式。诊断对脚本 HTTP、重定向、返回地址和媒体连接分别取证。可用 ISRC 会传入同曲比较，用户确认的候选按原平台 ID 保存，可单独撤销。
- PlaybackCatalog 将已接入的匿名目录与独立音乐库中保存的录音用于同曲匹配。已保存候选可来自应用支持的各在线平台，并使用已有的录音版本、专辑和时长校验。LX `musicUrl` 使用候选平台自己的曲目标识。酷狗也传入歌曲哈希及已知音质哈希，咪咕同时兼容版权 ID 和旧格式的歌曲 ID。
- 同曲查找可以使用酷我、酷狗和咪咕的游客搜索。三者只提供 LX 候选资料。酷我保留音乐 ID 及已知档位，酷狗保留 Audioid 和已知各档哈希，咪咕分开保存版权 ID 和歌曲 ID，并在搜索缺少时长时复核详情的内容 ID 与版权 ID。原平台失败后按候选可信度逐条尝试当前脚本支持的线路，目录请求与取链分别诊断。目录服务端拒绝访问记为 `CATALOG_UNAVAILABLE`。
- 脚本按优先级逐一尝试。每个脚本先尝试其支持的原平台，再尝试该脚本支持的其他已匹配平台。手动选定脚本也可在该脚本内继续换平台。用户确认的录音优先，其他自动候选须是无歧义的高可信录音。脚本单次取链等待限为 20 秒，同一点播中的自定义取链和候选查找共享 40 秒和有限尝试次数。
- LX 脚本的 HTTP 请求默认 13 秒，脚本指定的超时受 20 秒上限和剩余取链预算约束。QuickJS 原生执行上限在计算时包含等待宿主回调的时间。初始化及清理每次原生执行保留 10 秒，`musicUrl` 原生执行与取链使用同一 20 秒上限，换曲和超时仍会中断执行。HTTP 回调携带最终响应地址和 2xx 状态标记，响应地址仅交给发起请求的脚本。脚本连接与媒体连接使用各自的预算，逐源授权与网络校验适用于请求和重定向。
- 直接点播普通搜索或聚合搜索中的歌曲时，自定义音源优先策略由新建播放队列使用。播放中手动切换来源会重载当前项并应用明确选择。重建队列音质时保留该项的搜索点播状态。

### 洛雪格式参考

- 移动端的备份导入及列表保存结构。 [移动端备份源码](https://github.com/lyswhut/lx-music-mobile/blob/c7ea485b7c4009fb708c043b4003269ddbe1b54f/src/screens/Home/Views/Setting/settings/Backup/actions.ts)
- 现代曲目 meta、QQ MID、酷狗 hash 和咪咕 copyrightId。 [移动端曲目类型](https://github.com/lyswhut/lx-music-mobile/blob/c7ea485b7c4009fb708c043b4003269ddbe1b54f/src/types/music.d.ts)
- 桌面端的旧式播放列表、全量设置包装和新版列表导出。 [桌面端备份源码](https://github.com/lyswhut/lx-music-desktop/blob/84b463818107c13933505d937519f3554225f537/src/renderer/views/Setting/components/SettingBackup.vue)

## LX 缓冲区兼容

- LX 运行时的 ArrayBuffer 切片支持指定字节偏移和长度。数组和 TypedArray 按元素产生字节，工具层为返回的字节数组与编码执行 128 KiB 限额。
- `lx.env` 为 `mobile`。`bufToString(value, "binary")` 遵守移动端约定返回字节对象，需要文本编码的脚本可使用 `latin1`。桌面常用的 URL 安全 Base64、ASCII 和 UTF-16LE 编码已进入回归测试。 [移动端 preload](https://github.com/lyswhut/lx-music-mobile/blob/c7ea485b7c4009fb708c043b4003269ddbe1b54f/android/app/src/main/assets/script/user-api-preload.js) [桌面端 preload](https://github.com/lyswhut/lx-music-desktop/blob/84b463818107c13933505d937519f3554225f537/src/main/modules/userApi/renderer/preload.js)

## AuraPlayer 1.0.2 同步

- 主页按 OhMyMusic 的四模式状态选择内容，同时接入上游的导航材质、设置搜索和听歌档案。听歌档案沿用上游统计，独立曲库仍记录原曲的播放历史。
- QQ 的分页保留官方歌单复制所需的远端偏移及数量，兼容上游新增的总数与分页标记。QQ 普通搜索保留网页目录回退，歌词搜索使用独立的类别与分页规则。专辑详情使用原始平台标识。
- 播放服务同时记录听歌档案并处理已有的换源和跳过失败曲目。桌面小组件收藏按钮直接写入独立曲库。播放器里的收藏按钮继续遵循用户选定的默认收藏行为。
- 悬浮歌词使用 Android 的浮层权限。超级岛歌词使用 HyperOS 的系统通知能力，Lyricon Provider 可供兼容的歌词应用读取。

## AuraPlayer 工坊与新版搜索

- 聚合模式继续使用匿名跨平台搜索。其余主页使用新版音乐搜索，并在已配置的工坊音源可用时提供工坊搜索。工坊的曲目及账号配置按插件标识读取。
- 工坊的远程曲库、取流、歌词及实况天气遵循「关闭所有云端功能」。独立 SQLite 音乐库和 LX 的隔离运行时继续处理已有曲目和授权线路。
- 歌词岛使用系统通知、Android 实时通知或 Lyricon。蓝牙歌词和 ColorOS 歌词随媒体会话更新。桌面图标的明暗模式使用 OhMyMusic 音符图形。
