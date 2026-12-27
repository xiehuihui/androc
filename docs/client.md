# 客户端：连接、模型与实时同步

Androc 的 `:ui` 直接内置在仓库 `ui/` 中，包含数据层、全部 Compose 界面、终端、文件和设置页；
`:app` 是唯一宿主，负责 proot、端口、密码、前台服务和自更新。原来独立的
`a2heng/opencode-android-ui` 不再维护，不复制第二份源码，也不需要 git submodule。

## 1. 连接模型

| 字段 | 说明 |
|---|---|
| `url` | `http://host:port`；规范化后作为唯一键 |
| `password` | Basic auth 密码，可为空；远程配对时是 30 天会话令牌 |
| `username` | 固定 `opencode` |
| `kind` | `Local` / `Lan` / `Remote`，登录页按来源分区展示 |
| `lastUsedAt` | 用列表顺序表示，最近成功连接在最前 |

保存的连接只有 URL + 密码 + 来源，最多 12 条。本机连接始终排在最前，其余按最近使用排序。
只有 ping 通过才写入保存列表；登录页「最近连接」可直接重连、删除；改地址/密码或取消立即
`cancelConnect()`。连接可额外设置备注名（按 URL 持久化，仅在会话列表右下角链接弹层的列表里
编辑/清空）：长位置用主题色胶囊显示备注、后面跟真实地址；压缩位置只显示备注胶囊。

| 来源 | 判定 | 登录方式 |
|---|---|---|
| 本机 | 回环地址（`127.0.0.1` / `localhost` / `::1`） | App 启动 proot + `opencode serve`，凭据自动注入 |
| 局域网 | 私网 IPv4、`*.local`、单标签主机名 | 地址 + 端口 + 密码；可扫码配对 |
| 远程 | 其余公网域名 / IP | 配对链接 / 二维码，或地址 + 密码 |

登录页按发行版显示标签：`ui` 只有**局域网 / 远程**；`oc` / `apk` 多一个**本机**。
远程标签支持配对链接、二维码扫描和地址+密码三种入口；保存的连接带来源标签，
登录页与设置页的「管理」共用同一份列表。

输入处理：没有协议自动补 `http://`；末尾 `/` 去掉；`https://` 且对方是纯 HTTP、地址在私有网段时
自动降级 `http://` 并提示；密码只从密码框读取。

## 2. 本机连接与启动

- 地址 `http://127.0.0.1:<port>`：oc/apk release `4096`、debug/beta `4098`。
- 密码首次使用随机生成 32 字节（base64url），存本机偏好 `local_server_password`。
- `LocalRuntimeLauncher` 启动 proot + `opencode serve`；健康检查 `/api/info` 通过后回调 URL + 密码；
  本机与远程走同一套 HTTP + Basic auth。
- 启动与恢复：上次是远程直接恢复该地址，不被宿主注入的本机 URL 覆盖；上次是本机用宿主注入 URL；
  没有记录显示登录页。
- 切换服务器：`disconnect()` 取消连接与事件流、停止保活、清空当前会话/消息/列表缓存/PTY；
  保留保存的连接、项目文件、主题与设置；再用新地址连接。
- 首次连接失败停在登录页显示错误，不自动重试；已连接过之后掉线才退避重连（5s 起翻倍，上限 60s）。
- 登录页「本机」卡片：首次启动会解压内置运行时，之后从本机直接加载；`ui` 版本没有本机标签。

## 3. 远程配对

与官方 OpenCode 一致：

- 链接：`http://host:4096/auth/connect/<code>`；
- 二维码 JSON：`{"code":"…","urls":["http://192.168.1.5:4096","https://abc.example"]}`。

流程：电脑运行 `opencode pair`（远程场景加 `--remote`）得到链接/二维码 → 手机粘贴或扫描
（CameraX + ZXing 本地解码，拒绝相机权限时保留粘贴）→ `GET <url>/auth/connect/<code>` →
成功返回 `{"token":"…"}`，令牌直接作为 Basic auth 密码保存，`kind = Remote`，有效期 30 天。
code 一次性，服务端 5 分钟过期；多个 `urls` 按顺序尝试，任一成功即停；401 提示过期/已使用。
链接和令牌只进 `SharedPreferences`，不进日志或分享内容。

## 4. 实时同步、前后台与保活

| 场景 | 行为 |
|---|---|
| 已连接过、之后掉线 | 5 秒后重试，间隔翻倍，上限 60 秒 |
| 首次连接失败 | 停在登录页显示错误，不自动重试 |
| 回到前台 | 补启保活、补一次同步；前台间隔后重启 SSE，并同步消息、运行状态、队列、表单与 Shell |
| 事件流（SSE）断开 | 服务端每 15 秒发 `: heartbeat`；45 秒无任何字节视为半开，主动断开后 1 秒起重连，连续失败退避到 10 秒 |
| 后台空闲 | 暂停 SSE，只保留前台保活通知；回到前台或开始新一轮对话时恢复 |
| 后台有回合在跑 | 保持 SSE 到回合结束，再按空闲规则暂停 |
| 前后台判定 | 用已 started 的 Activity 实例集合（弱引用），不是整数计数：AppModel 可能晚于首个 Activity onStart 创建，独立 ChatActivity 叠上来时根 Activity onStop 不能把可见聊天页误判成后台（否则 SSE 暂停且 5 秒对账跳过，消息停在刚发出的那条） |
| 流式刷新 | 事件驱动 + 最早截止时间合并：`scheduleReload` 普通 350ms、立即 80ms，不能取消后重等；发送后用户消息事件直接落地；合并整页时保留比服务端副本更新的流式文本 |
| 断流恢复 | `streamGap` 期间屏蔽增量；整页同步 + 补页（1.2s 节奏）直到全文结束/idle；SSE 重连后按 `/session/active` 真实状态对账，读取期间到达的 SSE 起停事件优先 |
| 回合兜底 | 回合进行中每 5 秒（仅前台）`reconcileActiveState()`；idle 后 800ms 再补拉一次，漏掉「本轮结束」也能自愈 |
| 保活 | `ConnectionService` 前台服务保持 SSE；通知栏提供“断开”，点击通知回 App |

消息同步（`MessageWindow.kt`、`MessageReload.kt`）：

- SSE 读取沿用原来的有界通道。只合并已经排队且连续的同会话、同助手消息、同内容块的同类型正文或思考增量，每批最多 64 条。没有后续事件时立即提交。控制事件保持顺序，其他会话的消息变动不触发当前页刷新，来源不明确时仍补读。
- 会话列表、回前台和定时对账共享同一连接的在途 `/session/active` 读取，期间到达的 SSE 起停状态优先。失败保留上次状态，切换连接时取消旧读取。收件箱在读取期间收到更多通知只标记待重读，撤回成功后不发布先前发出的读取结果。
- 普通消息和命令使用相同的发送逻辑。切换聊天后，发送、回退和队列请求的响应不能改写新聊天的发送状态或输入框。若在同一连接上撤回排队消息期间切到其他会话，原文追加到原会话草稿。
- 只在截止时间提前时重设定时器。普通刷新遇到进行中的读取时合并成一次补拉。结束、失败和中断仍按最早截止时间优先读取，不缩小确认页，也保留原有迟写补拉。
- 每次从最新 40 条开始，用过滤前的服务端页头 ID 判断是否接上缓存。断流或重开会话时按本次响应的 `cursor.next` 追赶，接上后保留原历史游标。SSE 提前插入的用户行不充当页头。合并按服务端顺序更新同 ID 消息，并单独处理后台 shell 完成通知。
- 在后台线程对照最新窗口，末尾 ID 对齐且内容相同则复用原列表。有同 ID 更新时只替换变化的行。等待期间若收到用户事件或上翻结果，则基于当前列表重新合并。缺少消息数组或必要标识的响应不能替换本地历史。
- 流式正文去重按消息窗口和当前助手 ID 复用查找结果，包括尚未落盘的空结果。只有缺少 ID 时允许匹配最后一条助手消息。窗口或步骤变化后重新查找，每次增量仍按实际正文前缀去重。
- 找不到旧页头时，自动追赶最多 8 页有内容的窗口，丢弃不连续的旧显示区间，后续从新游标上翻。遇到纯隐藏页或暂存回退时继续读到可显示的历史或终点。分页失败或游标循环不提交半个窗口。切服清空消息缓存。
- Markdown 每个文本块先以会话或预览目录补全路径，再按父目录分组。每个有未缓存候选的目录只列一次，按名称区分文件和目录。打开链接共用相同校验。存在缓存 60 秒，缺失缓存 5 秒，列目录失败不记缺失。换连接或收到 `filesystem.changed` 时失效。

`OcClient.events` 订阅 `/api/event`：事件名去掉末尾 `.<数字>` 聚合后缀再匹配；发送走
`callbackFlow` + 独立读线程；事件流优先于轮询。事件覆盖包括 `session.user.message` /
`session.prompted`、`session.*` 文字/思考/工具/步骤/执行状态、`session.status`、`session.error`、
`session.inbox.*`、`permission.*`、`form.*`、`shell.*`、`pty.*`、`persistent-pty.*`、
`session.asset.*`、`rpc.opencode.goal.changed`、`experimental.job.updated` 等；未知的 `session.*`
默认 `scheduleReload`，保证不会因为新事件名停在旧消息。

## 5. 模型与 Provider

### 5.1 解析与选择

已有会话始终使用服务端的 `session.model`。新建会话按以下顺序取：

```text
前端最近使用（recent）
  > 免费的第一个模型
  > 服务器默认模型
```

| 层 | 存放位置 | 作用范围 | 写入方 |
|---|---|---|---|
| `session.model` | 服务端，每个会话独立 | 当前会话 | 选择模型 |
| `recent` | 前端偏好，按服务器地址隔离 | 新会话 | 无会话时选择模型 |
| 服务器默认 | 服务端配置文件 | 整个服务器 | 显式设置 |
| 免费模型 | `GET /api/model` | 兜底 | 只读 |

`recent` 指向的模型不在当前服务器列表时忽略，继续往下取；没有免费模型时取列表第一个。

| 场景 | 行为 | 接口 |
|---|---|---|
| 已有会话 | 改当前会话模型，同时更新 `recent` | `POST /api/session/{id}/model`，body `{ "model": { id, providerID, variant? } }` |
| 没有会话 | 只更新 `recent` | 本地偏好 |
| 新会话创建后 | 用 `fallbackModel()` 选中并应用 | `POST /api/session/{id}/model` |

`/model` 命令、聊天左下角、设置 → 模型打开同一个选择页；有会话时改会话，没有会话时改 `recent`。
设置页默认模型选择页必须放在滚动 Column **外面**（用 `Box`），否则 `fillMaxSize` 被压成 0 高度，
表现为“点默认模型没反应”。

### 5.2 服务器默认模型

- 展示：`GET /api/model/default`；模型选择页只读显示，不自动改写。
- 显式设置流程：`GET /api/config` 取最后一个带 `path` 的 `document` → `GET /api/fs/read/<path>`
  读原始 JSON → 保留其它字段写入 `"model": "providerID/modelID"`（有 variant 时 `#variant`）→
  `POST /api/experimental/fs/write?path=<urlencoded-abs-path>` 写回完整 JSON → 轮询
  `GET /api/model/default` 等 `config.updated` 重载（5 秒内未生效失败）。
- 本机兜底：服务端没有开放 `experimental/fs.write` 时，直接写
  `$HOME/.config/opencode/opencode.json` 和 `$HOME/.config/opencode-android/opencode.json`，再重启本机服务。
- 只在显式“设为服务器默认”时写配置，并显示将写入的路径；先构造完整 JSON 字符串再一次性写入。

OpenCode API 边界：`PATCH /api/experimental/config` 的 `Config.Patch` 只有 `{ shell }`，不能写
`model`；默认模型的写入路径是配置文件，写回后由 `config.updated` 触发重载。

### 5.3 Provider 连接

| 动作 | 接口 |
|---|---|
| 列出 provider/集成 | `GET /api/integration` |
| API Key 连接 | `POST /api/integration/{id}/connect/key`，body `{ key, label? }` |
| OAuth 开始 | `POST /api/integration/{id}/connect/oauth`，body `{ methodID }` |
| OAuth 状态 | `GET /api/integration/{id}/connect/oauth/{attemptID}` |
| OAuth 完成 | `POST /api/integration/{id}/connect/oauth/{attemptID}/complete`，body `{ code? }` |
| OAuth 取消 | `DELETE /api/integration/{id}/connect/oauth/{attemptID}` |

UI 按 `methods[].type` 渲染：`key` 输入 API Key 提交；`oauth` 打开授权链接并每秒轮询
（`paste`/`code` 模式给输入框提交 complete）；`env` 显示需设置的环境变量；`command` 显示服务器命令；
已连接显示“已连接”并隐藏连接按钮。连接成功后刷新 `/api/integration`、`/api/model`、
`/api/model/default`。

### 5.4 OpenCode Go 额度

只有当前模型来自 `opencode-go` 时才显示额度；其它模型不占位置。

| 数据 | 接口 |
|---|---|
| 5 小时 / 本周 / 本月百分比 | `GET /api/experimental/usage/limits` 的 `data.go`（`rolling` / `weekly` / `monthly`） |
| 每日累计曲线 | `GET /api/credential` 找激活的 `opencode` 凭据，再请求 `{metadata.server}/api/activity/go`（`Authorization: Bearer` + `x-org-id`） |

- 设置页在「模型与模式」卡片下显示额度卡片（三窗口 + 本月累计曲线 + 月底虚线预测）；
- 对话底部命中率右边胶囊：Go 会话没有 `session.cost` 时改用本月额度百分比，点开同一张额度卡片；
- `/usage` 是客户端斜杠命令；当前模型不是 Go 时只提示，不显示空卡片；
- 花费/百分比折算：`当月百分比 × 当日累计花费 / 本周期总花费`，月底预测按当前日均线性外推；
- `/api/credential` 会返回密钥；只在内存里用于读额度，不写 prefs、不打印日志，曲线失败仍显示三个百分比。

### 5.5 多会话与写入安全

- A 用 A 模型、B 用 B 模型各自保存；在 A 里选 A2 只改 A 和 `recent`；新建 C 取 `recent`。
- 远程不可写时保留旧值并提示在服务器修改；本机才走文件兜底。

## 6. OpenCode API 覆盖（当前对齐 v2.6.7）

- `opencode.version` 固定 `2.6.7`（构建时由 `scripts/fetch-opencode.py` 按此下载官方 arm64 运行时）；
  `reference/opencode` 只作上游协议/源码参考，不是版本升级的必需步骤。
- v2.6.3 新增接口均已进 `OcClient`：`session.asset`、`location.scratch`、`automation.update`、
  `generate.speech`、`generate.transcription`；2.6.4–2.6.7 保持接口兼容。
- 已封装的移动端接口：会话分页/过滤、单条消息与活跃上下文、上下文 usage/raw 参数（`topItems`、
  `includeText`、`includePrompt=true`）、diff 回合范围、统计时间范围、消息 type 过滤、session inbox
  投递方式、permission saved/session 接口、表单 create/get/cancel、配置 shells/update/flags、
  provider/agent 单个查询、skills、MCP、plugins、websearch、credentials、integrations
  external/command、VCS branches/diff context、PTY location 参数与 persistent PTY、Blob/Media、
  Job、Voice 等。
- 已有移动端 UI 的能力：会话媒体/资产（`MediaPanel`）、无项目 scratch 会话（`NewSessionDialog`，
  受 `no_project` flag 控制）、持久终端（`TerminalScreen`，只走官方持久终端 API，终端列表与界面
  合一、选中项按服务器 + 会话记忆、外部入口聚合各会话并按项目胶囊区分）、MCP / 插件 / 技能 /
  已保存权限、后台 Job 进度与取消、自动化管理、服务端搜索/分页/归档、表单条件/隐藏/外部链接/取消原因、
  Context 原文消息懒加载、临时横屏与统一预览。
- 桌面/实验性面（artifacts、machines、space、worktree、browser-tunnel、debug 等）没有移动端入口，
  不强行加入 UI；需要时按官方协议继续在 `OcClient` 补薄封装即可。

## 7. 代码位置

| 责任 | 文件 |
|---|---|
| 连接状态、保存列表、重连、配对兑换、SSE 处理、会话/消息/模型 | `ui/src/main/java/com/a2heng/androc/ui/data/AppModel.kt` |
| 配对链接解析与令牌兑换 | `ui/src/main/java/com/a2heng/androc/ui/data/Pairing.kt` |
| URL 规范化、HTTP/SSE/WebSocket 客户端 | `ui/src/main/java/com/a2heng/androc/ui/data/OcClient.kt` |
| 登录页、三类标签页、已保存连接 | `ui/src/main/java/com/a2heng/androc/ui/ui/ConnectScreen.kt` |
| 二维码扫描（CameraX + ZXing；登录页扫码配对、API Key 输入框右侧扫码录入） | `ui/src/main/java/com/a2heng/androc/ui/ui/QrScanDialog.kt` |
| 模型解析、Provider 连接、Go 额度 | `ui/src/main/java/com/a2heng/androc/ui/data/AppModel.kt`、`OcClient.kt`、`ProviderConnectDialog.kt`、`GoUsageCard.kt` |
| 本机组件启动与凭据注入 | `ui/src/main/java/com/a2heng/androc/ui/data/LocalRuntimeLauncher.kt`、`app/src/main/java/com/a2heng/androc/MobileFrontendActivity.kt` |
| 本机启动、密码 | `app/src/main/java/com/a2heng/androc/LocalRuntime.kt`、`LocalServerService.kt` |
| 前台保活 | `ui/src/main/java/com/a2heng/androc/ui/ConnectionService.kt` |
| 本机配置写入与重启 | `app/src/main/java/com/a2heng/androc/AppServerModelWriter.kt` |
