# OhMyMusic 开发约定

## 接手顺序

1. 读 [REQUIREMENTS.md](REQUIREMENTS.md) 和 [PLAN.md](PLAN.md)，确认产品边界和阶段验收。
2. 读 [PROGRESS.md](PROGRESS.md)，接续当前进度及下一步。用 Git 核对分支、提交和工作树。
3. 按任务查阅 [ARCHITECTURE.md](ARCHITECTURE.md)、[DECISIONS.md](DECISIONS.md) 与 [TESTING.md](TESTING.md)，再打开相应代码。

## 修改规则

- 从 AuraPlayer `ff00e1d` 增量开发，`upstream` 只用于获取 AuraPlayer 更新，`origin` 用于发布 OhMyMusic。`main` 保留已确认的版本，开发在 `feature/*` 或 `maintenance/*` 分支完成。保留原有 Kotlin 命名空间、Media3 管线、MIUIX、Backdrop、歌词、动效、本地音乐和官方账号功能。
- 将目录、账号、私人曲库、脚本隔离、同曲匹配、换源、播放器和界面分层。原始平台 ID 和实际播放线路分别建模。账号凭证留在官方客户端。
- 延续 Kotlin 与 Compose 风格，优先复用组件和原有入口。新增持久化采用可验证、可重复执行的迁移。仅将合法授权的目录与播放接口用于软件及测试。
- 使用 PowerShell 7 和 Gradle Wrapper。日常运行 `.\gradlew.bat --continue :app:testDebugUnitTest :app:assembleDebug`，环境及真机测试见 [TESTING.md](TESTING.md)。保持 ARM64 发布 ABI。签名密钥、本机配置、构建产物和临时文件均留在 Git 之外。
- 每阶段完成前运行实际构建和测试，检查原功能回归，更新相关文档，记录完成、剩余和下一步。核对待提交文件，提交后将该分支推送到 `origin`。合入 `main` 前核对构建和已知回归。用明确状态记录接口限制及未经验证的项目。以源码和测试证据作为完成依据。
