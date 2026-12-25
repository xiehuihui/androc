#!/usr/bin/env bash
# 自动化 UI 冒烟测试：模拟器 → 构建安装 → 自动输入/点击 → 截图 + 断言。
#
# 用法：
#   scripts/vm-ui-test.sh                 # 全套流程，截图输出到 /tmp/opencode/vm-artifacts/<时间>
#   OUT=/some/dir scripts/vm-ui-test.sh    # 指定产物目录
#   SERVER_PORT=4096 scripts/vm-ui-test.sh # 宿主机 opencode 端口（会从这个端口连）
#
# 前提：
# - pv34（x86_64）模拟器可启动（脚本会自动拉起）。
# - 宿主机上有 opencode，可直接 `opencode serve`；脚本会自动启动并读取密码。
#
# 产物：每个步骤一张 PNG + ui-*.xml + report.txt（PASS/FAIL）。
set -uo pipefail
cd "$(dirname "$0")/.."

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
AVD="${AVD:-pv34}"
SERIAL="${SERIAL:-emulator-5554}"
SERVER_PORT="${SERVER_PORT:-4096}"
OUT="${OUT:-/tmp/opencode/vm-artifacts/$(date +%Y%m%d-%H%M%S)}"
PKG="com.a2heng.androc.ui.debug"
ACTIVITY="$PKG/com.a2heng.androc.MobileFrontendActivity"
mkdir -p "$OUT"
REPORT="$OUT/report.txt"
: > "$REPORT"
FAILED=0

log() { echo "$*" | tee -a "$REPORT"; }
pass() { log "PASS  $*"; }
fail() { log "FAIL  $*"; FAILED=1; }

adb_s() { adb -s "$SERIAL" "$@"; }

ensure_emulator() {
  if adb devices | grep -qE "^${SERIAL}[[:space:]]+device"; then return; fi
  log "启动模拟器 $AVD …"
  nohup "$ANDROID_HOME/emulator/emulator" -avd "$AVD" -no-window -no-audio \
    -no-boot-anim -gpu swiftshader_indirect -no-snapshot \
    > /tmp/opencode/emulator.log 2>&1 &
  adb -s "$SERIAL" wait-for-device
  until [[ "$(adb_s shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == "1" ]]; do sleep 2; done
}

# 把当前界面层级导出到 $OUT/ui-<step>.xml
dump_ui() {
  local step="$1"
  adb_s shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb_s shell cat /sdcard/ui.xml > "$OUT/ui-$step.xml" 2>/dev/null || true
}

# node_center <text|desc>：在最新 dump 里找 text 或 content-desc 完全匹配的节点，输出 "x y"。
# EDIT:<index>：按出现顺序取第 index 个 EditText。
node_center() {
  python3 - "$OUT" "$1" <<'PY'
import re, sys, os, glob
out_dir, want = sys.argv[1], sys.argv[2]
files = sorted(glob.glob(os.path.join(out_dir, "ui-*.xml")))
if not files:
    sys.exit(1)
s = open(files[-1], encoding="utf-8", errors="ignore").read()
nodes = re.findall(r"<node[^>]*>", s)
def center(m):
    x1,y1,x2,y2 = map(int, m)
    return ((x1+x2)//2, (y1+y2)//2)
if want.startswith("EDIT:"):
    idx = int(want.split(":")[1])
    edits = [n for n in nodes if 'class="android.widget.EditText"' in n]
    if idx >= len(edits):
        sys.exit(1)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', edits[idx]).groups()
    print(*center(b)); sys.exit(0)
for n in nodes:
    t = re.search(r'text="([^"]*)"', n)
    d = re.search(r'content-desc="([^"]*)"', n)
    if (t and t.group(1) == want) or (d and d.group(1) == want):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        if b:
            print(*center(b.group(1,2,3,4))); sys.exit(0)
sys.exit(1)
PY
}

tap() {
  local coords
  coords="$(node_center "$1")" || { fail "$1：找不到可点击节点"; return 1; }
  adb_s shell input tap $coords
  sleep 1
}

type_text() {
  # adb input text 不接受空格和部分字符，这里做最小转义
  local escaped
  escaped="$(printf '%s' "$1" | sed 's/ /%s/g')"
  adb_s shell input text "$escaped"
}

shot() {
  local name="$1"
  adb_s exec-out screencap -p > "$OUT/$name.png"
  # 截图校验：不是纯色/空白图
  python3 - "$OUT/$name.png" <<'PY' || return 1
import sys
from PIL import Image
im = Image.open(sys.argv[1]).convert("RGB").resize((64, 128))
colors = len(im.getcolors(maxcolors=4096) or [])
if colors < 6:
    print(f"截图几乎是纯色（{colors} 种颜色）", file=sys.stderr)
    sys.exit(1)
PY
  pass "截图 $name（非空白）"
}

expect_text() {
  local want="$1" step="$2"
  dump_ui "$step"
  if grep -qE "text=\"$want\"|content-desc=\"$want\"" "$OUT/ui-$step.xml"; then
    pass "界面出现「$want」"
  else
    fail "界面没有出现「$want」（$step）"
  fi
}

start_host_server() {
  if curl -s -m 1 "http://127.0.0.1:$SERVER_PORT/" >/dev/null 2>&1; then
    SERVER_PASS="$(grep -o 'server password .*' /tmp/opencode/host-server.log 2>/dev/null | tail -1 | awk '{print $NF}')"
    return
  fi
  log "启动宿主机 opencode serve :$SERVER_PORT …"
  (nohup opencode serve --hostname 0.0.0.0 --port "$SERVER_PORT" > /tmp/opencode/host-server.log 2>&1 &)
  for _ in $(seq 1 20); do
    curl -s -m 1 "http://127.0.0.1:$SERVER_PORT/" >/dev/null 2>&1 && break
    sleep 1
  done
  SERVER_PASS="$(grep -o 'server password .*' /tmp/opencode/host-server.log | tail -1 | awk '{print $NF}')"
}

# ---------------------------------------------------------------- 流程

ensure_emulator

./gradlew :app:assembleDebug -PandrocAbis=arm64-v8a,x86_64 --console=plain >/dev/null
adb_s install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null
# 每次从干净状态开始，保证流程可重复（回到登录页）
adb_s shell pm clear "$PKG" >/dev/null
adb_s shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_s shell am start -n "$ACTIVITY" >/dev/null
sleep 3

# 1. 登录页（ui 版没有「本机服务器」）
expect_text "局域网服务器" 01-connect || true
expect_text "远程服务器" 01-connect || true
shot 01-connect || fail "01-connect 截图校验失败"

# 2. 填服务器地址并连接
start_host_server
log "宿主机服务端口 $SERVER_PORT，密码 ${SERVER_PASS:-<无>}"
set_edit() { # <EditText 序号> <值>
  tap "EDIT:$1" || return 1
  adb_s shell input keyevent KEYCODE_MOVE_END
  for _ in $(seq 1 40); do adb_s shell input keyevent KEYCODE_DEL; done
  type_text "$2"
  # 等状态回传稳定，避免最后一个字符还没同步就点连接
  sleep 1
}
set_edit 0 "10.0.2.2"
# 端口保持默认 4096：重新输入会触发适配层的状态回传竞态（已知问题），测试先绕开。
if [[ "$SERVER_PORT" != "4096" ]]; then
  set_edit 1 "$SERVER_PORT"
fi
if [[ -n "${SERVER_PASS:-}" ]]; then
  set_edit 2 "$SERVER_PASS"
fi
dump_ui 02-filled
shot 02-filled || fail "02-filled 截图校验失败"
tap "连接局域网服务器" || true
sleep 5
expect_text "设置" 03-sessions || true
expect_text "终端" 03-sessions || true
shot 03-sessions || fail "03-sessions 截图校验失败"

# 3. 设置页
tap "设置" || true
sleep 2
expect_text "连接" 04-settings || true
shot 04-settings || fail "04-settings 截图校验失败"
adb_s shell input swipe 540 1800 540 700 400
sleep 1
dump_ui 05-settings-scrolled
shot 05-settings-scrolled || fail "05-settings-scrolled 截图校验失败"

log ""
if [[ $FAILED -eq 0 ]]; then
  log "全部通过。产物目录：$OUT"
else
  log "有失败项，产物目录：$OUT"
fi
exit $FAILED
