#!/usr/bin/env bash
# Start-up checks only. No phone, elevated permissions or real input events.
set -eu
cd "$(dirname "$0")/.."
file=assets/xiaoai-relay.sh
start=$(sed '/^apk=/,$d' "$file")
guard=$(sed -n '/^ready || exit 6$/,/^t=$(date /p' "$file" | sed '$d')
[ -n "$guard" ]
id() { echo 2000; }
getprop() { [ "$1" = ro.build.version.sdk ] && echo "$sdk"; }
pm() {
    case "$6" in
        com.operit.powerfix) echo "package:$6 uid:10101" ;;
        com.miui.voicetrigger) if [ "$xiaomi" = yes ]; then echo "package:$6 uid:10102"; fi ;;
        com.miui.voiceassist) if [ "$xiaomi" = yes ]; then echo "package:$6 uid:10103"; fi ;;
    esac
}
ready() { [ "$google" = yes ]; }
power_ready() { [ "$power" = yes ]; }
cmd() { echo 1; }
run() (
    sdk=$1 xiaomi=$2 google=$3 power=$4
    shift 4
    eval "$start"
    eval "$guard"
)
expect() {
    local want=$1 ret=0
    shift
    run "$@" || ret=$?
    [ "$ret" = "$want" ] || { echo "got $ret expected $want for $*"; exit 1; }
}
expect 0 30 no yes no power_only 0 1
expect 0 37 no yes no power_only 0 1
expect 0 38 no yes yes power_only 1 1
expect 3 37 no yes yes voice 0 1
expect 0 37 yes yes yes voice 1 1
expect 6 37 yes yes no voice 0 0
expect 6 37 no no yes power_only 0 1
expect 6 37 no yes yes power_only 0 0
expect 2 29 yes yes yes voice 0 1
echo "9 relay startup checks passed"
