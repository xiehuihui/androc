## 0.9.7 - 2026-12-25

- 三个安装包合并成一个轻量 APK（约 14 MB，只有 UI）：不再发布 `ui`/`oc`/`apk` 三个 flavor，安装包体积从最大约 1 GB 降到 14 MB。
- 按需下载扩展：首次使用本机模式时引导下载 OpenCode 运行时（约 288 MB，含 opencode 内核 + musl rootfs + oc-tools）；在「设置 → 本机组件」可再安装 Android 编译环境（约 515 MB，含 JDK/SDK/Gradle/build-tools/android skills 与离线缓存）。
- 组件下载体验：前台服务 + 通知栏进度，支持断点续传、取消、卸载，安装前校验 SHA-256 与剩余存储，安装失败可重试；卸载组件不删 `$HOME` 个人数据。
- 下载源指向 fork `xiehuihui/androc` 的 `packs-1` 扩展包镜像；应用自更新也统一为 `androc-<version>.apk`（兼容旧命名）并改从 fork 检查更新。
- 修复 Android 编译环境解压遇到 tar 根条目 `./` 时报 `unsafe tar entry` 的问题；取消下载立即断开连接。
- 版本号 0.9.7（versionCode 28）。