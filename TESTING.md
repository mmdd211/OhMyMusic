# 构建、测试与验收记录

## 工具链和命令

使用 PowerShell 7。AuraPlayer 1.0.2 同步分支编译使用 Android SDK 37.2，保留 targetSdk 37、AGP 9.2.1、Gradle Wrapper 9.6.1、Java 编译目标 17、CMake 3.22.1 或兼容版本及 Android NDK 28.2.13676358。Windows 本机已确认 JDK 23，SDK 安装及构建结果在下方记录。

```powershell
.\gradlew.bat --no-daemon --continue :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat --no-daemon :app:connectedDebugAndroidTest
.\gradlew.bat --no-daemon :app:assembleRelease
```

按官方 SDK 工具安装 platform 37.2、build-tools、platform-tools、NDK 和 CMake。在忽略的 `local.properties` 配置 `sdk.dir`，或设置进程的 `ANDROID_HOME`。Release 使用原有 Gradle 属性、环境变量或忽略的本机签名配置，私钥留在版本控制之外。

## 实际结果

| 检查 | 结果 |
| --- | --- |
| 检出固定提交、分支与 upstream | 2026-12-01 已验证 |
| 上游 Debug CI | [通过的上游构建](https://github.com/ColdP/AuraPlayer/actions/runs/45614369310) |
| Windows JDK | 已执行 `java -version`，JDK 23 可运行 |
| 本地上游 Debug 构建 | 已通过，在固定提交的单独工作树运行 :app:assembleDebug |
| OhMyMusic Debug 包初次检查 | 已打包并核对 V2 签名，包名 btm.m.ohmymusic，最低 API 33，仅 ARM64 |
| Android 13+ ARM64 真机 | 小米 11 已接入，阶段结果见下方真机验收记录 |

## 验收范围

- **LX 兼容与安全**。文件和远程导入、启停、排序、诊断、失败更新保留、两版 API 覆盖、超时、内存和地址验证、进程异常隔离。用自编可授权脚本和合成音频验证，按 API 列出通过及未验证能力。
- **播放与账号权益**。自动及手动换源、三档权益、音质严格与自动降级、蜂窝限制、试播和 DRM、实际来源、队列与进度、旧请求取消。使用授权账号和服务核验真实场景。
- **曲库及迁移**。全模式收藏一致、混排、去重、版本匹配及撤销、重复导入、旧本机数据及重复迁移、备份轮换、官方分页复制、洛雪备份导入及恢复。
- **界面与原功能**。原两平台登录、推荐、账号切换、点赞和歌单真实写入、歌词、主题、动画、本地、后台、锁屏、蓝牙、大列表及关闭云端功能。
- **安装与交付**。用 `apksigner` 验证 Debug APK，用 `adb` 在 Android 13+ ARM64 检查新旧应用同装。使用同签名和递增版本覆盖安装检查独立曲库。验证结果应含执行命令、范围及遇到的错误。

## Windows 本地工具链实况

- 2026-12-01 已安装并逐项检查 SDK Platform 37.0、Build Tools 36.0.0、NDK 28.2.13676358、CMake 3.22.1 及 Platform Tools。SDK 在 D:/KAFA/Tools/Android/Sdk。ADB 已运行，当前未列出设备。
- 整包下载中断后用分段下载恢复，并比对 Google 的 NDK 校验值及 Gradle 发布的 SHA-256。Gradle Wrapper 使用校验过的原版 9.6.1 分发包。
- 首次本地未改源码构建无法解析 AGP。使用 Windows 系统信任库后已通过插件解析并下载应用依赖。执行详细结果以本文件的最新完成记录为准。对当前环境的 Wrapper 可使用进程级参数 -Djavax.net.ssl.trustStoreType=Windows-ROOT 和 -Djavax.net.ssl.trustStore=NONE。
- 已执行 node --check app/src/main/assets/lx/runtime.js，语法检查通过。Android 运行环境、实际媒体流、账号与设备场景需分别验证。

## 既有测试基线

原始提交的测试首次卡在 CloudMetadataCacheTest 的旧构造函数调用。分支提交 54173fa 只修正测试夹具的参数，保留断言，并在上游临时工作树用同一夹具重新测量。344 项中有 6 项失败。

- AuraAudioProcessorTest 的 antiClippingTamesInterSampleOversInBypassWhileLeavingNormalSignalsUntouched
- CloudMetadataCacheTest 的 boundedCacheEvictsAndSelectiveInvalidationKeepsOtherPlaylists 与 repeatedPagesUseDiskButRefreshAndDifferentAccountsUseNetwork
- OfficialNeteaseClientTest 的 requestsPlaybackAtOfficialEapiWithoutPuttingSessionInUrl 与 musicDetailUsesEapiFirstAndFallsBackToWeapiWhenEmpty
- QqMusicApiTest 的 customAndOfficialArtistAlbumsAndTrackListsClassifyConsistently

相同 6 项也出现在未修正 QuickJS Promise 取值前的 OhMyMusic 全量测试中。以后的全量报告应对照此列表，保留已有测试覆盖。

## 第一阶段 2026-12-01

- 用 Wrapper 实际运行定向单测与 assembleDebug，7 项新增测试通过。2 项 QuickJS 测试真实加载 Windows x64 QuickJS-KT，使用合成元数据及模拟 HTTP 响应，断言异步事件得到合成音频 URL。
- 最终全量 testDebugUnitTest 为 351 项、6 项失败。按名称和出错位置对照，失败与上述 344 项上游基线中的 6 项一致。
- app/build/outputs/apk/debug/app-debug.apk 已用 apksigner 核对 V2 签名，用 aapt 核对 btm.m.ohmymusic、最低 API 33 与 arm64-v8a。第一阶段此包 SHA-256 为 1B2E708699940069EE8454A9B29AD977F77C9F999647116A28CF252A92F44742。
- 尚无 ADB 设备。真机安装、Service 隔离权限、实际播放和同装验证待进行。代码中官方账号写入仍按原路径，真实账号权限需授权测试。

### LX 2.0 兼容矩阵

| 能力 | 已验证 | 余项 |
| --- | --- | --- |
| inited、request、updateAlert 与 musicUrl | QuickJS 主机单测 | Android 真机导入与第三方授权脚本 |
| HTTP JSON、二进制、form 和 multipart 回调、请求 method、取消 | QuickJS 与 SourceNetwork 主机单测 | 实网回调及 DNS/重定向端到端 |
| 缓冲区视图、TypedArray、base64url、ASCII、UTF-16LE 和移动端 binary | QuickJS 单测验证字节结果及 128 KiB 限额 | Android 隔离进程及经授权的外部音源 |
| 定时器、UTF-8、hex、MD5、随机数、AES CBC/ECB、RSA、zlib | QuickJS 主机单测 | 桌面脚本差异及其他编码 |
| 新版 meta、旧版 songmid、QQ MID、音质降级 | DTO 单测 | 用授权曲库验证实际音质和版本 |
| 按主机和地址限制私网 | 网络策略单测 | Android DNS、重定向及连接的端到端测试 |
| 崩溃和资源限制 | 已接入限额和进程隔离 | 真机执行边界和恢复 |
| 桌面 DOM 或 Node API、LX local 的封面和歌词 | 现阶段沿原播放器处理 | 见兼容边界 |

### 本机复现与签名

在 PowerShell 7 中使用 JAVA_HOME=D:/KAFA/JDK-23、ANDROID_HOME=D:/KAFA/Tools/Android/Sdk 和 GRADLE_USER_HOME=D:/KAFA/Tools/Android/gradle-cache。已缓存时加 --offline。需要重新联网取依赖且遇到信任问题时，使用前文 Windows-ROOT 参数。

Release 任务使用 :app:assembleRelease。签名可使用 releaseStoreFile、releaseStorePassword、releaseKeyAlias 和 releaseKeyPassword Gradle 属性，或者通过 KEYSTORE_FILE、KEYSTORE_PASSWORD、KEY_ALIAS、KEY_PASSWORD 环境变量注入。保持后续包名相同、签名一致及 versionCode 递增。签名不同的渠道通过独立曲库备份迁移。

## 第二阶段 2026-12-01

- 使用 Wrapper 运行 library、catalog、sources 定向单测及 assembleDebug，通过 10 项测试，其中 3 项验证版本化备份的跨平台 ID、顺序、去重、无法播放条目、敏感参数清理和拒绝未知版本。
- 再运行全量 testDebugUnitTest 和 assembleDebug，354 项单测的 6 项失败与上游基线同名。assembleDebug 独立完成。
- 第二阶段最终 Debug APK 的签名通过 apksigner，SHA-256 为 59F1823DAE4AC76059012C15B717E6D646835772FCC2F7DD150384028FF8182C。
- 本地单测验证编解码及身份规则。Android SQLite 实际写入、旧数据升级与重启后保留、WorkManager 以及备份选择器尚待 Android 13+ ARM64 设备。

## 第三阶段 2026-12-01

- Wrapper 定向目录、曲库、音源测试通过 13 项，assembleDebug 成功。新增 3 项分别校验模式迁移、网易云与 QQ 匿名模拟搜索返回真实平台结构和原 ID、关闭云端后无请求。
- 最终全量 357 项中 6 项失败，均与上游基线同名。assembleDebug 成功并通过 apksigner。第三阶段 APK SHA-256 为 32A8AD77B65E86C82724DB9D8DE4DACDCEFA44EE74C6F6664769C146B6845F83。
- 实网目录、Android 页面和大歌单滚动性能留待设备验收。QQ 榜单和新发行以及其他尚无目录连接的平台均保留明确状态。

## 第四阶段 2026-12-01

### 最终回归

- 全量 testDebugUnitTest 为 367 项。361 项通过，6 项失败与上游基线一致，0 项跳过。核对报告见 app/build/reports/tests/testDebugUnitTest/index.html。
- 新增的 23 项全数通过。第四阶段覆盖 GZIP LX 备份与旧包装、重复导入标识、丢失曲目统计、官方分页偏移、QQ 内层操作结果、公播标记判定以及 ISRC 和版本冲突。
- 用 Windows SQLite 3.43.2 内存库执行源码表结构、曲目与成员写入语句，核对跨平台 ID、顺序、外键、重复写入、历史计数及回滚。Android SQLiteOpenHelper 和 WorkManager 的端侧行为等待真机。
- ADB 列表未返回设备。真实账号、实际网络目录、播放、Android IPC 沙箱及更新后数据保持均等待真机。官方写入及回读逻辑的主机验证使用模拟响应。

### Debug APK

- assembleDebug 已完成。包名 btm.m.ohmymusic，应用名 OhMyMusic，版本号 1010040，最低 API 33，ABI arm64-v8a。
- apksigner 验证 APK Signature Scheme v2。zipalign 以 16 KiB 原生页模式核验通过。包内包含 QuickJS ARM64 库、LX 运行时和对应许可证。
- 最终文件 app/build/outputs/apk/debug/app-debug.apk，大小 80,780,149 字节，SHA-256 为 5DBE53F966D319FB0362CF2D5C2D65CFB9665EDC90A53768DB4D0A1BBCB31090。

### Release 构建与签名

- 离线首次构建缺少 Kotlin Compose mapping 与 Android Lint 工具。联网补齐后 `:app:assembleRelease` 完成 R8、Compose mapping、Lint Vital 和打包，生成 app/build/outputs/apk/release/app-release-unsigned.apk。
- 正式签名时，在忽略的 local.properties 或用户级 Gradle 属性设置 releaseStoreFile、releaseStorePassword、releaseKeyAlias、releaseKeyPassword。也可从 CI 的私密环境变量提供 KEYSTORE_FILE、KEYSTORE_PASSWORD、KEY_ALIAS、KEY_PASSWORD。使用同一签名、保持 applicationId 并递增 versionCode 才可覆盖旧版本。
- 重新运行 `.\gradlew.bat --no-daemon :app:assembleRelease` 并用 apksigner verify --verbose 核验成品。此机器已验证无密钥 Release 打包和 Debug 签名。正式密钥签名及覆盖安装待授权环境验证。

### 合并 AuraPlayer 上游

先从已同步的 `main` 分出维护分支。在维护分支解决冲突后，检查 Android Manifest、包名、公开目录和原账号、播放与音源、独立曲库各边界，再比较全量测试及签名安装结果。

```powershell
git fetch upstream
git switch main
git pull --ff-only origin main
git switch -c maintenance/upstream-merge
git merge --no-ff upstream/main
.\gradlew.bat --no-daemon --continue :app:testDebugUnitTest :app:assembleDebug
```

原始开发基线是 ff00e1d。若需重测该基线的原版单测，可另建临时工作树，使用提交 54173fa 的测试夹具修正，依照本文件的既有测试基线对照失败项。验收完更新 PROGRESS.md、ARCHITECTURE.md、DECISIONS.md 和本文件，再将维护分支推送到 `origin`，复核通过后合入 `main`。

## GitHub 接入复验 2026-12-01

- 验证 23 个应忽略样例、7 份交接文档及脚本运行时应纳入版本控制，暂无匹配新增忽略规则的已跟踪文件。对发布前 50 个可达提交做敏感路径与高置信度凭证模式检查，结果无匹配。
- 重新运行全量 testDebugUnitTest 与 assembleDebug。367 项中 361 项通过，6 项失败仍与既有基线一致。Debug 打包及签名核验通过，本次 SHA-256 为 0344213C28397D3DF849FA7BD11D51A7A6E6606C2F53039C3BAC1D9AD115F18F。
- 本机运行 Issue 表单脚本的 17 项单测，全部通过。GitHub 签名 Release 可通过版本标签或手动任务触发，常规 main 推送运行 Debug CI。

## 洛雪缓冲区兼容复验 2026-12-01

- 两项新测试先在原实现中复现偏移读取和移动端 binary 结果差异，修正后通过。`:app:testDebugUnitTest --tests 'btm.m.auraplayer.sources.*' :app:assembleDebug` 定向执行的 7 项音源测试全部通过。
- 全量结果为 369 项中 363 项通过，失败项与既有上游 6 项一致。`node --check app/src/main/assets/lx/runtime.js` 及 Debug APK 的签名、16 KiB 对齐核验通过。本次 SHA-256 为 D8E70F52D74952340F394AB10EC0A3EE9D2075DE31F862878340FB4B10DD1D00。
- 测试使用 Windows QuickJS 和自编脚本。当前 ADB 未列出设备，Android 脚本进程、授权音源和实际播放待复验。

## GitHub 仓库文档与 Issue 表单 2026-12-02

- 使用 YAML 解析器核对两个 Issue 表单及模板选择器。检查三语 README 和贡献指南的本地链接、OhMyMusic 反馈地址、上游引用及群链接移除结果。
- 执行 `node --test .github/scripts/issue-triage.test.cjs`。17 项测试全部通过。
- 在当前默认分支的独立工作树执行 `:app:testDebugUnitTest :app:assembleDebug`。Debug APK 构建通过。369 项 Android 单测中 363 项通过，6 项失败均与「既有测试基线」的用例相同。

## 上游基线单测整修 2026-12-01

`maintenance/upstream-baseline-tests` 从已复核的 `main`（`e2925bf`）分出。下表按既有基线实际失败的位置记录修正。

| 失败用例 | 分类 | 原因与修正 |
| --- | --- | --- |
| `AuraAudioProcessorTest.antiClippingTamesInterSampleOversInBypassWhileLeavingNormalSignalsUntouched` | 测试夹具 | Media3 输出缓冲区被读取两次，第二次得到空缓冲区。用例现保存一次读取的结果，并确认限幅一侧的输出长度。 [Media3 输出契约](https://developer.android.com/reference/androidx/media3/common/audio/AudioProcessor#getOutput()) |
| `CloudMetadataCacheTest.boundedCacheEvictsAndSelectiveInvalidationKeepsOtherPlaylists` | JVM 平台差异 | JVM 单测的 Android stub 在 `JsonReader.beginObject()` 抛错，缓存无法读取键前缀。测试用 JVM 读键器验证容量和定向失效。 [Android 本地单测文档](https://developer.android.com/training/testing/local-tests) |
| `CloudMetadataCacheTest.repeatedPagesUseDiskButRefreshAndDifferentAccountsUseNetwork` | JVM 平台差异 | 同一读键错误令刷新后的请求继续命中旧磁盘页。测试用相同的磁盘键格式检查重复页、缓存刷新及账号隔离。 |
| `OfficialNeteaseClientTest.requestsPlaybackAtOfficialEapiWithoutPuttingSessionInUrl` | 测试夹具 | MockWebServer 漏配 EAPI origin。测试将五个客户端 origin 全部指向同一模拟服务，并核对取链只发出一次请求。 |
| `OfficialNeteaseClientTest.musicDetailUsesEapiFirstAndFallsBackToWeapiWhenEmpty` | 测试夹具 | EAPI 漏配令回退请求消耗了首条模拟响应。测试现断言 EAPI、WEAPI 请求顺序及准确次数。 |
| `QqMusicApiTest.customAndOfficialArtistAlbumsAndTrackListsClassifyConsistently` | 应用缺陷 | `albumMID` 大小写别名漏解析，导致丢失专辑平台标识，缺省封面也无法生成。新增该别名，空字段继续查找其他别名，同时保留专辑分类、曲目和原有字段断言。 |

Android 端缓存保留原有流式 `JsonReader` 和磁盘格式。网易云测试客户机只允许连接本次模拟服务。QQ 修复使用模拟专辑响应验证，公开接口与页面须在设备上复验。 [QQMusicApi 歌手专辑路由](https://github.com/jsososo/QQMusicApi/blob/master/routes/singer.js)

夹具修正后，音频、缓存和网易云三个类共 18 项定向测试全部通过。完整复验命令如下。

```powershell
.\gradlew.bat --offline --no-daemon --console=plain --continue :app:testDebugUnitTest :app:assembleDebug
```

- 全量 74 个测试类共 369 项全部通过，无失败、错误或跳过。JUnit XML 见 `app/build/test-results/testDebugUnitTest`，HTML 见 `app/build/reports/tests/testDebugUnitTest/index.html`。
- 维护分支的 `app/build/outputs/apk/debug/app-debug.apk` 通过 APK Signature Scheme v2 与 16 KiB 对齐核验。包名 `btm.m.ohmymusic`，最低 API 33，仅 `arm64-v8a`。SHA-256 为 C3A7E18BB7BF2F2991902069E4FBA7D5C263251A1F4F8B948DB4B78ADFF8858F。
- `adb devices -l` 未列出设备。Android 流式读键、真实 QQ 接口和页面、洛雪隔离进程与实流播放等待真机验收。

## 小米 11 真机验收 2026-12-01

设备为小米 11（M2011K2C），Android 17（API 37），`arm64-v8a`。样本是维护分支 `3a8d718` 的 Debug APK，版本号 1010040。安装后在设备上计算的 APK SHA-256 与构建记录一致。

| 项目 | 结果与证据 |
| --- | --- |
| 安装与同装 | `adb -d install -r` 成功，`am start -W` 冷启动到首次使用流程。使用本机留存的上游 Debug APK 验证 `btm.m.auraplayer` 和 `btm.m.ohmymusic` 同时安装，并各自解析出启动 Activity。 |
| Android 元数据缓存 | 在 `app_process` 中从已安装的 APK 加载 `CloudMetadataCache`，使用默认构造函数与设备的流式 `JsonReader`。合成样本验证两页定向失效、其他账号与目录缓存保留、损坏条目跳过以及刷新后的写回读取。 |
| 主机构建回归 | 本机重新执行 `:app:testDebugUnitTest :app:assembleDebug` 成功，Gradle 复用了已有输出。原始 JUnit XML 共 369 项通过。 |
| LX 本地导入与诊断 | 原 APK 选择有效脚本后显示 `Illegal instanceName`。修正 UUID 实例名后的 APK 通过本地导入和可用性检测，正确显示网易云 128k 和 QQ flac。脚本在 `inited` 前断言移动端 binary 保持字节对象、ArrayBuffer 按偏移取值，并断言宿主拒绝未授权的回环 HTTPS 请求。 |
| LX 错误处理 | 从音源详情选择会抛出异常的新版 JS，应用显示脚本错误并保留上一版名称、版本与平台。播放器仍处于前台。 |
| 独立曲库与洛雪迁移 | 通过文件选择器导入 GZIP `playListPart_v2`，预览显示 1 个歌单。私有 JSON 备份验证网易云与 QQ 原始 ID、两首曲目的次序和重复项目去重。 |
| 曲库备份与恢复 | 删除本次生成的测试歌单后，从私有备份预览并恢复，重新打开确认两首曲目及原顺序。经系统文件选择器导出的 JSON v1 保留测试收藏和歌单。开启每日备份后 WorkManager 周期任务注册，实际执行刷新私有备份，测试结束后恢复关闭。 |
| 同版本覆盖安装 | 修正 APK 以相同签名及相同版本号执行 `adb -d install -r`。端侧 SHA-256 一致，私有备份保持字节一致，重开后歌单及两首原有曲目继续可见。 |
| 本地播放与收藏 | 使用合成 30 秒 WAV。通过本地曲目菜单独立收藏，再从聚合首页的独立曲库确认同一首曲目可见。MediaSession 显示 `PLAYING`，返回系统桌面后位置从 0 增至约 3 秒，Android 媒体键可暂停。私有备份文件包含该收藏和播放历史。歌词页面可打开，歌词文本及同步样式待人工核对。 |
| 音乐模式与匿名目录 | 观察到聚合、网易云、QQ 与本地入口，网易云和 QQ 匿名首页显示登录提示。匿名聚合搜索 `JayChou` 在网易云区返回真实曲目。QQ 指定搜索 `JayChou` 和 `Adele` 均显示空结果。同一手机以匿名请求复核 `Adele`，上游 HTTP 200、外层与子请求均返回 0，歌曲数组为空。QQ 实网返回曲目以及歌手专辑实网复验仍待继续。 |
| 全局关闭云端 | 打开开关后返回本地首页，模式切换隐藏，独立曲库入口仍可用。随后恢复开关，模式切换重新显示。 |
| 两平台官方登录与歌单复制 | 用户在手机登录两平台。冷启动后仍识别两平台账号，官方歌单均有返回。网易云 162 首与 QQ 17 首的预览完整，写入独立曲库后再次打开，并从私有备份核对数量和原始平台标识。另对 QQ 的 116 首歌单验证完整分页预览。测试收藏在登录和进程重启后继续可见。 |
| 官方播放 | 从已登录的网易云和 QQ 官方歌单分别选一首曲目，两端均通过 MediaSession 进入 `PLAYING`，随后使用媒体键暂停。此次验证的是在线流启动。 |
| 网易云官方歌单写入与回读 | 在用户授权的空私密测试歌单中，通过歌曲菜单添加一首现有网易云曲目。每次操作后重新打开歌单，通过复制预览触发首批曲目刷新，读取服务器报数和曲目数后取消预览。添加后两者均为 1，核对曲目标题和艺人后从该歌单移除同一首。再次读取两者均为 0，测试歌单恢复为空。 |

真机复现的 LX 故障来自 `bindIsolatedService` 对实例名的字符限制，修复保留随机 UUID 的十六进制字符。修复后实际重新编译运行 369 项单测，全部通过，无跳过。Debug APK 通过 v2 签名与 16 KiB 对齐核验。修正包 SHA-256 为 714B55114775E38FDDD4F8896CB8E03FFC99344A568AC75CE3AF14172018926B。 [Android 隔离服务实例名规范](https://android.googlesource.com/platform/frameworks/base/%2B/46de7bfccac1ad469c3f59d53e863fa3a2cbac65/core/java/android/content/Context.java)

本轮歌单写入复验运行 `:app:testDebugUnitTest --rerun :app:assembleDebug`。369 项单测通过，无跳过。Debug 构建成功并复用已验签的 APK。

### 待补的真机验收

- 官方收藏、歌单排序及其他官方写入场景，同平台多账号切换和退出账号后的曲库保留，仍需使用对应账号和获授权的测试条目验证。
- 使用有合法授权的可播曲目及 LX 音源验收真实在线播放、音质、自动与手动换源。继续验证 HTTPS 导入、连接重定向、超时和资源限制。
- 另验版本号递增的覆盖安装、数据库迁移、锁屏媒体控制、蓝牙输出、歌词文本与同步、主题及视觉效果。本次仅验证同版本覆盖后的数据保留。

## 网易云官方歌单管理 2026-12-01

- 执行 `:app:testDebugUnitTest :app:assembleDebug`，377 项单测全部通过，无跳过。新增 8 项覆盖三种官方 POST 路由、私密及公开创建参数、归属和系统歌单保护、写后回读、删除分页和账号会话隔离。自建代理由 MockWebServer 验证。
- 小米 11 使用已登录的网易云账号覆盖安装新版。通过「云端」新建一份空私密歌单，回读确认名字、归属和私密状态。用详情菜单重命名，重新刷新确认新名称与 0 首曲目。删除确认只指向这份本轮新建的歌单，服务端分页确认删除后返回云端列表。重新冷启动并刷新后，两次测试名称均无记录，此前的空私密测试歌单继续显示 0 首。
- 真机功能验收包 SHA-256 为 7EF2B5FDA9135DF4BEE851DD13962BF96B8945D7BB0209EC4C86E7D314CD8EB4。清理源码末尾空行后重新构建和执行全量单测，377 项继续通过。最终 APK 通过 v2 签名和 16 KiB 对齐核验，覆盖安装后端侧 SHA-256 为 46D834AD9D9C2161F7C025BD94324313412CB7C957B212024C3047E52BD74E1C，与本机一致。

## 手动换源与 QQ 搜索回归 2026-12-02

- `.\gradlew.bat --offline --no-daemon --console=plain --continue :app:testDebugUnitTest :app:assembleDebug` 成功。JUnit XML 记录 381 项通过，无失败、错误或跳过。新增用例覆盖官方完整流降级及缓存、拒绝试播和未知音质、QQ 空响应的网页目录回退、分页与匿名凭据隔离，以及拒绝响应直传。
- 修复前，小米 11 聚合模式按 QQ 音乐搜索《七里香》无结果。主机按应用原请求形状复核时，《七里香》《周杰伦》《光年之外》和 Taylor Swift 均返回空列表；同一 QQ 网页目录接口返回真实结果。修改后，小米 11 在聚合模式限定 QQ 音乐，首条结果为周杰伦同名专辑原版《七里香》。 [杰威尔音乐原版曲目与 QQ 音乐入口](https://www.jvrmusic.com/artist/gallery/detail/1152151605810958336?lang=zh_CN&type=album)
- QQ 网页目录将原版《七里香》标记为需付费播放。用现有设置复验自动播放和播放页手动选源，两者均显示「原平台未确认完整播放授权」。应用未将这首歌交给第三方脚本取链。
- 在小米 11 导入并启用临时 LX 测试脚本。网易云对照曲目进入 MediaSession 的 PLAYING 状态，暂停后手动选源触发重新解析。界面显示实际播放仍为网易云，以及对应音源的授权拦截原因。本次场景尚未完成自定义音频解码，脚本可用性不由导入成功推定。 [合成测试音频与 CC0 授权](https://commons.wikimedia.org/wiki/File:440_Sine_wave.ogg)
- 清理本轮临时脚本及下载文件，停用早期仅用于验证 LX 初始化和隔离的脚本，并恢复测试前的「自定义音源优先」。用户导入的脚本继续启用。
- 真机功能验收包 SHA-256 为 0A44905FF1C76ABF39FB08806FEE18F1F128F7FE82873FA257066F7BB5371F4F。简化 QQ 搜索空值处理后重新构建并执行全量单测。最终 APK 通过 v2 签名、16 KiB 对齐及覆盖安装后的端侧校验，SHA-256 为 BD0CD3DAEFADF2649171775AAFAEEB276A9CDA19DE5A6D39EF62D68DD8BBCBAA。

## 独立授权音源 2026-12-02

- 运行 `:app:testDebugUnitTest :app:assembleDebug`。JUnit XML 记录 383 项通过，无失败、错误或跳过。新增用例覆盖独立来源不查询原平台、原音质上限、旧索引默认关闭、授权写回及撤销。
- 改动前在小米 11 核对《爱情讯息》的播放器来源，QQ 为原曲平台，实际线路为网易云音乐账号权益。
- 真机导入专用 LX 夹具后确认「独立播放授权」初始关闭。对该夹具确认后，重开详情后的开关为开启。更新文件内容后开关恢复关闭，重新确认后可再次使用。
- QQ 原版《七里香》的目录条目仅用作复现原平台无法完整播放时的路由条件。验收脚本只返回公开授权的合成音频。首轮手动选源已到达媒体网络阶段，Wikimedia 对通用客户端标识返回 HTTP 403，备用 CDN 返回连接重置。主机使用明确标识 OhMyMusic 的 User-Agent 重新验证 Wikimedia 音频可读。 [合成音频的 CC0 声明](https://commons.wikimedia.org/wiki/File:440_Sine_wave.ogg) · [Wikimedia 客户端标识要求](https://foundation.wikimedia.org/wiki/Policy:Wikimedia_Foundation_User-Agent_Policy)
- 最终 APK 中，手动选用的独立线路返回 10 秒合成音频，MediaSession 进入 PLAYING，缓冲时间约 9.997 秒，来源面板显示测试源及 QQ 原曲平台。保留「原平台优先」和匿名配置，清除手动选择后通过「按播放策略」复验，MediaSession 再次进入 PLAYING，实际来源为同一测试源。
- 最终 APK 的 SHA-256 为 3508A90B0413B326D25A167E35B4B3455DCAFDCA09A804E21881C3F81BD1F348，经 v2 签名、16 KiB 对齐和小米 11 覆盖安装核验。用户音源保持原授权设置。其真实候选流以及原平台确实返回试听的场景仍待专项验证。
- 停止测试播放，移除本轮专用音源及临时文件，并核对原有的「自定义音源优先」和「自动使用」账号权益设置已恢复。

## 酷我与酷狗接入前核验 2026-12-02

| 曲目 | 酷狗官方目录 | 酷我官方目录 |
| --- | --- | --- |
| 周杰伦《七里香》 | 歌曲页标明同名专辑和原唱。 [酷狗曲目页](https://www.kugou.com/song/1iwi8c0.html) | 官方歌手页列出同名原唱条目。 [酷我周杰伦歌手页](https://kuwo.cn/newh5/artist/artistDetail?id=336) |
| 林俊杰《江南》 | 官方精选集列出林俊杰的《江南》，粤语版和现场版另有条目。 [酷狗林俊杰精选集](https://www.kugou.com/yy/special/single/collection_3_572438474_41_0.html) | 官方歌手页列出同名原唱条目。 [酷我林俊杰歌手页](https://kuwo.cn/newh5/artist/artistDetail?id=1062) |
| 郭静《爱情讯息》 | 歌曲页标明《下一个天亮》专辑。 [酷狗曲目页](https://www.kugou.com/song-36/fl417.html) | 官方歌手页分别列出《爱情讯息》和现场版。 [酷我郭静歌手页](https://kuwo.cn/newh5/artist/artistDetail?id=788) |

- 小米 11 上观察到 QQ《江南》经网易云回退可播。该次 JS 线路提示需要 HTTPS。当前 `PublicCatalog` 接入网易云和 QQ。LX `musicUrl` 接收歌曲的平台及 ID，换到另一平台需要先匹配该平台的曲目，再按该候选取流。新增第三个平台时，候选搜索还需遍历多个目录。 [洛雪自定义源规范](https://lxmusic.toside.cn/desktop/custom-source)
- 酷狗公开 Android SDK 文档确认搜索和播放能力，调用需开放平台发放的应用 ID 和密钥。开放组件协议要求应用审核，FAQ 说明音频通过其 SDK 播放，对接文档未提供给现有 Media3 播放器使用的播放地址。酷我公开歌手页可核对目录，未找到面向本类独立播放器的公开对接说明。 [酷狗 Android SDK 文档](https://open.kugou.com/docs/open-player/android-sdk.md) · [酷狗组件 FAQ](https://open.kugou.com/docs/open-player/question.md) · [酷狗组件协议](https://open.kugou.com/docs/mini-player/player_sdk_agreement.html?v=1)
- 小米 11 的官方客户端验收条件未满足。打开手机公共网页的自动化动作被策略拦截，备用浏览器未能初始化。两家仍待核实游客或经批准的测试凭证能否播放这些条目的完整音频。本轮更新调研记录，暂无新增平台 APK。
- 运行 `:app:testDebugUnitTest`，Gradle 复用既有结果，JUnit XML 仍为 383 项通过，无失败、错误或跳过。

## 跨平台脚本换源 2026-12-02

- 运行 `:app:testDebugUnitTest :app:assembleDebug`，385 项单测通过，无失败、错误或跳过。两项新增回归覆盖多平台候选顺序、每平台的歧义排除、用户确认的同曲，以及脚本请求中的目标平台曲目 ID 和独立尝试标识。
- 小米 11 覆盖安装 Debug APK，签名校验为 v2 且 16 KiB 对齐。本机和设备 SHA-256 均为 963057DDBD65491422BED3D3D1690A4CFBD4B6967F8F7C2D8F32873DD3607049。
- 在聚合搜索限定 QQ，从《第二天堂》选林俊杰《江南》，保持「自定义音源优先」并手动指定本次测试脚本。该脚本故意拒绝 QQ 取流，只接受匹配后传入的网易云平台和数值曲目 ID，并返回十秒合成音频。MediaSession 显示 PLAYING 且约 10 秒音频缓冲，来源面板显示「实际播放 OhMyMusic Cross-platform Probe (网易云音乐) · 原曲平台 QQ 音乐」。原曲歌名及专辑显示保持一致。 [测试音频的 CC0 声明](https://commons.wikimedia.org/wiki/File:440_Sine_wave.ogg)
- 此轮真机使用一个脚本验证跨平台重新取流。多个脚本串行失败时的网络超时和酷我、酷狗的真实线路仍待专项验收。
- 复验后恢复《江南》原手动选源和手机原有的「关闭所有云端功能」设置，移除本次测试脚本及临时文件。

## 《江南》酷狗与酷我线路复核 2026-12-02

- 通过现有 QQ 匿名目录搜索「江南 林俊杰」，核对《第二天堂》录音，时长 267 秒。酷狗官方歌单列有这一专辑版本。MusicBrainz 的对应录音条目有 ISRC，但 URL 关联中没有酷狗或酷我条目，无法据此建立这两个平台的取流 ID 映射。 [酷狗官方目录](https://www2.kugou.kugou.com/yueku/v9/special/single/9506029-7-1084.html) · [MusicBrainz 专辑记录](https://musicbrainz.org/release/2c46f03f-7b5b-41df-b1d2-ea5676324929)
- 酷狗 Android SDK 发放的应用 ID 与密钥用于 SDK 鉴权，公开 FAQ 将搜索和播放限定在 SDK 内。当前项目无获批应用配置或适用于现有播放器的独立目录与取流接口。酷我暂无已核实可用于本项目的开发接口。 [酷狗 SDK 接入文档](https://open.kugou.com/docs/open-player/android-sdk.md) · [酷狗开放组件 FAQ](https://open.kugou.com/docs/open-player/question.md) · [酷我用户服务协议](https://2496.kuwo.cn/regterm.html)
- 对小米 11 执行设备端 APK SHA-256 校验，与此前用合成音频验收 QQ 至网易云换源的 Debug APK 一致。来源面板已有原曲平台、实际播放平台和脚本名称字段。

## 酷狗及酷我官网游客搜索与点播 2026-12-02

在两个官方网页保持游客状态，提交「江南 林俊杰」。QQ 匿名目录中的比对目标为林俊杰《第二天堂》录音，时长 4 分 27 秒。

| 平台 | 游客搜索 | 在官方网页点播 |
| --- | --- | --- |
| 酷狗 | 首条为林俊杰《江南》，专辑《第二天堂》，时长 4 分 27 秒。 | 打开播放页后显示扫码登录，播放器未加载音频。 [酷狗曲目页](https://www.kugou.com/mixsong/j4jw929.html) |
| 酷我 | 首条为林俊杰《江南》，专辑《第二天堂》。 | 点「立即播放」后提示该曲为付费内容，播放器未加载音频。 [酷我曲目页](https://www.kuwo.cn/play_detail/93157) |

- 两家官网关联的服务协议均要求第三方接入获得平台授权。酷狗开放组件提供应用审核及应用级鉴权的搜索路径，公开文档将播放限定在其 SDK 内。酷我未找到可供 OhMyMusic 接入的已授权公开目录。本项目仍缺少同时覆盖目录接入和应用内完整播放的授权路径。 [酷狗官网用户服务协议第 5.1.8 条](https://activity.kugou.com/privacy4pcweb/v-e010f2d0/index.html) · [酷狗开放组件 FAQ](https://open.kugou.com/docs/open-player/question.md) · [酷我官网用户服务协议第 5.1.7 条](https://h5app.kuwo.cn/m/9c0092e0/kwpcuseragreement.html)
- 重新运行 `:app:testDebugUnitTest --rerun :app:assembleDebug`，385 项单测通过，无失败、错误或跳过。Debug 构建成功，复用既有 APK。小米 11 已安装包与本机构建输出的 SHA-256 均为 `963057DDBD65491422BED3D3D1690A4CFBD4B6967F8F7C2D8F32873DD3607049`。酷狗和酷我的应用内取流、自动换源及来源显示仍待授权线路验收。

## 已保存的酷我曲目信息与独立音源 2026-12-02

- 运行 `:app:testDebugUnitTest :app:assembleDebug`，387 项单测通过，无失败、错误或跳过。新增回归覆盖已导入的洛雪酷我曲目、目标平台 ID 和专辑 ID 映射、录音版本冲突、可信度和用户确认。
- Debug APK 通过 v2 签名和 16 KiB 对齐校验，成功覆盖安装到小米 11。设备和本地 SHA-256 均为 `4944BCF97CFB1A79797113F003014C5BA4DC91103C2848F2CDB4CA59A3D223DD`。
- 小米文件选择器默认进入「最近」。切到「浏览 → 下载」后，分别导入测试 `.lxmc` 和 `.js`，在脚本详情确认独立播放授权，开启该脚本。用聚合搜索限定 QQ，选择林俊杰《第二天堂》版《江南》。测试脚本故意拒绝 QQ 取流，收到备份中的合成酷我 ID 才返回十秒 CC0 合成音频。 [测试音频的 CC0 声明](https://commons.wikimedia.org/wiki/File:440_Sine_wave.ogg)
- 指定测试脚本后，MediaSession 进入 PLAYING，随后暂停时缓冲到 10 秒。清除逐曲手动选源，保持「自定义音源优先」复验，MediaSession 再次进入 PLAYING。两轮均看到「实际播放 OhMyMusic Kuwo QA 1202 (酷我音乐) · 原曲平台 QQ 音乐」。本次验证取流和来源标识，待用获授权音源验证《江南》的酷我录音。
- 已移除应用中的专用验收音源和测试歌单，并删除手机「下载」中的两份夹具。Windows 自动审核以策略限制驳回本机临时文件删除，文件位于 Git 忽略的 `app/build/verification/lx-saved-kuwo-1202`。

## QQ 搜索的源优先级与酷狗换源 2026-12-02

- 从小米 11 的 OhMyMusic 配置核对，当前为「自定义音源优先」，已启用的首位脚本声明支持 QQ 和酷狗，并确认了该脚本的独立播放授权。QQ《七里香》当时按全局策略选源，MediaSession 记录为取源失败。常规 QQ 歌曲搜索及聚合歌曲搜索均进入共用播放路由。
- 补充复现使用 QQ 搜出的林俊杰《江南》。即使测试脚本已排第一且有独立播放授权，旧版仍沿用此前对该曲记住的另一音源。新版给搜索点播建立全局策略入口，并增加逐曲旧选择与手动切换的回归用例。
- 执行 `:app:testDebugUnitTest :app:assembleDebug`，最终 390 项单测通过，无失败、错误或跳过。新用例覆盖现代与旧版洛雪酷狗资料、备份回读、原生 ID 与哈希、音质匹配、录音排除及搜索点播选源。
- 最终 Debug APK 通过 v2 签名及 16 KiB 对齐校验，已覆盖安装到小米 11。设备端和本机 SHA-256 相同，均为 `611D435DBDB6F58C751C93B2E21592D4376CEDC6AA94FA4EBD5556309B83CF14`。
- QQ 搜索得到周杰伦《七里香》的 4 分 59 秒版本。首份测试的 4 分 04 秒条目未参与自动回退，来源面板提示缺少可匹配的酷狗版本。随后使用匹配时长的合成酷狗条目继续复验。
- 从聚合搜索限定 QQ，直接点周杰伦《七里香》。测试脚本主动拒绝 QQ 取链，收到合成酷狗 ID 及普通、无损哈希后才返回 CC0 合成音频。MediaSession 进入 PLAYING，缓冲到 10 秒。来源面板显示「实际播放 OhMyMusic Kg QA 1202 (酷狗音乐) · 原曲平台 QQ 音乐」。 [测试音频的 CC0 声明](https://commons.wikimedia.org/wiki/File:440_Sine_wave.ogg)
- 从同一搜索入口直接点林俊杰《第二天堂》版《江南》，确认此前记住的逐曲音源仍已保存。MediaSession 进入 PLAYING，来源面板显示「实际播放 OhMyMusic Kg QA 1202 (QQ 音乐) · 原曲平台 QQ 音乐」，证实此次点播采用全局优先脚本。两轮均用合成音频验证，用户自备脚本的完整歌曲尚待单独验证。
- 真机验收完成后移除了专用测试脚本、测试歌单及手机下载目录中的两份验收文件。

## 同一音源的全平台换源 2026-12-02

- 执行 `:app:testDebugUnitTest :app:assembleDebug`，392 项单测通过，无失败、错误或跳过。新增用例覆盖所有已建模在线平台的曲库候选、咪咕及 QQ 曲目字段和多次恢复排除已试线路。
- Debug APK 通过 v2 签名和 16 KiB 对齐检查，已覆盖安装到小米 11。设备和本机 APK 的 SHA-256 均为 `9298603FBFB7E0B4C2B56474ABE99E266066758F94E649F1031F0999409E8926`。
- 在小米 11 导入包含四条同录音资料的专用测试歌单，使用声明五个平台的单个测试脚本。它为 QQ 和酷狗配置取链失败，为网易云和酷我配置非音频响应，只有在拿到正确的咪咕曲目信息时返回 CC0 合成音频。 [合成音频](https://commons.wikimedia.org/wiki/File:440_Sine_wave.ogg)
- QQ 搜索限定歌曲《七里香》，常规点播和手动指定同一个测试脚本均进入 PLAYING。两轮缓冲到 10 秒，来源面板均显示「实际播放 OhMyMusic All LX QA 1202 (咪咕音乐) · 原曲平台 QQ 音乐」。手动用例核对了所选脚本并恢复了测试前的逐曲设置。已确认同一脚本的多平台回退，实际商业录音和用户自备脚本待单独验证。
- 验收后移除了专用测试脚本、测试歌单及下载目录中的两份验收文件。

## 播放失败自动跳歌 2026-12-02

- 执行 `:app:testDebugUnitTest :app:assembleDebug`。396 项单测通过，失败、错误及跳过均为 0。新增四项回归覆盖列表循环停止、随机顺序与重复曲目、顺序队尾及单曲、队列变化或重置。
- Debug APK 通过 v2 签名及 16 KiB 对齐检查。本机与覆盖安装到小米 11 的包 SHA-256 均为 `14CF5FE3A1B0655F372366E3ADC2CD5446202BE9A60A4CC19198F6DDECEC0133`。
- 在小米 11 导入两个专用队列并给验收曲目指定临时脚本。让第一首的脚本等待 10 秒，超过单次取源的 8 秒预算。看到系统短提示「播放失败，已切换到下一首」，第二首自动进入 `PLAYING`，暂停时实播进度为 1.2 秒。重新读取界面时歌单仍可操作。 [合成测试音频与 CC0 授权](https://commons.wikimedia.org/wiki/File:440_Sine_wave.ogg)
- 在列表循环模式使用两首都由脚本拒绝取流的验收曲目。确认每首尝试一轮，在第二首终止并显示「播放失败，没有可切换的下一首」，继续观察 10 秒未回到第一首。随机及单曲循环的这项行为本轮仅做了单测。
- 在首曲加载期间让应用退到后台。复验时看到跳歌短提示，本地合成 WAV 自动开始播放，暂停时进度为 1.951 秒。首次后台用例已切换到下一首，但该在线音频与 Wikimedia 的 HTTPS 连接超时，本轮后台实际续播仅验证至本地音频。
- 验收后移除了临时脚本、三个测试歌单、四条测试曲目的逐曲选源以及当前测试队列，并验证设备上的四份验收文件已删除。应用正常记录了合成曲目的播放历史。

## App 项目信息 2026-12-02

- 执行 `:app:testDebugUnitTest :app:assembleDebug`。396 项单测通过，无失败、错误或跳过。
- ARM64 Debug APK 已验证 v2 签名和 16 KiB 对齐，并覆盖安装到小米 11。本机和设备 SHA-256 均为 `085505CCBC48AFE80E35F1CE0DEE8F46D1E8C31B1C1424F24CB96CB994AC4BA8`。
- 在 APK 中核对中、英、日九份协议与政策的项目名称及反馈地址。头像、赞赏码、旧字标和原个人链接均已从包内移除。开源声明和 AGPL 许可证已核对。
- 真机中文界面已检查设置中的「信息」分组、关于页标题与仓库地址、用户协议、开源声明，以及首次使用页的欢迎标题、协议勾选说明和隐私政策标题。英文和日文界面未在设备上逐页验证。

## App 品牌与公共目录 2026-12-02

- 执行 `:app:testDebugUnitTest :app:assembleDebug`，398 项单测通过，无失败、错误或跳过。新增用例核对新旧下载记录的目录和原 URI。歌词图片和音效预设的导出文件名断言已同步更新。
- ARM64 Debug APK 通过 v2 签名和 16 KiB 对齐校验。SHA-256 为 `9AC4E56D7821EB28DC5298EF5541CE43DFF2A67F27BD37EF9DBB6BCD57D97DF7`。包内核对了三语小组件文案、听歌报告与歌词分享文案、新文件目录和旧目录回退。
- 小米 11 仍在播放音乐。本轮保留当前播放会话，真机覆盖安装、旧字体选择及新目录实际写入待复验。

## 自适应应用图标 2026-12-02

- 执行 `:app:testDebugUnitTest :app:assembleDebug`，398 项单测通过。APK 中已核对普通及圆形自适应图标的前景、背景与单色层，以及浅色和深色的黑白资源。
- Debug APK 通过 v2 签名和 16 KiB 对齐。覆盖安装到小米 11 后设备端和本机 SHA-256 一致，均为 `00E293EE5864A30B3A66825F769412B43AED1DD12B965CCBC205A88F4BBC14C9`。
- 两套图标静态预览通过。小米 11 锁屏，桌面显示待解锁后复验。系统主题已恢复原先的自动模式。

### 小米 11 桌面图标复验

- 复现桌面有 OhMyMusic 入口但显示 Android 默认机器人。只重启桌面仍能复现。改用浅色及深色位图并给启动 Activity 显式设置图标后，覆盖安装的桌面入口显示 OhMyMusic 音符。
- 已在同一桌面入口看到浅色白底黑符和深色黑底白符。切换系统主题后观察到桌面保留旧缓存，重新加载桌面后复核。测试结束恢复自动主题，桌面布局保留。
- Debug 构建及 398 项单测通过，APK 的 v2 签名和 16 KiB 对齐通过。设备和本机 SHA-256 均为 `284E831C478F9A0C31AE62BA6EEC18C5D275886DB9EB7F26BBD5B3F93C1DFE13`。

## 主分支合并回归 2026-12-02

- 从 `main` 的 `ae79525` 合并 `maintenance/app-branding` 的 `fc9e24f`。合并冲突只涉及本文件，两个来源的测试记录均已核对保留。
- 从独立工作树执行 `:app:testDebugUnitTest :app:assembleDebug`，398 项 Android 单测通过，失败、错误及跳过均为 0。另有 17 项 Issue 自动处理测试通过，三语文档的本地链接和 Issue 表单 YAML 已核对。
- 本地 Debug APK 的 v2 签名和 16 KiB 对齐通过。包名为 `btm.m.ohmymusic`，最低 API 33，ABI 为 `arm64-v8a`。SHA-256 为 `2BBF790F1232393906209E4974785DF343E1140D6D17EEECF5E46B7E1872D4FA`。本轮未再次安装到设备。

## 应用显示版本名复验 2026-12-02

- 执行 `:app:testDebugUnitTest :app:assembleRelease`，398 项单测通过，无失败、错误或跳过。ARM64 Release APK 的发行证书、v2 签名及 16 KiB 对齐均已核对。
- 使用 `adb install -r` 覆盖安装到小米 11。设备报告 `versionName=1.0.1`、`versionCode=1010040`，已安装 APK 的 SHA-256 与本机产物一致。

## Aura Player 1.0.2 同步 2026-12-10

- 在 PowerShell 7 使用 JDK 23、Android SDK 37.2 和项目 Wrapper，执行 `.\gradlew.bat --offline --console=plain --continue :app:testDebugUnitTest :app:assembleDebug`。426 项 Android 单测通过，失败、错误和跳过均为 0。另执行 `node --test .github/scripts/issue-triage.test.cjs`，17 项通过。
- QQ 相关用例覆盖原始行数偏移、远端总数、官方旧接口同偏移回退、普通搜索网页回退、歌词搜索及授权边界。独立库备份和迁移、LX 契约及脚本运行、播放遇错跳歌、导航和设置搜索的既有单测通过。
- `app/build/outputs/apk/debug/app-debug.apk` 通过 APK v2 签名和 ZIP 16 KiB 对齐检查。包名 `btm.m.ohmymusic`，版本名 `1.0.2`，versionCode `1020039`，最低 API 33，仅 `arm64-v8a`。SHA-256 为 `30ECEEDE5DC252C7F5AE5772859B13DB7E37C0D9AA3D131FA1A123F9A62ACA5A`。已核对 APK 中的 LX 运行时及英日词典。
- AGP 9.2.1 对编译 SDK 37.2 发出兼容性提示，实际构建成功。ADB 未列出真机。待核对同签名覆盖安装、账号及独立曲库保留、四种主页、LX 实流换源、歌词及小组件。

## 洛雪移动端兼容专项 2026-12-04

| 阶段 | 实测 |
| --- | --- |
| 基线 | `96b1eca` Debug 构建和 398 项单测通过。ADB 读到癞皮狗 QQ《七里香》暂停在 `2.598s`，OhMyMusic 同名条目为 `ERROR`。播放器面板显示服务商的客户端授权错误。文件哈希、目标条目与缓存一致性尚未确认。 |
| 逐路线诊断 | Debug 构建和 400 项单测通过。新增用例覆盖直接取链与替代路线区分、保留早期失败、脱敏摘要、两级容量和过期回调。 |
| 曲目契约 | Debug 构建和 403 项单测通过。验证网易云数值 ID、QQ 三类 ID、原版扁平字段、音质尺寸、按 ID 合并并发详情请求和拒绝不同 ID 的响应。 |
| 隔离运行时 | Debug 构建和 407 项单测通过。覆盖 40 秒共享预算、8 次尝试限制、相同 QuickJS 实例的连续回调、挂起 HTTP 取消、AES-128-ECB 已知向量及块长度校验。Android Binder 生命周期和真实慢响应留待真机验收。 |
| 录音匹配 | Debug 构建和 410 项单测通过。新增别名与合作署名、两轮搜索和原生 ID 去重、候选分差测试。伴奏、混音、现场版、时长差及不同 ISRC 负例通过。 |
| 网络与音质 | Debug 构建和 413 项单测通过。受控重定向验证了逐源 HTTP 授权、跨来源凭证移除和 DNS 地址拦截。音质用例覆盖「较高」映射到已知可用的 128k，以及目录与脚本声明无交集。实际音频格式由 Media3 提供。 |

### 安装和运行时回归

- 小米 11 的系统报告 Android 17。发行 APK 为 ARM64，版本名 `1.0.1`，版本号 `1010040`。v2 签名、ZIP 16 KiB 对齐和四个 ARM64 原生库的 ELF LOAD 段 16 KiB 对齐通过。覆盖安装后，主用户的 appId 和首次安装时间一致。设备与本机 APK 的 SHA-256 均为 `07D7270CDBF0FC66E4ED90C031C221F1D0EAE8249D8321A9D1A3D95716014BF3`。
- 最终 Debug 构建和 415 项单测通过，失败、错误及跳过均为 0。补充 RSA 无填充左补齐、Unicode MD5、CBC 密文、二进制 HTTP 回调以及超过旧 8 秒窗口的受控回调。挂起请求取消及 40 秒共享预算仍有单测覆盖。
- 临时 Android 用户中的两平台测试用脚本已经移除，主系统保留现有应用数据。正式对照需要相同平台条目、授权脚本文件和可确认的缓存状态。

### 受控完整录音回归

[录音夹具](tools/lx/authorized-recordings.js) 用于小米 11 的临时 Android 用户。脚本 SHA-256 为 `f0df4d2f052ff1b075a677acb4afdf28b3ef7e74a0fbe14662436f97c9590d5f`，导入前在设备上复核字节。夹具只识别标题、艺人和时长均符合的三首公开授权完整录音，经 HTTPS 返回文件，并为每次脚本取链使用新的查询值。脚本声明 `128k`。ADB 核实会话进入 `PLAYING` 并推进了位置，音频规格以 Media3 记录为准。录音作者 Kevin MacLeod（incompetech.com），使用 CC BY 3.0 原文件。 [Monkeys Spinning Monkeys](https://commons.wikimedia.org/wiki/File:Monkeys_Spinning_Monkeys_(ISRC_USUAN1400011).mp3) · [Sneaky Snitch](https://commons.wikimedia.org/wiki/File:Sneaky_Snitch_(ISRC_USUAN1100772).mp3) · [Fluffing a Duck](https://commons.wikimedia.org/wiki/File:Fluffing_a_Duck_(ISRC_USUAN1100768).mp3) · [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)

| 试次 | 已核实线路的诊断样本 | ADB 实播 | 从点播到首个 PLAYING 的中位数 / 最大值 |
| --- | --- | --- | --- |
| 网易云《Monkeys Spinning Monkeys》，同名专辑 | 1/1 网易云脚本取链、Media3 MP3 320 kb/s | 3/3 | 3.019 s / 3.024 s |
| QQ《Sneaky Snitch》，Mystery | 1/1 QQ 脚本取链、Media3 MP3 320 kb/s | 3/3 | 2.978 s / 3.013 s |
| 网易云《Fluffing a Duck》，Byte Revolution | 1/1 匹配到同专辑 QQ 条目。原脚本线路失败，QQ 脚本取链成功 | 3/3 | 2.971 s / 2.998 s |
| 网易云《Fluffing a Duck》，25 Years (Volume 2) | 1/1 QQ 候选进入人工核对，最终网易云官方流播放 | 3/3 | 0.898 s / 6.525 s |

每行的 3 次均通过 ADB 轮询看到了位置增长。线路列的分母是保存了完整尝试摘要的次数。官方流可能命中缓存，最后一行耗时只作观察。样本不足以估计 P95 或第三方脚本兼容率。旧版的 CC0 测试音、手动换源和这批完整录音使用不同夹具，结果分别记录。

```text
Playback 597 · wy
#1 source#1 wy STARTED 15ms
#1 source#1 wy REQUEST_QUALITY 15ms 128k INDEPENDENT_SOURCE
#1 source#1 wy JS_EXCEPTION 89ms 128k
#2 source#1 tx CATALOG_MATCHED 93ms
#2 source#1 tx REQUEST_QUALITY 93ms 128k INDEPENDENT_SOURCE
#2 source#1 tx URL_RESOLVED 104ms 128k
#2 source#1 tx MEDIA_OPENED 1272ms 128k
#2 source#1 tx AUDIO_FORMAT 1396ms MP3 · 48000 Hz · 320000 b/s
#2 source#1 tx PLAYING 2317ms
```

旧版 `96b1eca` 在同一台小米 11 上用单独的 CC0 夹具通过网易云、QQ 各一次直接取链，随后从 QQ 手动查到网易云同名专辑的 125 秒《Monkeys Spinning Monkeys》，切换官方流后播放位置增长。洛雪原版 v1.9.4 在临时用户中完成 APK 校验、安装和启动。按主用户现有配置复测的结果见下节。 [旧版使用的 CC0 音频](https://commons.wikimedia.org/wiki/File:440_Sine_wave.ogg) · [洛雪移动端 v1.9.4](https://github.com/lyswhut/lx-music-mobile/releases/tag/v1.9.4)

### 主系统现有音源复测

直接使用主用户已安装的癞皮狗 `26.10.94`、覆盖更新后的 OhMyMusic `1.0.1` 和 OhMyMusic 已配置的星海音乐源。两端保留现有缓存。小米 11 的 ADB Logcat 窗口未出现对应阶段日志，采用新版的脱敏尝试摘要与 ADB 媒体会话取证。

| 曲目与原平台 | 已核实的阶段 | 实播 |
| --- | --- | --- |
| 《七里香》，QQ | 星海线路把「较高」映射到已知可用的 `128k`。脚本 HTTP 有一次超时记录，随后收到 HTTP 200，最终被拒为 `AUTHORIZATION_DENIED / CLIENT_RESTRICTED`。网易云候选被过滤，QQ 官方媒体连接失败。 | OhMyMusic `ERROR`，位置 0。癞皮狗标为 QQ FLAC，已有会话从 1853 ms 增至 2515 ms。 |
| 《Monkeys Spinning Monkeys》，网易云 | 星海网易云直取 `flac`。HTTP 200，4764 ms 解析到 URL，5161 ms 进入 `PLAYING`，Media3 识别 FLAC 44.1 kHz。 | 位置从 0 增至 2943 ms。 |
| 《Sneaky Snitch》，QQ，Mystery | QQ 直取 `128k`，HTTP 504 后脚本失败。18505 ms 匹配网易云条目，替代请求经历 504、429 后收到 200，30983 ms 取链，31141 ms 进入 `PLAYING`。Media3 识别 MP3 128 kb/s。 | 恢复时位置从 2052 ms 增至 5115 ms，最终暂停在 8334 ms。 |

《七里香》的两端原始平台 ID、脚本 SHA-256、请求音质及冷缓存的一致性未确立。它属于服务商客户端授权与连接的现场证据。两首授权完整录音在主系统各试一次，用于按路线定位。三类正式 A/B 的有效样本均为 0，暂无法计算正式前后成功率及耗时差。复验仍需原版同源同条目的交错试次及缓存证据。真机慢请求取消、沙箱崩溃重建、官方账号权益、真实 DRM、歌词与最终 APK 的本地跳歌场景也需独立复验。

## 1.0.2 合入洛雪兼容 2026-12-10

- 合并 `feature/lx-mobile-compat` 后执行 `.\gradlew.bat --offline --console=plain --continue :app:testDebugUnitTest :app:assembleDebug`。ARM64 Debug 构建成功，443 项 Android 单测全部通过，失败、错误和跳过均为 0。Issue 自动处理的 17 项 Node 测试通过。
- QQ 歌手快照兼容测试验证旧数据仍可读，艺术家 MID 和别名可同时保存和读回。原有 QQ 目录分页、独立曲库、歌单、本地与云端播放管线及 LX 测试均随完整套件执行。其中播放管线使用本机单测和夹具验证。
- 合并构建在本机验证，依设备使用方要求本轮先完成离线调试。待后续同签名覆盖安装和主系统实流对照。

### LX HTTP 和运行时本机对照

- 本机执行洛雪移动端 v1.9.4 的原始 `fetchData`，仅用受控 fetch 和定时器替代 React Native 宿主。断言默认超时是 13 秒，显式 18 秒生效，默认 `Accept` 为 `application/json`，回调可获取重定向后的地址，且 HTTP 403 的 `ok` 为 `false`。 [洛雪移动端请求实现](https://github.com/lyswhut/lx-music-mobile/blob/c7ea485b7c4009fb708c043b4003269ddbe1b54f/src/core/init/userApi/request.js#L9-L105)
- OhMyMusic 补齐这些 HTTP 请求和回调语义。11.25 秒的回包夹具首次复现 QuickJS-KT 1.1.0 的 `QuickJsInterruptedException`，查实其原生计时使用单调时钟且涵盖异步等待。初始化及清理仍用 10 秒原生上限，`musicUrl` 与外层取链都使用 20 秒，同次回退仍共享 40 秒。 [QuickJS-KT 计时实现](https://github.com/dokar3/quickjs-kt/blob/7f9b064228a290012309b66bfca10698189ebce6/quickjs/native/common/quickjs_interrupt.c#L17-L75)
- JNI QuickJS JVM 回归中，慢回包在 11.259 秒完成，忙循环取消用例在 0.257 秒完成，挂起 HTTP 取消用例在 0.126 秒完成。回调覆盖 HTTP 200 和 403。受控重定向及逐源公网 HTTP 的用例继续验证跨来源凭证移除和默认拒绝规则。完整 Android 单测 447 项全部通过，ARM64 Debug 构建成功。
- 历史设备对照已经核对 QQ《七里香》的 MID 为 `004Z8Ihr0JIu5s`。使用方确认癞皮狗走脚本取链，OhMyMusic 的星海音乐源在 `flac` 请求中仍曾收到 `CLIENT_RESTRICTED`。服务商的具体判定条件、两端脚本 SHA-256、新版 Android 实播均待验证。网易云直取、QQ 直取及跨平台的本轮有效真机对照各为 0，暂无成功率或耗时可比较。

### 1.0.2 签名包校验

- `.\gradlew.bat --offline --console=plain :app:assembleRelease` 完成 R8、Lint Vital 和打包。首次 Release 的 Lint 分析器在处理 `LxContract.kt` 时异常退出，最终使用默认参数重新分析和构建均成功。
- `app/build/outputs/apk/release/app-release.apk` 的包名为 `btm.m.ohmymusic`，版本名为 `1.0.2`，versionCode 为 `1020039`，最低 API 33，仅包含 `arm64-v8a`。v2 证书与此前在小米 11 上核验过的发行包一致。APK ZIP 和四个原生库的 ELF LOAD 段均通过 16 KiB 对齐检查，包内已核对更新后的 LX 运行时。
- 最终 APK 的 SHA-256 为 `C6FF458DFC8F9C16190AFFEFB00A1B6CAEDF4FB3AC83A9BB2D7D78117C6C97E2`。
- 通过无线调试在小米 11 主系统（Android 用户 0）执行 `adb install -r --user 0 --no-incremental`，从 `1.0.1` 升级到 `1.0.2`（`1020039`）。安装成功，设备 APK 哈希与本机一致，应用 ID、首次安装时间和用户数据目录标识均保持一致。本次验收覆盖安装。账号与曲库状态、官方和本地播放、歌词、手动换源、失败跳歌及三组实流对照待验证。

## 酷我、酷狗、咪咕同曲目录 2026-12-10

- 对照洛雪移动端 v1.9.4 的目录字段及同曲流程。主机以普通游客 HTTPS 请求验证三个目录都能返回元数据。酷狗网页搜索返回周杰伦《七里香》同名专辑的 299 秒录音，包含真实 Audioid 和无损哈希。酷我游客搜索返回同名其他版本，检查前 100 条未发现此前在癞皮狗中核对的酷我原版 ID `94237`。咪咕按歌名搜索的第一页未核实到周杰伦的同名原版。 [洛雪同曲流程](https://github.com/lyswhut/lx-music-mobile/blob/c7ea485b7c4009fb708c043b4003269ddbe1b54f/src/utils/musicSdk/index.js#L62-L173)
- 咪咕匿名搜索使用网页目录返回的分组条目。详情探针验证 `resourceinfo.do` 返回曲目时长、内容 ID、版权 ID 和歌曲 ID。仅在内容及版权标识均匹配时补齐时长。缺少可核实时长的候选只能进入人工确认。目录请求均使用游客访问，无平台账号凭证或客户端签名。
- 执行 `--continue :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`。451 项 Android 单测和 17 项 Issue 脚本测试通过。新增回归覆盖酷我版本冲突、酷狗 Audioid 与档位哈希、咪咕相邻版本分组和详情标识验证。
- 小米 11 主系统通过无线同签名覆盖安装。签名 v2、包名、ARM64 和 ZIP 16 KiB 对齐均通过，版本为 `1.0.2`（`1020039`）。设备与电脑 APK SHA-256 一致，均为 `54BB69BBDDCF09212BB50EF4E549BACE6B13F39FDB39B252EE1D2770DE44C75F`，原用户数据目录保留。
- 使用主系统现有 QQ 原版《七里香》和星海 v3.2.23，无新增单曲节点。播放会话 31 记录同一脚本的 `tx REQUEST_QUALITY flac → HTTP_RESPONSE 200 → JS_EXCEPTION`，随后 `kg CATALOG_MATCHED → REQUEST_QUALITY flac → HTTP_RESPONSE 200 → RETURNED_URL_REJECTED / HTTPS_REQUIRED`。网易云、酷我、咪咕均记录 `CATALOG_FILTERED`，QQ 官方备用线路记录 `MEDIA_CONNECTION_FAILED`。目标曲目在实播观察窗口未进入 PLAYING，复核时进度为 0。
- 队列自动前进后的《止战之殇》属于独立会话 13。咪咕候选经星海取链后进入 PLAYING，Media3 实测为 MP3 44.1 kHz、128 kb/s，请求档位为 `flac`。该会话验证可自动续试后续平台，未计入《七里香》的播放结果。

## 聚合音乐首页 2026-12-10

- 在 PowerShell 7 执行 `.\gradlew.bat --offline --console=plain --continue :app:testDebugUnitTest :app:assembleDebug`。454 项 Android 单测通过，失败、错误和跳过均为 0。新增 3 项单测覆盖精选优先选有封面的歌单、跨平台交错与去重、无封面回退和重试保留内容。扩展目录单测确认关闭云端时发现和搜索均在联网前终止。
- 三份语言资源已解析并核对新增界面文案。Debug APK 为 `btm.m.ohmymusic` 1.0.2、`arm64-v8a`，通过 v2 验签与 16 KiB ZIP 对齐检查。SHA-256 为 `FC5EB0B161C1C818A28EC7EF76DB63B54461F2A4349BEC486F6C6047045A285C`。
- ADB 未列出安卓设备。真机待验收首屏和横滑、长标题和点击区域、Hyper / Material / One 深浅主题、游客实网单平台重试、关闭云端切回本地，以及歌单、榜单、专辑、搜索、独立音乐库和最近播放跳转。

### 小米 11 USB 验收

- 在 `083f732` 执行 `.\gradlew.bat --offline --console=plain :app:assembleRelease`，R8、Lint Vital 和打包通过。ARM64 安装包使用原发行证书，验证 APK v2 签名及 16 KiB ZIP 对齐。
- 小米 11 的 Android 用户 0 完成同签名覆盖安装。包名、版本 `1.0.2`（`1020039`）、首次安装时间和数据目录标识保持一致。设备与本机 APK 的 SHA-256 均为 `C6360772594B3F1B8053475E30B844CB7617F83959C88C8F1BF2BA4A61A2F0EB`。
- 首屏可看到网易云完整精选卡和右侧 QQ 卡片的一部分，长歌单名在卡片底部换行。点击两张卡分别打开对应游客歌单，榜单「飙升榜」和新发行「声音的隐喻」进入对应详情。推荐歌单显示网易云、QQ 的交错顺序及真实封面。最近播放打开历史曲目，顶部独立音乐库和底部多平台搜索分别进入现有页面。
- Hyper、Material、One 各测一遍浅色和深色。六种组合的聚合首页均显示精选、最近播放、推荐歌单及工具栏入口，屏幕取样确认背景模式。测试后恢复原来的 Hyper 和跟随系统设置。
- 单平台错误重试与关闭云端由本机单测覆盖。真机继续使用原来的云端设置，保留现有在线播放队列。

### 两列最近播放预览

- Debug、Release 构建和 454 项 Android 单测通过。在 SQLite 中用 0、2、8 条历史验证预览取最近六条，完整历史保留全部记录。
- 发行签名与手机原证书一致，ARM64 APK 通过 v2 签名及 16 KiB ZIP 对齐。SHA-256 为 `D444E5818C30EB40D73E5A6E4293202C458D9C035650592DF4329CAEFBF9F7F7`。
- 小米 11 首次返回 `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`，复核时旧版仍在。用户确认重试后，同签名覆盖安装成功，设备 APK 哈希与本机一致，数据目录和首次安装时间保持一致。
- 真机核对最近播放预览共六首，左三首、右三首。从左列向下读完再读右列，顺序与完整历史的前六首一致。点击标题打开完整历史，返回后停留在聚合首页。

### 最近播放横滑与发现列表

- Debug、Release 构建及 456 项 Android 单测通过。新增用例验证四个发现列表路由及按平台独立重试。用 22 条 SQLite 历史验证首页取最新十八条，完整历史仍读取全部记录。
- ARM64 安装包通过原发行证书、v2 签名及 16 KiB ZIP 对齐核验。SHA-256 为 `F81D423D47013FFC92F356408C9DA77B01AC4C9350692758177A6A97BC6D51BA`。
- 小米 11 解锁后完成同签名覆盖安装，设备 APK 哈希与本机一致，数据目录标识和首次安装时间保持一致。
- 真机确认最近播放首页仍是左三首、右三首，横滑后可见后续曲目，箭头打开完整历史。精选、推荐、排行榜和新发行的箭头均打开对应列表，各列表首项均进入原有目录详情。验收后返回聚合首页。

## 1.0.2 主线集成 2026-12-10

- 合入前以 `d36f5c4` 核对 1.0.2 集成源码。Git 合并预演无冲突，结果树与候选分支一致。
- 使用 PowerShell 7 重跑 `.\gradlew.bat --offline --console=plain --continue :app:testDebugUnitTest --rerun :app:assembleDebug`，456 项单测和 ARM64 Debug 构建任务通过。另执行 `node --test .github/scripts/issue-triage.test.cjs`，17 项通过。
- 同代码的发行签名 APK SHA-256 仍为 `F81D423D47013FFC92F356408C9DA77B01AC4C9350692758177A6A97BC6D51BA`，复核 v2 签名及 16 KiB ZIP 对齐通过。小米 11 的覆盖安装和首页交互见前节真机记录。

## GitHub Releases 应用内更新

- 使用 PowerShell 7 执行 `.\gradlew.bat --offline --console=plain --continue :app:testDebugUnitTest :app:assembleDebug`。459 项 Android 单测及 ARM64 Debug 构建通过。用例覆盖数字版本比较、预发布、同版本、草稿和无效附件。
- 将 OhMyMusic 公开 Releases 响应交给编译后的应用解析器，实测识别 `1.0.2` 和 `OhMyMusic-1.0.2-arm64.apk`，读出发布说明及附件摘要。以 1.0.1 为当前版本时可检测到更新，以 1.0.2 为当前版本时识别为同版本。
- 本轮 ADB 无设备。待验收启动提醒、手动检查、关闭云端、下载进度、APK 校验及系统安装确认。

### 1.0.2 更新功能安装包

- 以 `7342f5d` 构建，显示版本为 1.0.2，内部版本号由 `1020039` 递增为 `1020040`。459 项 Android 单测、Debug 与 Release 构建通过。
- 核对 `OhMyMusic-1.0.2-arm64.apk` 只包含 ARM64，最低 Android 13，包含 OhMyMusic 的 GitHub Releases 更新地址。原发行证书、v2 签名和 16 KiB ZIP 对齐通过。
- 从公开下载地址重新下载并核对，SHA-256 为 `ABBF661A90650B79E6151B8D4849998386DD1D25F76D2B3A3660C1DBA6FEEA46`，与本机签名包一致。清理旧附件后复核该发布只有一个上传附件，即同名 APK。 [GitHub 发布页](https://github.com/mmdd211/OhMyMusic/releases/tag/1.0.2)

## 同步 AuraPlayer ec0b257

- 在 PowerShell 7 使用 JDK 23、Android SDK 37.2 与 Gradle Wrapper 执行 `.\gradlew.bat --offline --console=plain --continue :app:testDebugUnitTest :app:assembleDebug`。465 项 Android 单测通过，失败、错误和跳过均为 0。`node --test .github/scripts/issue-triage.test.cjs` 的 17 项通过。
- 首页横幅用例以编码器补齐默认样式后的配置核对往返序列化，同时验证自定义高度和旧配置。测试继续覆盖聚合启动偏好、独立曲库、LX 播放策略、QQ 分页与 GitHub Releases 更新解析。
- `app/build/outputs/apk/debug/app-debug.apk` 通过 v2 签名及 ZIP 16 KiB 对齐核验。包名 `btm.m.ohmymusic`、版本名 `1.0.2`、versionCode `1020040`、最低 API 33，仅 `arm64-v8a`。核对了 LX Service 的隔离标记、两种启动图标入口、文件提供器和包内资源。SHA-256 为 `23046CFE6A59863BE34FC5D70B6C7D4E77FD6A313F2B7DCDB2F56D45A51462C1`。
- ADB 和无线调试发现均未列出设备。系统歌词通知、蓝牙与 ColorOS 输出、图标切换、工坊服务及日常播放仍待真机复验。Android Gradle Plugin 9.2.1 对 SDK 37.2 报兼容性提示，构建完成。

## 工坊名称与签名测试包

- 核对简中模板及 APK 中的英文 Workshop 和日文「工房」。上游仓库名与地址仍由原仓库配置提供。
- 465 项 Android 单测、ARM64 Debug 和 Release 构建通过。Release 构建中的 Mochi 0.3.0 已改用 MaterialKolor 6.1.0 的两处类路径，核对了六个调色方案构造函数及改写后的方法引用。
- 签名包为 `app/build/outputs/apk/release/app-release.apk`，包名 `btm.m.ohmymusic`，版本 `1.0.2`（`1020040`）。已与历史发行证书指纹核对，v2 签名、ARM64 和 ZIP 16 KiB 对齐通过。SHA-256 为 `3B31A0EB06F38D3B3119A8DA0F098B68F32FCE6BBAFE9B9FCE3AFDB99D5EC148`。

### 小米 11 覆盖安装与阶段验收

- Android 主用户从 1.0.2（1020040）执行同签名覆盖安装。设备上的 APK SHA-256 与上节签名包一致，首次安装时间、应用数据目录及版本号一致。
- 安装前后均看到网易云登录状态及同一歌单的 482 首计数。QQ 两次均提示登录，QQ 会话保留暂无可验证的已登录基线。
- 独立库安装前后均显示 6 首收藏及 67 首最近播放。自建歌单区复核只有「新建歌单」入口，缺少可对照的既有歌单。
- 重连后用现有 CC BY 3.0 录音夹具测试网易云《Fluffing a Duck》（Byte Revolution）。指定夹具时，原平台脚本按预期失败，QQ 同曲匹配及 128k 取链成功。设备将 `upload.wikimedia.org` 解析到 `198.18.0.147`，媒体地址被现有网络策略拒绝，诊断记录 `MEDIA_URL_REJECTED` 和 `ADDRESS_BLOCKED`。
- 恢复按播放策略后，Media3 进入 `PLAYING`，最终线路为同曲的网易云 30 秒试播。完整录音的自动回退实播待在能解析到公网地址的网络复测。已移除临时 QA 音源和下载文件，并恢复手机原输入法。
- 用户完成 QQ 音乐官方登录后，建立临时空歌单并用同一 SHA-256 的 APK 再次覆盖。覆盖后首次安装时间和版本号一致，云端仍显示 QQ 账号，QQ 设置仍提供重新登录及退出登录。独立库保留临时歌单，验收后已删除该歌单并确认列表中不再显示。录音域名仍解析到 `198.18.0.147`。

### 移动数据下的自动换源复测

- 小米 11 切到移动数据时仍解析到 `198.18.0.147`。用户暂停手机代理后，`upload.wikimedia.org` 解析到公网地址。在已安装的原签名包中重新导入并核对录音夹具 SHA-256，将夹具移到首位，保留自定义音源优先策略，冷启动后从最近播放点播网易云《Fluffing a Duck》（Byte Revolution）。
- `Playback 51` 记录网易云脚本 `JS_EXCEPTION`，随后自动匹配 QQ 同曲条目，依次出现 `CATALOG_MATCHED`、`URL_RESOLVED`、`MEDIA_OPENED`、`AUDIO_FORMAT` 和 `PLAYING`。QQ 线路在 4.963 秒进入播放。播放器总时长为 1:07，ADB 确认原曲身份保留且播放推进到 34.285 秒，超过此前 30 秒试播。夹具请求 128k，Media3 报实际音频为 MP3、48 kHz、320 kb/s。
- 复测结束后移除临时夹具和下载文件，核对原有音源仍在。合入前以 PowerShell 7、JDK 23 和 Gradle Wrapper 复跑 465 项 Android 单测及 ARM64 Debug 构建。`node --test .github/scripts/issue-triage.test.cjs` 共通过 17 项。

## 1.0.3 发布候选验收

- 小米 11 的 1.0.2 签名包打开「工坊」，加载 Aura 官方插件仓库，切换到「音源导入」类别后看到多条音源并可打开详情。未安装第三方音源。
- 播放授权测试曲后熄屏，系统进入 `Dozing`，Media3 仍为 `PLAYING`，位置由 11.922 秒推进到 17.936 秒。同一曲目在熄屏时收到媒体暂停键，状态转为 `PAUSED`。唤醒后可见锁屏媒体卡片。
- 「超级岛歌词」检测到 HyperOS 3 协议 v3，焦点通知权限已开启。用应用内「发送测试歌词通知」，在系统通知服务中核对到 `aura.hyper_island_lyrics_v2` 通道的活动通知。本次覆盖测试通知投放。
- 1.0.2 在发布前的「软件更新」页成功读取公开发布记录，并显示「已是最新版本」。
- 使用 PowerShell 7、JDK 23 和 Gradle Wrapper 执行 `:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`，465 项 Android 单测、Debug 和 Release 构建通过。17 项 Issue 脚本测试通过。
- `OhMyMusic-1.0.3-arm64.apk` 为 ARM64、最低 API 33、包名 `btm.m.ohmymusic`、`versionCode 1030041`。发行证书与 1.0.2 一致，v2 签名和 ZIP 16 KiB 对齐通过。SHA-256 为 `A1763A33E2368A9A2810C7EDA2972E83CF6E765DD64C97991AE8719F2A01FEAD`。
- 小米 11 从已验收的 1.0.2 覆盖安装 1.0.3，设备与本机 APK 哈希相同，首次安装时间一致。覆盖前后网易云和 QQ 均在登录状态，独立库均有 6 首收藏、69 首最近播放，自建歌单区均为空。
- 发布标签 `1.0.3` 对应 `b1b4749`。从公众下载地址读取 APK，重新计算的 SHA-256 与本机和小米 11 一致。用编译后的应用更新解析器读取公开 Releases 响应，能为 1.0.2 选出 1.0.3，并判断已安装的 1.0.3 为同版本。小米 11 的 1.0.3「软件更新」页显示「已是最新版本」。1.0.2 客户端内下载并调起安装器的全过程仍待复验。 [GitHub 预发布](https://github.com/mmdd211/OhMyMusic/releases/tag/1.0.3)

## M 形桌面图标

- 检查全部 24 张 PNG。圆角方形和圆形资源覆盖五个密度，四角透明，两个音符头镂空，浅色和深色轮廓一致。固定浅色、固定深色和设置预览使用相同的对应图案。
- 执行 `--offline --continue :app:testDebugUnitTest :app:assembleDebug`，465 项单测通过，含系统、浅色和深色选择逻辑。核对 APK 中昼夜资源、桌面入口的图标引用和 24 张 PNG 的逐像素一致性。
- `app/build/outputs/apk/debug/app-debug.apk` 为 `btm.m.ohmymusic`、ARM64、最低 API 33，通过 v2 签名和 ZIP 16 KiB 对齐检查。SHA-256 为 `43771C436AF1CAE8265F99BBAE31C54CA950F2BBE2BC7EFF003BE029D01D8CC3`。
- 执行 `--no-daemon --offline :app:assembleRelease`，签名包归档为 `app/build/outputs/apk/release/OhMyMusic-1.0.3-arm64.apk`，为 `btm.m.ohmymusic`、版本 `1.0.3`（`1030042`）、ARM64、最低 API 33。发行证书 SHA-256 与已发布 1.0.3 一致，v2 签名和 ZIP 16 KiB 对齐通过。包内 24 张启动图标与工作区资源逐像素一致，浅色和深色桌面入口分别引用对应的普通与圆形资源。APK SHA-256 为 `1886E25C71465AE8EBAB5606A713716E53C0BD241223A45395F28B119B6A9680`。
- 2026-12-26 更新现有 `1.0.3` GitHub 预发布附件并补充图标说明，保留原标签 `b1b4749` 和预发布状态。公开 API 报告的同名附件大小为 16,749,112 字节，SHA-256 摘要与本地一致。从公开下载地址取得的 APK 重新计算哈希也一致。本次保持 `versionName`、`versionCode` 和发行签名不变；已有 1.0.3 需手动覆盖安装，应用内更新不会为同版本图标更新单独提示。未连接真机，尚未验收该包在设备上的安装与桌面显示。
- 2026-12-27 保持 `versionName` 为 `1.0.3`，将 `versionCode` 从 `1030041` 提高至 `1030042`。更新器及设置预览按版本名与构建号比较，从 Release 说明中的隐藏标记读取同版本构建号，并从用户可见更新说明中清除该标记。467 项 Android 单测全部通过，Debug 和 Release 构建成功。发行证书、ARM64、最低 API 33、v2 签名及 ZIP 16 KiB 对齐均核对通过。
- 新 Release APK 替换至同一个 `1.0.3` GitHub 预发布附件，大小为 16,749,112 字节，SHA-256 为 `1886E25C71465AE8EBAB5606A713716E53C0BD241223A45395F28B119B6A9680`。新更新器的单测确认可识别 `1030041 → 1030042`，旧 `1030041` 客户端仍只比较版本名，需要手动覆盖一次。安装校验要求 APK 构建号高于已安装版本。真机安装和应用内更新实测待验收。
- ADB 未发现设备。小米桌面的图标裁切、系统主题切换时的桌面刷新和应用内预览待真机复验。

## 洛雪兼容加固 2026-12-29

- 核对 `upstream/main` 为 AuraPlayer `v1.0.3`（`8b3804f`），比 `ec0b257` 多 11 个提交。上游工坊协议不包含 QuickJS 或洛雪 `musicUrl`，当前周期按 [DECISIONS.md](DECISIONS.md) 暂缓合并，继续保留 Media3 和现有洛雪管线。
- 洛雪运行时增加 `body` 与 `formData` 二进制值的主机编码，SourceNetwork 解码并保留原始字节；JSON、表单和 multipart 请求统一受 128 KiB 请求体、64 个表单字段及单段大小限制。脚本取消请求会调用宿主 abort 并丢弃迟到回调。
- 新增 Host/运行时测试覆盖二进制 body/formData、multipart 文件名与内容类型、超限拒绝、非法 base64、取消、关云拒绝、带凭证 URL 拒绝、DNS 私网过滤、重定向到私网、跨源 307 请求体拒绝、跨源凭证剥离、二进制响应、Cookie/系统代理隔离、脚本更新失败保留上一版、改版清除独立播放授权、重复候选去重和单曲循环失败时关闭循环。
- 执行 `.\gradlew.bat --no-daemon --offline --continue :app:testDebugUnitTest :app:assembleDebug`：482 项单测全部通过，0 失败、0 错误、0 跳过；Debug 构建成功。执行 `node --test .github/scripts/issue-triage.test.cjs`：17 项全部通过。
- 构建产物 `app/build/outputs/apk/debug/app-debug.apk` 通过 APK v2 签名和 ZIP 16 KiB 对齐核验。包名 `btm.m.ohmymusic`、版本名 `1.0.3`、versionCode `1030042`、最低 API 33、仅 `arm64-v8a`。SHA-256 为 `9471CF67FE5DF29C4199AE5B341708A3F476CF50A2C0253214955FF34907B7B2`。
- ADB 当前未列出设备。小米 11 上的本地/HTTPS 授权脚本导入、初始化、排序、启停、更新回滚、删除、四模式共享、真实授权录音直取及跨平台换源、播放中失败恢复、后台续播、关云后取消和账号/曲库保留仍待真机验收；本分支不因主机测试通过而合入 `main` 或发布。
