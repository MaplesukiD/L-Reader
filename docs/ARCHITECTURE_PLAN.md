# L-Reader 架构分层重构方案

> 状态：已按本方案完成落地（22 个产品模块、单次统一构建验证）  
> 目标：职责清晰、依赖无环、写入边界可追踪、查询有约束、超大职责类完成实质拆分。  
> 原则：先定接口和依赖，再一次性完成全量改造；中途不分段编译，全部代码与清理完成后统一构建验证。  
> 兼容策略：尚未正式投产，不承诺旧版本/旧 schema/旧设置键/旧缓存布局兼容；允许清空开发数据并删除纯历史兼容代码。  
> 目标模块：22 个产品模块（`:app` + 5 个 feature + 16 个 core）；`:macrobenchmark`、`:baselineprofile` 是构建/性能工具模块，不进入运行时业务依赖图。

## 落地摘要

| 项 | 实际状态 |
|---|---|
| 模块 | 22 个产品模块全部存在，`:lib-*` 已删除；工具模块仅 `:baselineprofile`、`:macrobenchmark` |
| 构建 | 全部 Kotlin DSL；版本集中在 `gradle/libs.versions.toml`；`build-logic` 提供 `lreader.android.library` / `lreader.android.compose` / `lreader.kotlin.library` / `lreader.architecture` 约定插件 |
| 依赖校验 | 根任务 `verifyArchitecture` 基于 Gradle 项目依赖模型校验白名单（复制自 `ArchitectureRules`），覆盖 `api/implementation` 等生产配置；原 PowerShell 校验器已删除 |
| 包结构 | `app/di`、`app/nav`、`app/log`、`app/service`、`app/ui`；feature 各自单包；core 按职责分包 |
| 数据 | Room schema 从 v1 重建（无历史 Migration）；DAO 拆分；书架投影 + `lastReadAt` 索引；FTS 查询带稳定排序 |
| 主题 | `core:ui` 提供 `ThemeKey` + `LReaderTheme`，不依赖 app R/AppConfig；设置页可选主题，app 根注入 |
| 设置闭环 | 字号/行高/段距/阅读方式/自动翻页/主题由 feature 读取并生效，不再是只写不读 |
| 测试 | `core:text`（分页/锚点/解析/替换/目录/导入装配）、`core:database`（书/进度/搜索）、`core:data`（进度百分比回归）、`core:audio`（预取策略）、`core:session`（会话状态）、`core:usecase`（导入）、`app`（四页面截图基线） |
| 最终门禁 | `./gradlew verifyArchitecture clean build lint verifyRoborazziAppDebug` |

---

## 0. 目标与非目标

### 0.1 必须达到

1. Presentation、application/use case、domain model、data/infrastructure 具有明确职责，模块依赖图为 DAG。
2. feature 不直接创建 Repository/DAO/实现类；业务写操作经过明确的用例。
3. Room entity、Android `Context`/`Uri`、Compose 类型、app `R`/`BuildConfig`、TTS/Media3 实现类型不得泄漏到纯 Kotlin 契约。
4. 数据库、音频文件和设置分别定义所有者、线程/调度规则、事务边界、崩溃恢复规则。
5. 不要求兼容旧版 Room schema、旧设置键或旧缓存目录；本次可清空未投产阶段的本地开发数据。重构后当前版本内的导入、进度、标注和音频功能仍须正确工作。
6. `HearBookRepository`、`HearBookSession`、Reader 大 Composable、DAO 等不仅换名/搬模块，还要拆职责。
7. 每条模块边界都能由 Gradle/源码架构测试验证；架构检查进入 CI。

### 0.2 不作为目标

- 不把每个 Kotlin 文件机械地拆成单类单文件；紧密内聚的小类型可以共置。
- 不为追求模块数量而创建没有独立职责、没有明确依赖边界的空壳模块。
- 不以 `typealias`、旧包桥接或对实现模块的临时依赖作为长期兼容层。
- 不将 `core:common` 变成 Android、业务、UI 和日志代码的收容箱。

### 0.3 本次重构执行与兼容策略

1. **单批次修改、最终统一编译。** P0–P10 只完成代码/模块/目录/测试/依赖/资源/文档的全量修改与静态清理；中途不运行 Gradle `compile*`、`assemble`、`test`、`check`、`lint`、截图验证等会构建/执行测试的任务，也不按阶段推送会触发 CI 编译的提交/PR。所有改造完成、清理清单关闭、代码冻结后，执行一次最终统一构建与测试门禁。阶段边界是工作清单，不是可独立编译交付物。
2. **阶段内可做非编译核对。** 可进行源码引用搜索、模块依赖声明审阅、文件/包清单核对、API 签名人工审阅和文档检查；这些不等于验证已编译通过。任何“通过”只可在最终统一验证后标记。
3. **不支持历史运行数据。** 重构前的本地开发数据库、旧 DataSaver/SharedPreferences 键、旧缓存目录/旧签名桶不承诺迁移。开发者需在最终验证前清除 app 数据/卸载旧调试包，使用全新安装和空数据验证。不得为旧版本兼容保留 fallback、旧字段映射、双读双写或兼容 alias。
4. **删除冗余而不删有效行为。** 必须全仓搜索引用并删除确认无调用方的文件、包、资源、方法、构造器、Gradle 依赖、旧 module、临时 adapter 和重复实现；合并/删除只覆盖重复或已废弃的测试类。仍有价值的当前业务行为、数据约束、架构边界和最终 schema 测试必须保留/重写，不能以“清理”为由删除必要测试。
5. **文件格式兼容单独判断。** 不支持旧 app 私有存储布局不等于取消当前产品功能。TXT 导入、当前版本需要的音频格式/导出能力仍按产品需求保留；只有确认纯为历史版本读旧缓存/旧格式的代码才删除，并记录依据。
6. **正式投产前重新锁定数据基线。** 本次使用全新 pre-release Room schema（从新基线开始，不迁移旧 schema）；首次公开发布前确定正式 schema 版本、备份/恢复和未来迁移政策。从正式发布基线开始，后续版本变更再按正式 migration 策略执行。

---

## 1. 目标依赖图

### 1.1 单向依赖总图

```mermaid
flowchart TD
  APP[":app<br/>composition root"]
  F[":feature:*<br/>presentation"]
  U[":core:usecase<br/>application actions"]
  S[":core:session<br/>long-lived state"]
  DA[":core:data-api<br/>ports"]
  AA[":core:audio-api<br/>ports"]
  TA[":core:tts-api<br/>ports"]
  UA[":core:update-api<br/>contract"]
  D[":core:data<br/>implementation"]
  DB[":core:database<br/>Room"]
  A[":core:audio<br/>implementation"]
  T[":core:tts<br/>implementation"]
  UP[":core:update<br/>implementation"]
  M[":core:model"]
  TX[":core:text"]
  UI[":core:ui"]
  DG[":core:diagnostics"]
  C[":core:common"]

  APP --> F
  APP --> U
  APP --> S
  APP --> D
  APP --> A
  APP --> T
  APP --> UP
  APP --> UI
  F --> U
  F --> S
  F --> M
  F --> UI
  F -. reader only .-> TX
  U --> DA
  U --> AA
  U --> TA
  U --> M
  U --> TX
  U --> DG
  S --> U
  S --> AA
  S --> M
  S --> DG
  D --> DA
  D --> DB
  D --> M
  D --> DG
  D --> C
  A --> AA
  A --> DA
  A --> TA
  A --> M
  A --> TX
  A --> DG
  T --> TA
  UP --> UA
  UP --> DG
  F -. update feature only .-> UA
  DA --> M
  AA --> M
  TX --> M
  TX --> C
```

`:core:database` 是叶子基础设施模块（图中不应被理解为业务模块）；`:core:common`、`:core:diagnostics` 不依赖业务或 app。` :app ` 可额外直接依赖所需 API 契约以完成组装。MediaSessionService 保留在 app，不在 core 图里形成对 Activity 的反向依赖。图中 `F` 到 `S` 是仅对需播放/会话能力的 feature 生效。

上图箭头表示“依赖”，不是运行时调用方向。` :app ` 是 composition root，可依赖 feature、接口和实现；任何 `:feature:*`、`:core:*` 不得依赖 `:app`。实现模块依赖端口，不反向依赖调用它们的 UI/session。

### 1.2 模块责任与允许依赖

| 模块 | 唯一主要责任 | 允许的项目依赖 | 明确禁止 |
|---|---|---|---|
| `:app` | Application、Activity、NavHost、Manifest、`AppGraph`、app 级 Android 入口（含 MediaSessionService 接线） | 所有 feature；usecase/session；data/audio/tts/update 实现；core-ui；必要的 API 契约 | 被任何 feature/core 依赖 |
| `:feature:shelf` | 书架、书籍详情、目录入口、导入预览 UI；只管理页面状态和用户意图 | `core:model`、`core:ui`、`core:usecase`、按需 `core:session` | `core:data*`、Room、audio/tts/update 实现、其他 feature、`:app` |
| `:feature:reader` | 阅读页面、分页/滚动、选区、标注和搜索 UI | `core:model`、`core:text`、`core:ui`、`core:usecase`、`core:session` | 其他 feature、Repository/DAO、app 类型、具体播放器/TTS |
| `:feature:listen` | 播放控制、队列/音频缓存页面、语音包管理 UI | `core:model`、`core:ui`、`core:usecase`、`core:session` | `TtsModelStorage`、`HearBookRepository`、Media3/Sherpa 实现、reader/settings feature |
| `:feature:settings` | 设置与偏好 UI、诊断日志查看 UI | `core:model`、`core:ui`、`core:usecase`、按需 `core:session` | `AppConfig`、DataStore/SharedPreferences 实现、其他 feature、`:app` |
| `:feature:update` | 更新状态呈现、按钮事件和页面状态 | `core:ui`、`core:update-api` | app `BuildConfig`/`R`、HTTP/下载/安装实现、`:app` |
| `:core:model` | 纯 Kotlin 领域值对象、业务枚举、不可变数据 | 无；最多 Kotlin 标准库 | Android、Compose、Room、DataStore、File I/O、UI 状态容器、实现模块 |
| `:core:text` | 纯 Kotlin 的 TXT 编码/解析、分章、句子、替换、脚本转换、可测的文本策略 | `core:model`、`core:common` | Android、Compose、Room、Repository、音频/会话实现 |
| `:core:common` | 被多个 core 真正复用的纯 Kotlin 小型通用代码 | Kotlin 标准库；确有必要时仅低层纯 Kotlin 库 | Android、Compose、app R/BuildConfig、业务对象、UI、data/audio |
| `:core:ui` | Compose 设计系统、theme token、通用视觉控件与本模块资源 | Compose/Android UI 库 | `AppConfig`、app R、data/usecase/session/audio/tts、feature |
| `:core:data-api` | 纯 Kotlin 查询/命令端口及分页/结果契约；只由 usecase/audio 等 core 消费 | `core:model`、协程 Flow 等纯 Kotlin API | Android、Room entity/DAO、Context/Uri/File、Compose、音频/TTS 实现 |
| `:core:database` | Room Entity、DAO、Database、schema、Migration | Room、Android/KSP | 业务规则、Repository、DataStore、appCtx 全局单例、feature |
| `:core:data` | Repository/DataSource 实现、Room mapper、DataStore 适配、数据事务与迁移适配 | `core:data-api`、`core:database`、`core:model`、`core:diagnostics`、`core:common`；Android/DataStore | `core:audio`、`core:session`、UI/feature、app、TTS 实现、文本解析规则 |
| `:core:audio-api` | 播放、生成、音频存储、播放事件等纯 Kotlin 端口和状态契约 | `core:model`、协程 Flow | Media3、Android Service、TTS 实现、app、feature |
| `:core:audio` | 音频生成/缓存/播放编排实现；通过接口使用存储和 TTS | `core:audio-api`、`core:data-api`、`core:model`、`core:text`、`core:tts-api`、`core:diagnostics`；Android/Media3/音频 codec | `core:session` 具体类、feature、`:app`、`core:tts` 实现 |
| `:core:tts-api` | 合成引擎、voice/model metadata、语音包管理的纯 Kotlin 公共契约 | 协程 Flow、`core:model`（确有复用时） | Android、Sherpa、Context、TTS 实现 |
| `:core:tts` | Android 系统 TTS、Sherpa 引擎和语音包存储/下载实现 | `core:tts-api`、Android、Sherpa AAR | feature、session/usecase 具体类、app UI |
| `:core:usecase` | 导入、书籍命令、搜索、设置、进度、标注等应用用例；协调端口 | `core:model`、`core:text`、`core:data-api`、`core:audio-api`、`core:tts-api`、`core:diagnostics` | Compose、feature、Room、具体 Repository/播放器/TTS 实现 |
| `:core:session` | 进程级阅读/播放会话的状态协调与命令门面；不承担所有业务用例 | `core:model`、`core:usecase`、`core:audio-api`、`core:diagnostics` | Android UI/ViewModel/Media3/Context/Room/Repository/TTS 实现 |
| `:core:update-api` | 更新状态、版本值、更新命令的无实现契约 | 纯 Kotlin | `BuildConfig`、Android 安装 API、HTTP 实现 |
| `:core:update` | 更新检查、下载、校验、安装的基础设施与协调实现 | `core:update-api`、Android、`core:diagnostics` | app BuildConfig、Compose、feature、`:app` 类型 |
| `:core:diagnostics` | 应用诊断事件模型、可观察日志流/端口；不耦合 Timber/文件路径 | 纯 Kotlin、Flow | app R/BuildConfig、Android UI、具体存储实现 |
| `:macrobenchmark`、`:baselineprofile` | 性能测试和启动基线 | app 与测试工具的明确依赖 | 反向进入生产模块图 |

> 表中是允许依赖的上限，不表示每个 feature 必须依赖所有列出的 core 模块。依赖应按实际功能收敛到最小集。

### 1.3 关键所有权决策

1. **业务写操作**：feature → ViewModel → `core:usecase` → `core:data-api` → `core:data` → `core:database`。feature 不直接依赖 `core:data-api`，以免公开写端口绕过用例。
2. **播放控制**：feature → `core:session` 门面 → `core:audio-api` → `core:audio` 实现。`core:audio` 不认识 Session 实现；两者由 `:app` 组装。
3. **TTS**：session/usecase/audio 只看 `core:tts-api`；`:core:tts` 的实例仅由 `:app` 创建并注入。
4. **MediaSessionService**：Android Service 是 app 入口，保留在 `:app`；使用 Session/Audio API 和恢复播放用例，不直接构造 Repository，也不引用具体状态单例。app Activity/PendingIntent 留在 app。
5. **更新**：feature 只使用 `core:update-api`；`AppVersion` 由 app 提供，不得从 feature 读取 app `BuildConfig`。
6. **导航**：路由、`PagerDestination`、`SettingsSubPage`、返回栈都在 app。feature 提供 screen + state/actions，不 import 其他 feature 或 app。
7. **`internal` 实现**：`:app` 不直接访问其他模块的 `internal` 类。data/audio/tts/update 模块各自暴露公开 factory/graph 接口，内部实现仍可 `internal`。

### 1.4 依赖边界图（精确约束）

```text
feature:* -> core:model / core:ui / core:usecase / (按需 core:session、core:text、core:update-api)
core:session -> core:model / core:usecase / core:audio-api / core:diagnostics
core:usecase -> core:model / core:text / core:data-api / core:audio-api / core:tts-api / core:diagnostics
core:data -> core:data-api / core:database / core:model / core:common / core:diagnostics
core:audio -> core:audio-api / core:data-api / core:model / core:text / core:tts-api / core:diagnostics
core:tts -> core:tts-api
core:update -> core:update-api / core:diagnostics / Android APIs
core:database -> Room / Android APIs
core:text -> core:model / core:common
core:ui -> Compose / Android UI APIs
app -> feature:* / core:usecase / core:session / core:ui / core:data / core:audio / core:tts / core:update / 所需契约
```

禁止的关键边：`feature → feature`、`feature → app`、`core → app/feature`、`data → audio/session/ui`、`audio → session 实现`、`session → audio 实现`、`feature → data/tts/update 实现`、`core:ui → AppConfig/app R`。

### 1.5 AppGraph 组装顺序

`:app` 使用手工、显式的 `AppGraph` 即可，不要求本轮引入 Hilt；但图中对象必须通过构造注入，不得在业务类里 `object` 自行 new 依赖。

1. `Application` 创建 app-scoped `AppGraph`，仅传入 `applicationContext`、`AppVersion` 和平台入口工厂。
2. 调用 `DataGraphFactory.create(context)`；factory 内创建唯一 Room database/设置适配器，返回只含公开 data-api ports 的 `DataGraph`。Room DAO、Entity、Repository 实现仍是模块内部实现。
3. 调用 `TtsGraphFactory.create(context)` 得到 `TtsEngine`、`TtsPackManager` 等 tts-api 实例；Sherpa/SystemTts 类不泄漏给 feature/session。
4. 调用 `UpdateGraphFactory.create(context, appVersion)` 得到 update-api 门面；版本值来自 app，安装权限/Intent 实现留在 Android adapter。
5. 以 `DataGraph` 的音频元数据端口和 TTS API 创建 `AudioGraph`；对外只暴露 audio-api。
6. 用 data/audio/tts/update 契约构造 usecase 和 session；AppGraph 保存 app 进程生命周期内的实例。
7. app NavHost 把 feature 的 VM factory/Entry 参数接到 usecase/session；MediaSessionService 通过 AppGraph 的 audio/session 门面工作，不重新创建 Repository/Player/TTS。
8. 测试可用同一组公共契约构造 `TestGraph`，替换 Room、文件系统、TTS、播放器和更新网络实现；不得通过测试反射访问 `internal` 类。

---

## 2. 领域类型、API 和目录规范

### 2.1 模型划分

`core:model` 只放领域概念，例如：

- `BookId`、`BookSummary`、`BookDetails`、`ChapterSummary`、`ChapterDocument`；
- `ReadingPosition`、`ListeningPosition`、`ProgressSnapshot`；
- `Annotation`、`Bookmark`、`ReplaceRule`、`Script`、`SleepMode`（可持久化的听书偏好值）；
- `AudioArtifactId`、`AudioConfigurationKey`（不含文件路径）；
- 可被多个层复用的领域枚举和值对象。

下列类型不放进 `core:model`：

- Room `Entity`、Cursor、DataStore 类型、`File`/`Uri`/`Context`；
- `ReaderUiState`、Compose 状态、分页器状态、弹窗状态；
- Media3 `MediaMetadata`、播放器对象、引擎实现对象；
- “列表为空代表未加载”等 UI/加载约定。未加载、空结果和错误要用明确状态表达。

### 2.2 数据端口边界

`core:data-api` 按职责定义小接口，不再提供 47 方法式总 Repository：

- `BookQueries`：书架 `Flow<List<BookSummary>>`、详情查询、章节 metadata 分页、单章正文查询；
- `BookCommands`：书籍重命名/分组/删除、导入 staging 生命周期等；
- `ReadingProgressRepository` 与 `ListeningProgressRepository`：读进度和听进度分开；
- `AnnotationRepository`、`BookmarkRepository`；
- `SettingsRepository`：按 reader/playback/tts 偏好分区；
- `AudioMetadataRepository`：签名、组元数据、完成状态、淘汰所需的持久化元数据；
- `SearchIndexRepository`：索引写入/删除/搜索投影，不负责文本分句/规则业务。

接口约束：

1. 不暴露 Room Entity、DAO、`Context`、`ContentResolver`、Compose、`BuildConfig`、TTS/Media3 实现。
2. 不把文件绝对路径当 Repository 返回值。音频文件通过 `AudioFileStore`/`AudioArtifactId` 读写；Android 播放器适配器再将 artifact 转为可播放资源。
3. `ImportPreview` 不带 `File`/`Uri`，计划项不可变；选择文件和 URI 转换由 Android 边界适配。纯文本 parser 输入通过流/纯 Kotlin source port 提供。
4. 公开接口的读写含义必须明显；feature 只拿 usecase 返回值，不拿 data ports。
5. 错误语义要固定：可预期业务失败用 sealed result；取消必须传播 `CancellationException`，不能被 `runCatching` 吞掉。

### 2.3 用例边界

至少定义以下可从 feature 调用的用例/门面动作：

- `ObserveShelf`、`GetBookDetails`、`GetChapterPage`、`ReadChapter`；
- `PreviewImport`、`CommitImport`、`CancelImport`；
- `RenameBook`、`ChangeBookGroup`、`DeleteBook`、`ResplitBook`；
- `SearchBook`、`RebuildSearchIndex`；
- `SaveReadingPosition`、`ObserveProgress`、`ManageAnnotation`、`ManageBookmark`；
- `ObserveAudioCache`、`ClearAudioCache`、`ExportAudio`；
- `ObserveSettings`、`UpdateReaderPreferences`、`UpdatePlaybackPreferences`、`UpdateTtsPreferences`。

用例只协调业务和接口，不直接操作 Compose。单个用例保持一个业务动作；不要将所有命令塞入 `HearBookSession` 或一个 `AppManager`。

### 2.4 包与文件布局

新代码采用 `src/main/kotlin`；Android 资源归属对应模块的 `src/main/res`。包名与 Gradle module 边界对应，全部小写；不继续把新代码放到 `hearbook.data`、`compose.settings` 等旧的技术混合包。

```text
app/src/main/kotlin/com/github/maplesukid/lreader/app/
  App.kt
  di/AppGraph.kt
  nav/AppNavHost.kt
  service/HearBookPlaybackService.kt

feature/shelf/src/main/kotlin/com/github/maplesukid/lreader/feature/shelf/
  screen/  state/  component/
feature/reader/src/main/kotlin/com/github/maplesukid/lreader/feature/reader/
  screen/  paging/  scrolling/  selection/  annotation/  search/  state/
feature/listen/src/main/kotlin/com/github/maplesukid/lreader/feature/listen/
  screen/  component/  state/
feature/settings/src/main/kotlin/com/github/maplesukid/lreader/feature/settings/
  screen/  state/
feature/update/src/main/kotlin/com/github/maplesukid/lreader/feature/update/
  screen/  state/

core/model/src/main/kotlin/com/github/maplesukid/lreader/core/model/
  book/ chapter/ progress/ annotation/ audio/ settings/
core/text/src/main/kotlin/com/github/maplesukid/lreader/core/text/
  encoding/ parser/ split/ replace/ script/ search/
core/data-api/src/main/kotlin/com/github/maplesukid/lreader/core/data/api/
  book/ import/ progress/ annotation/ settings/ audio/ search/
core/database/src/main/kotlin/com/github/maplesukid/lreader/core/database/
  entity/ dao/
core/database/schemas/
  1.json (Room 导出的 pre-release schema 基线；由构建生成，不手工维护)
core/data/src/main/kotlin/com/github/maplesukid/lreader/core/data/
  book/ import/ progress/ annotation/ settings/ audio/ search/ mapper/
core/audio-api/src/main/kotlin/com/github/maplesukid/lreader/core/audio/api/
  player/ generation/ storage/ state/
core/audio/src/main/kotlin/com/github/maplesukid/lreader/core/audio/
  generation/ playback/ cache/ storage/
core/tts-api/src/main/kotlin/com/github/maplesukid/lreader/core/tts/api/
core/tts/src/main/kotlin/com/github/maplesukid/lreader/core/tts/
  system/ sherpa/ model/
core/usecase/src/main/kotlin/com/github/maplesukid/lreader/core/usecase/
  book/ import/ search/ progress/ settings/ audio/
core/session/src/main/kotlin/com/github/maplesukid/lreader/core/session/
  reader/ playback/ state/
core/update-api/src/main/kotlin/com/github/maplesukid/lreader/core/update/api/
core/update/src/main/kotlin/com/github/maplesukid/lreader/core/update/
  release/ download/ install/
core/diagnostics/src/main/kotlin/com/github/maplesukid/lreader/core/diagnostics/
core/common/src/main/kotlin/com/github/maplesukid/lreader/core/common/
```

命名规则：

- `BookQueries`、`AudioMetadataRepository` 是接口；Room 实现采用 `RoomBookQueries`、`RoomAudioMetadataRepository` 等明确名称。
- 用例采用动词/业务动作命名；VM 采用 `ShelfViewModel`、`ReaderViewModel` 等 feature 名。
- 主要公开类型使用对应文件名；只在强内聚、私有或小型 DTO 场景共置。按职责拆文件，不按行数硬切。
- `AppTheme` 不依赖 app 资源 ID。Theme composable 接受 `ThemeKey`、dark mode 等参数；主题名称字符串由拥有对应资源的 app/feature 提供。
- `:core:common` 不放 `MyTools`、Toast、BatteryIntent、HearBookLog、AppLog 等 Android/app/业务代码。通用 logger/事件契约如确需共享，使用明确接口；文件 sink 与 Timber 初始化由 app/基础设施实现。

---

## 3. 数据访问与查询效率约束

### 3.1 查询 API

1. **流与快照**：真正需要自动响应数据库变化的数据才返回 `Flow`；书架列表使用 `Flow`。一次性详情、正文、命令结果使用 `suspend`。不在 Composable 中创建新的冷 Flow。
2. **正文按章**：目录查询只读标题、字数、卷、计划组数等投影；不得为了目录读取全书正文。单章正文独立查询。
3. **分页**：章节目录和全文搜索必须有确定上限和分页语义。章节可按 `(bookId, idx)` keyset；搜索至少有稳定顺序和 cursor/offset 合约，不能默默 `LIMIT 200` 后让 UI 过滤并截断。
4. **投影**：除确实需要全列的内部用例外，不用 `SELECT *` 作为列表查询。开章可以用单次投影/联表取得标题、正文、script，减少逐次查询。
5. **N+1 禁止项**：书架进度、章节标题/正文导出、音频缓存状态等要先判断是否按行循环发多次 SQL；可以批量投影时不得逐项查询。
6. **排序**：所有分页和限量查询均有明确 `ORDER BY` 和稳定 tie-breaker。FTS 若不实现相关度排序，至少按章、句稳定排序并文档化。
7. **跨书聚合**：像全书架进度这样的场景使用一次聚合/投影读取，保留现有 `allTextProgress` 避免按书 N+1。

### 3.2 索引与查询计划

至少按实际查询评估并测试以下索引（最终以 schema 和 `EXPLAIN QUERY PLAN` 为准）：

- `book(lastReadAt DESC)`；如果书架按 group 过滤并排序，评估 `(group, lastReadAt DESC)`；
- `chapter` 主键 `(bookId, idx)` 保留，用于详情/单章查询；
- `annotation(bookId, chapterIndex, startSentence, startChar)`；
- `bookmark(bookId, chapter, charOffset)`；
- `daily_stats(date, bookId)` 与按书统计的 `(bookId, date)`，依查询选择；
- `audio_group(bookId, idx, g)`、`audio_chapter(bookId, idx)` 保留既有复合主键。

FTS4 搜索应明确：匹配语法转义、空查询、错误处理、稳定排序、页大小、翻页、多简繁 query variant 去重规则；在 UI 精确过滤之前不能因单次候选 `LIMIT` 截断造成漏结果。给大书/高命中率用例做性能测试。

### 3.3 事务、批处理和崩溃恢复

1. Room 跨 DAO 事务在 data 层用 `RoomDatabase.withTransaction`/专用数据源封装；feature 和 usecase 不操作 DAO。
2. Room 事务不覆盖文件系统。文件删除、重建与 DB 记录变更必须有幂等清理和恢复协议；可用 pending-cleanup/outbox 记录，启动或 Worker 重试。
3. **导入**：按有界批次解析与写入；章节和对应索引记录必须有可恢复状态；仅在正文和必要索引都完成后 publish。未发布书不出现在 shelf。取消、进程杀死和重试都可判定/清理。
4. **重分章**：不得先物理删除现有章节/音频再无保护地重建。使用 staging generation/临时表或其他可恢复版本切换：新章节和索引完整后原子切换 active revision，再清理旧记录/音频。音频清理走 outbox。
5. **FTS 重建**：记录规则版本和索引状态；失败后可继续/重试，不把未完成索引伪装为有效。批次大小有界，避免一次装入整书正文。
6. **删除书籍**：Room 内父子数据变更原子化；文件删除可重试、可从 DB/outbox 追踪。优先为确属父子关系的表使用外键 `ON DELETE CASCADE`；对 FTS 和外部文件定义单独清理。旧版 `daily_stats.bookId = ""` 哨兵行仅用于兼容历史汇总，本次新 schema 不创建/迁移该行；全局统计如仍是当前功能，应由当前数据聚合查询计算。若保留手动删除，固定单一入口并有覆盖所有子表的测试。
7. 若启用外键级联，检查并移除可能触发“先删后插”副作用的 `INSERT OR REPLACE` 写法；优先 `@Upsert` 或明确 update/insert 语义。
8. 所有文件扫描、音频大小统计、文本导出和转换必须在 IO 调度上下文执行；UI 观察到的是 Flow/结果，不直接同步扫盘。
9. 高频播放位置只在内存流更新；进度持久化按章节/组切换或明确节流策略写入，避免把每帧 position tick 写入 Room。

### 3.4 设置和文件持久化

- `AppConfig` 当前是 DataSaver + SharedPreferences + Compose 状态；`AppSettings` 与 `HearBookProgress` 又承载 DataStore/SharedPreferences 偏好。目标统一为新的 `SettingsRepository` 与新 key；由于尚未正式投产，不迁移旧 key、不做双读双写。旧调试数据允许随清空 app 数据而丢弃；新版本首次启动写入明确默认值。
- Room Repository 不负责音频目录遍历、`.wav/.m4a` 文件读写、文件大小递归计算。元数据持久化和 `AudioFileStore` 分开；音频缓存失效有单一事件/版本策略，不能依赖多个不受控的进程级静态缓存。
- 文件对外以不透明 artifact ID 表示，不把内部目录布局暴露给 feature 或 data-api。

---

## 4. 超大职责类与 UI 拆分清单

> 按职责和变化原因拆分，不把 `FooManager` 换名成 `FooController` 就算完成。每项必须在迁移 PR 中有目标类型、公开 API、依赖方向和测试。

| 当前对象/文件 | 现有混杂职责 | 目标拆分与归属 |
|---|---|---|
| `HearBookRepository.kt`（约 1280 行） | 书目、章节、导入预览/提交、重分章、FTS、替换规则、简繁转换、音频签名/缓存文件、池淘汰、导出 | `core:data`：`RoomBookQueries/Commands`、progress/annotation/settings/audio metadata adapters；`core:usecase`：`PreviewImport`、`CommitImport`、`ResplitBook`、`SearchBook`、`DeleteBook`；`core:text`：纯 parser/replace/split；`core:audio`：`AudioFileStore`/`AudioCacheEvictor`。签名规则归音频配置用例，不由通用 Book Repository 推导 TTS 实现类型。 |
| `HearBookSession.kt`（约 929 行，object） | 进程单例装配、会话状态、开书、播放、睡眠定时、TTS 初始化、Media3 服务控制和文件操作 | 移除 `object` 全局装配；`:core:session` 持有 `ReaderSessionState`、`PlaybackSessionState` 与门面；`core:usecase` 持有书籍/进度操作；`core:audio` 实现音频编排；app Graph 负责创建和注入。Session 不持有 `Context`/Repository/TTS/ExoPlayer。高频 `positionMs` 与低频播放结构状态分开发布。 |
| `BookOpener.kt`（约 594 行） | 打开/切书、开章、路由、跨章跳转、进度恢复、script 切换、播放器/生成状态 | 拆 `OpenBook`/`ReadChapter` 用例、`ReaderNavigationCoordinator`、`ReadingPositionCoordinator`；Session 只协调其状态，不直接接触 Media3 `MediaMetadata`。删除轮询等待式状态协调，使用明确完成结果/Flow。 |
| `GenerationScheduler.kt`（约 672 行） | 队列调度、TTS 生成、预取、完成状态、音频池淘汰、播放列表同步 | 队列优先级/取消由 `AudioTaskManager`；合成与编码由 `ChapterAudioGenerator`；就绪状态由 `ReadyChapterStore`；预取由 `AudioPrefetchPolicy`；淘汰由 `AudioCacheEvictor`。共享依赖只通过 `audio-api`、`data-api`、`tts-api`。 |
| `PlaybackController.kt`（约 531 行） | 播放器意图、播放状态流、章节跳转协调、播放器回调和 Session 具体状态类型 | `core:audio-api` 定义 immutable `PlaybackState`/`PlaybackCommand`/`PlaybackEvent`；`core:audio` 负责 reducer/coordinator；Session 接收事件并发布会话状态。不允许 audio 反向 import `HearBookSession.*` 类型。 |
| `HearBookDao.kt`（376 行，单 DAO） | 书籍、章节、进度、统计、标注、书签、替换规则、音频元数据、FTS 和级联删除 | 拆 `BookDao`、`ChapterDao`、`ProgressDao`、`StatsDao`、`AnnotationDao`、`BookmarkDao`、`ReplaceRuleDao`、`AudioMetadataDao`、`SearchIndexDao`。多 DAO 事务在 `core:data` 统一封装。 |
| `HearBookReaderPane.kt`（约 2,000 行单一 Composable） | 页面状态收集、背景图 IO、章节流、滚动/分页、选区、标注、搜索、播放/睡眠 UI、Overlay | `feature:reader`：`ReaderRoute/ReaderViewModel`、`ReaderScreen`、`ScrollingReader`、`PagedReader`、`ReaderSelectionLayer`、`AnnotationLayer`、`ReaderSearch`、`ReaderControls`；跨 listen 的 Overlay 以 callbacks/slot 注入，不能 import listen feature。 |
| `HearBookPagedReader.kt`（约 1,304 行） | 分页策略、TextMeasurer 调度、手势、绘制、选区/高亮布局、翻页动画 | 拆 `PageLayoutEngine`（纯输入输出可测）、`PageContent`、`PageGestureHandler`、`PageTransition`、`PageSelectionOverlay`；Compose 页面做组合。与文本解析无关的 Compose `TextMeasurer` 布局留 feature:reader；纯页范围/锚点算法放 core:text 或 reader 内纯 Kotlin 包。 |
| `HearBookScreen.kt`（约 827 行） | shelf/catalog/reader 路由、导入/删除/改名、封面文件 IO、对话框和书架 UI 全在一个 Composable | app 负责路由；`feature:shelf` 拆 `ShelfScreen/BookDetailScreen/ImportPreviewScreen/CatalogScreen` 与对应 VM/usecase。Reader Pane 不属于 Shelf feature。导入/删除/封面 IO 移出 Composable。 |
| `HearBookViewModel.kt`（264 行） | 单个 AndroidViewModel 暴露大量 Reader/Listen/Settings 状态并逐个转发 Session 方法 | 不迁入 `core:session`。拆 `ShelfViewModel`、`ReaderViewModel`、`ListenViewModel`、`SettingsViewModel`；VM 只持页面状态、SavedState 和用户事件，不提供另一份业务门面。共享长生命周期播放状态由 session API 提供。 |
| `HearBookManageScreens.kt` | 队列、音频管理、文件导出/分享、扫描存储混在 UI 文件 | `feature:listen` 只保留 queue/cache screen；`core:usecase` 暴露导出命令；`core:audio` 负责 artifact 读取/合并和缓存统计；系统分享/SAF URI 由 app/feature Android adapter 处理。 |
| `HearBookSettingsScreen.kt` / Settings Composable | 单页持有设置状态、直接创建 Repository、模型存储与缓存查询 | Settings VM + `ObserveSettings`/`UpdatePreferences`/`ObserveAudioCache` 用例；DataStore/SharedPreferences 适配在 `core:data`，模型包状态经 TTS 用例，Composable 不直接 new 实现。 |
| `AppUpdateManager.kt`（约 624 行） | 网络探测、Release JSON、重试/Range 下载、哈希校验、权限检查、APK 安装和 UI 状态 | `core:update`：`ReleaseClient`、`ApkDownloader`、`ApkVerifier`、`ApkInstaller`、`UpdateCoordinator`；`core:update-api` 给 feature 的状态/命令；feature VM 渲染 UI；`AppVersion` 由 app 注入。 |
| `HearBookPlaybackService.kt` | Service 直接使用 Session 单例、Repo/Settings/Progress，并硬编码 MainActivity Intent | 留在 `:app`，通过 AppGraph 注入 session/audio/usecase；只做 Android lifecycle/MediaSession 适配。恢复播放走 usecase，不构造 Repository；通知点击 Intent 留 app。 |

### 4.1 UI 拆分验收

- 任一 Composable 不创建 Repository、DAO、TtsModelStorage、AppSettings 或全局 Session 实现。
- Composable 不直接执行文件扫描、长时间解析、导入、导出、数据库批量写入。
- 共享组件只接受明确参数/callback；不跨 feature import 组件、类型和工具函数。
- `feature:reader` 与 `feature:listen` 的共用色板/纯视觉控件放 `core:ui`；业务动作如 cycle sleep 由 Listen VM/usecase 提供。
- Screen state 与业务 session state 不能互相维护重复真相源；SavedStateHandle 只存可恢复路由/轻量 UI 参数。

---

## 5. 设置、主题、日志和更新边界

1. `AppTheme`/color scheme builder 变成纯输入输出：`ThemeKey + darkMode + dynamic color context → ColorScheme`；`core:ui` 不读取 `AppConfig`，不导入 app R。
2. 主题标签资源归 `core:ui` 或 `feature:settings`，主题 token/稳定 key 不带 app 资源 ID。
3. 将 `AppConfig`、`AppSettings`、`HearBookProgress` 的当前业务设置项统一盘点，目标由 `SettingsRepository` 实现。使用新的设置存储与 key，不迁移旧 DataSaver/SharedPreferences/DataStore 数据；旧存储适配和 fallback 在引用迁走后删除。
4. `MyTools` 中电池优化提示、Toast、系统 Intent 留 app/Android feature；不得依赖 app R 的类放进 core。
5. `AppLog` 的文件 sink/Timber 初始化是 app/Android 基础设施；`HearBookLog` 的业务诊断事件不属于 common，转为 `core:diagnostics` 的事件/订阅契约。
6. Update 实现从 app BuildConfig 获取版本值只能通过 app 组装：`AppVersion(name, code)` 注入 `core:update`/feature VM，不允许 feature 导入 `BuildConfig`。
7. Voice pack UI 只能调用 `TtsPackManager`/用例；完成迁移后全局搜索并验证无 `feature:*` 对 `TtsModelStorage`、Sherpa 或系统引擎实现类的引用。

---

## 6. 迁移阶段与每阶段退出条件

P0–P10 是连续的一次性改造任务，不是可分别构建的阶段。每阶段退出依据是清单、引用关系和职责审阅；**不得在阶段结束时运行编译、测试或截图任务**。所有 test source 可以在过程中同步重写/删除，但只在 P11 冻结后统一运行。

| 阶段 | 具体工作 | 阶段结束的非编译核对 |
|---|---|---|
| P0 清单与清理基线 | 记录当前分支/提交和最近可用 CI 结果（若有，不在本次重跑）；盘点所有模块、跨包 import、文件/设置键、废弃方法/测试/依赖和大文件职责；确认旧开发数据可清空 | 形成“保留/迁移/删除”清单；确认没有必须保留的生产数据或历史版本兼容要求；benchmark/profile 不计入产品图 |
| P1 架构骨架 | 一次性登记目标 Gradle modules、namespaces、依赖矩阵、Gradle/Konsist 规则；规则同时覆盖 Groovy 与 Kotlin DSL、`api` 等配置 | 静态核对规则和目标矩阵一致；不运行 Gradle compile/test/CI |
| P2 model/text/common | 抽纯 Kotlin model、文本解析/替换/分章/简繁转换；拆 `ReaderState`/`PlayState` 与领域模型；清掉 common 中 Android/app 代码；移除旧 package alias | 全仓 import/reference 清单无旧 package 残留；test source 已按最终 API 重写，但不执行 |
| P3 database | 拆 DAO；移除 `hdb/appCtx`；建立新的 pre-release schema 基线（建议新 schema version=1）；删除旧 Migration 链、旧 schema 版本夹具、只验证历史升级的测试，以及旧版本 destructive-fallback/legacy-db 清理分支；保留最新 schema 创建/约束测试源码 | schema 只包含目标结构；明确本地数据库必须清空/卸载旧调试包；不编译、不运行 migration tests |
| P4 data-api 与 data 实现 | 先定义 ports/DTO，再拆 Repository；移除 parsing、TTS 实现和同步扫盘；实现 DataGraphFactory；用新设置模型初始化默认值，删除对旧 DataSaver/SharedPreferences key 的兼容读写 | 旧 Repository/DAO 的所有调用方迁走；旧设置 fallback、双读双写和迁移代码无引用后删除；测试源码按新数据行为更新但不执行 |
| P5 TTS API 与实现 | 建纯 Kotlin TTS/voice/model/pack API；SystemTTS/Sherpa/ModelStorage 放 `:core:tts`；feature 迁到端口；删除仅服务旧模型目录/旧配置格式的兼容分支 | 全仓无 feature 对 TtsModelStorage/SystemTtsEngine/Sherpa 的 import；API、假实现和测试源码齐全，不运行测试 |
| P6 Audio API 与实现 | 定义 AudioPlayer/AudioFileStore/AudioGenerator/PlaybackState/Events；拆队列/生成/淘汰；禁止 audio import session；Service 留 app；移除仅供旧 app 私有缓存布局使用的 fallback | 旧缓存路径、旧 bucket/signature fallback 已确认无当前用例并删除；当前所需 WAV/M4A 功能保持；引用图闭合，不构建 |
| P7 UseCase 与 Session | 建明确命令用例；Session 改为注入式会话对象和只读 Flow；拆 BookOpener/PlaybackController/SleepTimer；Android VM 不迁入 session | session 无 Android UI、Context、Room、Media3、TTS 实现；方法/状态单一所有者明确；静态核对所有调用点，不运行编译 |
| P8 Feature 纵向拆分 | 一次完成 shelf/reader/listen/settings；迁移所有直接 Repo 调用；按 feature 建 VM/state；app 负责 routes/composition | 全仓无 feature→feature/app 和 UI→实现依赖；旧 Composable/VM/组件在零引用后删除；截图测试源码按最终结构更新，不截图 |
| P9 UI/theme/common 收口 | 迁 core-ui；解耦 app R/AppConfig；移除无使用的 lib-compose/资源/依赖；UI 切换至统一设置端口；删除旧设置入口 | core-ui 无 app import；所有主题资源有唯一归属；旧包、旧资源、无用 dependencies 无引用；不构建 |
| P10 Update 与杂项清理 | 拆 update-api/实现；注入 AppVersion；分开网络、下载、校验、安装；全仓清理废弃方法、重复 DTO、旧测试类和未使用依赖 | `git grep`/源码索引核对无旧引用；所有删项有“无调用方/被新职责替代”的依据；最终测试集合已整理 |
| P11 冻结与唯一一次统一验证 | 停止新增功能和清理范围变更；确认所有模块、目录、实现、测试、资源、manifest、依赖及文档都已完成后，执行第 7.3 节的统一构建/测试命令 | 只有最终统一构建和全部最终门禁通过，才标记重构完成；如果失败，先修完所有问题，再重新执行同一套最终命令，不回到按阶段编译 |

> P7 不包含 Android ViewModel 搬入 session；ViewModel 始终属于 app/feature presentation。P6 的 Service 接线留在 app。阶段中允许静态源码检索和 review，但不得声称代码“已通过编译/测试”。

---

## 7. 架构校验与 CI 规则

### 7.1 Gradle 项目依赖校验

不能只扫描 `implementation(project(...))`。校验器必须基于 Gradle Project/Resolved Configuration model，而不是只用正则读脚本；至少检查：

- Production compile/runtime 图中的 `api`、`implementation`、`compileOnly`、`runtimeOnly`；
- Android build type/flavor 的项目依赖（如 `debugImplementation`、`releaseImplementation`）；
- `api` 传递暴露的项目依赖和实际 resolved dependency graph；
- 当前 Groovy `app/build.gradle` 与各 Kotlin DSL build script；可以逐步统一 DSL，但校验不得以此为前置条件；
- KSP/插件依赖另列构建规则，不混入运行时模块白名单；
- `testImplementation`、`androidTestImplementation`、benchmark/profile 依赖使用单独的 test/tooling allowlist。

规则存放在 root `build-logic`/convention plugin 或单一架构配置文件中，不要每个模块各写不一致的断言。新增模块必须显式登记允许边；未知产品模块默认拒绝。

### 7.2 Konsist/源码规则

1. `core:model`、`core:text`、`core:data-api`、`core:audio-api`、`core:tts-api`、`core:update-api` 禁止 `android.*`、`androidx.compose.*`、`androidx.room.*`、app package、`BuildConfig`、Room Entity、具体实现类。
2. 所有 `feature:*` 禁止 import 其他 feature、`:app` package、`core:data`/`core:audio`/`core:tts`/`core:update` 实现 package。
3. feature 禁止构造具体 Repository/DAO/TtsModelStorage/播放器/Database；Composable 包禁止发起同步文件系统扫描。
4. `core:data` 禁止 import `core:audio`、`core:session`、`core:ui`、feature、app；只实现 data-api。
5. `core:audio` 禁止 import session、ui、feature、app、TTS 实现；只依赖 audio/data/tts API。
6. `core:session` 禁止 import Android UI/ViewModel、Media3、Room、`core:data` 实现和 app；只能依赖会话契约/用例/纯 Kotlin 类型。
7. `core:ui` 禁止 import `AppConfig`、app R、BuildConfig、data/session/audio/usecase/feature；theme 只用本模块资源或纯 token。
8. `core:common` 禁止 Android、Compose、业务 package、app R/BuildConfig；新增公共代码须说明至少两个独立调用方和稳定抽象。
9. data-api/public API 禁止返回 Entity、DAO、Context、Uri、File/Path、TTS/Media3 类型；API 签名检查覆盖 public/protected 声明。
10. `core:database` 禁止全局 application context、隐式 DB singleton、业务查询规则和 Repository。

### 7.3 测试与最终统一门禁

本节测试源码在重构期间同步创建、修改或删除，但**全部只在 P11 代码冻结后统一执行**；P0–P10 不运行 Gradle build/test/lint/截图任务。由于不做历史兼容，删除只覆盖旧 schema upgrade 链和对应 migration fixtures，不删除当前 schema、当前业务行为和模块边界测试。

- 纯 Kotlin 模块：普通 JVM 单测，不使用 Robolectric；验证文本规则、分页边界、状态 reducer、签名/映射等。
- Data：DAO query、Room in-memory、DataStore fake、并发与事务测试；验证新 schema 创建、索引、约束和事务，不测试旧版本数据库升级。
- Migration：pre-release 全新 schema 不带历史 Migration 链；保留最新 schema 的创建/约束测试。首次正式发布后建立新基线，之后再按正式发布版测试 migration。
- 导入/重分章：大书、取消、异常、进程中断恢复、重试、重复提交测试，验证当前版本本身的可靠性，不要求读取旧版本私有数据。
- 文件系统：临时目录测试删除幂等、缓存计数失效、写临时文件原子替换、当前版本目录清理。
- 查询：`EXPLAIN QUERY PLAN`/代表性数据性能测试；验证索引、稳定排序、分页和 FTS 多 variant 合并。
- Session/audio：Fake TTS/player/storage 测取消、抢占、切书代次、状态流更新、服务恢复；高频 position 不触发整屏结构流变化。
- UI：feature 状态测试和 Roborazzi/截图对比；迁移不应改变当前需求行为。删除已被替代 API 的重复测试类、过期夹具和只测旧兼容分支的测试；保留每条当前业务规则至少一处有效覆盖。
- **唯一最终命令**（在 `L-Reader` 根目录、全部代码和清理完成后执行）：

  ```powershell
  .\gradlew.bat clean build lint verifyRoborazziAppDebug
  ```

  `build` 覆盖最终生产编译和常规 check/test；同一次 Gradle 调用运行 lint 与截图验证。若某平台专属测试（如 connected/device test）不能由该 task graph 执行，应在这次最终验证窗口作为同一轮收尾任务执行，不得提前拆到 P0–P10。
- 最终 CI 执行顺序：依赖图检查 → Konsist → 全模块 JVM/Room tests → 所有目标 variant assemble/build → lint → UI/screenshot gate；任何失败均先修复，再对完整最终命令重新验证。

---

## 8. 现有文件归属速查

| 当前文件/类型 | 目标模块与目标责任 |
|---|---|
| `hearbook/data/TxtParser.kt`、`ChapterLoader.kt`、`ReplaceRules.kt`、`ScriptConverter.kt`、`ImportAssembler.kt`、`ReadingProgress.kt` | `:core:text`（纯规则与算法）；Entity mapper 不随之搬入 |
| `ChapterDisplay.kt`、`ChapterCatalog` | 拆可复用纯 title/classification 逻辑到 `:core:text` 或 model helper；UI 展示拼装由 `feature:reader`/shelf state 完成 |
| `HearBookRepository.kt` | 分拆到 `:core:data` adapters、`:core:usecase`、`:core:audio`，不整体搬迁 |
| `bookNameFromUri`、SAF/ContentResolver 文件选择适配 | `:app`/feature Android 边界；不进入 core/data-api |
| `HearBookDao.kt`、Entities、Database、schema | `:core:database`，拆 DAO，移除 `hdb/appCtx`；不保留旧版本 Migration 链 |
| `AppSettings.kt`、`HearBookProgress.kt` | 功能字段归并到 `:core:data` 的设置/进度仓储；旧存储 fallback/key 映射删除，使用新默认值 |
| `AnnotationStore.kt`、`BookmarkStore.kt`、`ReadingStatsStore.kt` | `:core:data` 实现；领域值对象进 model |
| `HearBookSession.kt`、`ReadingSession.kt`、`BookOpener.kt` | `:core:session` + `:core:usecase`；移除 singleton、Android 和实现依赖 |
| `HearBookViewModel.kt` | 按 Shelf/Reader/Listen/Settings 拆到各 feature；不进 core:session |
| `HearBookPlayer.kt`、`PlaybackController.kt`、`GenerationScheduler.kt`、`AudioTaskManager.kt`、`HearBookTts.kt`、`SleepTimer.kt` | audio-api 与 audio 实现分拆；状态/接口/API 与编排实现分离 |
| `HearBookPlaybackService.kt` | `:app/service` Android 入口适配，依赖注入，不直接 new Repository/Session singleton |
| `LocalTts.kt`、TTS models/contracts | `:core:tts-api`；SystemTts/Sherpa/TtsModelStorage 实现进 `:core:tts` |
| `compose/theme/*`、Widgets | 设计 token/Compose 视觉能力进 `:core:ui`；app state/resources 改纯参数注入 |
| `ThemeSelectionDialog.kt`、settings screens | `:feature:settings`；只用 VM/usecase 和 core-ui |
| `HearBookScreen.kt`、BookDetail/import dialogs | 拆到 `:feature:shelf`；路由由 app 组合 |
| `HearBookReaderPane.kt`、`HearBookPagedReader.kt`、`ReaderSelection.kt` | 拆到 `:feature:reader` 内部职责包；共享颜色不跨 feature import |
| `HearBookListeningViews.kt`、manage screens、sleep label/action | UI 进 `:feature:listen`；动作走 Session/usecase；不引用 reader 类型/tts 实现 |
| `AppUpdateManager.kt`、`AppUpdateDialog.kt` | Dialog/VM 进 `:feature:update`；Update API/实现拆 `:core:update-api`、`:core:update` |
| `AppLog.kt`、`MyTools.kt`、Toast/Android helpers | Android/app 边界；不进入纯 `:core:common` |
| `HearBookLog.kt` | `:core:diagnostics` 事件与状态契约；Timber/文件写入 sink 由 app 接线 |
| `AppConfig.kt` | app 配置入口逐步由 `SettingsRepository`/ThemeKey 注入替代；不再被 core-ui 引用 |

---

## 9. 完成定义

只有全部满足以下条件才称为“架构重构完成”：

- 目标依赖图与 Gradle resolved dependency graph 一致，无非法项目边、传递 `api` 泄漏或 feature 互依。
- AppGraph 是唯一实现装配点；业务层不再使用可变全局 object 持有可替换依赖。
- feature 没有直接访问 data/tts/audio/update 实现；所有业务命令能追踪到单一 usecase。
- `:core:model`/纯契约模块可在纯 JVM 环境编译和测试（只在本次全量结束后的最终验证中执行）。
- 新 schema、当前设置默认值、导入/删除/重分章和文件缓存均有当前版本测试；不测试旧 schema、旧 key 或旧缓存目录迁移。
- 所有无调用方的旧文件、包、资源、方法、构造器、Gradle 依赖及过期/重复测试类均已删除；当前行为和架构边界测试仍完整。
- 第 4 节列出的超大职责均已落实到具体拆分类/模块；不存在只是搬文件或换名的“伪拆分”。
- 所有最终架构测试、数据测试、单测、UI 回归和截图任务只在全量改造结束后统一执行并通过；所有例外有责任人、原因和到期条件。

> 最终标准不是“模块数达到 22”，而是每个模块只有清晰的变化原因、每个依赖都指向稳定抽象、每个业务动作都有明确入口、每个数据流程都能验证正确性与成本。

---

## 附录 A：审阅阶段已确认的现状风险（供迁移核对）

- `HearBookRepository.kt` 约 1280 行，当前集中书目、导入、重分章、FTS、音频文件和缓存池职责。
- `HearBookSession.kt` 约 929 行，是进程级 object；当前初始化直接创建 Repo/TTS/Player/Progress。
- `HearBookDao.kt` 约 376 行，覆盖多张无外键表、多个子域和 FTS。
- `HearBookReaderPane.kt` 近 2,000 行单一 Composable；`HearBookPagedReader.kt` 约 1,304 行。
- `HearBookScreen.kt` 约 827 行，并在 Composable 中创建 Repo、发起数据/文件操作、组合 Reader Pane。
- `HearBookViewModel.kt` 是 AndroidViewModel，持有 SavedState/Compose 状态并转发大量 Session 方法，不能迁入 core/session。
- `HearBookPlaybackService.kt` 当前引用 Session、Repo/Settings/Progress 和 app `MainActivity`，必须改接线后才能进入目标结构。
- `Theme.kt` 直接读写 AppConfig；`AppTheme.kt` 使用 app R；`MyTools.kt` 使用 app R，三者都不能原样搬入 core 模块。
- update 实现/弹窗当前引用 app BuildConfig；feature:update 必须改为注入 AppVersion。
- listen UI 当前引用 `TtsModelStorage` 和 reader `ReadPalette`；必须分别改为 tts port/usecase 与 core-ui palette/参数。
- `lib-compose` 当前使用 `api(project(":lib-common"))`；架构依赖校验必须覆盖 `api` 及所有 production project dependency，不可只查 `implementation`。
- 当前 `:app` 使用 Groovy `build.gradle`，数据库模块有全局 `hdb`/`appCtx`；校验与 AppGraph 迁移必须覆盖这些现状。
- 当前旧数据库 schema、旧 DataSaver/SharedPreferences key、旧音频 bucket/路径均不作为兼容目标；重构前清空开发数据，删除仅用于升级兼容的迁移/fallback/双读代码。
- 本次不分段构建；P0–P10 不触发 Gradle 编译/测试/截图/CI，所有任务完成并冻结后统一执行第 7.3 节最终命令。

（以上为重构前核对清单；实施时完成的项目标记状态即可，不要为中间状态运行构建。）
