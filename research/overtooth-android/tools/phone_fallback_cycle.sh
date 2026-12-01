#!/bin/sh
# Real-device check of the SDK's fallback and return, with the PC earbud role:
#   start an echo call on the earbud -> stop the earbud role -> phone microphone -> start it again -> earbud.
# Prints the Showcase's state every 3 s with the time since each event. Needs the debug Showcase on the phone (USB),
# the PC earbud role started by ../../private/duplex/restart_earbud.sh, and the phone paired with it.
# Stops and starts only the earbud role whose PID is in private/duplex/earbud.pid.
set -u
HERE=$(cd "$(dirname "$0")/../../duplex-arch" && pwd)
PRIV=$HERE/../../private/duplex
A="/c/platform-tools/adb.exe -d"
st() { $A logcat -d -s ShowcaseState:I | tail -1 | sed -E 's/.*ShowcaseState: //; s/ devices=[^ ]* [^ ]*//; s/ variant=[A-Z_]*//' | cut -c1-150; }
watch_for() {   # $1 label, $2 seconds, $3 text that ends the wait
    t0=$(date +%s)
    while [ $(( $(date +%s) - t0 )) -lt "$2" ]; do
        sleep 2
        line=$(st)
        echo "  [$1 +$(( $(date +%s) - t0 ))s] $line"
        case "$line" in *"$3"*) echo "  -> $1: reached '$3' after $(( $(date +%s) - t0 )) s"; return 0 ;; esac
    done
    echo "  -> $1: NOT reached '$3' within $2 s"
    return 1
}
$A logcat -c
$A shell "am start -n dev.overtooth.showcase/.MainActivity --es device 'Overtooth Dev' --es call hangup" >/dev/null
sleep 2
$A shell "am start -n dev.overtooth.showcase/.MainActivity --es call echo --es tab experience" >/dev/null
watch_for "start on earbud" 40 "mic=ACTIVE/EARBUD"
sleep 6
echo "== stopping the earbud role"
PID=$(tr -d '\r\n ' < "$PRIV/earbud.pid"); touch "$PRIV/STOP"
for i in $(seq 1 25); do powershell -NoProfile -Command "if (Get-Process -Id $PID -ErrorAction SilentlyContinue) { exit 1 } else { exit 0 }" && break; sleep 1; done
rm -f "$PRIV/STOP"
watch_for "fall back" 40 "mic=ACTIVE/PHONE"
echo "== starting the earbud role again"
(cd "$HERE" && sh "$PRIV/restart_earbud.sh" >/dev/null 2>&1 </dev/null)
watch_for "return to earbud" 90 "mic=ACTIVE/EARBUD"
