---
name: Tool Maker
description: 当某个命令行工具缺失时，在 /opt/androc/bin 里创建 Python/shell 工具，并同步创建它的 Skill。适用于需要 top、jq 替代、自定义检查器等当前环境没有的命令。
---

# Tool Maker

这台机器允许“自己造工具”：`/opt/androc/bin` 是 OC/APK 运行时 PATH 的**最前面**，
放进去的可执行文件立刻能用；同时要给它建一个 Skill，告诉以后的 agent 它是什么、怎么用。

## 固定路径

| 用途 | 路径 |
|---|---|
| 可执行工具 | `/opt/androc/bin/<name>`（PATH 第一位） |
| 源码备份 | `$HOME/.config/opencode/tool-src/<name>` |
| Skill | `$HOME/.config/opencode/skills/<name>/SKILL.md` |

工具源码和 `/opt/androc/bin` 里的文件保持一致；runtime pack 升级后如果 `/opt/androc/bin`
被重置，用备份恢复：

```sh
cp "$HOME/.config/opencode/tool-src/"* /opt/androc/bin/
chmod +x /opt/androc/bin/*
```

## 创建步骤

1. 先确认真的缺失，且不会覆盖现有命令：

```sh
command -v <name> || true
```

2. 写 Python 工具（优先只用标准库；需要第三方包时先确认已安装）：

```sh
mkdir -p /opt/androc/bin "$HOME/.config/opencode/tool-src/<name>"
cat > "$HOME/.config/opencode/tool-src/<name>/<name>" <<'PY'
#!/usr/bin/env python3
import sys
# ...
PY
cp "$HOME/.config/opencode/tool-src/<name>/<name>" /opt/androc/bin/<name>
chmod +x /opt/androc/bin/<name>
```

3. 验证：

```sh
command -v <name>
<name> --help || <name>
```

4. **同步创建 Skill**（必须做，否则下一个 agent 不知道它的存在）：

```sh
mkdir -p "$HOME/.config/opencode/skills/<name>"
cat > "$HOME/.config/opencode/skills/<name>/SKILL.md" <<'MD'
---
name: <name>
description: 一句话说明它做什么、什么时候用。
---

# <name>

- 路径：`/opt/androc/bin/<name>`（已在 PATH 最前面）
- 用法：`<name> [参数]`
- 示例：`<name> ...`
- 依赖：Python 3 / 仅标准库（或写明依赖）
- 限制：...
MD
```

5. 如果工具比较长，Skill 里写清参数、输出格式和典型管道用法，不要只写“运行它”。

## 示例：用 Python 写一个 top

```python
#!/usr/bin/env python3
"""极简 top：按 CPU 时间排序，显示前 N 个进程。"""
import os, sys, time

def cpu_ticks():
    with open("/proc/stat") as f:
        parts = f.readline().split()
    return sum(int(x) for x in parts[1:11])

def total_cpu():
    with open("/proc/stat") as f:
        parts = f.readline().split()[1:11]
    return sum(int(x) for x in parts), int(parts[3])  # total, idle

def processes():
    out = []
    for pid in os.listdir("/proc"):
        if not pid.isdigit():
            continue
        try:
            with open(f"/proc/{pid}/stat") as f:
                fields = f.read().split()
            with open(f"/proc/{pid}/comm") as f:
                name = f.read().strip()
            ticks = int(fields[13]) + int(fields[14])
            out.append((ticks, int(pid), name))
        except (OSError, ValueError, IndexError):
            pass
    return sorted(out, reverse=True)

def main():
    limit = int(sys.argv[1]) if len(sys.argv) > 1 else 15
    t0, idle0 = total_cpu()
    time.sleep(0.5)
    t1, idle1 = total_cpu()
    total = max(t1 - t0, 1)
    idle = idle1 - idle0
    procs = processes()[:limit]
    print(f"CPU {100 * (total - idle) / total:5.1f}%  procs={len(procs)}")
    print(f"{'PID':>7} {'CPU':>6}  COMMAND")
    max_ticks = max((p[0] for p in procs), default=1)
    for ticks, pid, name in procs:
        print(f"{pid:7d} {100 * ticks / max(max_ticks, 1):5.1f}%  {name}")

if __name__ == "__main__":
    main()
```

保存到 `/opt/androc/bin/top`（若系统已有 `top`，改名 `ptop`，不要覆盖），并创建
`~/.config/opencode/skills/ptop/SKILL.md`。

## 规则

- 不覆盖已有命令；先 `command -v`，冲突就换名。
- 优先 Python 标准库，避免依赖未安装的包。
- 工具必须有 `--help` 或至少无参数时打印用法。
- 创建工具必须同时创建 Skill；两者路径固定，不要只留工具。
- 不要在 `/opt/androc/bin` 里放长期运行的服务或大文件；它是命令目录。
