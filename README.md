# L-Reader

本地 TXT 阅读与 AI 听书应用（Kotlin + Jetpack Compose + Material 3）。  
默认以轻快纯粹的**阅读模式**进入，也可随时切换到**听书模式**，配合应用私有存储的离线语音包与 M4A 压缩音频缓存，兼顾安装体积与自然中文朗读体验。

> **首次构建前**：先运行 `powershell -NoProfile -ExecutionPolicy Bypass -File .\fetch-assets.ps1` 拉取 `sherpa-onnx` 运行时 AAR（`~50MB`，不入库）。

---

## 核心特性

### 1. 书架与导入
- **免繁琐配置导入 TXT**：自动识别 UTF-8 / GBK / GB18030 等编码并使用默认分章规则切分，导入前支持重命名、拆分与删除章节
- **批量导入**：多本 TXT 顺序入队提交，实时显示章节进度并支持中断取消
- **书架管理**：自定义封面、书架分组、按最近阅读排序、长按批量清理或删除

### 2. 沉浸阅读
- **四种翻页方式**：滚动 / 覆盖 / 平移 / 无动画；支持音量键翻页与跨章平滑过渡
- **长按划词交互**：阅读模式长按提供 `划线 | 复制 | 书签`，拖动两端角标精准到字符
- **目录与书内搜索**：目录展示章内百分比；本章/全书全文检索支持毫秒级定位回原句
- **简繁同源切换**：原文 / 简体 / 繁体按书籍持久化，正文、搜索、朗读同步转换
- **排版与护眼**：字号（含双指缩放）、行距、段距、字体（含自定义 TTF/OTF）、纸白/护眼/夜间主题及阅读/收听时长统计

### 3. 听书与离线语音（方案 A：瘦身本体 + 私有按需下载）
- **阅读与听书双模式分离**：冷启动默认进入纯阅读，点击进入听书后再按需加载语音引擎
- **4 套语音方案**（模型不进 APK，下载后仅存应用私有目录 `filesDir/tts/`，不写外部物理文件夹）：
  1. **系统本地 TTS（兜底）**：0 MB，开箱即用
  2. **女青全文 · 高清中文**（`kokoro_female`）：StyleTTS2 架构中文自然女青声线（清亮 / 温柔 / 灵动）
  3. **男青全文 · 高清中文**（`kokoro_male`）：StyleTTS2 架构中文青年男声声线（沉稳 / 清朗 / 磁性）
  4. **多角色自动配音**（`kokoro_v1_1`）：同一份 `kokoro-int8-multi-lang-v1_1` 共享高清权重（约 185 MB，下载一次解锁女青/男青/多角色三档），自动区分旁白与男女角色对话切换声线
- **阿里云镜像加速与断点续传**：主选阿里云 ModelScope 镜像（`modelscope.cn` 直连，HF 镜像与官方源备选），支持 HTTP Range 断点续传与精确进度展示
- **极速跳转起播**：长按任意文本点击 **「从此句朗读」**，若目标片段尚未合成，立即抢占后台合成并切出 6–12 字极速起头合成秒级出声，再无缝补齐余文
- **跟读与防误打断**：自动居中滚动并高亮正在朗读的句子；长按选词时自动定格画面，取消选区立即跳回；手动浏览离开后约 3 秒无操作自动回归正在朗读的位置
- **个性化排版与护眼背景**：默认护眼米黄色；字号/行距/段距支持合法整型数字手填输入；支持多款程序化纸张纹理、自定义背景图片与背景透明度调节；优化覆盖模式翻页立体光影
- **M4A(AAC) 音频压缩与软限幅归一化**：合成 PCM 经峰值归一化消除削波底噪后编码为 48kbps `.m4a`（体积约 WAV 的 1/10），支持按章导出分享与 LRU 自动淘汰
- **多端控制**：
  - **应用内悬浮药丸**：切到目录、书架或设置页时自动浮现，支持点击直达正在听的正文、暂停/继续、下一章及关闭停止；回到正文自动隐身且播放不断
  - **系统通知栏 / 锁屏控制**：集成 Media3 `MediaSessionService`，提供 `上一章`、`播放/暂停`、`下一章`、`关闭` 操作及封面/章节元数据
- **数据安全清理**：「清理缓存」提供明确二次确认，区分仅清音频缓存与连同已下载离线语音包一并清理

---

## 技术栈

| 模块 / 组件 | 说明 |
|---|---|
| 语言与界面 | Kotlin 2.1.10 + Jetpack Compose + Material 3 |
| 播放器与系统控制 | AndroidX Media3 (`ExoPlayer` + `MediaSessionService`) |
| 本地语音引擎 | `sherpa-onnx`（Matcha + Vocos / VITS / Kokoro v1.1）+ Android `TextToSpeech` |
| 音频编码 | `MediaCodec` + `MediaMuxer` (AAC-LC `.m4a`) + PCM 软限幅峰值归一化 |
| 本地存储 | Room（书籍、章节、FTS 全文索引、进度、标注、统计、替换规则） |
| 后台预生成 | WorkManager（可断点续跑与一键取消） |
| 图标 | 米黄 Quiet Resonance 自适应矢量图标（书脊竖线与单侧回声弧线） |

---

## 模块结构

| 模块 | 职责 |
|---|---|
| `app` | UI 界面、阅读/听书会话、Media3 播放与通知服务、音频压缩与仓库管理 |
| `lib-common` | 通用工具、音频头/电平与时间计算工具 (`WavUtils`) |
| `lib-compose` | 基础 Compose 样式与通用组件 |
| `lib-database` | Room 数据库与 DAO（书籍、章节、进度、标注、替换规则） |
| `lib-tts-local` | 本地 TTS 抽象、sherpa-onnx JNI 封装、模型定义与镜像断点续传下载器 |
| `docs` | 架构与重构说明文档 |

---

## 构建说明

- **环境要求**：JDK 17、Android SDK 35、`minSdk 26`、`arm64-v8a`

```powershell
# 1. 拉取 sherpa-onnx AAR（仅需一次）
powershell -NoProfile -ExecutionPolicy Bypass -File .\fetch-assets.ps1

# 2. 构建 Debug / Release APK
.\gradlew :app:assembleAppDebug
```

产物位于 `app/build/outputs/apk/app/debug/`（或 `release/`）。

---

## 致谢

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) —— 端侧离线语音推理框架
- [AndroidX Media3](https://github.com/androidx/media) —— 音频播放与媒体会话控制
- [Jetpack Compose](https://developer.android.com/jetpack/compose) —— 现代声明式 UI

## License

MIT — Copyright (c) 2022-2025 jing332 and contributors; Copyright (c) 2025-2026 MaplesukiD (L-Reader)
