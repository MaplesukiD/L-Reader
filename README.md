# L-Reader

一个本地 TXT 听书 / 阅读器，Android 原生应用（Jetpack Compose）。

导入 TXT → 自动分章 → 直接读，或者让它念给你听。

> **本项目是二开项目**，基于 [jing332/tts-server-android](https://github.com/jing332/tts-server-android) 的 `compose` 分支。
> 原项目是一个功能完整的 TTS 服务器 / 插件运行时，本项目在它的基础上重做了阅读与听书的交互层。
> 上游代码、架构与大量基础设施来自原作者，详见下方[致谢](#致谢)。

- 仓库：<https://github.com/MaplesukiD/tts-server-android>（`compose` 分支）
- 上游：<https://github.com/jing332/tts-server-android>
- 许可证：MIT（继承上游）

---

## 功能

### 阅读

- **四种翻页方式**：滚动 / 覆盖 / 平移 / 无动画
- 字号、行距、**段间距**独立可调（阅读与听书共用同一套排版参数）
- 三套配色主题，支持自定义字体文件
- 目录显示每章已读百分比，进入时瞬间定位到当前章
- **书内搜索**：可切换「本章 / 全书」，本章搜索零 IO 即时出结果
- 长按选中句子：复制、加书签、听书模式下可直接从这里开始播
- 书签管理，可从书签跳回原位置
- 音量键翻页，末页/首页继续翻会切章（上一章落在**最后一页**，符合阅读习惯）
- 阅读/收听时长统计

### 听书

- **Edge TTS 引擎**：接入微软 Edge 在线语音，8 个中文预置音色
- **多角色朗读**：引号内的对白自动切换成另一个声音（旁白 / 对白分离）
- 跳过括号内的注释内容（`（笑）`、`（注）` 之类不念）
- 倍速播放、睡眠定时（到点渐弱停止）
- **后台播放**：MediaSession 前台服务，通知栏 / 锁屏 / 线控均可控制，提供「上一章 / 下一章」自定义按钮
- 按章缓存音频：合成一组的就播一组，边合成边播
- 断点续播：退出再进来，从上次听到的地方继续
- 音频签名机制：换引擎 / 换音色后旧音频自动失效，不会放出错误的声音

### 书架

- 封面可自定义，按最近阅读排序
- 导入 TXT 自动识别编码（UTF-8 / GBK 等）、自动分章、自动切段

---

## 技术栈

| 项 | 版本 / 说明 |
|---|---|
| Kotlin | 2.1.10 |
| Compose BOM | 2025.02.00 |
| Media3 | ExoPlayer + MediaSession（后台播放） |
| Room | 上游的配置存储 |
| AGP | 8.8.1 |
| 最低版本 | minSdk 21 |

音频链路：文本 → 分词/分句/分段 → 按「自适应分组」切块 → TTS 引擎合成 wav → 按章落盘缓存 → ExoPlayer 组级播放列表 → MediaSession。

---

## 构建

```bash
# 需要 JDK 17 与 Android SDK 35
./gradlew :app:assembleAppDebug
```

产物：`app/build/outputs/apk/app/debug/L-Reader.apk`

### 本地 TTS 资源（不入库）

离线语音依赖三个二进制资源，默认不提交进 git：

| 资源 | 位置 | 大小 |
|---|---|---|
| sherpa-onnx Android AAR | `lib-tts-local/libs/sherpa-onnx.aar` | ~50MB |
| MeloTTS zh_en int8 | `app/src/main/assets/tts/melo/` | ~71MB |
| Kokoro multi-lang v1.0 int8 | `app/src/main/assets/tts/kokoro/` | ~181MB |

一键拉取：

```bash
powershell -NoProfile -ExecutionPolicy Bypass -File .\fetch-assets.ps1
```

手动下载：

- AAR：`https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar`
- Melo：`https://huggingface.co/csukuangfj/vits-melo-tts-zh_en` 下的
  `model.int8.onnx`、`lexicon.txt`、`tokens.txt`、`date.fst`、`number.fst`、
  `phone.fst`、`new_heteronym.fst`、`dict/`
  （**不要** `model.onnx`，fp32 版 170MB，手机用不上）
- Kokoro：`https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2`

缺这些资源不影响编译，但听书会提示「模型加载失败」。带齐两个模型的 debug 包约 275MB。

## 与上游的差异

本项目已从「TTS 服务器 + 插件运行时」收敛成**纯本地阅读器**：上游的服务器、插件、规则编辑器、
系统 TTS 引擎、转发器等能力全部删除，语音改成本地模型离线合成。

| 方向 | 改动 |
|---|---|
| 应用名 / 图标 | 改为 L-Reader |
| 主页 | 改为两个 Tab：书架 / 设置，阅读流程收进书架内部 |
| 阅读 | 新增分页器（覆盖 / 平移 / 无动画）、段距调节、音量键、书内搜索、书签 |
| 听书 | 本地 MeloTTS（sherpa-onnx）离线合成、按章缓存、MediaSession 后台播放、睡眠定时 |
| 数据 | 书籍/章节/进度/划线/统计全部进 Room（8 张表），音频与封面留文件系统 |
| 移除 | 整个上游 TTS 半边：在线引擎、JS 插件、HTTP 服务、系统 TTS 引擎、转发器、备份页、替换规则 |


上游的 `master`（旧 UI）与本项目的 `compose` 分支是两套界面，本项目的代码全部在 `compose` 分支上。

---

## 致谢

**没有下面这些工作，这个项目不会存在。**

- **[jing332/tts-server-android](https://github.com/jing332/tts-server-android)** —— 原作者。本项目的 App 骨架、TTS 合成管线、插件/规则体系、配置管理、多语言资源等绝大部分基础设施都来自这里。原项目以 MIT 协议开源。
- 上游的所有[贡献者](https://github.com/jing332/tts-server-android/graphs/contributors)，包括代码、翻译（Crowdin 协作）与问题反馈。
- [AndroidX Media3](https://github.com/androidx/media) —— ExoPlayer 与 MediaSession，后台播放与系统媒体控制。
- [Jetpack Compose](https://developer.android.com/jetpack/compose) —— 全部界面。
- [OkHttp](https://square.github.io/okhttp/) —— Edge TTS 的 WebSocket 通信。
- 微软 Edge 在线语音合成服务 —— 听书音色的来源。本项目仅调用其公开接口，不包含任何语音模型。

---

## License

MIT，继承自上游项目。

```
Copyright (c) 2022-2025 jing332 and contributors
Copyright (c) 2025 MaplesukiD (L-Reader modifications)
```

使用时请保留上述版权声明。上游仓库内未附带独立的 `LICENSE` 文件，许可证信息以其 README 标注的 MIT 为准。
