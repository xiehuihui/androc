# 内置技能

统一 APK 内置通用技能：`skill-installer`（从 git、zip 或本地目录安装/列出/删除技能）等。

Android 工具链相关的 `android-*` 技能不随 APK 打包，而由「设置 → 本机组件 → 安装 Android 编译环境」
下载的 android pack 解压，安装/启动时由 `AndroidAssets` 复制到：

```text
~/.config/opencode/skills/
~/.config/opencode-android/skills/
```

安装或更新组件后请新建会话（或重启服务端），让 OpenCode 重新发现它们。