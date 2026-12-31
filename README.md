# Androc

Androc 是 Android 上的 OpenCode 客户端与本机运行时。它把
[OpenCode](https://github.com/anomalyco/opencode) 跑在手机里的 proot + Alpine musl
沙箱中，不依赖 Termux。

## 单一 APK + 按需组件

0.9.7 起只发布一个轻量统一 APK（约 14 MB，`com.a2heng.androc`）：

| 组件 | 获取方式 | 内容 |
|---|---|---|
| 基础 | 随 APK 安装 | UI：远程连接、聊天、文件、终端等客户端界面 |
| **OpenCode 运行时** | 应用内下载（约 197 MB） | opencode 内核 + musl rootfs + 核心命令行工具层，本机运行 OpenCode |
| **OC 扩展工具（可选）** | 应用内下载（约 18 MB，需先装运行时） | shellcheck、yq、git-lfs、htop、tmux、lsof、perl |
| **Android 编译环境** | 应用内下载（约 324 MB，需先装运行时） | JDK 21、SDK 37、Gradle 9.9.1、build-tools 覆盖层（复用 OC rootfs）、离线缓存 |

安装后可在登录页引导或「设置 → 本机组件」里按需下载、续传/取消、卸载组件。

## 构建

本地默认只构建 release 压缩的 UI 调试发行包（体积小，和正式 release 共存）：

```sh
./scripts/build-ui.sh
# 或构建并安装到真机
./scripts/deploy-debug.sh
```

构建调试包或正式发布包：

```sh
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease -PandrocRequireSigning=1
```

发布与真机步骤见 [`docs/development.md`](docs/development.md)。

## 运行时目录

```text
files/
├─ home/                    # $HOME（用户数据，组件卸载不删除）
├─ runtime-core/            # 按需安装的 OpenCode 运行时（rootfs + 内核 + oc-tools 归档）
├─ packs/android/builtin/   # 按需安装的 Android 编译环境（skills + rootfs）
└─ packs/cache/             # 组件下载缓存（支持断点续传）
```

完整路径、rootfs 优先级与组件包规范见 [`docs/runtime.md`](docs/runtime.md)。

## 文档

| 文档 | 内容 |
|---|---|
| [`docs/design.md`](docs/design.md) | 设计信条/架构/启动链路、UI/UX 视觉规范与行为不变量 |
| [`docs/runtime.md`](docs/runtime.md) | 单一 APK、按需组件、运行时/rootfs、路径挂载、工具链、存储边界 |
| [`docs/client.md`](docs/client.md) | 连接管理、SSE/保活、模型/Provider/Go 额度、OpenCode API 覆盖 |
| [`docs/development.md`](docs/development.md) | 构建脚本、调试/自动化 API、验收、发布、报错、已知缺口 |
| [`docs/integration.md`](docs/integration.md) | 外部接入、官方 App、API、Console、配对与安全 |

## 许可证

MIT，见 [LICENSE](LICENSE)。第三方声明见 [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)。