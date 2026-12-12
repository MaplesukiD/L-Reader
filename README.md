# L-Reader

本地 TXT 阅读与离线听书的 Android 应用（Kotlin + Jetpack Compose + Material 3）。

阅读为默认模式，可切换到听书模式：离线语音包按需下载，音频按章生成并缓存。

---

## 功能概览

### 书架与导入
- 导入 TXT：正则目录规则分章，导入前预览章节；空章/丢弃章节在装配阶段跳过。
- 书架：按最近阅读排序、按分组筛选；书名重命名、删除书籍与其音频缓存。
- 书籍详情：查看章节列表，选择阅读或听书。

### 阅读
- 两种阅读方式：滚动与上下分页，跟随设置即时生效。
- 排版可调：字号、行高、段间距。
- 主题：11 套配色（含动态取色）与跟随系统深色；自动翻页（秒数可配）。
- 定位与批注：按章内字符偏移保存进度、书签、划线标注备注。
- 全书检索：Room FTS4 索引，命中定位到章/句。

### 听书
- 离线 TTS：系统语音 + 本地 sherpa-onnx 语音包，按音量/模型独立下载与删除。
- 播放：Media3 `MediaSessionService`（锁屏/通知栏控制）、上一章/下一章、按句起播。
- 生成：按章排队、优先级抢占、预取与缓存池淘汰；合成结果落盘复用。
- 睡眠定时：按分钟 / 本章完 / 本段完。

### 其它
- 简繁转换（原文 / 简体 / 繁体，按书保存）。
- 文本替换规则（显示 / 朗读 / 索引统一入口）。
- 应用内更新（检查版本、断点下载、校验后调起安装）。

---

## 模块结构（22 个产品模块）

依赖方向：`app → feature / usecase / session → data-api / audio-api / tts-api → 实现模块`。
产品模块依赖白名单由 `build-logic` 的 `lreader.architecture` 插件在构建期校验。

| 模块 | 职责 |
|---|---|
| `:app` | Application、Activity、导航壳、前台播放服务、组合根 `AppGraph`、日志与崩溃处理 |
| `:feature:shelf` / `reader` / `listen` / `settings` / `update` | 各页面 UI、页面状态（ViewModel）与用户动作；只依赖契约与用例 |
| `:core:model` | 领域值对象（书/章/进度/标注/播放/设置值） |
| `:core:text` | 编码探测外的纯文本能力：目录规则、分章、分句、替换、简繁、分页与锚点 |
| `:core:common` | 纯 Kotlin 通用小件（调度器/时钟抽象） |
| `:core:ui` | Compose 设计系统与主题（`ThemeKey` + 配色方案） |
| `:core:diagnostics` | 诊断事件模型与 sink 契约 |
| `:core:data-api` | 数据端口（书目/章节/进度/标注/书签/设置/音频元数据/搜索索引） |
| `:core:database` | Room 实体、拆分后的 DAO、schema（pre-release 基线 v1） |
| `:core:data` | 端口实现：Room 适配、DataStore 设置、事务 |
| `:core:audio-api` / `:core:audio` | 播放与生成契约 / Media3+编解码实现、缓存池与调度 |
| `:core:tts-api` / `:core:tts` | 合成与语音包契约 / 系统 TTS、sherpa-onnx、模型存储 |
| `:core:usecase` | 导入、搜索、进度、标注、设置等应用用例 |
| `:core:session` | 进程级阅读/播放会话状态与命令门面（无 Android/UI 依赖） |
| `:core:update-api` / `:core:update` | 更新契约 / HTTP 下载、校验与安装适配 |
| `:baselineprofile`、`:macrobenchmark` | 启动基线与真机性能基准（工具模块，不参与产品依赖白名单） |

构建脚本统一为 Kotlin DSL，版本集中在 `gradle/libs.versions.toml`；
公共 Android/Kotlin 配置由 `build-logic` 约定插件提供，模块只声明差异部分。

---

## 构建说明

环境要求：JDK 17、Android SDK 35（`minSdk 26`）。

```powershell
# 1) 拉取 sherpa-onnx 运行时 AAR（约 50MB，不入库，仅首次需要）
powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\fetch-assets.ps1

# 2) 编译 Debug APK
.\gradlew.bat :app:assembleAppDebug

# 3) 全量门禁：架构校验 + 编译 + 单测 + lint + 截图比对
.\gradlew.bat verifyArchitecture clean build lint verifyRoborazziAppDebug
```

截图基线记录：`.\gradlew.bat recordRoborazziAppDebug`（产物在 `app/screenshot`）。

---

## 致谢

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) —— 端侧离线语音合成推理运行时
- [Matcha-icefall-zh-baker](https://huggingface.co/csukuangfj/matcha-icefall-zh-baker) & [vits-piper-zh_CN-chaowen-medium](https://huggingface.co/csukuangfj2/vits-piper-zh_CN-chaowen-medium) —— 中文女青与男青离线语音模型
- [AndroidX Media3](https://github.com/androidx/media) & [Jetpack Compose](https://developer.android.com/jetpack/compose) —— 音频播放控制与声明式界面框架
- [Legado](https://github.com/gedoor/legado) —— 默认 TXT 目录分章规则设计参考

---

## License

本项目采用 [MIT License](LICENSE) 开源协议:

```text
Copyright (c) 2025-2026 MaplesukiD (L-Reader)
```
