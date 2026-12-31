# 构建、调试、验收与发布

所有命令在仓库根目录执行。路径与运行时细节见 [`runtime.md`](runtime.md)，设计约束见
[`design.md`](design.md)。

## 1. 前置与工具链

| 项 | 要求 |
|---|---|
| JDK | 17+（Gradle 自身）；Android 工具链使用包内 JDK 21 |
| Android SDK | 平台 34 / 36 / 37.0，build-tools 34.0.0 / 36.0.0（`ANDROID_HOME=~/Android/Sdk`） |
| 设备 | arm64-v8a，Android 8.0+（minSdk 26）；测试机 OPPO PKB110，Android 17，4 KB 页 |
| 网络 | 首次拉取 opencode / rootfs / Android 包需要访问 GitHub；国内镜像见根 `settings.gradle` 与全局配置 |

Gradle 属性：

| 属性 | 默认 | 说明 |
|---|---|---|
| `-PandrocVersionName` | `app/build.gradle` 中的默认值（当前 `0.9.8-androc`） | 版本名；发版由 tag 推导 |
| `-PandrocVersionCode` | `app/build.gradle` 中的默认值（当前 `29`） | 版本号；本地默认步进 0.0.1 |
| `-PandrocRequireSigning=1` | 关闭 | 没有签名材料时失败 |

## 2. 脚本（`scripts/`）

| 命令 | 作用 | 产物 / 说明 |
|---|---|---|
| `python3 scripts/fetch-opencode.py` | 按 `opencode.version` 下载官方 linux-arm64-musl 二进制 | `app/src/oc/jniLibs/arm64-v8a/libopencode2_bin.so` |
| `python3 scripts/fetch-opencode.py --latest` | 取上游最新稳定版并改写 `opencode.version` | 不建议本地为升级版本号而跑；只改版本文件即可 |
| `python3 scripts/fetch-runtime.py` | 从 release 下载 oc 内置 musl rootfs（校验 `runtime-pack.sha256`） | `app/src/oc/assets/runtime/rootfs.tar.zst` |
| `python3 scripts/fetch-android-pack.py` | 从 release 下载 apk 内置 Android 工具链包（校验 `android-pack.sha256`） | `app/src/apk/assets/android/pack.tar.zst` |
| `sudo python3 scripts/build-runtime-pack.py --stage all --install --validate` | 本地 ARM64 chroot 构建 runtime rootfs | `.cache/packs/runtime/2-0/rootfs.tar.zst` + `runtime-pack.version/sha256` |
| `sudo python3 scripts/build-android-pack.py --stage all --install --validate` | 本地 ARM64 chroot 构建 Android 工具链，并打成复用 OC rootfs 的覆盖层包（packs-2） | `.cache/packs/android/4-0/pack.tar.zst`（含 `.androc-android-overlay-v1`）+ `android-pack.version/sha256` |
| `scripts/build-all-packs.sh` | 两个基础包一起构建 + 安装 + 验证 | 需要 root（chroot）；完整 packs-2 资产走 `packs.yml` |
| `bash scripts/build-oc-tools.sh` | 生成 OC 核心工具层与可选扩展工具层（zstd -19） | `app/src/oc/assets/runtime/oc-tools.tar.zst`、`oc-extra.tar.zst` |
| `scripts/build-gradle-seed.sh` / `scripts/build-sdk-meta.sh` | 生成 Gradle 离线缓存（zstd -19）/ SDK 元数据补丁 | `app/src/apk/assets/android/gradle-deps.tar.zst`、`sdk-meta.tar.zst` |
| `bash scripts/collect-packs2.sh [OUT] [TAG]` | 收集 packs-2 资产、生成 `packs.json` 并更新 `PackCatalog.kt` | 默认 `build/packs-out`，`TAG=packs-2` |
| `python3 scripts/gen-pack-catalog.py OUT [--tag packs-2] [--write-catalog]` | 根据资产目录生成 `packs.json` 和 `PackCatalog.kt` | 资产文件名/大小/SHA-256 写入清单 |
| `scripts/publish-packs.sh [OUT]` | 把本地 `build/packs-out` 发布到 fork 的 `packs-2` Release | GitHub release assets |
| `python3 scripts/check-opencode-latest.py --strict` | 检查 `opencode.version` 是否最新 | 退出码 1 表示落后 |
| `python3 scripts/check-16kb.py <apk…>` / `scripts/check-elf-align.py` | 检查 64 位 ELF 16 KB 页对齐 | 退出码 1 表示不合格 |
| `scripts/build-ui.sh` | 只构建本地调试发行包 `localRelease`（release 压缩 + debug 身份） | `app/build/outputs/apk/localRelease/app-localRelease.apk` |
| `scripts/deploy-debug.sh [serial] [--launch]` | 构建并安装 localRelease APK | 默认第一台在线 adb 设备 |
| `scripts/phone-lab.sh doctor\|inventory\|shell\|logs\|push\|pull\|install` | 真机调试台，走 debug `127.0.0.1:42010`，自动 adb forward + 超时 | 开发排查 |
| `scripts/oc-debug.sh [serial] state\|git <dir> <args...>\|shell <cmd...>` | 本机调试 API 便捷脚本 | 需要 debug 构建 |
| `scripts/gen-app-icons.py` | 从 `docs/icons/*.svg` 生成 PNG（需 `RESVG`） | 启动图标 |
| `scripts/vm-test.sh` / `scripts/vm-ui-test.sh` | x86_64 模拟器测试（见 §6） | 默认 AVD `pv34` |

`fetch` 脚本幂等；`ANDROID_PACK_URL` / `RUNTIME_ROOTFS_URL` 可覆盖 release URL（镜像/调试）。
其他脚本：`make-webview-shims.js` / `test-webview-shims.js`（WebView 兼容垫片）、`scripts/fixtures/`（测试夹具）；
包构建输入与版本钉在 `packs/android/manifest.json`、`packs/runtime/manifest.json`。

## 3. 构建与安装

本地开发可用 `localRelease`：沿用 release 的 R8 压缩/资源裁剪（体积和 release
相当，约 14 MB），但保留 debug 身份（debug 签名、`.debug` 后缀、图标内部代码文字红色、应用名 `Androc debug`），
app id 为 `com.a2heng.androc.debug`，与正式 release 共存：

```sh
./scripts/build-ui.sh
# 或构建并安装到手机
./scripts/deploy-debug.sh

# 等价于
./gradlew :app:assembleLocalRelease
```

| 任务 | APK |
|---|---|
| `assembleLocalRelease` | `app/build/outputs/apk/localRelease/app-localRelease.apk` |
| `assembleDebug` | `app/build/outputs/apk/debug/app-debug.apk`（需要 DebugApi/未压缩调试时） |

正式发布包：

```sh
./gradlew :app:assembleRelease -PandrocRequireSigning=1
```

| 任务 | APK |
|---|---|
| `assembleRelease` | `app/build/outputs/apk/release/app-release.apk`（约 14 MB，applicationId `com.a2heng.androc`） |

0.9.7 起只有一个统一 APK，不再需要运行 `fetch-*.py` 或构建多个 flavor；大体积的 OC 运行时和
Android 编译环境由应用内按需下载（`PackCatalog` 指向 fork Release `packs-2`），构建 APK 不依赖这些大包。
发布产物统一命名 `androc-<ver>.apk` + `.sha256`。

真机安装与日志：

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.a2heng.androc.debug/com.a2heng.androc.MobileFrontendActivity

adb logcat -s OpenCodeLocal OpenCodeMusl OpenCodeAndroidAssets OpenCodeRuntimeAssets AndrocPacks ThinRuntime NativeRuntime
```

无线 ADB 每次开关端口会变；仓库外全局有 `~/.config/opencode/scripts/wireless-adb.sh` 自动发现。
连线/本机调试前先确认设备在线：`adb devices -l`。

## 4. 端侧扩展包 packs-2（arm64 手动 workflow）

GitHub Actions → `Tool Packs (arm64, manual)` → Run workflow。`tag` 默认 `packs-2`；
留空会生成 `packs-2-<日期>-<run>`。workflow 从源码构建并收集以下资产：

- `opencode-<opencode.version>-arm64-musl.zst`（单文件 zst 流，zstd -19）
- `runtime-rootfs-<runtime-pack.version>.tar.zst`（OC runtime base）
- `oc-tools-2.tar.zst`（核心命令行工具层，zstd -19）
- `oc-extra-1.tar.zst`（可选扩展工具：shellcheck/yq/git-lfs/htop/tmux/lsof/perl）
- `android-pack-<android-pack.version>.tar.zst`（仅 JDK/SDK/Gradle 覆盖层，marker `.androc-android-overlay-v1`，复用 OC rootfs）
- `gradle-deps-1.tar.zst`（首次离线构建缓存，zstd -19）
- `sdk-meta-1.tar.zst`（platform package.xml 补丁）
- `packs.json`（模块清单与 SHA-256）

构建流程：`build-runtime-pack.py` → `build-android-pack.py`（staging 全量 rootfs 做校验，
打包时只输出覆盖层，去掉 JDK jmods/demo/CDS、x86_64 的 build-tools `lib64`/`lld-bin`/`renderscript`、
SDK 壁纸/模板/stubs-src、重复的 platform-tools 和 OC rootfs 已有文件）→ `build-oc-tools.sh`
（拆分 core/extra，core 去掉 LTO 编译器、`ctest`/`cpack` 和文档）→ `build-sdk-meta.sh` →
`build-gradle-seed.sh` → `fetch-opencode.py` → `collect-packs2.sh`（生成 `packs.json` 与
`PackCatalog.kt`，并汇总 `SHA256SUMS.txt`）。

按需下载的扩展包镜像放在 fork 的 `packs-2` Release；`PackCatalog.kt` 与 `packs.json`
记录文件名/大小/SHA-256。workflow 在 runner 工作区会重新生成 `PackCatalog.kt`，
如果资产哈希有变化，需要把新生成的 `PackCatalog.kt` 提交回仓库，再发 App Release。

验证直接看 workflow 的 `Log asset metadata`（包大小、条目数、工具清单、overlay marker、
jmods/重复 platform-tools 为 0）或资产大小，不要下载大包再验。
命令行触发：`gh workflow run packs.yml -f tag=packs-2 -f publish=true`。
工具/环境变化用它重新出包，不因此重发基础包。

## 5. 调试接口（仅开发）

### 5.1 本机调试 API `127.0.0.1:42010`（仅 debug）

仅 **debug 构建** 才有：App 进程内只监听 `127.0.0.1:42010`，不需要看截图；release 不启动，
R8 会移除。不要用它替代真机行为验收；它只给 agent 查状态和跑命令。

```sh
adb forward tcp:42010 tcp:42010
curl http://127.0.0.1:42010/health
curl http://127.0.0.1:42010/state
curl -G http://127.0.0.1:42010/git \
  --data-urlencode dir=/data/data/com.a2heng.androc/files/home/workspace \
  --data-urlencode 'args=log --oneline -5'
curl -G http://127.0.0.1:42010/shell --data-urlencode 'cmd=git status --short'
```

| 方法 | 路径 | 作用 |
|---|---|---|
| GET | `/health` | 存活检查 |
| GET | `/state` | 连接地址、当前会话、Git 页状态/诊断、后台 shell、最近 40 条消息和 parts（不含密码） |
| GET | `/git?dir=&args=` | 在 proot 里执行 `git -c safe.directory='*' <args>`，返回 stdout+stderr 和 `__RC__` |
| GET | `/shell?cmd=&timeout=` | 在 proot 里执行任意命令（超时 1s..15min，默认 30s） |

**release 必须没有它**：发版前确认 `app/build/outputs/mapping/ocRelease/usage.txt` 中
`com.a2heng.androc.DebugApi` 在「removed」列表，且 `curl 127.0.0.1:42010/health` 连不上。
开发结束后按 `AGENTS.md` 第 13 条删除 `DebugApi.kt`、`DebugState.kt`、`MobileFrontendActivity`
的 `DebugApi.start`、`AppModel` 的 `DebugState.attach`、`scripts/oc-debug.sh` 以及本节。

### 5.2 自动化 API `127.0.0.1:42100`

仅回环，请求头 `X-Androc-Token: androc-local-dev`；只暴露语义动作（连接/启动/更新），不暴露像素坐标；
聊天、文件、终端数据面仍走 opencode HTTP/SSE/PTY。

```sh
adb forward tcp:42100 tcp:42100
H='X-Androc-Token: androc-local-dev'
B=http://127.0.0.1:42100
curl -s -H "$H" "$B/ping"
curl -s -H "$H" "$B/state"
curl -s -H "$H" "$B/local"
```

| 方法 | 路径 | 作用 |
|---|---|---|
| GET | `/ping` | 存活 |
| GET | `/state` | UI 状态、连接、本机组件、已保存连接、更新进度、本机启动进度 `localStart`（stage/progress/logs） |
| POST | `/connect?url=&password=` | 连接并保存一个服务器 |
| POST | `/start-local` | 启动本机组件并自动连接 |
| GET | `/local` | 已装版本、是否运行、URL（NativeRuntime） |
| GET | `/logs` | `native-runtime.log` 尾部 |
| GET/POST | `/proxy?path=/api/...` | 带认证转发到本机 opencode（默认 `/api/info`） |
| GET | `/musl?cmd=` | 在 proot rootfs 里跑一次性命令，返回输出 |
| GET | `/plugins` | 兼容接口：返回按需组件状态（oc / android） |
| POST | `/plugin/install\|uninstall?id=` | 兼容接口：提示组件改为应用内按需下载 |
| GET | `/components` | 组件状态（oc / oc-extra / android；installed / phase / `speedBytes` / `phaseProgress` / 错误） |
| POST | `/components/install?module=oc\|oc-extra\|android` | 下载并安装组件（debug 调试用） |
| POST | `/components/cancel` | 取消当前组件任务 |
| POST | `/components/uninstall?module=oc\|oc-extra\|android` | 卸载组件（保留 `$HOME` 数据） |
| GET | `/update/check` | 检查自更新，返回发行版与 APK URL |
| POST | `/update/download` | 下载并交给系统安装器 |

设计边界：token 固定、只绑定 loopback；`AutomationBridge` 在 Compose 进程内转发语义动作。

## 6. 真机验收与本地虚拟机

同步与构建回归：

- `./gradlew :ui:testDebugUnitTest :app:assembleDebug`。重点看 `MessageWindowTest` 和 `PathLookupTest`。在真机复测同一文本块下 198 个不同的同目录路径，清除该批查询缓存后每次只应列一次父目录。逐一对照文件名、目录类型和不存在项。
- `ChatTransportTest` 在 JVM 回环服务上发送 512 段中文增量后断流，通过实际 HTTP 客户端补读两页，核对用户消息、39 条工具记录和最终正文。
- `ChatSyncTest` 覆盖突发增量、运行状态对账、异常消息页、正文前缀和消息复用。`ChatHistoryTest` 将分段布局逐行与完整重排比较，覆盖四个显示档位、长工具序列、历史错误行与流式步骤切换。
- 手工交错测试发送、撤回、回退、切换会话与回前台。旧请求不得改变新会话的输入、队列或发送状态。断流恢复时同步核对首字、尾字、工具结果、错误卡和结束确认耗时。
- 保留 40 条已加载消息和更早记录的游标，断开事件流后新增 40、41、44 条原始记录，再恢复并上翻。按服务端顺序和 ID 核对完整历史、同 ID 文本增长、隐藏记录及错误卡。结束确认和 800ms 补拉都应保留。
- 长会话真机回归固定消息、滚动距离和输出节奏，分别记录滚动帧耗时、事件解析到首次及后续绘制的耗时。断流前分别停在底部、上翻至历史行，补页后核对末条回复自动绘制或历史行键及像素偏移不变。数据补齐与首次绘制分开计时。
- 在已装 Android 组件的沙箱临时工程里，用 `build.sh . debug --version` 和 `build.sh . debug --androc-invalid-option` 验证成功与失败退出码，并检查两次日志。自检还要覆盖命令打印有效版本后非零退出、输出无有效版本两种失败。

### 真机 60 秒验收（统一 APK debug/release）

| # | 操作 | 期望 |
|---|---|---|
| 1 | 安装并打开 App | 直接进 UI（连接页）；本机运行时未安装时引导下载 OC 组件（约 197 MB，需可访问 GitHub） |
| 2 | 下载并安装 OC 组件 | 通知栏显示进度，可取消/续传；完成后“本机”可启动 |
| 3 | “本机” → “启动并登录” | 前台通知出现，随后提示 OpenCode 已在本机运行 |
| 4 | 新建会话，发一句话 | 流式回复；选择模型遵循 [`client.md`](client.md) |
| 5 | 打开终端 | `git --version`、`python3 --version`、`node --version` 均有输出 |
| 6 | 设置 → 本机组件 → 安装 Android 编译环境 | 下载约 324 MB（覆盖层，复用 OC rootfs），安装后可编译 Android 项目：`./gradlew assembleDebug` 输出 `BUILD SUCCESSFUL`；可选 OC 扩展工具约 18 MB |
| 7 | 打开文件/预览/音频 | 文件列表、图片/音频预览正常；音频/视频不自动播放 |

辅助检查：

```sh
adb forward tcp:42100 tcp:42100
curl -s -H 'X-Androc-Token: androc-local-dev' http://127.0.0.1:42100/state
```

`/state` 的本机字段应显示 installed/running 与 serverUrl 指向本机端口。

### 本地虚拟机测试（x86_64 模拟器）

```sh
scripts/vm-test.sh                    # ui 版：构建、安装、启动
scripts/vm-test.sh ui --shot /tmp/opencode/shot.png
scripts/vm-test.sh oc                 # 内置运行时在 x86_64 上跑不起来，见下
```

- 默认 AVD `pv34`（x86_64 / Android 14），可用 `AVD=` / `SERIAL=` 覆盖。
- 构建自动带 `-PandrocAbis=arm64-v8a,x86_64`，否则 arm64-only 的 APK 装不进 x86_64 模拟器。
- **限制**：`oc` 版内置运行时是 arm64 二进制（proot + opencode），x86_64 模拟器执行不了，
  点「启动并连接」只会提示 `Failed to connect to /127.0.0.1:4098`；arm64 AVD 也不能在 x86_64 宿主启动。
- 查看完整界面请用 `ui` 版，在宿主机跑 `opencode serve --hostname 0.0.0.0 --port 4096`，
  App 填 `10.0.2.2:4096`（模拟器访问宿主机的固定地址）。

## 7. 发布流程与版本

> **发版时机：** 不要每有小改动就生成一版 Release。日常修复/功能只改本地并走 debug 验证，
> 不升版本号、不改 `RELEASE_NOTES.md`、不打 tag；等用户明确说「生成 release」后再执行下面的流程。

1. 确认扩展包镜像可用（`packs-2` Release 资产与 `PackCatalog.kt` 的 URL/大小/SHA-256 一致）。
2. 本地默认版本号步进 **0.0.1**：改 `app/build.gradle` 的默认 `androcVersionCode` +1、
   `androcVersionName` 更新小版本（当前 `0.9.8` / `29`）。
3. 用中文重写 `RELEASE_NOTES.md`（只保留当前版本，CI 把它当 Release 正文），并同步文档里的版本号。
4. 构建并真机验证统一 release（`./gradlew :app:assembleRelease -PandrocRequireSigning=1`）。
5. 打 tag 并推送：`git tag -a vX.Y.Z -m "Androc X.Y.Z"`（或轻量 tag）→ `git push origin vX.Y.Z`，
   触发 `.github/workflows/release.yml` 构建签名 APK（版本号由 tag 推导，并跑 16 KB 静态检查与
   apksigner 校验）并创建 GitHub Release。`workflow_dispatch` 只构建签名 APK，不创建 Release。
   **只推送到 `origin`（`xiehuihui/androc`），不向上游 `a2heng/androc` 提 PR、推分支或 tag；
   fork 的 Actions secrets 已配置 `ANDROC_KEYSTORE_BASE64` / `ANDROC_KEY_ALIAS` /
   `ANDROC_KEYSTORE_PASS` / `ANDROC_KEY_PASS`，签名密钥备份在本机 `C:\Users\xie\androc-signing\`。**

`opencode.version` 由 `.github/workflows/bump-opencode.yml` 每天检查上游稳定版，只改
`opencode.version` 并通过 PR 提交；需要仓库开启 **Settings → Actions → General → Workflow
permissions → Allow GitHub Actions to create and approve pull requests**。升级版本号只改该文件，
不要本地下二进制或更新子模块，CI 构建/发版会按版本文件自动下载 arm64 运行时。

CI 上传的 debug artifacts 只保留 1 天并在新构建前清理旧 artifact。

### 已知缺口

| 缺口 | 现状 | 下一步 |
|---|---|---|
| **16 KB 页设备** | 真机只在 4 KB 页（PKB110）验证；`jniLibs` 与 android rootfs 的 ELF 只做静态检查 | 用 16 KB 页 Android 15/16 真机跑完整启动、终端、`assembleDebug`；保留 `ANDROC_16KB_STRICT=1` 的 CI 检查 |
| **android 包体积/首次解压** | 按需下载约 324 MB、解压约 580 MB；Android 覆盖层复用 OC rootfs，不再重复携带 node/python/git | 已精简并拆分 `oc-extra`；安装耗时取决于存储与网络 |
| **opencode 2.6.7 fff 文件索引死锁** | 旧内核真机（Kirin 960 / 内核 4.9 实测）上，首个 `/api/location` 触发 fff（Rust `@ff-labs/fff-bin-android-arm64`）加载后整个服务无响应，App 卡在「正在启动本机 OpenCode」；`buildEnv` 固定 `OPENCODE_DISABLE_FFF=1` 规避（代价：文件搜索不走 fff 索引） | 跟踪上游修复后去掉该开关；复现看 `TMPDIR` 里是否解出 `.bun-*-917c5c40818aad5c.so` |

## 8. 报错对照

| 现象 | 原因 | 处理 |
|---|---|---|
| `faltan binarios del runtime proot` | `nativeLibraryDir` 缺 proot/loader/musl 库 | 重装 APK；确认 ABI 是 `arm64-v8a` |
| `Android 插件（musl rootfs）未安装` | 没有可用 rootfs | oc/apk 确认内置 runtime 已解压；ui 无本机运行时 |
| `OpenCode 组件未安装` | 当前是 ui | ui 只做远程客户端，本机能力用 oc/apk |
| `java: cannot execute` / JVM 崩溃 | 没加载 fixexec shim | 先 `. /opt/androc/env.sh` |
| 本机连接一直转圈/失败 | 内置包未解压完、端口被占、健康检查超时 | 查看 `adb logcat -s OpenCodeLocal OpenCodeRuntimeAssets OpenCodeAndroidAssets`；重进或检查 `files/logs/` |
| 「正在启动本机 OpenCode」一直不结束 | 旧内核上 opencode 2.6.7 的 fff 文件索引库初始化死锁（见已知缺口） | `buildEnv` 固定 `OPENCODE_DISABLE_FFF=1`；`OPENCODE_CONFIG_DIR` 下的 `opencode.json` 每次启动会重写，别往那里加开关 |
| 锁屏/后台拉起时进程闪退（`ForegroundServiceStartNotAllowedException`） | Android 12+ 后台调用 `startForegroundService` 会被系统拒绝；锁屏时被拉起、或连接中切后台都会触发 | `LocalServerService.start` 已捕获并记 `pendingStart`，`resumePending` 在 Activity `onResume` / 健康检查循环里补启动 |
