# 运行时、路径与内置包

Androc 只有一个运行时：**proot + Alpine musl rootfs**。所有目录都在 App 私有目录内，
`files/home` 就是 `$HOME`；proot 把 `$HOME` 按原绝对路径 bind 进 rootfs，宿主和沙箱里看到的是同一路径。
Android 工具链在同一个 rootfs 内通过 `/opt/androc/env.sh` 使用。

## 1. 单一 APK 与按需组件

0.9.7 起只发布**一个统一 APK**（`com.a2heng.androc`，debug `.debug`，beta `.beta`），
基础包只含 UI（约 14 MB），不再有 `ui`/`oc`/`apk` 三个 flavor。用户在应用内按需下载扩展：

| 组件 | 内容 | 下载 / 解压占用 | 用途 |
|---|---|---:|---|
| **oc**（OpenCode 运行时） | opencode 内核 + musl rootfs + 精简 oc-tools | 约 197 MB / 660 MB | 本机 OpenCode |
| **oc-extra**（OC 扩展工具，可选） | shellcheck、yq、git-lfs、htop、tmux、lsof、perl | 约 18 MB / 95 MB | 按需补充命令行工具，依赖 `oc` |
| **android**（Android 编译环境） | Android 覆盖层（JDK 21、SDK 37、Gradle 9.9.1、build-tools）+ gradle-deps + sdk-meta | 约 324 MB / 580 MB | 手机内编译 Android 项目，复用 `oc` rootfs，依赖 `oc` |

组件由 `PackManager` 管理：`PackCatalog.kt` 固定镜像地址（fork Release `packs-2`）、大小和
SHA-256；`PackDownloadService`（dataSync 前台服务 + 进度/取消通知）负责下载、校验、解压；
已下载进度保存在 `packs/cache/<module>` 的 `.part`，支持 Range 续传与取消。新增组件或升级包时
同步 `PackCatalog` / `packs.json`，不要把大包重新打进 APK。

## 2. `files/`、`$HOME` 与挂载

`<files>` = `Context.getFilesDir()`；`LocalRuntime.homeDir()` 返回 `<files>/home` 的 canonical path。

| 路径 | 内容 / 作用 |
|---|---|
| `<files>/home` | `$HOME`，workspace、会话、配置、skills |
| `<files>/runtime-core/rootfs/` | 按需安装的 OC runtime，只解压一次；marker `.installed-v2` |
| `<files>/runtime-core/bin/opencode` | 按需安装的 opencode 内核（755） |
| `<files>/runtime-core/oc-tools.tar.zst` | OC 工具层归档；解压成功且 Android 覆盖层就绪后会删除归档本体以省空间 |
| `<files>/runtime-core/.androc-oc-extra-files.txt` | `oc-extra` 安装时记录的文件清单，供卸载时精确删除 |
| `<files>/packs/cache/<module>/` | 组件下载缓存（`.part` / 完整包），安装后清理 |
| `<files>/packs/android/builtin/rootfs/` | Android **覆盖层**（不含 Alpine base/node/python）：`opt/android-sdk`、`opt/gradle`、`usr/lib/jvm` 及 JDK 依赖库；marker `.androc-android-overlay-v1` |
| `<files>/packs/<id>/<ver>/` | 兼容旧安装的目录包 |
| `<files>/logs/androc.log` | 应用与运行时日志，512 KB 轮转；`native-runtime.log` 为原生运行时日志 |
| `<files>/lib/` | loader 库目录 |
| `cache/tmp`、`cache/tmp/proot` | `TMPDIR` / `PROOT_TMP_DIR` |

`$HOME` 布局：

| 路径 | 作用 |
|---|---|
| `$HOME/workspace` | 默认项目根 |
| `$HOME/.config/opencode` | `opencode.jsonc`、`tools/`、`skills/` |
| `$HOME/.config/opencode-android` | `OPENCODE_CONFIG_DIR`：`opencode.json` + `skills/` |
| `$HOME/.local/share` / `.cache` / `.local/state` / `.run` | XDG 目录 |
| `$HOME/.oc-etc/hosts`、`resolv.conf` | 每次启动重写并 bind 到 `/etc/hosts`、`/etc/resolv.conf` |
| `$HOME/.gitconfig` | 启动时追加 `[safe] directory = *` |

`nativeLibraryDir` 是唯一允许 `exec` 的目录，随安装/升级变化，只能运行时读取。

### rootfs 来源与优先级

`MuslRootfs.dir(ctx)` 按顺序取第一个存在的 rootfs：

| 顺序 | 路径 | 来源 |
|---:|---|---|
| 1 | `<files>/packs/android/builtin/rootfs` | **仅旧格式**整包 Android rootfs（`etc/alpine-release` 存在时兼容） |
| 2 | `<files>/runtime/<ver>/rootfs` | 兼容旧运行时目录 |
| 3 | `<files>/runtime-core/rootfs` | OC runtime；Android 覆盖层也挂在它上面 |
| 4 | `<files>/packs/runtime-core/<ver>/rootfs` | 兼容旧包 |

新格式 Android 包不再作为独立 rootfs，而是通过 proot bind 叠在 OC runtime rootfs 上，
避免把 node/python/git 等基础系统再存一份。

### proot 挂载与环境

| 沙箱路径 | 宿主路径 |
|---|---|
| `/` | rootfs |
| `$HOME` | `$HOME`（绝对路径保持一致） |
| `/opt/androc/lib` | `nativeLibraryDir` |
| `/dev` `/proc` `/sys` `/system` | 同名 |
| `/etc/hosts` | `$HOME/.oc-etc/hosts` |
| `/etc/resolv.conf` | `$HOME/.oc-etc/resolv.conf` |
| `/opt/android-sdk` | `packs/android/builtin/rootfs/opt/android-sdk`（已装 Android 覆盖层时） |
| `/opt/platform-tools` | `packs/android/builtin/rootfs/opt/android-sdk/platform-tools`（同一份，避免重复打包） |
| `/opt/gradle` | `packs/android/builtin/rootfs/opt/gradle` |
| `/usr/lib/jvm` | `packs/android/builtin/rootfs/usr/lib/jvm` |
| `/usr/local/lib/fixexec.so` 等 JDK 依赖库/证书 | 安装/启动时从覆盖层复制进 OC rootfs（约 9 MB） |

`PATH` 包含 `/opt/android-sdk/*`、`/opt/gradle/gradle-9.9.1/bin` 和常规系统路径；
`JAVA_HOME=/usr/lib/jvm/java-21-openjdk`，`ANDROID_HOME=/opt/android-sdk`；
`OPENCODE_SERVER_USERNAME=opencode`，密码随机生成存 prefs。
端口固定：release `4096`，debug/beta `4098`；开发用自动化 API `127.0.0.1:42100`，
debug 调试 API `127.0.0.1:42010`（均见 [`development.md`](development.md)）。

### 启动与自愈

`LocalServerService` → `LocalRuntime.start`（要求 `PackManager.ocReady`；未安装时由 UI 引导下载）：

1. 清理遗留 git/缓存/半成品 rootfs；
2. 建 `$HOME` 目录与配置；
3. 写 `opencode.jsonc`、`opencode-android/opencode.json`、skills、hosts/resolv；
4. 用 proot 启动 `opencode serve --hostname 127.0.0.1 --port <SERVER_PORT>`。

启动过程写入 `RuntimeStartProgress`（阶段、0–100 进度、最近 80 行日志，同时落 `AppLog`
和 logcat tag `AndrocStart`）：登录页启动弹窗与「本机」面板实时显示进度条和日志，直到
`/api/info` 健康检查通过、注入连接；已装 Android 编译环境时再由 `ToolchainCheck` 在 proot
沙箱里加载 `/opt/androc/env.sh`，分别运行 java / aapt2 / gradle 的版本命令。
三个命令都正常退出且版本输出可识别才报告「全部就绪」。自检失败会保留诊断，仍允许连接 OpenCode。
同一服务重复 `onStartCommand`（服务线程仍在或 `LocalRuntime.running()`）直接返回，不重置进度。

## 3. 按需组件与包

扩展包不再随 APK 打包；用户在登录页引导或「设置 → 本机组件」中下载安装。

| 内容 | 来源（`packs-2` Release 资产） | 解压位置 | marker |
|---|---|---|---|
| opencode 内核 | `opencode-2.6.7-arm64-musl.zst` | `files/runtime-core/bin/opencode` | 文件存在即就绪 |
| OpenCode musl rootfs | `runtime-rootfs-2-0.tar.zst` | `files/runtime-core/rootfs` | `.installed-v2` |
| OC 核心工具层（rg/fd/jq/gcc/make/cmake/zip/rsync/openssl/fzf/bat 等） | `oc-tools-2.tar.zst` | 当前 runtime rootfs；归档解压后删除 | `.androc-oc-tools-v1` |
| OC 可选扩展工具（shellcheck/yq/git-lfs/htop/tmux/lsof/perl） | `oc-extra-1.tar.zst` | 当前 runtime rootfs；归档解压后删除，文件清单存 `.androc-oc-extra-files.txt` | `.androc-oc-extra-v1` |
| Android 覆盖层（JDK/SDK/Gradle/build-tools，去除 jmods/demo/CDS、x86_64 build-tools 库、SDK 壁纸模板等） | `android-pack-4-0.tar.zst` | `files/packs/android/builtin/rootfs`（`opt/`、`usr/lib/jvm` 由 proot bind；其余小文件复制进 OC rootfs） | `.installed-v1` + `.androc-android-overlay-v1` |
| APK 离线 Gradle 缓存（AGP 9.5.1 等） | `gradle-deps-1.tar.zst` | `$HOME/.gradle` | `.androc-seed-v1` |
| SDK 补丁层 | `sdk-meta-1.tar.zst` | Android 覆盖层的 `platforms/android-37.0/package.xml` | 按文件是否存在补 |

- 所有包先校验 SHA-256 再解压；失败保留可重试状态并清半成品，已安装模块不受影响。
- 下载、校验、解压全程上报进度：下载按 500ms 采样 + EMA 计算实时速度（`speedBytes`），
  校验/解压按已读压缩字节上报子阶段百分比（`phaseProgress`）；通知栏与 UI 同步显示百分比、
  字节数、速度和阶段。
- `oc` 核心工具层自带的基础 `/opt/androc/env.sh` 只有基础 PATH；安装/启动时会通过
  `AndroidAssets.ensureEnv` 在 OC rootfs 上重写 Android 专用 `env.sh`
  （`ANDROID_HOME`/`JAVA_HOME`/`GRADLE_HOME`/PATH 前缀/`LD_PRELOAD`），卸载 Android 时
  `RuntimeAssets.restoreBaseEnv` 恢复为基础版。
- `oc`、`oc-extra`、`android` 的安装由 `PackManager` 串行化（单线程服务），防止并发解压。
- Android 覆盖层卸载只删除 `files/packs/android` 和 Gradle 种子，不破坏 OC rootfs；
  旧格式整包 Android rootfs 继续兼容，但新安装一律使用覆盖层。
- Android 包的 skills 解压后在安装/启动时复制到 `$HOME/.config/opencode/skills` 和
  `$HOME/.config/opencode-android/skills`；`oc-tools` 归档在 Android rootfs 中复用。
- UI 的组件状态通过 `LocalRuntimeHost.components` 暴露；设置页/登录引导可查看占用、下载进度、
  取消、卸载；卸载不删 `$HOME` 用户数据。
- App 本体更新走 GitHub Releases 的 `androc-<ver>.apk`。

### 按需组件包格式与新增组件

- **大包单文件**：每个扩展包打成一个 `tar.zst`（兼容 `tar.xz`），保留 Unix 权限/symlink/可执行位；
  APK 内只保留 UI 与小型配置/脚本/`*.so`。
- **小文件直接 assets**：config、oc-corejs.js、oc-early.js、agents/skills/tools、`*.so`（放 `jniLibs/`）随 APK。
- **顶层结构固定**：runtime 顶层 `rootfs/...`；android 顶层 `skills/` + `rootfs/...`；解压必须做
  canonical path 检查，拒绝绝对路径/`..`/设备文件，跳过根目录条目 `./`。
- **版本固定**：`opencode.version`、`runtime-pack.version` + `.sha256`、`android-pack.version` +
  `.sha256`、`packs/android/manifest.json`、`packs/runtime/manifest.json`；`PackCatalog.kt` 固定
  下载 URL、大小和 SHA-256。
- 本地构建用 `scripts/build-*-pack.py`（ARM64 Alpine chroot），CI/其他机器用 `fetch-*.py` 下载校验，
  镜像上传脚本在 `build/packs-mirror/`，发布到 fork Release `packs-*`。

新增按需组件至少补齐：版本固定文件、打包/上传步骤、`PackCatalog.kt` 条目、
`PackManager` 的模块定义与安装流程、`PackDownloadService` 展示、`noCompress`（如需）、文档与
RELEASE_NOTES。

### 工具链布局与已知限制

| 项 | 路径 |
|---|---|
| JDK 21 | `/usr/lib/jvm/java-21-openjdk` |
| SDK | `/opt/android-sdk`（platform 36 / 37.0、build-tools 36.0.0） |
| Gradle | `/opt/gradle/gradle-9.9.1` |
| 环境脚本 | `/opt/androc/env.sh` |
| JVM shim | `/usr/local/lib/fixexec.so`（`LD_PRELOAD`，JVM `mprotect` 重映射） |

`aapt2`、`aidl`、`adb`、`zipalign` 用静态 aarch64 构建直接执行。实测（真机 OPPO PKB110，
Android 17）：本机 opencode 启动、对话、Python、终端、手机内 `assembleDebug` 均正常。
OpenCode runtime 压缩约 128 MB、解压约 410 MB；Android 包压缩约 300 MB、解压约 607 MB。

已知限制：

- 4 KB 页设备已验证；16 KB 页设备需要重新确认内置 ELF 对齐（CI 保留 `check-16kb.py` 静检）。
- Android 包首次安装耗时取决于网络与存储写入速度。
- proot 的 `/etc/resolv.conf` 优先当前网络 DNS，再追加 `223.5.5.5` / `119.29.29.29` 兜底
  （`options timeout:1 attempts:1`），不写死 `1.1.1.1` / `8.8.8.8`。
- 每次启动幂等写入手机场景全局提示词到 `~/.config/opencode-android/AGENTS.md` 和
  `~/.config/opencode/AGENTS.md`（`<!-- androc-mobile:start/end -->` 标记块，保留用户内容）。
- proot 内 HTTP(S) 走 `LocalNetworkProxy`（`LocalRuntime.buildEnv` 注入 `HTTP(S)_PROXY`），
  域名由 App 进程用 Android netd 解析；`/etc/hosts` 只固定 `opencode.ai` 和 `models.opencode.ai`。

## 4. 存储边界

结论：**运行时、JDK/SDK/Gradle、内置包必须留在应用私有目录；外部目录只做“入口/出口”，不做运行时。**

| 方案 | 典型路径 | 权限 | 能直接 exec | 卸载保留 | 适合 |
|---|---|---|---|---|---|
| 内部私有 | `/data/data/<pkg>/files` | 无 | 仅 `nativeLibraryDir`；其余经 proot | 否 | `$HOME`、runtime、packs |
| 外部私有 | `/sdcard/Android/data/<pkg>/files` | 无 | 否 | 否 | 大文件缓存、日志中转 |
| SAF 目录树 | 用户选目录 | 用户授权 + persistable | 否 | 是 | 项目导入/导出 |
| MediaStore | `Downloads/`、`Documents/` | 按集合 | 否 | 是 | 导出 APK/图片/日志 |
| OBB | `/sdcard/Android/obb/<pkg>` | 无 | 否 | 否 | 大只读资源 |
| 全盘访问 | `/sdcard` | `MANAGE_EXTERNAL_STORAGE` | 否 | 是 | 不作为默认 |

- 共享存储通常 `noexec`，SELinux 也不允许从 `/sdcard` 执行 ELF；还缺完整 POSIX 权限、symlink 语义。
- 当前 manifest 未申请 `MANAGE_EXTERNAL_STORAGE`；workspace 默认在私有 `$HOME/workspace`。
- 任何外部文件先复制到私有目录，再交给 proot/构建；导出用 SAF/MediaStore。

## 5. 组件状态与管理入口

| 能力 | 就绪判定 | 版本 | 入口 |
|---|---|---|---|
| UI / proot | 随 APK | `versionName` | App 本体 |
| OpenCode（oc/apk） | `RuntimeAssets.rootfs(ctx) != null` 或可解压 | `BuildConfig.OPENCODE_VERSION` | 登录页“本机”启动并登录 |
| OC 扩展工具（oc-extra） | rootfs 存在 `.androc-oc-extra-v1` | 无 | 设置 → 本机组件，按需安装/卸载 |
| Android 工具链（android） | `AndroidAssets.installed(ctx) && GradleSeed.ready(ctx)`（新格式为覆盖层） | `builtin`（`PACK_VERSION`） | 设置 → 本机组件 |

代码位置：

| 责任 | 文件 |
|---|---|
| rootfs 定位与 proot 命令 | `app/src/main/java/com/a2heng/androc/MuslRootfs.kt` |
| runtime 解压 / oc-tools / oc-extra | `app/src/main/java/com/a2heng/androc/RuntimeAssets.kt` |
| Android 覆盖层 / sdk-meta / skills / overlay binds | `app/src/main/java/com/a2heng/androc/AndroidAssets.kt` |
| 本机启动、bind、终端、密码 | `app/src/main/java/com/a2heng/androc/LocalRuntime.kt`、`LocalServerService.kt` |
| Gradle 离线缓存 | `app/src/main/java/com/a2heng/androc/GradleSeed.kt` |
| 原生 musl 启动器（兼容路径） | `app/src/main/java/com/a2heng/androc/NativeRuntime.kt` |
