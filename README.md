# L-Reader

一款聚焦**本地 TXT 沉浸阅读与离线 AI 听书**的 Android 应用（Kotlin + Jetpack Compose + Material 3）。  
默认以轻快纯粹的**阅读模式**进入，也可随时进入**听书模式**，配合应用内按需下载的中文离线语音包与 M4A 压缩音频缓存，兼顾小巧安装包体积、丝滑翻页手感与自然流畅的本地语音朗读体验。

---

## 核心特色与功能

### 1. 书架与智能分章导入
- **免繁琐配置导入**：自动识别 UTF-8 / GBK / GB18030 等编码，支持多本 TXT 批量入队导入、实时进度展示与随时取消。
- **Legado 风格智能分章引擎**：内置多套目录正则规则与规则竞争机制（自动锁定全书主导章号格式、提取卷/篇上下文），有效过滤引号对白、正文中夹杂的序号列表与过短伪章；导入前和书籍详情页均支持重命名、拆分、删除与**重新分章**。
- **书架管理**：支持自定义封面、书架分组、排序、长按批量清理或彻底删除书籍及对应音频缓存。

### 2. 沉浸式阅读体验
- **6 种翻页方式**：`滚动`（柔和惯性阻尼）/ `上下` / `仿真`（2D 贝塞尔曲线卷页、正反透页与立体纸面光影）/ `覆盖`（轻薄边缘阴影）/ `平移` / `无动画`；支持统一点击分区、音量键翻页与跨章无缝衔接。
- **三层正交背景与外观**：默认采用**暖羊皮**护眼米黄底色（另内置冰川白、水墨夜、豆沙青、雾霭灰）；**背景纯色**、**书籍质感**（纯净 / 柔光书页 / 宣纸微噪 + 独立透明度）与**自定义背景图**（独立透明度）完全解耦、自由组合。
- **精细排版与简繁同源**：字号（支持双指缩放与整型手填）、行距、段距（支持合法整数直接输入）、字体（默认 / 衬线 / 等宽及自定义 TTF/OTF）；原文 / 简体 / 繁体按书籍持久化，正文、全文检索与语音朗读同步转换。
- **精准选词与全书检索**：长按正文可拖动两端角标精准划词（含跨章预览段落），提供 `划线 | 复制 | 书签`；目录支持按卷折叠、标注汇总与基于 Room FTS4 的全书毫秒级检索。

### 3. 离线 AI 听书与播控体验
- **阅读与听书模式分离**：冷启动默认进入纯阅读模式，点击开启听书后再按需加载语音引擎，不拖慢日常看书。
- **三大精简音色引擎**（离线模型不进 APK，按需下载至应用私有目录 `filesDir/tts/`，不写外部公共存储）：
  1. **系统语音（兜底）**：`0 MB`，免下载开箱即用，调用系统自带 `TextToSpeech`。
  2. **女青全文 · 标贝清朗**（`baker_female`，约 `140 MB`）：22.05kHz Matcha + Vocos 标贝录音棚纯中文女声，结巴分词前端，无洋腔底噪。
  3. **男青全文 · 超文清朗**（`chaowen_male`，约 `65 MB`）：22.05kHz Piper `zh_CN-chaowen-medium` 清朗男声，纯中文拼音前端，带自然换气停顿。
- **国内镜像加速与独立管理**：支持阿里云 ModelScope 镜像、HF 镜像与官方源，支持 HTTP Range 断点续传；各语音包独立下载、独立进度条、独立移除，「清理缓存」提供二次确认并明确区分仅清音频缓存或连同语音包一并清除。
- **极速跳播与流畅断句**：单次推理上限放宽至 110 字减少句中割裂，首组保持 50 字轻量化起播；点击 **「从此句朗读」** 若目标位置未合成，将优先切出极速起头包秒出声再流式补齐后续音频；支持后台 WorkManager 整本离线预生成。
- **专注听书与人性化交互**：
  - **专注听书页**：支持轻触任意句子直接跳读；顶部展示当前章名与「退出专注 / 退出听书」；配备 **0.5x–3.0x 磁性吸附倍速滑杆**（关键节点防抖吸附）及睡眠定时（倒计时 / 本章播完停 / 本段播完停）。
  - **自动居中跟读与防误打断**：朗读当前句高亮并自动居中；长按选词时自动定格界面、取消选中立即回正；手动滑走浏览短时间无操作后自动归位。
  - **统一悬浮药丸 & 系统媒体控制**：离开正文切换至目录、书架或设置页时自动浮现底部药丸播控条，回到正文自动隐身且播放不断；锁屏与系统通知栏集成 Media3 `MediaSessionService` 持续播控。
- **M4A 高压缩音频缓存**：合成 PCM 经软限幅峰值归一化消除削波杂音后编码为 `96kbps` AAC-LC (`.m4a`)，兼顾清亮语音频响与小体积存储，并支持按章导出分享。

### 4. 应用更新与辅助工具
- **应用内自更新**：每次冷启动若检测到网络可用，将静默检查 GitHub Release 最新版本（优先通过 `ghfast.top` / `gh-proxy.com` 国内镜像拉取 `update.json`，兜底 GitHub Releases API），支持设置页手动 **「检查更新」**、断点续传、SHA-256 校验与一键拉起系统安装。
- **正文净化与运行日志**：支持正文替换规则管理；运行日志支持普通 `INFO` 跨日自动清理且长期保留历史 `ERROR` 排查记录。

---

## 技术栈与模块结构

| 类别 / 模块 | 说明 |
|---|---|
| 语言与界面 | Kotlin 2.1.10 · Jetpack Compose (BOM 2025.02.00) · Material 3 |
| 系统要求 | `minSdk 26` (Android 8.0+) · `compileSdk / targetSdk 35` · `arm64-v8a` |
| 媒体与语音 | AndroidX Media3 1.5.1 (`ExoPlayer` + `MediaSessionService`) · `sherpa-onnx` v2.0.3 · `MediaCodec` / `MediaMuxer` |
| 数据与后台 | Room 2.6.1 (FTS4 全文检索) · Jetpack DataStore · WorkManager 2.9.1 |
| `app` | UI 界面、阅读引擎（分页/滚动/仿真翻页）、听书会话、播放控制、应用内更新与仓库管理 |
| `lib-tts-local` | 本地 TTS 抽象、`sherpa-onnx` JNI 封装、语音包目录定义与镜像断点下载器 |
| `lib-database` | Room 数据库、Migration 与书籍/章节/进度/标注/替换规则 DAO |
| `lib-common` / `lib-compose` | 通用工具、音频电平计算与共享 Compose 基础组件 |
| `baselineprofile` / `macrobenchmark` | 启动基线配置文件与真机冷启动性能基准模块 |

---

## 构建说明

- **环境要求**：JDK 17、Android SDK 35、`minSdk 26`

```powershell
# 1. 拉取 sherpa-onnx 运行时 AAR（约 50MB，不入库，仅首次需要）
powershell -NoProfile -ExecutionPolicy Bypass -File .\fetch-assets.ps1

# 2. 构建 Debug / Release APK
.\gradlew :app:assembleAppDebug
```

> 若需本地构建带正式签名的 Release 包，可在根目录 `local.properties` 中配置 `KEY_PATH`、`KEY_PASSWORD`、`ALIAS_NAME`、`ALIAS_PASSWORD`。项目推送 `v*` 标签后，GitHub Actions（`.github/workflows/release-apk.yml`）会自动构建发布 `L-Reader.apk` 与配套 `update.json`。

---

## 贡献者与致谢

### 项目贡献者
- **核心维护与重构（L-Reader）**：[@MaplesukiD](https://github.com/MaplesukiD)（[L-Reader](https://github.com/MaplesukiD/L-Reader)）
- **上游基础框架与早期贡献者**：[@jing332](https://github.com/jing332)（衍生自早期 [tts-server-android](https://github.com/jing332/tts-server-android) 基础框架与通用组件）、`BirthCat`

### 开源项目与模型致谢
- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) —— 端侧离线语音合成推理运行时
- [Matcha-icefall-zh-baker](https://huggingface.co/csukuangfj/matcha-icefall-zh-baker) & [vits-piper-zh_CN-chaowen-medium](https://huggingface.co/csukuangfj2/vits-piper-zh_CN-chaowen-medium) —— 中文女青与男青离线语音模型
- [AndroidX Media3](https://github.com/androidx/media) & [Jetpack Compose](https://developer.android.com/jetpack/compose) —— 音频播放控制与声明式界面框架
- [Legado](https://github.com/gedoor/legado) —— 默认 TXT 目录分章规则设计参考

---

## License

本项目采用 [MIT License](LICENSE) 开源协议：

```text
Copyright (c) 2022-2025 jing332 and contributors
Copyright (c) 2025-2026 MaplesukiD (L-Reader)
```
