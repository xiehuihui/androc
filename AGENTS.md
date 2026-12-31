# Androc 仓库规则

**设计信条：** 复杂度由机制承担，用户/代理保持透明。只有一个运行时（proot + musl），
每样东西只有一个权威路径，任何失败都能自愈或续跑。如果某个改动让用户必须了解
内部细节，它大概率是错的。

## 文档索引

| 文档 | 看什么 |
|---|---|
| [`README.md`](README.md) | 项目简介、单一 APK、快速构建入口 |
| [`docs/design.md`](docs/design.md) | 设计信条/架构/启动链路、UI/UX 视觉规范、页面与行为不变量 |
| [`docs/runtime.md`](docs/runtime.md) | 单一 APK、按需组件、运行时/rootfs、路径挂载、工具链、存储边界 |
| [`docs/client.md`](docs/client.md) | 连接管理、SSE/保活、模型/Provider/Go 额度、OpenCode API 覆盖 |
| [`docs/development.md`](docs/development.md) | 构建脚本、调试/自动化 API、真机验收、发布、报错、已知缺口 |
| [`docs/integration.md`](docs/integration.md) | 官方 App、同机 App、HTTP API、Console、配对与安全 |
| [`docs/icons/`](docs/icons/) | 启动图标 SVG 源（`scripts/gen-app-icons.py` 生成 PNG） |
| [`RELEASE_NOTES.md`](RELEASE_NOTES.md) | 当前版本发布文案（增量，CI 当 Release 正文） |

## 准则

1. **先读文档：** 按任务读上方索引里的对应文档，不要只凭记忆改行为；行为改动同步更新对应文档。
2. **运行时只有一套：** proot + Alpine musl rootfs。Android 工具在同一个
   rootfs 里通过 `/opt/androc/env.sh` 使用。
3. **rootfs 优先级唯一：** `files/packs/android/builtin/rootfs` →
   `files/packs/android/<ver>/rootfs` → `files/runtime/<ver>/rootfs` →
   `files/runtime-core/rootfs` → `files/packs/runtime-core/<ver>/rootfs`。
   新增来源时同步 `MuslRootfs.dir` 与 `docs/runtime.md`。
4. **路径用运行时值：** `$HOME`（`files/home`）、`$PWD`、`nativeLibraryDir` 在运行时
   生成；脚本里写死包名或 JDK/SDK 路径会让 App 换签名后失效。
5. **单一 APK + 按需组件：**
   - 只构建一个统一 APK（`com.a2heng.androc`，debug 后缀 `.debug`），不再有 `ui`/`oc`/`apk` 三个 flavor。
   - 基础 = **UI**；用户按需安装扩展模块：
     - `oc`（OpenCode 运行时）= opencode 内核 + musl rootfs + oc-tools
     - `oc-extra`（OC 扩展工具，可选）= shellcheck/yq/git-lfs/htop/tmux/lsof/perl，依赖 `oc`
     - `android`（Android 编译环境）= android 覆盖层 + gradle-deps + sdk-meta，依赖 `oc`
   - 组件由 `PackManager` 管理，下载地址/大小/SHA-256 固定在 `PackCatalog.kt`（镜像 release `packs-2`）；
     不要把大包重新打进 APK。新增工具或环境层时先判断属于哪个组件，并同步 `PackCatalog`。
6. **用固定工具链构建/验证：**

   ```sh
   ./gradlew :app:assembleDebug
   ./gradlew :app:assembleRelease -PandrocRequireSigning=1
   ```

   本地调试也可用 `./scripts/build-ui.sh` 只构建 `localRelease`（release 的 R8 压缩/资源裁剪 +
   debug 身份，包体与正式 release 相当），或用 `./scripts/deploy-debug.sh` 构建并安装；
   `localRelease` 的 app id 为 `com.a2heng.androc.debug`，与正式 release 共存。不要顺手把多个
   variant 全打一遍，只有任务明确需要正式发布、调试接口或其他构建时才按需构建。

6.1 **端侧扩展包走手动 arm64 workflow / 独立镜像：** 扩展包
   （runtime rootfs、android pack、oc-tools、gradle-deps、sdk-meta、opencode）
   由 `Tool Packs (arm64, manual)` 构建或本地脚本打包，上传到 `packs-*` Release；
   验证看构建日志或清单里的包大小/哈希，不要下载大包再验。

6.2 **升级 opencode 版本号只改一个文件：** 只把 `opencode.version` 改成目标版本号即可，
   不要为了版本号去 fetch/checkout 子模块；只有确实需要查阅上游协议/源码时才按需更新
   `reference/opencode`，它不是版本升级的必要步骤。扩展包内的 opencode 内核由
   packs 流程单独更新并写回 `PackCatalog`。

7. **发版前：** 统一 APK 能装能启动；`assembleDebug` / `assembleRelease` 通过，
   16 KB 与签名检查通过；`RELEASE_NOTES.md` 已更新。
8. **改行为时同步文档和技能。** 文档给仓库评审；技能和
   `$HOME/.config/*/AGENTS.md` 才是代理启动时加载的内容。
9. **`ui/` 是唯一的 UI 来源。** 不引入第二份 UI 拷贝；保持
   [`docs/design.md`](docs/design.md) 的行为不变量。
10. **相对路径先补全。** `normPath` 只修分隔符；不以 `/` 开头的路径必须先经
    `AppModel.resolvePath` / `Markdown.resolveFileRef`，再发给 `/api/fs/read`。
11. **`RELEASE_NOTES.md` 是增量的。** 只保留当前要发的版本，用中文写，不写历史
    章节。CI 会把整个文件当作 Release 正文。
12. **提交信息：ASCII 头之后全部用中文。** 格式 `type(scope): 中文摘要`，正文中文。
    `type` 只用：`feat`、`fix`、`perf`、`refactor`、`docs`、`test`、`build`、
    `ci`、`chore`、`revert`。`scope` 只用：`ui`、`app`、`server`、`proot`、
    `toolbox`、`plugin`、`skill`、`model`、`conn`、`chat`、`fs`、`build`、
    `release`（可省略）。
13. **临时调试接口只允许 debug 构建，release 必须没有监听。** 开发期可以用 App 内的
    loopback 调试服务（`DebugApi`，`127.0.0.1:42010` + `adb forward`）查 `/state`、
    `/git`、`/shell`；它只用来让 agent 在不看截图的情况下看状态。规则：
    - 启动必须包在 `if (BuildConfig.DEBUG)` 里；禁止监听 `0.0.0.0`，禁止暴露密码。
    - 发版前检查 release 里没有它：`app/build/outputs/mapping/ocRelease/usage.txt`
      中 `com.a2heng.androc.DebugApi` 必须出现在「removed」列表，且
      `curl 127.0.0.1:42010/health` 连不上。
    - 开发结束后删除：`app/src/main/java/com/a2heng/androc/DebugApi.kt`、
      `ui/src/main/java/com/a2heng/androc/ui/data/DebugState.kt`、
      `MobileFrontendActivity` 的 `DebugApi.start`、`AppModel` 的 `DebugState.attach`、
      `scripts/oc-debug.sh` 以及 `docs/development.md` 的调试 API 段落。
    - 这类接口是临时脚手架，不是产品功能；不要为了调试把用户内容接口带进 release。
14. **只向自己的 fork 发版，不向上游提 PR 或推送。** 所有提交、tag 和 Release 只推
   `origin`（`xiehuihui/androc`）；禁止向 `upstream`（`a2heng/androc`）推送分支/tag、
   创建 PR 或发起任何写操作（此前误开的 PR 已关闭）。正式 Release 在 fork 上用
   签名 secrets 构建，签名密钥在本机 `C:\Users\xie\androc-signing\`，只备份、不入库。
15. **不要每有小改动就发版。** 日常改代码、修 bug、加功能只改本地并做 debug 验证，不自动升版本号、
   不重写 `RELEASE_NOTES.md`、不提交 tag、不触发 Release；只有用户明确说「生成 release / 发版」后
   再按第 7 条与 `docs/development.md` 第 7 节的发布流程执行。
