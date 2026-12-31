# Androc 设计

> 一句话：**一个 UI，一套 proot + Alpine musl 运行时，单一轻量 APK + 按需组件；每样东西只有一个权威路径，失败能自愈或续跑。**

Androc 的复杂度集中在宿主：启动、挂载、解压、自愈。用户和 agent 看到的只有
“连接服务器、发消息、开终端、编译 Android 项目”。

## 1. 设计信条与不变量

| # | 不变量 | 机制 |
|---|---|---|
| 1 | **单一运行时** | 所有进程都在 `proot -r <rootfs>` 内：opencode server、agent shell、终端、Gradle。`nativeLibraryDir/libproot.so` + `libproot_loader.so` 是唯一入口；rootfs 是 Alpine musl。 |
| 2 | **单一权威路径** | `$HOME` 只有一套（`files/home` 的 canonical path）；server cwd 是 `$HOME`，会话 cwd 是用户项目；`nativeLibraryDir` 每次启动从 `ApplicationInfo` 读取。proot 把 `$HOME`、`/dev`、`/proc`、`/sys`、`/system`、`hosts`、`resolv.conf` 绑进 rootfs，路径在内外一致。 |
| 3 | **rootfs 单一优先级** | 由 `MuslRootfs.dir` 唯一实现：`packs/android/builtin/rootfs` → `packs/android/<ver>/rootfs` → `runtime/<ver>/rootfs` → `runtime-core/rootfs` → `packs/runtime-core/<ver>/rootfs`。 |
| 4 | **单一 APK + 按需组件** | 基础 APK 只含 UI；`oc`（OpenCode 内核 + rootfs + 核心 oc-tools）、`oc-extra`（shellcheck/yq/git-lfs 等可选工具）、`android`（Android 覆盖层，依赖 oc，复用 OC rootfs 通过 proot bind 挂载）由 `PackManager` 从 `packs-2` Release 下载并校验 SHA-256。不把大包重新打进 APK。 |
| 5 | **UI 单一来源** | `ui/` 是唯一 Compose 源码，不复制第二份；本机 server、shell、文件根由 `app/` 通过 `LocalRuntimeHost` / `LocalShellSpawner` 注入。 |
| 6 | **自愈与续跑** | 内置 rootfs / pack 带 marker；解压先写临时目录再原子改名；失败清半成品，下次重试；启动前清理上一轮残留进程。 |
| 7 | **启动按需** | App 启动只挂 UI；点“本机 → 启动并登录”才启动 opencode，前台服务负责保活；远程连接只走 HTTP/SSE。 |
| 8 | **版本单一来源** | App 版本来自 tag / `app/build.gradle`；`opencode.version` 记录当前扩展包内核版本；`RELEASE_NOTES.md` 只保留当前版本。 |

新增路径先确认属于 `$HOME`、rootfs 还是 `nativeLibraryDir`，并同步 `docs/runtime.md`；
新增 rootfs 来源时同步 `MuslRootfs.dir` 与 `docs/runtime.md`；新增 UI 行为时保持本文
§4-§9 的约定。运行时细节见 [`runtime.md`](runtime.md)，连接与模型见
[`client.md`](client.md)，构建/调试/发布见 [`development.md`](development.md)。

## 2. 系统结构与代码地图

```text
             ┌──────────────────────────────┐
             │ :ui  Compose                 │
             │ 连接 / 会话 / 聊天 / 文件 / 终端 │
             └──────────────┬───────────────┘
                            │ LocalRuntimeHost / LocalShellSpawner
             ┌──────────────▼───────────────┐
             │ :app  宿主                    │
             │ 启动、端口、密码、前台服务、自更新 │
             └──────┬───────────────┬───────┘
                    │               │
        ┌───────────▼──────┐  ┌─────▼─────────────┐
        │ proot + rootfs   │  │ :contracts          │
        │ opencode / shell │  │ RuntimeConnection 等 │
        └───────────┬──────┘  └───────────────────┘
                    │
        ┌───────────▼──────┐  ┌──────────────────┐
        │ opencode 二进制   │  │ android pack      │
        │ + Alpine 用户态   │  │ 工具链 + skills    │
        └──────────────────┘  └──────────────────┘
```

依赖方向：`:ui → :contracts`、`:app → :ui + :contracts`；`:ui` 不依赖运行时实现。
`:plugin-sdk` / `:runtime-plugin` 是预留模块，不参与当前启动链路。
`:contracts` 保持稳定编译期契约：不含 Android framework 类型和第三方库，不放行为/进程/文件访问；
同一大版本只做增量变更。

| 路径 | 作用 |
|---|---|
| `app/.../MobileFrontendActivity.kt` | launcher：注入本机 launcher/shell/组件宿主、挂载 `:ui` |
| `app/.../PackManager.kt` / `PackCatalog.kt` / `PackDownloadService.kt` | 按需组件状态机、下载/续传/校验/解压、前台下载服务 |
| `app/.../LocalRuntime.kt` / `LocalServerService.kt` | proot 启动、bind、本机 server、终端、密码 |
| `app/.../MuslRootfs.kt` | rootfs 选择与 proot 命令 |
| `app/.../RuntimeAssets.kt` / `AndroidAssets.kt` | 内置 runtime / Android pack / 工具层解压与 marker |
| `app/.../AutomationServer.kt` / `DebugApi.kt` | 开发用回环调试接口（仅 debug/自动化） |
| `ui/.../data/AppModel.kt` | 连接、会话、消息、模型、路径补全、缓存 |
| `ui/.../data/OcClient.kt` | opencode HTTP/SSE/WebSocket 客户端 |
| `ui/.../ui/` | Compose 页面：连接/设置、会话、聊天、文件、预览、终端、Git、缓存 |
| `contracts/` | 共享契约（`RuntimeConnection` / `RuntimeController` 等） |
| `scripts/` | fetch / pack 构建 / 发版校验 / 真机调试脚本 |
| `packs/` | runtime 与 Android pack 的 manifest/env 输入 |
| `reference/opencode` | 只读上游参考（按需更新，不是版本升级必需） |

## 3. 启动链路与前后台

1. **只进 UI。** `MobileFrontendActivity` 是 launcher；启动时挂载 Compose，不自动启动 opencode。
   `ui` 版跳过资源准备，直接进连接/上次会话；`oc`/`apk` 首次启动先在后台解压内置包。
2. **启动本机 server。** 用户在“本机”点“启动并登录”后：
   - `LocalServerService` 调 `RuntimeAssets.ensure()` / `AndroidAssets.ensure()`；
   - `LocalRuntime.start(port)` 用 `MuslRootfs.dir` 选 rootfs；
   - `proot -r <rootfs>` 绑定 `$HOME`、`nativeLibraryDir → /opt/androc/lib`、`/dev`、`/proc`、
     `/sys`、`/system`、`hosts`/`resolv.conf`，cwd 为 `$HOME`；
   - 执行 `opencode serve --hostname 127.0.0.1 --port <SERVER_PORT>`；
   - 环境里固定 `OPENCODE_DISABLE_FFF=1`：旧内核（如 Kirin 960 / 4.9）上 fff 文件索引库
     会在首个 `/api/location` 死锁，导致 App 永远停在「正在启动本机 OpenCode」；
   - 后台（锁屏/刚切出去）被系统拒绝 `startForegroundService` 时不崩：记 pending，
     回到前台由 Activity `onResume`（或健康检查循环）补启动；
   - 启动期通过 `RuntimeStartProgress` 上报阶段进度和日志，登录页弹窗显示进度条+滚动日志
     （失败后保留在「本机」面板可查）；装上 Android 编译环境时健康检查后再跑 `ToolchainCheck`
     自检 java/aapt2/gradle，日志进入同一面板后才显示「全部就绪」并登录。
3. **健康检查与登录。** 轮询 `/api/info`（Basic `opencode:<password>`）；通过后把
   `http://127.0.0.1:<port>` 和随机密码注入普通 `connect`，本机就是一套普通服务器。
4. **终端。** `LocalRuntime.localShell` 在同一 rootfs 内启动 `/bin/bash -i -l`，由宿主注入 `:ui`；
   终端与 server 共享同一套路径。
5. **远程连接。** 只发 HTTP/SSE，不启动本机进程；连接期间由 `ConnectionService` 前台保活。

端口：release `4096`，debug/beta `4098`；自动化 API `127.0.0.1:42100`；debug 调试 API
`127.0.0.1:42010`。详见 [`runtime.md`](runtime.md) 与 [`development.md`](development.md)。

**前后台判定**：`AppModel` 用已 started 的 Activity 实例集合（弱引用）跟踪，不用整数计数。
`AppModel` 可能在首帧组合时才创建，晚于首个 Activity 的 `onStart`；独立 `ChatActivity`
叠上来时根 Activity 的 `onStop` 不能把可见聊天页误判成后台（否则 SSE 暂停且 5 秒对账跳过，
消息列表会停在刚发出的那条）。

## 4. UI/UX 视觉规范

目标：底栏信息紧凑但不挤；卡片头一眼看清「类型 / 摘要 / 命中 / 复制」；详情弹层就是
同一张卡片放大。

### 4.1 视觉 token

| 元素 | 值 |
|---|---|
| 卡片底色 | `AndrocColor.Medium`（主题色与背景混合） |
| 卡片圆角 | 10dp（列表卡）/ 12dp（详情弹层）/ 16dp（Miuix Card 默认） |
| 状态胶囊 | 最小高 32dp，圆角 10dp，左右 8dp；两行：标题 8sp/`lineHeight` 9sp，数值 9sp/11sp |
| 图标胶囊 | 32dp 正方形，圆角 10dp，图标 18dp |
| 操作胶囊（展开/复制） | 圆角 6dp，9sp，水平 7dp、垂直 2dp |
| 卡片头 | 左：类型图标 15dp + 类型名；中：摘要；右：命中% + 复制 |
| 正文预览 | 适中模式统一 4 行 |
| 卡片外边距 | 上下各 2dp；列表项之间不再额外加间距 |
| 表格边框（Markdown） | 浅色 `#9E9E9E`/65%，深色 `#BDBDBD`/45% |

- 全应用加载转圈统一使用 `AppSpinner()`（18dp、2dp 线宽、主题色）；确定进度圆环统一 `AppProgressRing()`，
  不再在各页面单独写大小和线宽。

### 4.2 圆形按钮、胶囊与列表

- 聊天页四角圆形按钮统一 40dp/圆角 20dp/图标 20dp：左上返回、右上会话媒体、左下加号、右下发送/停止；
  会话列表顶栏圆形按钮同规格（新建会话用主题色）；完整服务器胶囊手机最多 2 个、宽屏 3 个、
  平板 4 个（同时受实际宽度约束），放不下的服务器显示为只带主机尾数数字的短胶囊（不带图标），
  排在完整胶囊与右侧圆形按钮之间；完整胶囊拥挤时先隐藏来源图标把宽度让给名字。
- 会话列表顶栏所有按钮（含排序）统一 40dp 右对齐，按实测宽度 `350/300/250/200/150/100dp`
  分档，放不下的从左侧收进「⋯」且不重复；极窄时只留排序 +「⋯」或仅「⋯」。
- 会话标题显示「项目名 · 会话名」，项目名取 `session.directory` 最后一段。
- 聊天页底部状态胶囊一行居中：左边合并的「上下文圆圈 + 命中」、显示、Git、文件、终端、花费；
  左半是进度环，圆圈内直接显示上下文占用百分比，右半上方「命中」下方命中率（按语义色着色），
  两半都打开同一张上下文/命中页；Git/文件/终端是图标胶囊，花费固定最右。
- 运行胶囊与 Pending 组成**底部悬浮胶囊栈**（不占布局高度）：运行任务在最上面，Pending 在下面，
  再下面是输入栏；Pending 为 28dp 胶囊行，左侧撤回、右侧红色 X。气泡位置可在设置里切到顶部
  （右上角对齐）；从屏幕边缘向内的顺序固定为 **Pending → 后台 Shell → 目标**。
- 有 Pending 时点停止：只结束当前这一轮思考，并让服务端继续发送 Pending（官方
  `interrupt?resume=true` 语义）；确认弹窗文案随之变化。
- 目标胶囊在 `active / paused / complete` 三种状态都显示，状态灯：蓝=进行中、黄=已暂停、绿=已完成；
  点开可暂停、恢复或清除（清除有确认）。
- 后台任务胶囊**悬浮在正文上、输入栏正上方（右对齐）**，不占布局高度，随输入框/键盘一起上移；
  单任务显示命令名和已运行时长，多任务显示数量；没有任务或打开子页时隐藏。
- 悬浮球在最后一个 Activity 停下时立即显示、任意 Activity 回到前台就隐藏（自己的 started 计数，
  不等 `ProcessLifecycleOwner` 约 700ms 的防旋转延迟）；点击用 `moveToFront()` 原样回到之前的页面，
  桌面图标同理（`singleTop`，不清栈）。图标是桌面图标的极简单色抽象，只有背景色、线条色和透明度，
  没有状态点/文字。位置按可达区（去掉底栏和四周留白）内的相对坐标记忆，横竖屏切换后保持同一相对位置。

### 4.3 页面与导航

- 手机没有底部导航：会话 / 文件 / 终端 / 设置 / 命中率 / 预览 / 会话媒体 / 子代理都是独立 Activity
  （`ChatActivity`、`FilesActivity`、`TerminalActivity`、`SettingsActivity`、`CacheActivity`、
  `PreviewActivity`、`MediaActivity`、`SubagentActivity`），通过 `AppModelStore` 共用同一份 `AppModel`，
  返回走系统 Activity 级预测式转场。会话内文件 / Git / 终端仍是聊天子页，返回先回聊天。
- 终端页把列表与终端界面合二为一：竖屏时复用页面底部 46% 的键盘预留区，横屏时复用右侧 37%
  的键盘预留区；按键行在预留区顶部，下面依次是会话标题、终端列表、最底部的「新建」按钮，
  软键盘弹出时覆盖列表区。列表项贴近「新建」按钮（底部对齐），用 Miuix Card 16dp squircle
  和两行单行省略文字；按键区无边框、16dp squircle，普通/开启靠背景色区分。默认不打开任何
  终端（即使列表非空）；选中终端按服务器 + 会话持久化，并记住最近一次选中的终端。OpenCode
  持久终端本身按会话隔离；会话内入口只列当前会话，会话列表外部的入口聚合所有已加载顶层会话
  的终端（逐个会话取列表），并在条目前用主题色胶囊标出项目名。
- 会话列表右上角「⋯」里是搜索 / 服务器 / 新建 / 文件 / 终端 / 设置；宽度够时直接铺顶栏。
- 平板模式由设置手动开启（默认关闭，关闭时横屏也是手机布局）：展开侧栏 = 列表 + 内嵌聊天双栏，
  收起 = rail + 完整手机版（会话走独立 `ChatActivity`）；窄列按实际宽度把顶栏按钮逐级收进「⋯」，
  自动隐藏命中率/菜单。
- 预览页/文件页/媒体页点击条目都打开独立 `PreviewActivity`；底层列表保留目录/滚动位置。
- 会话列表搜索/分页/归档：`search/archived/cursor` 走服务端（输入 260ms 防抖）；分页只做懒加载
  （滑到旧端自动用游标取上一页，不显示「加载更早」按钮/底部空占位）；刷新/过滤变化丢弃旧分页；
  归档/恢复后重新拉列表；「显示已归档 / 导入 / 统计」始终在「⋯」菜单。
- 新建会话对话框：底部操作行左侧「新建文件夹」、右侧「新建会话」（相当于确认，不再单独放取消）；
  点「新建文件夹」后整行变成输入框 + 创建/取消，卡片高度不变；窄屏时中间提示自动让位。
- 悬浮窗设置：透明度三档（极透明/半透明/不透明）、颜色（黑/白/跟随主题）；权限未授予时点按跳系统授权。
- 自更新按 `androc-<ver>.apk` 匹配（兼容旧版 `-ui/-oc/-apk` 命名作为兜底），repo 为 fork `xiehuihui/androc`。

## 5. 聊天与工具卡片

### 5.1 会话列表与上下文面板

- 时间视图中 `groupedRest` 必须基于 `rest`（`recent` 已从 `rest` 取走前 3 条），否则同一会话出现两次。
- 结束 24 小时内仍算「活跃」：分组、排序、行高亮都用同一套 `isHot` 判断；页面每 15s 刷新一次。
- 会话列表命中率与底栏上下文/命中页同源（`session.tokens`）；点命中率进入同一张上下文/命中页。
- 「ctx / 命中」已合并为一张页面（`CacheActivity` + `SessionCacheScreen`），以官方 v2.6.x Context
  面板为主：进度环、比例条、treemap、Session / Setup 明细、原文；不做「新增 / 总计 / 缓存」三态切换，
  而是把随时间新增、累计增长、缓存命中率三张图卡片全展开（窄屏纵向，宽屏三列）；顶栏「原文 / 刷新」
  是标准文字按钮。
- Context 原文懒加载：`/context/raw?includePrompt=true` 已含 system/tools 原文；`message`/`part`/
  `compaction` 片段展开时按 `ref.messageID` 懒加载 `/api/session/:id/message/:id` 并按 part 过滤渲染，
  结果按会话 + ref 缓存，失败可重试。
- 压缩状态隔离：压缩中/完成不弹顶部状态卡、不占用「思考中」状态行，结果由消息里的上下文压缩产物卡片展示；
  仅失败时提示；切换/关闭会话清空 `statusNotice/statusLine/流式状态`，压缩请求返回后已切走则丢弃。

### 5.2 消息、卡片与详情

- 卡片头统一：`[图标] 类型  摘要（命令首行 / 字数）  ……  命中%  [复制]`；前台运行中的 shell
  在右下角显示主题色文字角标「正在运行」，点一下弹确认框选择是否「置于后台」；已移入后台的 shell
  用同一角标显示黄色「后台运行」、绿色「后台完成」（不可点）。「更小」马赛克档例外：不放文字，
  只用右下角纯色小圆角角标表示同一 shell 状态（前台运行主题色、后台运行黄、后台完成绿）。
- 展开入口只在卡片头（胶囊），正文不再用右下角覆盖式「展开」；完整模式（expanded）不再显示「展开」。
- 思考卡片不显示命中率：它和同一步的 shell 共用同一个请求值。
- 适中模式正文统一 4 行：思考 4 行；shell 共 4 行（命令最多 2 行，命令只有 1 行时输出 3 行）；
  其他工具 4 行。适中模式不再单独显示「命中 / in / cache / out」行；只有完整模式在卡片后显示 token 明细。
- 卡片头统一由卡片自身上下各 2dp 提供间距；不要按「消息」再加间距。
- 详情弹层 = 所有可左右滑动的卡片（工具/思考/错误/压缩/状态）共用同一副骨架：16dp 圆角、
  `secondaryContainer` 底色、最大宽 720dp，标题栏固定为「返回 + 图标 + 标题 + 单行 meta + 状态/命中 +
  复制」，下面固定分割线和固定高度可滚动内容区（所有卡片高度完全一致，正文区按屏幕高度的 58%
  计算并限制在 280–560dp，避免卡片太小）。所有显示模式的卡片底部都有一行全部卡片的马赛克缩略图，当前卡片的马赛克
  始终居中，左右滑动或点缩略图切换时用贝塞尔曲线（`CubicBezierEasing(0.22, 1, 0.36, 1)`）平滑移动，
  选中缩略图放大高亮、其他缩小变暗。左右滑动阈值 34dp，切换用 110ms 贝塞尔短位移（约 1/16 宽）+
  80ms 淡入淡出，不做整卡横飞，外框不跳。正文用 `AndrocTextSize`（`Detail`/`DetailLineHeight`），用 `onSurface` 主文字色；
  Git diff、编辑 diff、Write 正文自动换行，不再横向裁切。
- 胶囊卡片标题/正文/角标用 `AndrocTextSize` 的 `CardBody`/`CardTitle`/`CardBadge` 与 21dp 行高。
- 更小/小/中/大 = 马赛克方块/2/4/6 行；严格贪吃蛇按行填满（末尾不足一列留空）；正文单独占一行、前后断开卡片行流；
  卡片高度按档位固定，横线不等内容就先画；图标在第一行左侧、命中率色点挂在图标右下角。
  「更小」档基于小档但把卡片变成无缝直角正方形马赛克（约 54dp 一列、手机约六列、0 间距、图标 30dp 占比更大）：
  块与块之间没有缝隙也没有描边，靠柔和的左上高光/右下暗影、细棱边（上/左微亮、下/右微暗）
  和奇偶块明暗错位做出凹凸感（不能过硬抢眼，类似拟真马赛克），
  不显示两行文字，只显示图标/图片和命中率色点，点击进详情、长按分享。
  「无」档把整段摊平成行，工具/思考按名称计数、跨 run 合并成一行（始终显示 ×N）。
- 除胶囊外，状态/错误/上下文压缩等卡片在所有显示档位共用同一套样式（不随档位变化）；
  压缩卡片正文统一按 Markdown 样式渲染。
- 详情弹层里左右滑动可在当前会话所有可打开卡片（工具/思考/错误/压缩/状态）之间切换上一张/下一张，
  宽屏右侧详情面板同样支持；卡片列表顺序按消息时间正序。
- 用户消息所有显示档位样式一致：主题色实心气泡 + `onPrimary` 文字；窄屏占满整行，
  宽屏（>600dp）封顶 600dp 后靠右。
- 对话内图片只显示方形缩略图（消息 104dp、工具 104dp、详情 128dp，圆角 10dp），`Fit` 完整显示不裁切，
  点一下全屏缩放；精简模式消息缩略图 64dp；多图在同一个全屏查看里左右滑动翻页。输入框上方待发送附件
  点缩略图可全屏预览，右上角 X 删除。
- 表单增强按官方 `Form` 语义求值：`when` 条件只引用前面字段、未回答视为不满足；`hidden` 字段不展示
  但把默认值带入答案；`external` 字段展示链接并可打开（提交需确认）；字符串支持 `format` 键盘；
  必填/数字校验；取消时填可选原因并调 `session.form.cancel?message`。

### 5.3 输入、滚动与后台任务

- 键盘只跟随用户手势：只处理**往下滚**（≥28dp 时 `hide()` 收起键盘）；往上滚不做任何事。
  只看用户手势，流式内容/程序滚动不管；系统 IME 不能逐像素跟手。
- 流式内容不顶行：不在底部时冻结 live 气泡（文本/思考），回到底部自动解冻。正文按已显示的实际前缀去重。思考详情只跟随打开时所属的助手消息，切换步骤时保留原文。
- 列表原本停在底部且未滚动时，新回复或断流补页替换底部行后仍显示最新内容。正在滚动或上翻阅读时保留原行和偏移，不强制回底。
- 确认为普通单段的助手正文保留缩进、字号、间距和长按选择，遇到格式标记、潜在媒体文件或多行内容时走完整 Markdown 解析。工具卡长按分享时才构造完整正文。
- 聊天布局在完整的非普通助手消息之后划分历史区与最近回复。历史内容、列数和显示档位未变时复用其行布局。连续助手卡片、跨行统计、行键与完整重排一致。
- 停止与 Pending：Stop 调 `POST /api/session/:id/interrupt?resume=true`，只停止当前回合，
  等待中的 steer / Pending 由服务端继续发送；普通 queue 下一轮消息仍留在队列里。
- 回退：只 stage，消息从边界起隐藏、文本回填输入框、可撤销；发送新消息/切模型/切 Agent 时才 commit
  （永久删除）。
- 子代理任务：`task` / `subagent` / `agent` 派生的子会话不进会话列表（按 `parentID` 过滤）；
  会话内显示整宽任务卡，点开是只读页（默认小档、无输入框、不能选模型/模式）；定位子会话：
  工具输出里的 `ses_` id → 父会话 + 标题。
- Shell 后台状态：前台「正在运行」点击弹确认框后「置于后台」；被移到后台后角标显示黄色「后台运行」，
  结束显示绿色「后台完成」；按 `metadata.shellID` 跟踪 `/api/shell/:id` 与 `/api/shell/:id/output`，
  解析服务端 synthetic 完成通知（`metadata.source=shell`）回填；即使 shell 因保留上限 404 也能切到完成态；
  切换会话/关闭/断开时停止轮询，重进会重新接上。
- Shell 后台胶囊浮窗：只显示当前会话且仍在运行的后台 shell；单任务显示命令与时长，多任务显示数量；
  展开卡片直接铺开所有 shell 的真实尾部输出并可停止。
- 服务端扩展入口：MCP 服务器（列表/连接/断开/添加/删除）、插件（列表/检查更新/更新）、技能
  （列表/查看 SKILL.md）、已保存权限（列表/编辑/删除，按当前会话目录 location 查询）、后台任务
  （`/api/experimental/job` 状态/进度/取消，`experimental.job.updated` 增量合并）、自动化
  （`/api/experimental/automation` 列表/创建 at|every|cron + prompt|shell|code/暂停/恢复/立即运行/删除）。

## 6. 文件、媒体与预览

### 6.1 文件列表

- 按扩展名使用经过目视核对的 Miuix 开源符号图标（图像/音频/视频/Markdown/PDF/Word/表格/演示/压缩包/代码/
  HTML/字体/APK/文本/未知文件）并配浅底圆角块与类型色（深色背景提亮 34%）；文件夹用主题色 Folder；
  不加载图片缩略图。文件页、@ 文件引用和新会话目录列表统一两行：第一行名称，第二行只显示
  体积 · 修改时间（如「1.2 MB · 2026-12-30 21:16」）；类型由图标和文件名表达，不在第二行重复；
  目录第二行显示「文件夹」，文件元数据未到时显示 `…` 占位，不跳动。文件页目录列表有 30 秒缓存：
  返回/切换目录先显示缓存（含已补好的体积时间）再后台刷新，新建/重命名会清空缓存。体积与修改时间通过 `GET /api/fs/read`（`Range: bytes=0-0`）的
  `Content-Range`/`Last-Modified` 懒补充（限流 6 并发，不阻塞列表首屏）。
- 文件页顶部不显示「文件」标题：上一级移到新建文件夹同一行左侧左对齐（正常按钮背景）；
  上一级后面是「逆序」按钮（切换列表正/逆序并高亮，SharedPreferences `files_reverse_order` 记忆）；
  进入新建文件夹时隐藏上一级，只留输入框 + 创建/取消；按钮统一 Miuix 标准圆角矩形（16dp squircle），
  控件 48dp 高，创建/取消与其它圆角按钮间距 12dp；新建文件夹行高固定 56dp。
- 路径统一：服务端返回的 `\` 统一成 `/`；`C:` 的上一级是 `C:/`；根路径（`/`、`C:/`）不再往上；
  相对 `fsDir` 先补到基准根再切父目录。相对路径按「会话目录 → HOME → 文件页根」补全
  （`AppModel.resolvePath` / `Markdown.resolveFileRef`），避免 `/api/fs/read` 按服务端 cwd 解析。
- 从会话进入文件页首次默认 `session.directory`；之后按会话记住上次浏览目录（`sessionFsDir` /
  `rememberSessionFsDir` 持久化）；外层「文件」入口默认 home。
- 临时/无项目会话：服务端 flags 的 `no_project` 为真时，新建会话弹窗显示「临时（无项目）」胶囊；
  先 `POST /api/experimental/location/scratch` 拿持久 scratch 目录，再用它创建会话。

### 6.2 文件/资产预览只此一份

- 文件页、媒体页、聊天里 Markdown 文件/媒体链接都打开独立 `PreviewActivity`；全部经 `PreviewTarget`
  → `openPreview` 统一读字节（blob 优先、失败回退路径；旧消息无 blob/path 时从单条消息原文的 data: URI
  按 sha256 key 匹配，无路径文本兜底），再渲染 `FilePreviewContent`（独立预览页用 `PreviewPage`）。
- `PreviewActivity` 带 `activePreviewToken`，旧预览页晚销毁不会 `closeFile` 清掉新预览；加载中明确显示
  「正在下载/读取 …」转圈，完成后再落预览，不出现空白「未选择要预览的内容」；失败有明确错误 + 重试。
- 查看器：图片 Telephoto 双指缩放/双击 + 全屏查看器的分享、保存相册（Android 10+ MediaStore）、尺寸信息；
  视频/音频用 Media3 ExoPlayer（缓冲、拖动、播放/暂停、进度/错误回传）；文本/代码有行号、换行切换、
  可选中和复制；PDF 惰性逐页渲染；头部统一提供复制/保存/分享。
- **APK 打开只读元信息，不预先下载整文件**：通过官方 `fs.read` / `blob.content` 的 HTTP Range
  只读 ZIP 尾部和 `AndroidManifest.xml`，显示应用名、包名、版本、大小、SDK、权限、条目数；
  点「下载 APK」才流式下载完整文件并显示进度，完成后提供「安装」和「保存到下载」
  （MediaStore Downloads）；已下载文件可在 APK 页面确认删除，以便重新下载新版本。
- **统一下载与分享**：文件列表顶部下载圆形按钮打开最近下载列表（持久化在 `files/downloads`），
  每个文件的三点菜单可下载；同源正在下载时拒绝重复任务，已完成同源时提示重新下载并覆盖。
  下载任务放在 `AppModel` 集中管理，离开页面再回来仍看到同一进度；失败/取消保留 `.part`，
  重试时带 `Range` + `If-Range`（ETag/Last-Modified）断点续传，远端文件变化时自动从头重下。
  下载列表支持取消、重试、删除记录或删除记录及文件；完成后点按条目直接打开本地文件预览
  （图片看图片、APK 看 APK 详情页），分享入口在预览页头部。APK 预览页共用同一套下载管理。
  预览页分享和文件列表分享对网络文件先下载原文件到 `cache/share` 再交给系统分享，
  本地下载预览直接分享 `files/downloads` 里的文件。
- **音频/视频禁止自动播放**（`playWhenReady=false`）：进入预览、旋转或界面重组都保持暂停在起点，
  只有点击播放按钮才播放；播完回到起点暂停态。
- 预览临时横屏：只在 Compose 内把整页内容旋转 90° 并交换宽高进入横屏布局，Activity 保持竖屏、不重建
  不闪动；实际屏幕方向变化也不闪（manifest configChanges 保留）；返回直接回竖屏；旋转后只给右侧
  分享/导出按钮加物理 R 角安全边距，返回按钮保持普通边距。物理横屏时隐藏旋转按钮且只走横屏布局，
  但保留该类别记忆，切回竖屏后恢复。
- **旋转记忆按预览内容类别分开存储**（`preview_landscape_kinds` 字符串集合，不按扩展名逐个记）：
  音频一类（wav/flac/opus/mp3…）、视频一类、图片（含 SVG）一类、Markdown、纯文本、PDF、压缩包、
  APK、字体、HTML、二进制各自独立；旧版全局 `preview_landscape=true` 升级时归到音频类；
  加载完成类别未知时旋转按钮禁用。
- 会话媒体页（`MediaActivity`）：顶栏图片按钮打开独立页，按服务端顺序（`order=desc&distinct=true&
  counts=true&limit=24`）直接铺开，图片行带缩略图（blob 优先、路径回退），视频/音频/文档用语义图标并
  显示类型、MIME、大小、时长、时间、来源；分类过滤走 `type=`，游标分页保留「较新/加载更早」（游标栈 64）；
  503 `Session assets are off` 明确提示服务端未开启 `session_asset`；`session.asset.*` 与 revert 事件刷新当前分类。

### 6.3 Markdown 与 Git

- Markdown 表格网格线只有一套 1dp（每格各画 0.5dp 会叠成粗细不齐的接缝）；代码块右上角有复制；
  独占一行的 `![alt](src)` 渲染成图片卡片，点击全屏缩放。
- 路径识别对齐官方：显式 `[label](href)` / `![alt](href)` 按链接处理（排除 `#`/mailto/tel/URL，拒绝 UNC，
  `file://`、相对、绝对、`~/`、盘符都进文件预览）；行内代码先按 `reads_as_path` 形状判断，再异步调
  `pathExists`（列父目录、命中缓存 60s/未命中 5s）确认存在后才可点击；普通正文只把经存在性校验、
  扩展名在白名单（图片 png/jpeg/jpg/gif/webp/svg/avif/bmp/ico、视频 mp4/m4v/mov/webm/ogv、音频
  mp3/wav/ogg/opus/m4a/aac/flac）里的媒体路径做成链接，独占一行的媒体路径渲染成媒体卡片；
  `text/plain`、`and/or`、`文本/文本` 等不会误判，URL/邮箱不误识别，支持 `#L12`/`:12` 行号后缀清理；
  点击经 `resolveFileRef` 解析后：文件进 `PreviewActivity`，文件夹进 `FilesActivity` 并记住会话路径；
  使用 Compose `LinkAnnotation.Clickable`，保留长按选择/复制。
- Git 本地 / 远端：本机保留独立完整 LocalGit（变更、历史 Canvas 车道图/分支筛选/提交文件与 diff、
  分支标签三段）；远端只走官方 `/api/vcs`：工作区 / 上一次提交（`context=3`、工作区 `untracked=files`、
  committed `base=HEAD~1`）并显示 `/api/vcs/branch` 分支条；VCS 读取并发执行且不自动重试；
  5xx/4xx/网络错误如实显示，不静默成空列表。committed 模式工作区干净时自动切过去。
- 当前目录是独立空仓库时提示并给出「查看上级仓库」，避免嵌套 `.git` 挡住 home 提交；未检测到 Git 时
  提供「初始化 Git 仓库 / 重新检测」（`POST /api/vcs/init` / `POST /api/location/reload`）；
  子页（文件/终端/Git）顶部不显示返回按钮（用底栏图标或系统返回）。

## 7. 音频可视化

- 竖屏上大图（图高约 220dp）+ 下参数卡；横屏隐藏顶栏：左侧频谱/波形吃满高度，右侧 168dp 紧凑竖排。
- 按源采样率最高 48kHz 解码分析，位图 2048×512；Hann 窗、radix-2 FFT 预计算旋转因子/位反转、
  帧间多核并行；按源采样率自适应 2^n NFFT/HOP：`32k-48k → 2048/256`、`16k-31.999k → 1024/256`、
  `8k-15.999k → 512/128`。
- Mel bins 跟随 NFFT 分档 `40/80/160/320/320`（256/512/1024/2048/4096）；三角滤波器按 FFT bin
  坐标积分采样并在线性插值功率谱上取归一化权重（避免 8k 窄带权重为 0 黑线）；渲染纵向在相邻 mel bin
  间线性插值，减少高分辨率高度下的分档感；线性模式直接用原生 FFT bin，自动检测有效带宽，
  0..cutoff 均匀铺满整个频谱高度，纵向双线性插值，Bin 行变淡禁用。
- 参数卡常驻（打开即占位，解码完成前半透明禁用避免弹高）：NFFT（256/512/1024/2048/4096）、
  HOP（50%/75%/87.5%/93.75%，即 NFFT/2、/4、/8、/16）、Bin（40/80/160/320）、模式（Mel/线性）、
  恢复默认；每行用 Miuix 风格分段 Sub，不做展开/收起；按源采样率分别持久化到
  `audio_sub_*_$sampleRate`（`fft`/`hop_div`/`bins`/`linear`）。
- 窗口选项：`全部/20秒/10秒/5秒/2秒`（实际显示 `min(选项, 全曲)`）；窗口滚动滑块为自定义
  `WindowScrollSlider`：轨道全长代表整段音频，滑块长度 = 当前窗口占全长比例（10s 选 2s 占 1/5，
  位置按 `scroll*(1-visible)` 移动），只滚动观察窗口不改播放进度；全部/音频短于等于窗口时滑块占满
  且灰色禁用。
- 横屏右侧列从上到下：返回/横屏/分享三个圆形按钮（固定顶部）、播放/时间卡、窗口选项、参数卡、
  最下文件名/文件类型/大小信息；播放卡按钮固定中线，左右时间各占一半，不随时间字宽变化。
- 播放竖线在独立 graphicsLayer 逐帧单调匀速推进（只在开始/暂停/seek/长帧中断时读播放器位置），
  静态位图缓存为独立层不随竖线重绘，时间文字单独 composable 只刷新自己；点按/拖动波形或频谱按当前
  显示窗口换算时间 scrubbing；播完停在起点。
- 加载中显示「正在分析波形与频谱…」；切换文件不闪（频谱/Opus/波形都就绪后原子替换）。

## 8. 启动图标与视觉资产

- 启动图标为黑灰底（`#0A0A0B → #17171A → #242428` + 白色柔光）的手机上半部分特写：
  浅灰手机轮廓（`#C6C8D0`，线宽 2.8）与深灰屏幕（`#262A31 → #0E1014`），底部被图标边缘自然裁切；
  屏幕内是模仿代码编辑器的伪代码文本（作者 `a2heng`、核心 `opencode`、平台 `android`），
  语法配色走 `@color/ic_code_*`。图标按 108 画布全幅设计；Android adaptive icon 在桌面只显示
  中央约 72×72 可见区（`x/y=18..90`），因此实机会比全幅预览更放大、底部/两侧自然被裁掉，
  这是当前设计预期，不是图标资源错误。
- debug / `localRelease` 统一把屏幕内代码文本改成红色系（`app/src/debug/res/values/colors.xml`
  覆写 `ic_code_*`），背景、手机轮廓与屏幕保持普通版一致；不加红点、红框或单色层。
  应用名 `Androc debug`，与正式 release 共存。
- 图标矢量源在 `app/src/{main,ui,oc,apk}/res/drawable/ic_launcher_foreground.xml`、
  `ic_launcher_monochrome.xml`（文字已转成矢量路径），debug 只覆写代码文字颜色资源；
  SVG 预览源在 `docs/icons/`（`scripts/gen-app-icons.py` 可重新生成 PNG）。

## 9. 反例

- 在消息之间额外加 10dp 间距（卡片头之间统一由卡片自身 2dp 提供）。
- 正文右下角覆盖「展开」；完整模式还显示「展开」。
- 状态胶囊固定死高度 + 不给 `lineHeight`（第二行会被顶出胶囊）。
- 详情弹层另起一套头/底色。
- 在滚动 Column 里直接 `fillMaxSize()` 放选择页（会被压成 0 高度，表现为“点默认模型没反应”）。
- 音频/视频预览自动播放；旋转设置做成全局开关或按扩展名逐个记。
- 在消息之间把缓存的旧文本/流式文本做成两张卡片或回退成更短前缀。

## 10. 改动检查

- [ ] 新增路径时确认属于 `$HOME`、rootfs 还是 `nativeLibraryDir`，并写进 [`runtime.md`](runtime.md)。
- [ ] 新增 rootfs 来源时同时改 `MuslRootfs.dir` 与本文 §1。
- [ ] 新增按需组件/工具时更新 `PackCatalog` / packs 镜像，并更新 [`runtime.md`](runtime.md)。
- [ ] 新增 UI 行为时保持本文 §4-§7；改音频/预览/SSE 行为时同步 [`client.md`](client.md)。
- [ ] 改启动链路时完成 [`development.md`](development.md) 的真机验收。
- [ ] 发版前跑 `check-opencode-latest.py --strict`，确认 `ui` / `oc` / `apk` 三个 APK 都能安装启动。
