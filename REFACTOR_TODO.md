# L-Reader 待办 / 未完成项

> 用途：记录**已经讨论但尚未实施**的改动，避免口头约定丢失。
> 每完成一项，把 `[ ]` 改成 `[x]` 并注明提交时间。

最后更新：2026-11-27

---

## 一、未完成（优先级从高到低）

### [x] 1. 拆分 `ReaderPane` —— **已决定不做（2026-11-27）**

用户明确表示：不继续拆分。

**已完成的部分**（正文渲染已剥离）：

- 新增 `HearBookReaderBody.kt`（257 行）
  - `ReaderPagedBody`：分页正文 + 全部回调
  - `ReaderScrollBody`：滚动正文、双指缩放、底部渐变
  - `ReaderParagraphItem`：单段富文本 + 长按取句
- `HearBookScreen.kt`：2703 → 2610 行
- `ReaderPane` 内只剩一行 `if (showPager) ReaderPagedBody(...) else ReaderScrollBody(...)`

**未拆且决定不拆**：顶栏（~30 行）、抽屉（~150 行）、效果（~120 行）。
原因：抽屉接线有 40+ 个参数，全部来自 ReaderPane 的局部 `var`；
要搬必须先引入 `ReaderUiState` 状态容器，属于设计改动而非剪切粘贴。

| 步骤 | 状态 |
|---|---|
| 新建 `HearBookReaderBody.kt`（分页 + 滚动正文） | ✅ 完成 |
| 顶栏 / 页脚抽出 | ⛔ 不做 |
| 抽屉状态收进 `ReaderUiState` | ⛔ 不做 |
| 气泡 + 搜索独立成 composable | ⛔ 不做 |

---

### [ ] 2. 翻页动画：真正的仿真（卷页）

当前 `仿真` 已按需求删除，翻页方式只剩：滚动 / 覆盖 / 平移 / 无动画。
若要恢复，需实现：

- 页面渲染到 `GraphicsLayer` → `toImageBitmap()` 抓图（**只在拖动开始时抓一次**，不要每帧）
- `Canvas.drawIntoCanvas { nativeCanvas.drawBitmapMesh(bitmap, 20, 10, verts, ...) }`
- 折线两侧画 `LinearGradient` 阴影
- 放弃 `HorizontalPager` 的手势，自绘

工作量约 350–500 行，且必须真机调手感。

---

### [ ] 3. 阅读位置在“退出阅读/切章”时主动落一次盘

目前落盘依赖 UI 侧的 4 个调用点（`saveReadingPosition`）。
如果在页面销毁前一帧恰好没触发，最后几百字的位置可能丢。
建议：`HearBookSession.closeReader()` / `backToShelf()` 里补一次，
需要 Session 记住“最后可见句子”（新增 `lastVisibleSentence` 字段）。

---

### [ ] 4. 分页器未做：跨页段落断行优化

一段跨页时，当前实现按句子切分，可能出现“页首只有一行半”。
主流做法是**允许该段整体下移**，但会让页面利用率下降。
取舍未定，先记录。

---

### [ ] 5. 音量键焦点被抢

打开搜索框 / 设置二级页后，`FocusRequester` 可能失效，音量键会变成调系统音量。
建议在抽屉关闭、二级页返回时重新 `requestFocus()`。

---

## 二、已完成（本轮及之前）

- [x] 断点续播修复（`readerVisible` 驱动 `pauseForLeave`/`resumeAfterLeave`）
- [x] `writeGroups` 原子写（tmp + rename）
- [x] 多角色分组三处统一（openChapter / showReader / 合成路径）+ `groupCount`
- [x] 排序对话框 `SortDialog` 的 `TODO()` 崩溃
- [x] `AndroidTtsEngine.getFile` 超时 + 临时文件清理
- [x] 底部 Tab 在进入书籍后隐藏（`FixedBottomBar` 改用 `AnimatedVisibility`）
- [x] 目录百分比预计算（避免每行读 SP）
- [x] 目录进入瞬间定位（`scrollToItem`），仅播放切章时平滑跟随
- [x] 搜索支持「本章 / 全书」
- [x] 点击分区 30/40/30（分页 + 滚动一致）
- [x] 阅读/听书段距统一（分页 `.padding(paraGap/2)` = 滚动同款）
- [x] 段距可调（`para_gap`，0–40dp）
- [x] 正文样式收敛为 `readerTextStyle()` 单一来源
- [x] 分页高度缓存 key 从 `s.length` 改为文本本身（修复截断）
- [x] 自动翻页到末页进下一章（原为死循环空转）
- [x] 无动画模式拖动也走 `scrollToPage`
- [x] 翻页手势统一为单一 `awaitEachGesture` 状态机
- [x] `goPage` 用 state 持有，避免 `pointerInput` 捕获旧闭包
- [x] 末页/首页拖拽边界切章
- [x] 音量键翻页
- [x] 首尾章 Toast 提示
- [x] 拖动惯性（甩动判定 0.6 px/ms）
- [x] 拖动期间：富文本 `remember`、`scrollPos` 移入绘制期、阴影 alpha 绘制期
- [x] `paragraphHits` 等死代码清理
- [x] `openChapterForReading`（阅读翻章不再打断播放）
- [x] `_play` 全部改为 `update { }` 原子更新
- [x] 统计逻辑抽出 `HearBookReadingStats.kt`
- [x] 进度落盘收敛到 `HearBookSession.saveReadingPosition`

## 三、明确不做

| 项 | 原因 |
|---|---|
| 翻页震动反馈 | 用户明确不要 |
| 音频管线改流式 | vivo 引擎会死锁（见 `AndroidTtsEngine.getStream` 注释） |
| 拆 `allowMainThreadQueries` | 会先崩，需 StrictMode 观察期 |
| 数据库 N+1 / 索引 | 自用数据量极小，收益接近 0 |
| 脚本沙箱加固 | 不运行不可信脚本 |
