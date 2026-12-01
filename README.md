# OhMyMusic

OhMyMusic 是基于 [AuraPlayer](https://github.com/ColdP/AuraPlayer) 的独立 Android 音乐播放器，包名为 `btm.m.ohmymusic`，要求 Android 13+ 和 ARM64。它沿用上游的 MIUIX、Backdrop 和 Media3，并提供匿名多平台搜索、独立 SQLite 曲库、洛雪兼容音源和全局换源。设备与账号验收状态见 [PROGRESS.md](PROGRESS.md)。

从 [AGENTS.md](AGENTS.md) 开始阅读仓库约定。构建、签名与同步上游的步骤见 [TESTING.md](TESTING.md)。本项目沿用 [AGPL-3.0](LICENSE)，并保留 [上游版权与第三方归属](NOTICE.md)。

## 上游 AuraPlayer 文档

以下原项目介绍和语言版本保留其原有项目链接。

<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Aura Player 图标" width="128">
</p>

<h3 align="center"><strong>Aura Player</strong></h3>

<p align="center">基于 MIUIX 与 Backdrop 的开源 Android 本地与云端（网易云音乐 / QQ音乐）播放器。</p>

<p align="center">
  <strong>简体中文</strong> |
  <a href="README_en.md">English</a> |
  <a href="README_ja.md">日本語</a>
</p>

<p align="center">
  <a href="https://github.com/ColdP/AuraPlayer/releases">发布版本</a> |
  <a href="https://t.me/AuraPlayer39">Telegram 群组</a> |
  <a href="https://qm.qq.com/q/swThZQLJi8">QQ 群：2157080278</a>
</p>

<p align="center">
  <img src="https://img.shields.io/github/v/release/ColdP/AuraPlayer?style=flat-square" alt="发布版本">
  <img src="https://img.shields.io/badge/Platform-Android-green?style=flat-square&logo=android" alt="平台">
  <img src="https://img.shields.io/badge/minSdk-33-blue?style=flat-square" alt="最低 SDK">
  <img src="https://img.shields.io/badge/targetSdk-37-blue?style=flat-square" alt="目标 SDK">
  <img src="https://img.shields.io/badge/License-AGPL--3.0--or--later-yellow?style=flat-square" alt="许可证">
</p>

## 项目简介

Aura Player（包名 `btm.m.auraplayer`）是一款面向 Android 13（API 33）及以上的音乐播放器，结合 MIUIX 界面组件、Backdrop 玻璃材质与 Media3 音频引擎，同时支持纯离线本地播放与可选的网易云音乐、QQ音乐在线服务。

当前源码版本以 [app/build.gradle.kts](app/build.gradle.kts) 中的 `versionName` 为准，README 不重复维护版本号。下载与更新说明请查看 [Releases](https://github.com/ColdP/AuraPlayer/releases)。

本次正式版更新说明见 [1.0.1 发布说明](RELEASE_NOTES_1.0.1.md)。

## 功能

### 本地媒体库与首页

- MediaStore 本地音乐扫描与权限管理，支持歌曲、本地歌单、专辑、艺术家分类浏览，以及收藏与播放历史。
- 适配 Retro Music 首页结构：欢迎区、快捷入口、最近添加、推荐封面拼图、热门与最近艺术家及专辑，支持首页板块自由排序与不规则封面比例自适应。
- 支持自定义首页横幅图片、视频及动态照片（Motion Photo）播放与导出，并提供横幅动态取色与概览浮层。
- 支持文件夹黑白名单、按文件名规则屏蔽与已屏蔽歌曲管理、最小时长过滤、通过系统文件选择器手动导入单曲（单次最多 20 首）、全量/增量文件夹扫描、持久化排序、下拉刷新与分类搜索。
- 采用自适应响应式布局：紧凑歌曲行与 `44dp` 封面；支持自由小窗、分屏、横屏分栏与大屏多列布局并保留系统字体缩放。

### 云端音乐（网易云音乐 / QQ音乐）与缓存下载

- **官方直连与多账号管理**：网易云音乐（`music.163.com`）与 QQ音乐（`y.qq.com`）默认均支持通过官方 HTTPS 页面直接登录，无需部署后端或手动复制 Cookie；会话凭证使用 Android Keystore 加密存储，两者均支持多账号保存、切换、删除及 Cookie 查看/复制，退出登录或更换服务地址时自动清除当前会话。
- **可选自建 API**：支持在各自的“高级连接设置”中接入自建 [NeteaseCloudMusicApiEnhanced](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced)（含短信验证码登录，`server/` 目录提供可直接启动的 Node.js 与 Docker Compose 配置）或 [jsososo/QQMusicApi](https://github.com/jsososo/QQMusicApi) 服务。
- **云端首页与心动模式**：首页内容可选本地、网易云音乐或 QQ 音乐；两个云端首页均提供可刷新的单曲推荐。网易云音乐还支持「我的关注」和心动循环：登录后播放网易云歌曲，可从播放器循环按钮切入心动模式；退出时恢复原队列和进度，也可在网易云音乐设置页关闭该档位。
- **云端展示筛选与纯本地模式**：在“设置 → 功能”中，通过“云端内容显示”选择 `网易云音乐 / QQ音乐 / 全部显示`，通过独立的“云端搜索内容”选择 `网易云音乐 / QQ音乐`；QQ音乐的个人歌单位于推荐歌单上方。同一卡片中可一键开启“关闭所有云端功能”，隐藏云端入口、终止云端任务并清理队列中的云端曲目，使应用成为纯本地播放器。
- **云端浏览与详情**：支持推荐内容、网易云听歌报告（横向切换统计周期与下拉刷新）、发现专辑、分类排行榜（统一卡片样式与 VIP 歌曲角标开关）、歌单与曲目分页加载、分类搜索、专辑与艺术家详情及音质切换（部分高级特性以网易云接口返回为准）。
- **下载与解码**：通过系统下载器按所选音质下载，WorkManager 在后台完成 NCM 解码及 FLAC / MP3 标签与封面写入，保存至 `Music/Aura Player`（实际可下载音质以账号权限与网易云返回为准）。
- **缓存与省流管理**：封面缓存上限 `128 MiB`，元数据缓存上限 `16 MiB`，云端播放音频缓存上限 `512 MiB`；支持云端网络策略与预加载优化以减少移动数据流量消耗，可在“设置 → 网易云音乐 → 缓存”中分类查看与清理。

### 播放界面、歌词与歌词分享

- **Media3 播放与手势**：支持后台播放与媒体通知、0.5–3 倍速、定时关闭、音量控制、模糊背景拖动排序队列、左右滑切歌、迷你播放器与全屏连续展开/下滑收起及预测性返回。
- **桌面小部件与挖孔屏环形指示器**：提供 `2×2`、`4×1`、`4×2`、`4×3`、`4×4` 播放器小部件与 `4×4` 封面小部件（支持主题取色与小米小部件更新）；支持前置摄像头挖孔环形指示器，可展示歌曲进度、音量、音频电平或睡眠定时器，并支持应用外悬浮与横屏自动隐藏。
- **播放器外观与封面主题**：支持极光、模糊极光、模糊、单色、全屏、Material 与 One 播放页主题，提供雪/雨氛围特效、炫光进度条（Hyper / One）、**方形 / 3D Coverflow / 平铺封面墙**三大封面样式（支持横屏自动切换 Coverflow、可调平铺中心停留切歌时长、无模型陀螺仪 3D 体感视差与倾斜灵敏度调节）、沉浸式封面（底部羽化与屏幕圆角收起过渡）、**Apple Music 动态封面与艺术家艺术字/肖像**（专辑、艺术家与播放页自动加载动态视觉与 Wordmark Logo）、8 种切歌封面动效、歌词常亮与沉浸式自动隐藏控件。
- **12 款风格化歌词主题与 3D 东京漫步**：内置多款 AGSL 着色器动态背景与“3D 东京”三渲二卡通渲染东京街景，支持“城市漫步”模式自动无缝切换与涩谷十字路口、东京塔、新宿不夜街、浅草仲见世、台场彩虹湾等场景及跟随系统/手动 6 种时段选择。
- **实验性功能**：
  - **空间歌词效果**：基于陀螺仪驱动的多层歌词 3D 景深视差，支持倾斜灵敏度调节。
  - **空间封面效果**：端侧运行深度估计与前景抠图，将平面专辑封面渲染为随陀螺仪倾斜的多层 3D 空间封面，支持倾斜灵敏度调节、**硬件加速开关**（骁龙 8 Elite 及以上支持 QNN NPU / GPU 加速）并**以专辑标题和专辑艺术家为单位自动复用空间缓存**；提供缓存管理、全屏陀螺仪预览，以及按需下载的 `arm64-v8a` ONNX Runtime / QNN 运行库与深度/抠图模型管理页（不内置于 APK 以控制安装包体积）。
  - **Aura Sing 端侧伴唱**：基于共享 `ONNX Runtime 1.31.0` 实现本地流式人声/伴奏分离，内置极速轻量的 `KUIELab B Vocals`、`UVR Inst HQ 4`、`Kim Vocal 2`（MDX-Net）与高精 `HTDemucs INT8 / FP16` 模型按需下载，支持播放页实时伴唱比例调节与双轨频谱显示、**硬件加速开关**（支持骁龙 8 Elite 及以上 QNN NPU / GPU 自动测速选优）以及多选自由组合导出分离后的无损 WAV / ZIP 音轨文件。
  - **背屏控制与歌词**：支持配合 Root 或 Shizuku 在副屏/背屏启动独立播放与歌词界面（支持 AMOLED 纯黑、歌词间距与背屏常亮开关）。
- **多源与 LLM AI 歌词翻译**：集成网易云、QQ 音乐、酷我、酷狗、LrcLib、AMLL 与 TTML Hub 歌词；支持逐字、翻译、发音、对唱、边缘渐隐模糊、点击跳转与浏览焦点 3 秒自动回位、主歌词与翻译/音译独立字号缩放，并内置 **OpenAI 兼容 LLM AI 歌词翻译**（支持自动语言识别规则、缓存管理与原始返回记录排查）。
- **歌词分享工作室**：内置经典版式（Aura Mesh、Cinema、Paper、Polaroid、Vinyl、Swiss 等 12 款）与全量 **12 款歌词主题模板**（共 24 款；歌词主题采用通透无框无胶囊排版），支持明暗模式切换、字体、自定义背景、胶片滤镜、行距、圆角、导出画质选择以及选中 **3D 东京** 时以模糊动画展开时段、东京场景与雪/雨天气下拉调节并导出图片。

### 音效引擎、标签编辑与更新

- **内置 DSP 音效**：提供 15 个内置音效预设（原音忠实、温暖、通透、低音等）、分频段均衡器预设与自定义参数调节（多段均衡器、前级增益、自动增益保护、立体声宽度、低域交叉馈送、谐波染色与动态压缩），内置多种自定义音效可视化视图，支持音频淡入淡出、“始终保持播放”、Android 原生“上一首”行为（超过 3 秒返回开头）与 **USB 独占输出**（绕过系统混音器与重采样，通过原生 `usbdevfs` 等时传输直通外接 UAC 1.0 / UAC 2.0 USB DAC）。
- **预设分享**：支持通过 JSON 文件、JSON 文本或 ZXing 二维码导入、导出与分享音效预设。
- **本地标签与音频详情**：基于 `jaudiotagger`，支持查看本地音频详情（编码、格式、采样率、位深、码率）与编辑歌曲标题、艺术家、专辑、专辑艺术家、发行日期、年份、音轨号、作曲、作词、注释与内嵌封面（写入前需通过系统文件写入授权）。
- **应用内更新检查**：支持从设置页面检查 GitHub Releases 最新版本与更新日志。

### 外观定制与多语言

- 支持 **Hyper / Material / One** 三套界面风格，基于 MIUIX 0.9.4、Material 3 Expressive 规范及 OneUI_Kit 构建；支持浅色、深色、跟随系统、Monet 动态取色（经典 2021 / 表现力 2025 规范、Monet 曲线、全局 Oklab 色彩模式、按播放页主题独立配色、One UI CIELAB 语义色、多种调色板及自定义颜色）、带动态功能卡片的 OOBE 首次启动引导与全局“停用高级材质”纯色回退开关。
- 支持 HyperOS 悬浮、HarmonyOS 悬浮、液态玻璃、Material 与 One UI 底部导航样式；玻璃风格支持自定义模糊、不透明度、折射、高光与色散等材质参数。
- 内置简体中文、English、日本語三语界面及完整多语言法律文档（用户协议、免责声明、隐私政策），可参考 [languages/example.json](languages/example.json) 扩展翻译。

## 兼容性与要求

| 项目 | 说明 |
| --- | --- |
| 最低版本 | Android 13（API 33） |
| 编译 / 目标 SDK | API 37 |
| 支持架构 | `arm64-v8a`（空间封面与 Aura Sing 所需的 ONNX Runtime、QNN NPU 运行包及模型按需下载） |
| 权限用途 | `READ_MEDIA_AUDIO`（本地库与标签）、`INTERNET`（在线播放、歌词与可选动态/空间资源下载）、`MODIFY_AUDIO_SETTINGS`（音效）、`POST_NOTIFICATIONS` 与前台媒体服务（通知与后台播放） |

## 从源码构建

环境要求：JDK 21（与 CI 一致，代码目标 Java 17+）、Android SDK 37，以及支持项目 Gradle Wrapper（9.6.1）的 Android Studio 或命令行环境。在 `local.properties` 配置 `sdk.dir` 后运行：

```bash
git clone https://github.com/ColdP/AuraPlayer.git
cd AuraPlayer
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Windows PowerShell：

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
```

Debug APK 输出位置：`app/build/outputs/apk/debug/app-debug.apk`。CI 构建流程可参考 [.github/workflows/android.yml](.github/workflows/android.yml)。

## 可选的自建网易云 API

如需使用自建接口，可使用 [NeteaseCloudMusicApiEnhanced](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced)。仓库 [server/](server) 目录已固定依赖版本并提供启动入口（Node.js 22+）：

```powershell
cd server
npm ci
npm start
```

默认端口为 `3000`（可通过 `PORT` 环境变量修改），亦可在 `server/` 中运行 `docker compose up -d`。随后在应用“设置 → 网易云音乐 → 高级连接设置”填写局域网或 HTTPS 服务地址即可。

## 目录结构

```text
Aura-Player/
|-- app/
|   |-- src/main/java/       Kotlin / Java 应用、播放器、歌词、音效与界面源码
|   |-- src/main/assets/     多语言包、中英日法律文档、开源许可证与声明
|   |-- src/main/res/        Android 资源与自适应图标
|   `-- src/test/java/       本地单元测试
|-- languages/example.json   语言包模板
|-- server/                  可选 NeteaseCloudMusicApiEnhanced 启动与 Docker 配置
|-- tools/                   本地化校验辅助脚本
|-- gradle/                  Gradle Wrapper
|-- README.md                中文主版
|-- README_en.md             英文版
|-- README_ja.md             日文版
|-- RELEASE_NOTES_1.0.1.md   1.0.1 正式版更新说明
|-- RELEASE_NOTES_1.0.0.md   1.0.0 正式版更新说明
|-- CONTRIBUTING_zh.md       中文贡献指南
|-- CONTRIBUTING.md          英文贡献指南
|-- CONTRIBUTING_ja.md       日文贡献指南
|-- NOTICE.md                上游来源与许可说明
`-- LICENSE
```

## 贡献

欢迎提交 Issue 与 Pull Request。参与前请阅读 [中文贡献指南](CONTRIBUTING_zh.md)、[English contributing guide](CONTRIBUTING.md) 或 [日本語コントリビュートガイド](CONTRIBUTING_ja.md)。

## 许可证与致谢

本项目整体采用 [GNU AGPL-3.0-or-later](LICENSE) 开源分发。部分移植模块与第三方依赖保留各自原有协议，完整来源、版权归属与修改说明见 [NOTICE.md](NOTICE.md)：

- 界面风格、玻璃组件、导航动画及关于/捐赠页面布局来源：[HyperChanger](https://github.com/ColdP/HyperChanger)（AGPL-3.0-or-later）；空间封面端侧推理、模型清单与多层视差管线适配自 [HyperChanger Depth Wallpaper](https://github.com/ColdP/HyperChanger-Depth-Wallpaper)（AGPL-3.0-or-later）并参考 [HyperExtreme](https://github.com/22Frederic/HyperExtreme)（AGPL-3.0）。
- 首页结构与 MediaStore 排序逻辑适配自 [Retro Music](https://github.com/RetroMusicPlayer/RetroMusicPlayer)（GPL-3.0-or-later）。
- 控件与风格组件基于 [MIUIX 0.9.4](https://github.com/compose-miuix-ui/miuix)（Apache-2.0）、[Backdrop / Shapes](https://github.com/Kyant0/AndroidLiquidGlass)（Apache-2.0），歌单标题栏搜索组件使用 [COUI-Kit](https://github.com/ItosEO/COUI-Kit)（MPL-2.0），`One` 界面风格与交互控件（`MonetTones`、`OneUiPalette`、`BoSwitchView`、`DragOnlySeekBar`）移植自 [OneUI_Kit](https://github.com/TGP258/OneUI_Kit)（MIT，源自 [OneUIProject/oneui-design](https://github.com/OneUIProject/oneui-design) 与 [OneUIProject/oneui-core](https://github.com/OneUIProject/oneui-core)）。
- 歌词与 Apple Music 动态封面来源：[HyperMusicCover](https://github.com/zyl6932/HyperMusicCover)（AGPL-3.0）、[HyperLyrics Enhanced](https://github.com/juren233/HyperLyrics-Enhanced)（GPL-3.0 / Apache-2.0）与 [Accompanist Lyrics Core](https://github.com/6xingyv/Accompanist-Lyrics)（Apache-2.0）。
- 端侧 AI 可选运行库与模型来源：[ONNX Runtime](https://github.com/microsoft/onnxruntime)（MIT，按需下载）、Qualcomm AI Engine Direct (QNN) 2.51.0 加速运行库（可选按需下载，仅限高通许可）、[Depth Anything V2](https://github.com/DepthAnything/Depth-Anything-V2) / [Depth Anything 3](https://github.com/ByteDance-Seed/depth-anything-3)（Apache-2.0）、[MiDaS](https://github.com/isl-org/MiDaS)（MIT）、[U2Net / DIS (rembg)](https://github.com/danielgatis/rembg)（MIT / Apache-2.0）、[BiRefNet](https://github.com/ZhengPeng7/BiRefNet)（MIT）、[Demucs v4 (HTDemucs)](https://github.com/facebookresearch/demucs)（MIT）及 [UVR / MDX-Net](https://github.com/Anjok07/ultimatevocalremovergui) / [KUIELab](https://github.com/kuielab/sdx23)（MIT）。
- 其他核心依赖：[Media3](https://developer.android.com/media/media3)、[Coil](https://github.com/coil-kt/coil)、[OkHttp](https://github.com/square/okhttp)、[jaudiotagger](https://github.com/Adonai/jaudiotagger-android)（LGPL-2.1）、[MaterialKolor](https://github.com/jordond/MaterialKolor)（MIT）、[ZXing](https://github.com/zxing/zxing)（Apache-2.0）、[Shizuku](https://github.com/RikkaApps/Shizuku)（Apache-2.0）、[decent-player](https://github.com/Ma145/decent-player)（MIT，USB 独占音频驱动与 Media3 管线适配）、[NeteaseCloudMusicApiEnhanced](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced)（MIT）及 [jsososo/QQMusicApi](https://github.com/jsososo/QQMusicApi)（GPL-3.0）。

## Star History

<a href="https://www.star-history.com/?repos=ColdP%2FAuraPlayer&type=date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=ColdP/AuraPlayer&type=date&theme=dark" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=ColdP/AuraPlayer&type=date" />
    <img alt="Star History 图表" src="https://api.star-history.com/chart?repos=ColdP/AuraPlayer&type=date" />
  </picture>
</a>
