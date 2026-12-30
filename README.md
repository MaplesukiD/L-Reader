# L-Reader

一款聚焦**本地 TXT 沉浸阅读与离线多角色 AI 听书**的 Android 应用（Kotlin + Jetpack Compose + Material 3）。  
默认以轻快纯粹的**阅读模式**进入，也可随时切入**听书模式**，结合应用内按需下载的中文离线语音包、端侧 ONNX 角色识别模型与 M4A 压缩音频缓存，兼顾小巧安装包体积、丝滑翻页手感与自然流畅的多角色本地语音朗读体验。

---

## 核心特色与功能

### 1. 书架与智能分章导入
- **免繁琐配置导入**：自动识别 UTF-8 / GBK / GB18030 等编码，支持多本 TXT 批量入队导入、实时进度展示与随时取消。
- **Legado 风格智能分章引擎**：内置可切换的分章规则组与规则竞争机制，有效过滤引号对白、正文中夹杂的序号列表与过短伪章；导入前和书籍详情页均支持重命名、拆分、删除与**重新分章**。
- **书架管理**：支持自定义封面、书架分组、排序、长按批量清理或彻底删除书籍及对应音频缓存，以及导出纯文本。

### 2. 沉浸式阅读体验
- **6 种翻页方式**：`滚动` / `上下` / `仿真` / `覆盖` / `平移` / `无动画`；支持统一点击分区、音量键翻页与跨章无缝衔接。
- **精细排版与简繁同源**：支持字号、行距、段距、字体（SAF 导入 `ttf / otf / ttc`）与纸张质感组合；支持转换 `原 / 简 / 繁` 并按书籍持久化，正文、全文检索与语音朗读同步生效；支持自定义广告/乱码替换规则。
- **精准选词与全书检索**：长按正文拖动两端角标精准划词，提供 `划线 | 复制 | 书签`；目录支持按卷折叠、标注汇总与基于 Room FTS4 的全书毫秒级检索。

### 3. 离线多角色 AI 听书与播控体验
- **阅读与听书模式分离**：冷启动默认进入纯阅读模式，点击开启听书后再按需加载语音引擎，不拖慢日常看书。
- **三大独立离线语音包**（`sherpa-onnx` 端侧合成，应用内按需镜像下载）：
  1. **沉稳男声 - 超文**（约 65 MB）：22.05kHz Piper 中文男声，清朗平稳、久听不累，适合全文旁白。
  2. **情绪男声 - 凡尘**（约 125 MB）：16kHz VITS 凡尘男声，语气起伏丰富，适合男角色对白。
  3. **清亮女声 - 标贝**（约 140 MB）：22.05kHz Matcha + Vocos 标贝录音棚纯中文女声 + 结巴词典，干净自然，适合女角色对白或全书女声。
- **端侧 ONNX 角色识别与多角色配音（Speaker v5.4）**：
  - 支持在「设置 → 角色识别模型」按需下载独立模型包（`ner + gender + speaker + vocab`，支持应用级后台下载、HTTP Range 断点续传与 SHA-256 校验）；未下载时自动使用内置规则引擎。
  - 按 **旁白 / 男声对白 / 女声对白** 三角色自动分声线，支持在目录「角色」页查看整书三态角色表（男 / 女 / 待确认）、一键改性别、手动添加、别名合并/拆分，并支持**为主角绑定专属离线音色**与改后**一键重合成当前章**。
  - 提供「保守 / 均衡 / 积极」三档多角色识别策略热切换，并支持全书断点扫描。
- **国内镜像加速与独立管理**：支持阿里云 ModelScope 镜像、HF 镜像与官方源，支持 HTTP Range 断点续传；各语音包与角色模型独立下载、独立管理。
- **极速跳播与流畅断句**：单次推理上限放宽至 110 字减少句中割裂，首组保持 50 字轻量化起播；点击 **「从此句朗读」** 若目标位置未合成，将优先切出极速起头包秒出声再流式补齐后续音频；支持选章排队预生成。
- **专注听书与人性化交互**：
  - **专注听书页**：支持轻触任意句子直接跳读；配备 **0.5x–3.0x 磁性吸附倍速滑杆**及睡眠定时（倒计时 / 本章播完停 / 本段播完停）。
  - **自动居中跟读与防误打断**：朗读当前句高亮并自动居中；长按选词时自动定格界面、取消选中立即回正；手动滑走浏览短时间无操作后自动归位。
  - **统一悬浮窗 & 系统媒体控制**：离开正文切换至目录、书架或设置页时自动浮现底部药丸播控条，回到正文自动隐身且播放不断；锁屏与系统通知栏集成 Media3 `MediaSessionService` 持续播控。
- **多音色桶共存与 M4A 高压缩缓存**：合成 PCM 经软限幅归一化后编码为 `96kbps` AAC-LC (`.m4a`)，按 `(bookId, chapter, bucket)` 桶化共存与 LRU 自动淘汰（全局 500 MB 上限），支持按章导出分享。

---

## 技术栈与模块结构

| 类别 / 模块 | 说明 |
|---|---|
| 语言与界面 | Kotlin 2.1.10 · Jetpack Compose (BOM 2025.02.00) · Material 3 |
| 系统要求 | `minSdk 26` (Android 8.0+) · `compileSdk / targetSdk 35` · `arm64-v8a` |
| 媒体与语音 | AndroidX Media3 1.5.1 (`ExoPlayer` + `MediaSessionService`) · `sherpa-onnx` v2.0.3 · ONNX Runtime 1.28 · `MediaCodec` / `MediaMuxer` |
| 数据与日志 | Room 2.6.1 (FTS4 全文检索) · Jetpack DataStore · Timber + 环形日志文件 |
| `app` | UI 界面、阅读引擎（分页/滚动/仿真翻页）、听书会话、播放控制、角色识别编排与应用内更新 |
| `core-data` | 听书数据层：Repository、TXT 分章与编码检测、音频池存储、替换规则、简繁转换与设置 |
| `lib-tts-local` | 本地 TTS 抽象、`sherpa-onnx` JNI 封装、ONNX 角色/性别/说话人推理、语音包与角色模型断点下载器 |
| `lib-database` | Room 数据库、显式 Migration 与书籍/章节/进度/标注/替换规则 DAO |
| `lib-common` / `lib-compose` | 通用工具、音频电平计算与共享 Compose 基础组件 |
| `baselineprofile` / `macrobenchmark` | 启动基线配置文件与真机冷启动性能基准模块 |

---

## 构建说明

- **环境要求**：JDK 17、Android SDK 35、`minSdk 26`

```powershell
# 1. 拉取 sherpa-onnx 运行时 AAR（约 50MB，不入库，仅首次需要）
powershell -NoProfile -ExecutionPolicy Bypass -File .\fetch-assets.ps1

# 2. 构建 Debug / Release APK
.\gradlew.bat :app:assembleAppDebug
```

---

## 致谢

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) —— 端侧离线语音合成推理运行时
- [Matcha-icefall-zh-baker](https://huggingface.co/csukuangfj/matcha-icefall-zh-baker)、[vits-piper-zh_CN-chaowen-medium](https://huggingface.co/csukuangfj2/vits-piper-zh_CN-chaowen-medium) & [vits-zh-hf-fanchen-wnj](https://huggingface.co/csukuangfj/vits-zh-hf-fanchen-wnj) —— 中文离线语音模型
- [AndroidX Media3](https://developer.android.com/media/media3) & [Jetpack Compose](https://developer.android.com/jetpack/compose) —— 音频播放控制与声明式界面框架
- [Legado](https://github.com/gedoor/legado) —— 默认 TXT 目录分章规则设计参考

---

## License

本项目采用 [MIT License](LICENSE) 开源协议：

```text
Copyright (c) 2025-2026 MaplesukiD (L-Reader)
```
