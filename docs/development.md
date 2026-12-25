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
| `-PandrocVersionName` | `app/build.gradle` 中的默认值（当前 `0.9.7-androc`） | 版本名；发版由 tag 推导 |
| `-PandrocVersionCode` | `app/build.gradle` 中的默认值（当前 `28`） | 版本号；本地默认步进 0.0.1 |
| `-PandrocRequireSigning=1` | 关闭 | 没有签名材料时失败 |

## 2. 脚本（`scripts/`）

| 命令 | 作用 | 产物 / 说明 |
|---|---|---|
| `python3 scripts/fetch-opencode.py` | 按 `opencode.version` 下载官方 linux-arm64-musl 二进制 | `app/src/oc/jniLibs/arm64-v8a/libopencode2_bin.so` |
| `python3 scripts/fetch-opencode.py --latest` | 取上游最新稳定版并改写 `opencode.version` | 不建议本地为升级版本号而跑；只改版本文件即可 |
| `python3 scripts/fetch-runtime.py` | 从 release 下载 oc 内置 musl rootfs（校验 `runtime-pack.sha256`） | `app/src/oc/assets/runtime/rootfs.tar.zst` |
| `python3 scripts/fetch-android-pack.py` | 从 release 下载 apk 内置 Android 工具链包（校验 `android-pack.sha256`） | `app/src/apk/assets/android/pack.tar.zst` |
| `sudo python3 scripts/build-runtime-pack.py --stage all --install --validate` | 本地 ARM64 chroot 构建 runtime rootfs | 同上产物 + `runtime-pack.version/sha256` |
| `sudo python3 scripts/build-android-pack.py --stage all --install --validate` | 本地 ARM64 chroot 构建 Android 工具链包 | 同上产物 + `android-pack.version/sha256` |
| `scripts/build-all-packs.sh` | 两个包一起构建 + 安装 + 验证 | 需要 root（chroot） |
| `scripts/publish-packs.sh` | 把本地包发布到 androc release，供 CI 下载 | GitHub release assets |
| `python3 scripts/check-opencode-latest.py --strict` | 检查 `opencode.version` 是否最新 | 退出码 1 表示落后 |
| `python3 scripts/check-16kb.py <apk…>` / `scripts/check-elf-align.py` | 检查 64 位 ELF 16 KB 页对齐 | 退出码 1 表示不合格 |
| `scripts/deploy-debug.sh [serial] [--launch]` | 构建并安装 UI debug APK | 默认第一台在线 adb 设备 |
| `scripts/phone-lab.sh doctor\|inventory\|shell\|logs\|push\|pull\|install` | 真机调试台，走 debug `127.0.0.1:42010`，自动 adb forward + 超时 | 开发排查 |
| `scripts/oc-debug.sh [serial] state\|git <dir> <args...>\|shell <cmd...>` | 本机调试 API 便捷脚本 | 需要 debug 构建 |
| `scripts/gen-app-icons.py` | 从 `docs/icons/*.svg` 生成 PNG（需 `RESVG`） | 启动图标 |
| `scripts/vm-test.sh` / `scripts/vm-ui-test.sh` | x86_64 模拟器测试（见 §6） | 默认 AVD `pv34` |

`fetch` 脚本幂等；`ANDROID_PACK_URL` / `RUNTIME_ROOTFS_URL` 可覆盖 release URL（镜像/调试）。
其他脚本：`make-webview-shims.js` / `test-webview-shims.js`（WebView 兼容垫片）、`scripts/fixtures/`（测试夹具）；
包构建输入与版本钉在 `packs/android/manifest.json`、`packs/runtime/manifest.json`。

## 3. 构建与安装

```sh
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease -PandrocRequireSigning=1
```

| 任务 | APK |
|---|---|
| `assembleDebug` | `app/build/outputs/apk/debug/app-debug.apk`（约 38 MB，applicationId `com.a2heng.androc.debug`） |
| `assembleRelease` | `app/build/outputs/apk/release/app-release.apk`（约 14 MB，applicationId `com.a2heng.androc`） |

0.9.7 起只有一个统一 APK，不再需要运行 `fetch-*.py` 或构建三个 flavor；大体积的 OC 运行时和
Android 编译环境由应用内按需下载（`PackCatalog` 指向 fork Release `packs-1`），构建 APK 不依赖这些大包。
发布产物统一命名 `androc-<ver>.apk` + `.sha256`。

真机安装与日志：

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.a2heng.androc.debug/com.a2heng.androc.MobileFrontendActivity

adb logcat -s OpenCodeLocal OpenCodeMusl OpenCodeAndroidAssets OpenCodeRuntimeAssets AndrocPacks ThinRuntime NativeRuntime
```

无线 ADB 每次开关端口会变；仓库外全局有 `~/.config/opencode/scripts/wireless-adb.sh` 自动发现。
连线/本机调试前先确认设备在线：`adb devices -l`。

## 4. 全量端侧资产（arm64 手动 workflow）

GitHub Actions → `Tool Packs (arm64, manual)` → Run workflow。留空 tag 生成
`toolpacks-<日期>-<run>`；产物包含：

- `runtime-rootfs.tar.zst`（OC runtime base）
- `android-pack.tar.zst`（Android 编译环境 base）
- `oc-tools.tar.zst`（rg/fd/jq/gcc/cmake/rsync/openssl/git-lfs 等）
- `gradle-deps.tar.zst`（首次离线构建缓存）
- `sdk-meta.tar.zst`（platform package.xml 补丁）
- `opencode-arm64-musl` + `opencode.version`

按需下载的扩展包镜像放在 fork 的 `packs-1` Release（文件名/大小/SHA-256 固化在
`PackCatalog.kt` 与 `packs.json`）：
`opencode-2.6.7-arm64-musl.zst`、`runtime-rootfs-2-0.tar.zst`、`oc-tools-1.tar.zst`、
`android-pack-3-0.tar.zst`、`gradle-deps-1.tar.zst`、`sdk-meta-1.tar.zst`。
验证直接看 workflow 的 `Log asset metadata`（包大小、条目数、工具清单）或资产大小，
不要下载大包再验。命令行触发：`gh workflow run packs.yml -f tag= -f publish=true`。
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
| GET | `/state` | UI 状态、连接、本机组件、已保存连接、更新进度 |
| POST | `/connect?url=&password=` | 连接并保存一个服务器 |
| POST | `/start-local` | 启动本机组件并自动连接 |
| GET | `/local` | 已装版本、是否运行、URL（NativeRuntime） |
| GET | `/logs` | `native-runtime.log` 尾部 |
| GET/POST | `/proxy?path=/api/...` | 带认证转发到本机 opencode（默认 `/api/info`） |
| GET | `/musl?cmd=` | 在 proot rootfs 里跑一次性命令，返回输出 |
| GET | `/plugins` | 兼容接口：返回按需组件状态（oc / android） |
| POST | `/plugin/install\|uninstall?id=` | 兼容接口：提示组件改为应用内按需下载 |
| GET | `/components` | 组件状态（installed / phase / 进度 / 错误） |
| POST | `/components/install?module=oc\|android` | 下载并安装组件（debug 调试用） |
| POST | `/components/cancel` | 取消当前组件任务 |
| POST | `/components/uninstall?module=oc\|android` | 卸载组件（保留 `$HOME` 数据） |
| GET | `/update/check` | 检查自更新，返回发行版与 APK URL |
| POST | `/update/download` | 下载并交给系统安装器 |

设计边界：token 固定、只绑定 loopback；`AutomationBridge` 在 Compose 进程内转发语义动作。

## 6. 真机验收与本地虚拟机

### 真机 60 秒验收（统一 APK debug/release）

| # | 操作 | 期望 |
|---|---|---|
| 1 | 安装并打开 App | 直接进 UI（连接页）；本机运行时未安装时引导下载 OC 组件（约 288 MB，需可访问 GitHub） |
| 2 | 下载并安装 OC 组件 | 通知栏显示进度，可取消/续传；完成后“本机”可启动 |
| 3 | “本机” → “启动并登录” | 前台通知出现，随后提示 OpenCode 已在本机运行 |
| 4 | 新建会话，发一句话 | 流式回复；选择模型遵循 [`client.md`](client.md) |
| 5 | 打开终端 | `git --version`、`python3 --version`、`node --version` 均有输出 |
| 6 | 设置 → 本机组件 → 安装 Android 编译环境 | 下载约 515 MB，安装后可编译 Android 项目：`./gradlew assembleDebug` 输出 `BUILD SUCCESSFUL` |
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

1. 确认扩展包镜像可用（`packs-1` Release 资产与 `PackCatalog.kt` 的 URL/大小/SHA-256 一致）。
2. 本地默认版本号步进 **0.0.1**：改 `app/build.gradle` 的默认 `androcVersionCode` +1、
   `androcVersionName` 更新小版本（当前 `0.9.7` / `28`）。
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
| **android 包体积/首次解压** | 按需下载约 515 MB、解压约 1.0 GB；安装耗时取决于存储与网络 | 已改为按需安装并提示空间；后续可考虑更细粒度工具层 |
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
