## 0.9.8 - 2026-12-25

- 扩展包升级为精简的 `packs-2`（fork `xiehuihui/androc`）：OC 运行时 + Android 编译环境总下载量从约 842 MB 降到约 566 MB，安装后占用从约 1.94 GB 降到约 1.27 GB。
- OC 命令行工具拆分：`oc-tools-2` 只保留 gcc/make/cmake/ninja/ripgrep 等核心工具；shellcheck、yq、git-lfs、htop、tmux、lsof、perl 独立为可选的「OC 扩展工具」（约 19 MB），在「设置 → 本机组件」按需安装或卸载。
- Android 编译环境改为覆盖层（`android-pack-4-0`，约 227 MB）：只包含 JDK 21、Android SDK、Gradle 和必要系统库，复用 OC 的 Alpine rootfs，不再重复携带 node/python/git 等基础系统；运行时通过 proot bind 挂载；安装后自检 Java、AAPT2、Gradle 并输出启动日志与进度。
- 安装 OC 或 Android 组件后自动删除临时压缩归档，减少手机空间占用；`oc-extra` 卸载不会影响核心工具和 `$HOME` 数据。
- 组件下载显示实时进度与下载速度；启动本机 OpenCode 时显示实时日志和阶段进度，直到 OC 与 Android 编译环境就绪。
- 设置中的 API Key 输入框右侧新增扫描图标，点击后可扫描二维码并把识别到的 Key 自动填入输入框。
- 打包流程（`packs.yml`、`build-android-pack.py`、`build-oc-tools.sh`、`build-gradle-seed.sh`）同步切换为 packs-2：覆盖层打包、工具分层、`zstd -19` 压缩，并自动生成 `packs.json` 与 `PackCatalog.kt`。
- 版本号 0.9.8（versionCode 29）。
