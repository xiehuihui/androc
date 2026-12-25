---
name: top
description: 在 Android 本地运行时查看负载、内存和当前 uid 的进程；系统屏蔽 /proc/stat，别用 busybox top。
---

# top（Android 友好版）

- 路径：`/opt/androc/bin/top`（PATH 最前面，会覆盖不可用的 busybox top）
- 用法：`top` 或 `top -n 20`
- 数据源：`os.getloadavg()`、`/proc/meminfo`、`/proc/<pid>/stat`、`/proc/<pid>/comm`
- 限制：Android 15+ 禁止读 `/proc/stat`、`/proc/loadavg`、`/proc/net/dev`，且 hidepid
  只让 App 看到同一 uid 的进程；所以不显示系统总 CPU%、看不到别的 App 的进程。

```sh
top
top -n 30
```

如果只要负载/内存：

```sh
top -n 1
```
