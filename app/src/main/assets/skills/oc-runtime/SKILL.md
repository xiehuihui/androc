---
name: OC Runtime
description: OC 版内置的 Alpine musl 运行环境：工具清单、固定路径、编译与真机调试方法。适用于在 OC 版里跑命令、编译 C/C++/Node/Python 项目或排查“命令找不到”。
---

# OC Runtime

OC 版把 Alpine 3.24（musl）+ proot 打进 APK，agent 的 shell 直接跑在里面。
`$HOME` 是 App 私有目录（不是 `/sdcard`），重启/升级 App 不会丢。

## 固定路径

| 用途 | 路径 |
|---|---|
| 统一环境 | `/opt/androc/env.sh`（`PATH`、`PAGER`、`umask`） |
| 系统工具 | `/usr/bin`、`/usr/sbin`、`/bin`、`/sbin` |
| runtime/proot 库 | `/opt/androc/lib` |
| 用户 home | `$HOME`（`/data/data/<包名>/files/home`） |
| 临时目录 | `$TMPDIR`（缓存目录，可丢） |

内核是手机内核（aarch64），不要在容器里执行 x86_64 二进制。

## 已内置的工具

基础：bash、coreutils、findutils、grep/sed/awk、git 2.54、curl、wget、openssh
（ssh/scp/sftp）、tar、unzip、xz、zstd、less、tree、file、whois、traceroute。

运行时：python3 3.14 + pip、node 24 + npm/npx、opencode 自带 bun。

扩展（随 APK 的 `runtime/oc-tools.tar.zst` 首次启动解压）：

- 搜索/处理：`rg`、`fd`、`jq`、`yq`、`fzf`、`bat`、`shellcheck`、`zip`、`rsync`
- 编译：`gcc` / `g++` 15.2、`make`、`cmake` 4.2、`ninja`、`pkgconf`
- 运维：`openssl`、`git-lfs`、`htop`、`tmux`、`lsof`

自检：

```sh
. /opt/androc/env.sh
for c in git python3 node npm rg fd jq make gcc g++ cmake ninja zip rsync; do
  printf '%-8s %s\n' "$c" "$(command -v "$c" || echo MISSING)"
done
```

## 编译示例

```sh
cat > hello.c <<'EOF'
#include <stdio.h>
int main(void) { puts("hello"); return 0; }
EOF
gcc -O2 hello.c -o hello && ./hello
```

C++ 用 `g++`；CMake 项目：

```sh
cmake -S . -B build -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build
```

Node 原生模块（node-gyp）需要的 `make` / `g++` / `python3` 都已就位。

## 用户与 ssh

App 的 uid 会在启动时写入 `/etc/passwd` / `/etc/group`（用户名 `androc`），
`ssh`、`pip install --user`、`getpwuid` 不再报 `No user exists for uid`。

## 网络

- HTTP(S) 统一走 App 的 `LocalNetworkProxy`（`HTTP(S)_PROXY`），域名由 Android netd 解析；
  `curl` / `git` / `pip` / `npm` / `webfetch` 访问任意域名可用。
- `/etc/hosts` 只固定 `opencode.ai` / `models.opencode.ai`，不影响其它域名。
- 不要直接改 `/etc/resolv.conf`；它由 App 每次启动重写。

## 真机调试

本地终端打开时会自动 `source /opt/androc/env.sh`，`PATH`、`JAVA_HOME` 等已经就绪，
不需要先手输 source。在 App 内直接跑最直接。PC 侧需要配合时：

```sh
# 设备已 adb 连接（debug 版才开 127.0.0.1:42010）
scripts/phone-lab.sh doctor
scripts/phone-lab.sh inventory oc
scripts/phone-lab.sh shell oc 'uname -a; echo $PATH'
```

`phone-lab.sh` 会自动释放 42010、转发端口、等待 `/health`，并给命令加超时，
避免 proot 管道把会话挂死。

## 注意

- **不要用 `apk add` 扩工具**：运行时没有联网仓库索引，扩展工具应打进 APK 的
  `runtime/oc-tools.tar.zst`（见 `scripts/build-oc-tools.sh`）。
- `/sdcard` 不保证在容器内可见；项目放 `$HOME/workspace`，需要共享时用 App 的文件页。
- 下载大文件用 `curl -L -C -`，不要假设有桌面浏览器。
