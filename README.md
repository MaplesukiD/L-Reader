# L-Reader

本地 TXT 阅读 / 听书，Android 原生应用（Jetpack Compose），**完全离线**。

导入 TXT → 自动分章 → 直接读，或者让它念给你听。

> **首次构建前**先跑 `powershell -NoProfile -ExecutionPolicy Bypass -File .\fetch-assets.ps1`：
> AAR 与两个语音模型共约 300MB，不入库；缺它们能编译，但听书会提示模型加载失败。

---

## 功能

### 阅读

- 四种翻页方式：滚动 / 覆盖 / 平移 / 无动画
- 字号、行距、段距独立可调，支持自定义字体
- 多套阅读配色（纸白 / 米黄 / 夜间），手动切换
- 目录显示每章已读百分比，进入时直接定位当前章
- 书内搜索：本章 / 全书切换，本章搜索即时出结果；全书走全文索引，毫秒级返回
- 长按选句：复制、划线、书签、分享、全选、从这句开始听
- 划线可写备注，目录「标注」页集中管理，可跳回原文
- 目录「书签」页：按字符偏移精确定位，不丢位置
- 简繁切换：原文 / 简体 / 繁体按本书设置，正文、搜索、朗读同源转换
- 亮度（本窗口生效）、屏幕方向（跟随/竖屏/横屏）、全屏沉浸，退出自动恢复
- 正文底部双进度条：上滑块本章拖动跳句，下细条全书拖动跨章跳
- 音量键翻页，首末页继续翻会切章
- 阅读 / 收听时长统计
- 目录按卷分组折叠，章名可搜索定位
- 文本替换规则管理页：导入/正文/索引/搜索统一入口，按显示与索引两种口径生效
- 默认分章规则组（`toc_rules.json` 可调，网络小说/标准/宽松/仅卷章/纯数字）

### 听书

- **全部离线**：sherpa-onnx 在本机合成，不联网、不需要插件或 Key
- **零网络依赖**：应用不申请 `INTERNET` 权限，没有服务端 / 远程 TTS / 在线接口，断网、飞行模式照常用
- 两个内置模型：
  - **Melo 中文**：单音色，体积小、加载快（默认）
  - **Kokoro 多音色**：8 个中文音色
- **多角色朗读**：引号里的对白自动换音色，旁白用主音色
- 跳过括号里的注释内容（`（笑）`、`（注）` 之类不念）
- 系统语音引擎：模型缺失时自动退回系统 TTS，不中断收听
- 睡眠三档：定时 / 本章完 / 本段完（到点渐弱停止）
- 首句预播：点开即念，800ms 内出声
- 整本后台生成：WorkManager 排队合成，可取消、可断点续跑
- 倍速播放
- 后台播放：通知栏 / 锁屏 / 线控均可控制
- 边合成边播：首组 120 字，之后每组 400 字，合成一组播一组
- 按章缓存：每本书最多保留 20 章 / 300MB，超出按「最久没听过」淘汰
- 断点续播；换模型或换音色后，旧缓存自动失效，不会放出错误的声音

### 书架

- 导入 TXT 自动识别编码（UTF-8 / GBK 等）、自动分章；导入前可预览改名/合并/拆分/删除、切换编码与分章规则
- 批量导入：多本书排队逐本提交，逐本显示状态
- 书架分组：自定义分组，长按书卡移动分组
- 封面可自定义，按最近阅读排序
- 书籍详情页：信息、重分章、导出 txt、分组、封面、清理与删除
- 书卡菜单：书籍详情、标注、书签直达对应页；简繁切换也在此

---

## 技术栈

| 项 | 说明 |
|---|---|
| 语言 / UI | Kotlin 2.1.10 + Jetpack Compose |
| 播放 | Media3 ExoPlayer + MediaSession |
| 存储 | Room（书籍 / 章节 / 进度 / 标注 / 统计 / 替换规则 / 分组 / 单本统计） |
| 语音 | sherpa-onnx 2.0.3（MeloTTS / Kokoro）+ 系统 TTS（模型缺失时退路） |
| 日志 | Timber + 环形文件 |
| 后台任务 | WorkManager（整本预生成） |
| 截图测试 | Roborazzi（基线在 `app/screenshot`） |
| 构建 | AGP 8.8.1，minSdk 26，compileSdk 35，仅 arm64-v8a；CI 跑单测 + lint |

音频链路：

```
文本 → 分句 / 分段 → 自适应分组 → 本地合成 wav
     → 按章落盘缓存 → ExoPlayer 组级播放列表 → MediaSession
```

---

## 构建

需要 JDK 17 与 Android SDK 35。minSdk 26、仅支持 arm64-v8a（sherpa-onnx 只提供 arm64 运行库）。

```bash
# 1. 拉取二进制资源（AAR 与语音模型，不入库）
powershell -NoProfile -ExecutionPolicy Bypass -File .\fetch-assets.ps1

# 2. 构建
./gradlew :app:assembleAppDebug
```

产物：`app/build/outputs/apk/app/debug/L-Reader.apk`

### 本地语音资源（不入库）

| 资源 | 位置 | 大小 |
|---|---|---|
| sherpa-onnx Android AAR | `lib-tts-local/libs/sherpa-onnx.aar` | ~50MB |
| MeloTTS zh_en int8 | `app/src/main/assets/tts/melo/` | ~71MB |
| Kokoro multi-lang v1.0 int8 | `app/src/main/assets/tts/kokoro/` | ~181MB |

手动下载：

- AAR：<https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar>
- Melo：<https://huggingface.co/csukuangfj/vits-melo-tts-zh_en> 下的
  `model.int8.onnx`、`lexicon.txt`、`tokens.txt`、`date.fst`、`number.fst`、
  `phone.fst`、`new_heteronym.fst`、`dict/`
  （不要 `model.onnx`，fp32 版 170MB，手机用不上）
- Kokoro：<https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2>

缺这些资源不影响编译，但听书会提示「模型加载失败」。带齐两个模型的 APK 约 250MB。

---

## 模块

| 模块 | 职责 |
|---|---|
| `app` | 界面、听书会话、播放、设置 |
| `lib-common` | 通用工具、音频处理 |
| `lib-compose` | 通用 Compose 组件 |
| `lib-database` | Room 数据库（书籍 / 章节 / 进度 / 标注 / 统计 / 音频索引） |
| `lib-tts-local` | sherpa-onnx 本地合成封装 |
| `build-logic` | Gradle convention 插件 |

---

## 更新

从 GitHub Release 检查更新：<https://github.com/MaplesukiD/L-Reader/releases>

---

## 致谢

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) —— 离线语音合成运行时
- [MeloTTS](https://github.com/myshell-ai/MeloTTS) / [Kokoro](https://github.com/hexgrad/kokoro) —— 语音模型
- [AndroidX Media3](https://github.com/androidx/media) —— 播放与系统媒体控制
- [Jetpack Compose](https://developer.android.com/jetpack/compose) —— 全部界面

---

## License

MIT

```
Copyright (c) 2022-2025 jing332 and contributors
Copyright (c) 2025-2026 MaplesukiD (L-Reader)
```
