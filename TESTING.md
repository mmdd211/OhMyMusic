# 构建、测试与验收记录

## 工具链和命令

使用 PowerShell 7。基线为 Android SDK 37、AGP 9.2.1、Gradle Wrapper 9.6.1、Java 编译目标 17、CMake 3.22.1 或兼容版本及 Android NDK 28.2.13676358。Windows 本机已确认 JDK 23，SDK 安装及构建结果在下方记录。

```powershell
.\gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat --no-daemon :app:connectedDebugAndroidTest
.\gradlew.bat --no-daemon :app:assembleRelease
```

按官方 SDK 工具安装 platform 37.0、build-tools、platform-tools、NDK 和 CMake。在忽略的 `local.properties` 配置 `sdk.dir`，或设置进程的 `ANDROID_HOME`。Release 使用原有 Gradle 属性、环境变量或忽略的本机签名配置，私钥留在版本控制之外。

## 实际结果

| 检查 | 结果 |
| --- | --- |
| 检出固定提交、分支与 upstream | 2026-12-01 已验证 |
| 上游 Debug CI | [通过的上游构建](https://github.com/ColdP/AuraPlayer/actions/runs/45614369310) |
| Windows JDK | 已执行 `java -version`，JDK 23 可运行 |
| 本地上游单元测试与 Debug 构建 | 待执行 |
| OhMyMusic 单元测试、Debug APK 和签名 | 待实现与执行 |
| Android 13+ ARM64 真机 | 待检测设备和授权资源 |

## 待验收

- **LX 兼容与安全**。文件和远程导入、启停、排序、诊断、失败更新保留、两版 API 覆盖、超时、内存和地址验证、进程异常隔离。用自编可授权脚本和合成音频验证，按 API 列出通过及未验证能力。
- **播放与账号权益**。自动及手动换源、三档权益、音质严格与自动降级、蜂窝限制、试播和 DRM、实际来源、队列与进度、旧请求取消。使用授权账号和服务核验真实场景。
- **曲库及迁移**。全模式收藏一致、混排、去重、版本匹配及撤销、重复导入、旧本机数据及重复迁移、备份轮换、官方分页复制、洛雪备份导入及恢复。
- **界面与原功能**。原两平台登录、推荐、账号切换、点赞和歌单真实写入、歌词、主题、动画、本地、后台、锁屏、蓝牙、大列表及关闭云端功能。
- **安装与交付**。用 `apksigner` 验证 Debug APK，用 `adb` 在 Android 13+ ARM64 检查新旧应用同装。使用同签名和递增版本覆盖安装检查独立曲库。验证结果应含执行命令、范围及遇到的错误。
