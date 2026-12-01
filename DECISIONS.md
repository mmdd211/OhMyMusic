# 技术决策

## 已确认

- **版本与合并**。AuraPlayer `ff00e1d` 及其完整提交历史保留在 OhMyMusic 的 `main`。`origin` 为 OhMyMusic，`upstream` 为 AuraPlayer。新增功能使用 `feature/*`。在 `maintenance/*` 分支合并 `upstream/main`，构建和回归通过后再合入 `main`。
- **独立安装**。计划采用 `btm.m.ohmymusic` 作为 APK applicationId，源码 namespace 仍为 `btm.m.auraplayer`。复核 FileProvider、Shizuku、内部 Intent、登录结果和更新渠道。原版数据使用授权导出文件迁移。同包同签名且版本递增时验证覆盖升级。
- **运行时**。QuickJS-KT 1.1.0 加 Android 隔离 Service，兼顾移动端语义、同步工具与中断能力。上游库 ARM64 ELF 对齐已检查。AndroidX JavaScriptEngine 依赖设备 WebView，普通 WebView 还涉及更广的运行能力与账号会话。应用将使用 LX API，避免重复设计脚本规范。
- **网络**。公网 HTTPS 默认可用，公网 HTTP 逐音源确认，自建 HTTPS 的授权限于对应主机、端口及地址。默认屏蔽未授权内网及本机地址。每次重定向验证连接地址，账号客户端和脚本网络严格隔离。
- **播放**。默认原平台优先及跨模式匿名。选配手动或自动使用已有官方权益。已确认的同曲另存可撤销关联，原身份、收藏及官方归属保留。严格音质和降级模式均显示实际结果。
- **持久化**。独立曲库用 app 私有 SQLite，自动备份复用 WorkManager。导入采用预览及事务，默认仅收藏到独立曲库。稳定 JSON 备份与洛雪 GZIP JSON 作为迁移格式。
- **首版覆盖**。优先网易云及 QQ 的合法目录。其他平台随授权数据可用逐步接入。脚本扩展播放解析，聚合首页用公开真实目录。

## 背景与已知限制

- 源码基线使用 SDK 37、AGP 9.2.1、Gradle 9.6.1、最低 Android 13，APK ABI 为 `arm64-v8a`。
- QQ 歌曲收藏和歌单编辑的官方覆盖需以真实接口为准。基线 QQ 歌单读取存在固定起点和单次 100 首请求，需要在授权接口内修正完整读取并报告缺页。
- 平台相同曲名不等于同一录音。只有高可信候选自动换源，合理差异需手动确认。
- AGPL-3.0 和相关 Apache-2.0 组件保留归属。签名密钥、本机路径和测试账号配置留在 Git 之外。

## 首批实现细节

- 独立 APK 目前以源码及手动安装交付。自动更新管理器仍用于原版包名，OhMyMusic 在自己的更新 feed 配置前显示发布方式。
- 脚本每次初始化或取链有独立生命周期。脚本上限 1 MiB、QuickJS 堆上限 32 MiB、并行隔离执行最多两个。沙箱回收和 Android 进程终止需真机验证。
- 脚本的目标音质仅代表请求的规格。现有严格模式在未核实脚本音频质量时走可校验的官方线路，避免按脚本声明报告真实音质。
- 高可信匹配要求专辑相同且时长相差不超过 2 秒。时长差在 8 秒内或确有元数据缺失且其他信息一致，可供用户确认。版本冲突及不同 ISRC 排除。

## 独立曲库策略

- JSON v1 恢复以合并为默认行为。有相同歌单 ID 时保留应用内现有歌单名称和排列，并按备份顺序追加缺少的曲目。恢复到空库时保留备份中的列表及曲目次序。
- 曲库级去重使用原始平台 ID。跨平台候选关联可用于同曲换源，同一列表中的不同平台条目有独立身份。暂不可播的曲目保留资料。
- 自动备份保留最近一份成功的私有快照。通过 Android 文件选择器导出文件以迁移到其他安装或设备。旧本机存储中只有原曲目可匹配时才迁入，避免猜测 QQ MID 或把本地内容 URI 错配给其他媒体。

## 聚合目录接入

- 首版目录仅从既有合法公开入口读取。采用网易云实际返回的榜单及新发行信息。QQ 歌手和专辑由歌曲目录所带平台标识浏览，QQ 排行榜及新发行先显示缺少可用入口。
- 搜索在平台内按原始曲目 ID 去重，跨平台结果按来源显示。播放时再执行同曲匹配，避免元数据不同或录音版本不同的搜索结果被合并。

## 迁移、复验与现有限制

- LX 与原生备份限制压缩和解压输入为 24 MiB。LX 仅解析歌单数据，忽略设置、直链及无效数据。本地外部路径以稳定摘要保留为资料。应用自己的本地曲目需在当前设备重新识别 URI 与元数据。封面只接受已知平台的 HTTPS 来源，去掉查询、访问信息和片段。
- 官方复制依赖账号仍然有效以及接口实际返回。重复分页、丢失原始标识和服务器报数不符时明确提示。先预览，再事务性创建新独立歌单。
- 网易云歌单校验使用完整 trackIds。QQ 维持官方专辑写入并检查操作返回，独立只读复验与另外的官方写入等待有凭证且可合法调用的接口。
- 播放中断恢复按媒体项限一次。同曲恢复按时间位置进行，原文件的字节偏移不用于另一条媒体流。严格音质在实际适用的蜂窝质量限额内校验真实流，缺少可核实质量的音源不作为严格匹配。

## 缓冲区的移动端语义

- 洛雪移动端的 `bufToString(value, "binary")` 返回输入字节对象。OhMyMusic 运行环境标记为移动端，因此为该选项采用同样的返回行为。需要字节到字符的一一映射时，脚本可以用 `latin1`。ArrayBuffer 偏移和额外文本编码采用兼容桌面客户端的字节规则。 [洛雪脚本规范](https://lxmusic.toside.cn/desktop/custom-source) [Node.js Buffer](https://nodejs.org/api/buffer.html)

## 基线测试的缓存读键

- Android 运行时用 `JsonReader` 流式读取磁盘缓存键。JVM 单测通过模块内构造函数注入基于 `JSONObject` 的读键器，继续使用真实临时文件验证容量、前缀失效及账号隔离。该方案沿用现有依赖和磁盘格式，Android 流式读取已通过端侧复验。 [Android 本地单测文档](https://developer.android.com/training/testing/local-tests)

## 网易云官方歌单管理

- 新建默认为私密，用户可切换为公开。创建校验服务端分配的 ID、名称、所有者及私密状态，改名读回新名称。删除通过完整的账号歌单分页确认目标已消失。网络结果不明时提示刷新核对，并阻止在原对话框重复提交。 [创建接口参考](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_create.js) [改名接口参考](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_name_update.js) [删除接口参考](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_delete.js)
