#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
export LOGS=$(mktemp -d)
trap 'rm -rf "$LOGS"' EXIT
cp packaging/{ime.py,xiaoyu-notes} "$LOGS/"
ln -s "$PWD/build/install/xiaoyu-notes/lib" "$LOGS/lib"
exe=$LOGS/xiaoyu-notes
test -d "$LOGS/lib"
export SKIKO_RENDER_API=SOFTWARE
unset WAYLAND_DISPLAY
unset DBUS_SESSION_BUS_ADDRESS
for IMDPI in 96 144;do
export IMDPI
xvfb-run -a -s "-screen 0 2200x1400x24 -noreset -nolisten tcp" dbus-run-session -- bash -eu -s -- "$exe" <<'RUN'
echo "Xft.dpi: $IMDPI" | xrdb -nocpp -load
export HOME=$LOGS/imehouse$IMDPI
export XDG_CONFIG_HOME=$HOME/.config XDG_DATA_HOME=$HOME/.local/share XDG_CACHE_HOME=$HOME/.cache XDG_RUNTIME_DIR=$HOME/runtime
export XDG_STATE_HOME=$HOME/.local/state
export LANG=C.UTF-8 XMODIFIERS=@im=fcitx
mkdir -p "$XDG_CONFIG_HOME/fcitx5" "$XDG_DATA_HOME/fcitx5/rime" "$XDG_RUNTIME_DIR"
chmod 700 "$XDG_RUNTIME_DIR"
cat >"$XDG_CONFIG_HOME/fcitx5/profile" <<'PROFILE'
[Groups/0]
Name=Default
Default Layout=us
DefaultIM=rime

[Groups/0/Items/0]
Name=keyboard-us
Layout=

[Groups/0/Items/1]
Name=rime
Layout=

[GroupOrder]
0=Default
PROFILE
printf 'patch:\n  schema_list:\n    - schema: luna_pinyin_simp\n' >"$XDG_DATA_HOME/fcitx5/rime/default.custom.yaml"
unset WAYLAND_DISPLAY
fcitx5 --disable=wayland,waylandim,cloudpinyin >"$LOGS/fc" 2>&1 &
ime=$!
trap 'kill "$ime" 2>/dev/null || true' EXIT
sleep 3
export XIAOYU_DISPLAY_INFO=1
"$1" >"$LOGS/im$IMDPI.log" 2>&1 &
p=$!
trap 'kill "$p" "$ime" 2>/dev/null || true' EXIT
w=$(timeout 15 xdotool search --sync --onlyvisible --all --pid "$p" --name '小鱼笔记' |head -1)
sleep .8
xdotool windowfocus "$w"
eval "$(xdotool getwindowgeometry --shell "$w")"
echo "$X $Y $WIDTH $HEIGHT"
tap(){ xdotool mousemove --window "$w" $(($1*WIDTH/1220)) $(($2*HEIGHT/790)) click 1; sleep .4; }
check(){
  fcitx5-remote -o
  fcitx5-remote -s rime
  sleep .4
  xdotool type --delay 80 'nihao'
  sleep .5
  echo "$IMDPI $1"
  local pos
  pos=$(xdotool search --onlyvisible --name '^Fcitx5 Input Window$' getwindowgeometry)
  echo "$pos" | grep Position
  python3 - "$LOGS/im$IMDPI.log" "$pos" <<'PYTHON'
import re, sys
caret = re.findall(r'caret=.*?x=(-?\d+),y=(-?\d+),width=\d+,height=(\d+)', open(sys.argv[1]).read())
x, y, h = map(int, caret[-1])
a, b = map(int, re.search(r'Position: (-?\d+),(-?\d+)', sys.argv[2]).groups())
assert abs(x-a) <= 3 and abs(y+h-b) <= 6, (x,y,h,a,b)
PYTHON
  if [ "$1" = title ]; then
    xdotool key --delay 1 space mousemove --window "$w" $((518*WIDTH/1220)) $((290*HEIGHT/790)) click --delay 1 1
  else
    xdotool key space
  fi
  sleep .55
}
tap 85 92
tap 519 91
check title
check body
python3 - "$XDG_DATA_HOME/xiaoyu-notes/notes.db" <<'ASSERT'
import json, sqlite3, sys
db = sqlite3.connect("file:" + sys.argv[1] + "?mode=ro", uri=True)
note, = [json.loads(row[0]) for row in db.execute("SELECT data FROM records WHERE kind='n'")]
assert note["title"] == "你好"
assert note["document"]["blocks"][0]["text"] == "你好"
ASSERT
xdotool key Return Return Return Return
check lines
for i in {1..26};do xdotool key Return; done; sleep .8; check scroll
xdotool windowmove "$w" 227 156; sleep .6
tap 262 43
check search
xdotool key ctrl+a BackSpace; sleep .4; tap 81 92; tap 544 245; sleep .4; tap 560 247; check mind
kill "$p" "$ime" 2>/dev/null || true
wait "$p" || true
wait "$ime" || true
trap - EXIT
RUN
done
