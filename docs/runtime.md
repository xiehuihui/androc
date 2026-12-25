# 运行时、路径与内置包

Androc 只有一个运行时：**proot + Alpine musl rootfs**。所有目录都在 App 私有目录内，
`files/home` 就是 `$HOME`；proot 把 `$HOME` 按原绝对路径 bind 进 rootfs，宿主和沙箱里看到的是同一路径。
Android 工具链在同一个 rootfs 内通过 `/opt/androc/env.sh` 使用。

## 1. 单一 APK 与按需组件

0.9.7 起只发布**一个统一 APK**（`com.a2heng.androc`，debug `.debug`，beta `.beta`），
基础包只含 UI（约 14 MB），不再有 `ui`/`oc`/`apk` 三个 flavor。用户在应用内按需下载扩展：

| 组件 | 内容 | 下载 / 解压占用 | 用途 |
|---|---|---:|---|
| **oc**（OpenCode 运行时） | opencode 内核 + musl rootfs + oc-tools | 约 288 MB / 820 MB | 本机 OpenCode |
| **android**（Android 编译环境） | android pack（JDK 21、SDK 37、Gradle 9.9.1、build-tools、android skills）+ gradle-deps + sdk-meta | 约 515 MB / 1.0 GB | 手机内编译 Android 项目，依赖 `oc` |

组件由 `PackManager` 管理：`PackCatalog.kt` 固定镜像地址（fork Release `packs-1`）、大小和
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
| `<files>/runtime-core/oc-tools.tar.zst` | 已校验的 oc-tools 归档（供 Android rootfs 复用） |
| `<files>/packs/cache/<module>/` | 组件下载缓存（`.part` / 完整包），安装后清理 |
| `<files>/packs/android/builtin/` | 按需安装的 Android 编译环境：`skills/` + `rootfs/`；marker `.installed-v1` |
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
| 1 | `<files>/packs/android/builtin/rootfs` | 按需安装的 Android 编译环境 |
| 2 | `<files>/packs/android/<ver>/rootfs` | 兼容旧安装（`<ver>` 取字典序最大） |
| 3 | `<files>/runtime/<ver>/rootfs` | 兼容旧运行时目录 |
| 4 | `<files>/runtime-core/rootfs` | 按需安装的 OC runtime |
| 5 | `<files>/packs/runtime-core/<ver>/rootfs` | 兼容旧包 |

### proot 挂载与环境

| 沙箱路径 | 宿主路径 |
|---|---|
| `/` | rootfs |
| `$HOME` | `$HOME`（绝对路径保持一致） |
| `/opt/androc/lib` | `nativeLibraryDir` |
| `/dev` `/proc` `/sys` `/system` | 同名 |
| `/etc/hosts` | `$HOME/.oc-etc/hosts` |
| `/etc/resolv.conf` | `$HOME/.oc-etc/resolv.conf` |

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

## 3. 按需组件与包

扩展包不再随 APK 打包；用户在登录页引导或「设置 → 本机组件」中下载安装。

| 内容 | 来源（`packs-1` Release 资产） | 解压位置 | marker |
|---|---|---|---|
| opencode 内核 | `opencode-2.6.7-arm64-musl.zst` | `files/runtime-core/bin/opencode` | 文件存在即就绪 |
| OpenCode musl rootfs | `runtime-rootfs-2-0.tar.zst` | `files/runtime-core/rootfs` | `.installed-v2` |
| OC 工具层（rg/fd/jq/gcc/make/cmake/zip/rsync/openssl/git-lfs 等） | `oc-tools-1.tar.zst` | 当前 runtime rootfs；归档另存 `files/runtime-core/oc-tools.tar.zst` | `.androc-oc-tools-v1` |
| Android 工具链包（JDK/SDK/Gradle/build-tools + skills） | `android-pack-3-0.tar.zst` | `files/packs/android/builtin/` | `.installed-v1` |
| APK 离线 Gradle 缓存（AGP 9.5.1 等） | `gradle-deps-1.tar.zst` | `$HOME/.gradle` | `.androc-seed-v1` |
| SDK 补丁层 | `sdk-meta-1.tar.zst` | Android pack 的 `platforms/android-37.0/package.xml` | 按文件是否存在补 |

- 所有包先校验 SHA-256 再解压；失败保留可重试状态并清半成品，已安装模块不受影响。
- `oc` 与 `android` 的安装由 `PackManager` 串行化（单线程执行器 + 服务），防止并发解压。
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
| Android 工具链（apk） | `AndroidAssets.rootfs(ctx) != null`，含 skills | `builtin`（`PACK_VERSION`） | 设置页只显示服务端扩展/技能列表；工具链通过文件/终端使用 |

代码位置：

| 责任 | 文件 |
|---|---|
| rootfs 定位与 proot 命令 | `app/src/main/java/com/a2heng/androc/MuslRootfs.kt` |
| runtime 解压 / oc-tools | `app/src/main/java/com/a2heng/androc/RuntimeAssets.kt` |
| Android pack / sdk-meta / skills | `app/src/main/java/com/a2heng/androc/AndroidAssets.kt` |
| 本机启动、bind、终端、密码 | `app/src/main/java/com/a2heng/androc/LocalRuntime.kt`、`LocalServerService.kt` |
| Gradle 离线缓存 | `app/src/main/java/com/a2heng/androc/GradleSeed.kt` |
| 原生 musl 启动器（兼容路径） | `app/src/main/java/com/a2heng/androc/NativeRuntime.kt` |
