# L-Reader 协作规范（Agent 必读）

> 适用于本仓库后续所有 AI 会话。这里只沉淀长期规则，不记录会随时间变化的项目状态。默认用中文回复；本文件先于习惯，但低于用户当轮的明确指令。

## 0. 协作总则

- 先读本文件，再按用户当轮要求执行；若不明确，优先做最小、可逆的改动。
- 未明确要求不要 commit，更不要 push 或打 tag。
- 只改用户要求范围内的文件；不要顺手重构无关代码，不要动无关的未提交改动。
- 验证中暴露的编译/测试断点（缺少 import、方法名笔误、实体新增字段未同步、迁移测试未注册新链等）按最小修复直接修掉，并在报告中逐条说明。
- 未要求推送时，提交只在本地；提交后如实报告 commit hash 与是否已推送。

## 1. 环境与工具链

- 仓库：`D:\ZwsProject\abc\L-Reader`（`master`，origin 为 GitHub `MaplesukiD/L-Reader`）。
- 必须使用 JDK 17：`C:\Users\DELL\.jdks\openjdk-17.0.2`。机器默认 `JAVA_HOME` 是 JDK 8，直接跑 Gradle 会在配置阶段失败。
  ```powershell
  $env:JAVA_HOME='C:\Users\DELL\.jdks\openjdk-17.0.2'
  ```
- Android SDK：`D:\xanz\sdk`；`build-tools\35.0.0` 带 `aapt.exe` / `apksigner.bat`。
- 仓库根目录的 `local.properties` 保存 SDK 与签名配置（`key.jks` 在 `app/` 下），二者都不入库、不要输出密码。
- 构建/验证日志写到仓库外（如 `D:\ZwsProject\abc\verify-*.log`），不要污染仓库。

## 2. 模块与依赖方向

| 模块 | 职责 |
|---|---|
| `app` | UI、阅读/听书会话、TTS 协调、播放与通知、单测 |
| `core-data` | 听书数据层：Repository、导入解析、存储、日志/设置 |
| `lib-database` | Room 实体、DAO、数据库与显式迁移（schema JSON 入库） |
| `lib-tts-local` | 本地 TTS 引擎、模型目录与下载存储 |
| `lib-common` / `lib-compose` | 公共工具 / Compose 基础封装 |

- 依赖必须单向：`:app -> :core-data -> :lib-common / :lib-database / :lib-tts-local`。
- `app` 对 `:core-data` 使用 `implementation(project(":core-data"))`。
- `core-data` 包名统一为 `com.github.maplesukid.lreader.core.data`；全仓库不得残留旧包名 `com.github.maplesukid.lreader.hearbook.data`。
- `:core-data` 内修改后跑门禁：`.\gradlew.bat :core-data:verifyCoreDataArchitecture`（已挂到 `check`）。
- `lib-tts-local/libs/sherpa-onnx.aar` 与 `app/src/main/assets/tts/` 不入库，不要修改其打包逻辑。

## 3. 常用命令

```powershell
$env:JAVA_HOME='C:\Users\DELL\.jdks\openjdk-17.0.2'

# Debug 编译打包
.\gradlew.bat :app:assembleAppDebug --console=plain

# Release（R8 + 资源压缩）
.\gradlew.bat :app:assembleAppRelease --console=plain

# 单测
.\gradlew.bat :app:testAppDebugUnitTest --console=plain

# 指定模块编译
.\gradlew.bat :lib-database:compileDebugKotlin :lib-tts-local:compileDebugKotlin :core-data:compileDebugKotlin :app:assembleAppDebug --console=plain
```

- 单测结果：`app/build/test-results/testAppDebugUnitTest/*.xml`，汇总 `tests / failures / errors / skipped`，必要时按套件名核对。
- Debug APK：`app/build/outputs/apk/app/debug/L-Reader.apk`；Release APK：`app/build/outputs/apk/app/release/L-Reader.apk`。
- 本地 Release 尝鲜包约定：复制到仓库外的 `D:\ZwsProject\abc\dist\L-Reader-v<version>-release.apk`，用 `apksigner verify` 与 `aapt dump badging` 核验签名/版本；该目录不受 Git 管理。
- 版本号由最新 `vX.Y.Z` tag 推导；不要硬编码版本号。

## 4. 验证任务 SOP

收到“独立验证/验收”类请求时：

1. 先 `git status -s`、`git diff --stat`，再逐文件看关键 diff，核对需求范围。
2. 注意工作区可能残留上一轮未提交改动。先确认它不是本步引入，不要误报或误提交；需要时可以按文件分组提交。
3. 如果发现明显的编译/测试断点，按“最小修复”直接修掉，并在报告中逐条说明改了什么。
4. 用 JDK 17 执行任务要求的编译/单测命令；缺少明确说明时至少覆盖 `:app:assembleAppDebug` 与 `:app:testAppDebugUnitTest`。
5. 单测验收要实际运行并报告本次的通过总数、失败数、跳过数、套件数；用户给出基线时以基线逐一比对。若新增了测试，同时报告新增套件的通过情况。
6. 最终回复必须逐项给出明确的 **PASS / FAIL**，附上命令结果、单测数、改动范围、必要修复；不要含糊。

报告推荐结构：范围审计 → 编译 → 单测 → 总结表（验证项 / 结论）→ 可提交性结论与建议 commit message（如需要）。

## 5. 提交、Tag、推送规范

- Commit message 用中文 Conventional Commits：`type(scope): 中文摘要`，正文用 `- ` 列要点。常用 type：`feat` / `fix` / `refactor` / `perf` / `chore` / `docs`。
- 一个功能或一次验收通过的任务对应一个整体提交，方便必要时整体 revert；不要把多个无关功能揉进一个提交。
- 提交前先确认 staged 列表只包含目标文件，再 `git commit -F <utf8 消息文件>`（避免 PowerShell 中文编码问题）。
- Tag：轻量 tag，`vX.Y.Z`；在前一版基础上 patch +1（`vX.Y.Z -> vX.Y.(Z+1)`）。推送 tag 会触发 GitHub APK workflow。
  ```powershell
  git tag vX.Y.Z <sha>
  git push origin master
  git push origin vX.Y.Z
  git ls-remote origin refs/heads/master refs/tags/vX.Y.Z
  ```
- 用户说“不用管”workflow 时，只需正确推送 tag，不要额外操作 workflow。
- 如工作区存在其他未提交改动，按文件精确 `git add`，不要误提交。

## 6. 架构与实现红线

- **数据库**：Room 版本升级必须加显式 Migration 并注册进 `addMigrations`，不允许破坏性迁移；音频索引属于可重建缓存，重建 `audio_chapter` / `audio_group` 可以，但不得动书、章、进度、书签表。
- 改实体/迁移后：
  - 让 KSP 生成新的 `lib-database/schemas/.../<version>.json` 并一起提交；
  - `MigrationTest` 的旧库测试链要补到当前版本，否则 Room 找不到迁移路径会失败；
  - 数据库结构改动要向 `AudioChapterEntity` / `AudioGroupEntity` 的所有构造点（含单测）补齐字段，推荐用具名参数。
- **纯结构拆分**：只搬代码、不改逻辑/UI/主题/交互；公开 API 签名保持。拆分导致的可见性调整（`private`/`internal`）要说明。
- **音频池**：音频按 `(bookId, idx, bucket)` 桶化并存；LRU 淘汰需保护当前播放窗口的 `protectBucket`，并有全局 500MB 上限。
- **对白多音色**：对白切分含假对话过滤、保守性别推断（上下文不足时回退男声）与角色切换 100ms 停顿；相关单测应覆盖这些规则。
- **选声目录**：系统语音仅保留 `SYSTEM` 常量兼容历史数据，不列入可选目录；Kokoro v1.1 提供候选声线，按旁白 / 男声对白 / 女声对白三角色配置。
- **Compose**：`app/compose_compiler_config.conf` 是稳定性配置文件，改包名或新增稳定数据类时同步更新；`resourceConfigurations` 仅保留中英文资源。
- **构建统一**：JVM 目标统一 17，minSdk 26（benchmark 模块 28 是既定例外）。
- **不变量**：UI 布局/主题/交互、TTS AAR 打包逻辑、Gradle 依赖方向，除非任务明确要求，否则不得改动。

## 7. 常见坑（都踩过）

- Gradle 脚本类型不同：`app/build.gradle`、`core-data/build.gradle` 是 Groovy，版本目录取整用 `.toInteger()`，不要写 Kotlin 的 `.toInt()`；`lib-*` 是 `.kts`。
- `HearBookTts` 的对白嵌套类型位于伴生对象中：单测里导入 `HearBookTts.Companion.DialogRole`。
- `LocalTts` 的加载方法是 `prepare(modelId)`（suspend），不是 `load`。
- 新增 `mutableStateListOf` 使用处记得补 `androidx.compose.runtime.mutableStateListOf`。
- 包迁移后别忘了 `app/compose_compiler_config.conf` 与单测 import；改完用 `git grep` 确认旧包名 0 命中。
- 乐观删除失败要能恢复；批量导入要处理空列表、取消与异常时的临时文件清理。
- 构建产物、`local.properties`、`*.apk` 已被 `.gitignore` 忽略；不要把这些误加进提交。

## 8. 验收输出模板

```markdown
## 1. Git Diff 审计 — PASS/FAIL
- 改动文件：...
- 关键逻辑/边界：...

## 2. Debug 编译 — PASS/FAIL
- 命令：...；结果：BUILD SUCCESSFUL ...；异常/修复：...

## 3. 单元测试 — PASS/FAIL
- 本次：x passed / 0 failed / 0 skipped；套件数：...

## 总结
| 验证项 | 结论 |
|---|---|
...
最终结论：PASS/FAIL；是否可安全提交；建议 commit message（如需要）。
```
