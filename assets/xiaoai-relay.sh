#!/system/bin/sh
# Opt-in for one boot. Only the selected features require their own system components.
[ "$(id -u)" = 2000 ] || exit 2
sdk=$(getprop ro.build.version.sdk)
case "$sdk" in ''|*[!0-9]*) exit 2 ;; esac
[ "$sdk" -ge 30 ] || exit 2
pf=com.operit.powerfix
voice=true
allow_lock=$2
allow_circle=${3:-0}
default_hold=${5:-0}
case "${4:-520}" in 350|800) hold_ms=$4 ;; *) hold_ms=520 ;; esac
[ "$1" != power_only ] || voice=false
vt=com.miui.voicetrigger
g=com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService
uid_for() {
    pm list packages --user 0 -U "$1" | while read -r pkg uid; do
        [ "$pkg" = "package:$1" ] && echo "${uid#uid:}"
    done
}
p=$(uid_for "$pf")
case "$p" in ''|*[!0-9]*) exit 3 ;; esac
uids="$p,1000,2000"
if [ "$voice" = true ]; then
    v=$(uid_for "$vt")
    a=$(uid_for com.miui.voiceassist)
    case "$v:$a" in *[!0-9:]*|:*|*:) exit 3 ;; esac
    [ "$v" != "$p" ] && [ "$a" != "$p" ] && [ "$v" != "$a" ] || exit 3
    uids="$v,$a,$uids"
fi
apk=$(pm path --user 0 "$pf" | sed -n '1s/^package://p')
# HyperOS may only start its detector after opening the Xiaomi voice settings.
# Subscribe to its UID now, including events from a process created later.
[ -r "$apk" ] || exit 4
umask 077
exec 9>>/data/local/tmp/powerfix-xiaoai.lock || exit 5
flock -n 0 <&9 || exit 5
notify() {
    detector=false
    if [ "$voice" = false ]; then detector=true; fi
    if [ "$voice" = true ] && [ "$1" = true ] && detector_ready; then detector=true; fi
    circle_alive=false
    if [ "$1" = true ] && [ -n "${circle_pid:-}" ] && kill -0 "$circle_pid" 2>/dev/null; then circle_alive=true; fi
    cmd activity broadcast --user 0 --receiver-registered-only -a "$pf.RELAY_STATUS" \
        -p "$pf" --ez running "$1" --ez detector "$detector" --ez circle "$circle_alive" --es voice_result "$voice_result" >/dev/null
}
# The lock screen remains in charge. Never dismiss it or operate apps behind it.
screen_route() {
    state=$(dumpsys window policy) || return 1
    case "$state" in
        *mCurrentUserId=0[!0-9]*|*mCurrentUserId=0) ;;
        *) return 1 ;;
    esac
    case "$state" in
        *showing=false*inputRestricted=false*interactiveState=INTERACTIVE_STATE_AWAKE*)
            screen=unlocked; return 0 ;;
        *showing=true*inputRestricted=true*interactiveState=INTERACTIVE_STATE_AWAKE*)
            screen=locked ;;
        *showing=true*inputRestricted=true*interactiveState=INTERACTIVE_STATE_SLEEP*|*showing=true*inputRestricted=true*interactiveState=INTERACTIVE_STATE_ASLEEP*|*showing=true*inputRestricted=true*interactiveState=INTERACTIVE_STATE_WAKING*)
            screen=asleep ;;
        *) return 1 ;;
    esac
    [ "$allow_lock" = 1 ] || return 1
    [ "$(am get-started-user-state 0)" = RUNNING_UNLOCKED ] || return 1
    case "$(cmd appops get --user 0 com.google.android.googlequicksearchbox 10020)" in
        'MIUIOP(10020): allow'|'MIUIOP(10020): allow;'*) return 0 ;;
        *) return 1 ;;
    esac
}
power_ready() {
    power_error=10
    [ "$(cmd settings --user 0 get global power_button_long_press)" = 5 ] || return 1
    power_error=11
    shortcut=$(cmd settings --user 0 get system long_press_power_key) || return 1
    [ "$shortcut" = none ] || [ "$shortcut" = launch_google_search ] || return 1
    # Never inject a short press if the user's configured hold time exceeds ours.
    power_error=12
    hold=$(cmd settings --user 0 get global power_button_long_press_duration_ms) || return 1
    # An absent override uses the framework resource resolved on this device.
    if [ "$hold" = null ]; then hold=${default_hold:-0}; fi
    case "$hold" in ''|*[!0-9]*) return 1 ;; esac
    [ "$hold" -gt 0 ] || return 1
    power_error=13
    [ "$hold" -le 550 ]
}
ready() {
    [ "$(cmd settings --user 0 get secure assistant)" = "$g" ] &&
        [ "$(cmd settings --user 0 get secure voice_interaction_service)" = "$g" ]
}
preflight() {
    # Checks only. A candidate can still fail voice verification.
    power_ready & route=$!
    ( [ "$(cmd settings --user 0 get secure voice_interaction_service)" = "$g" ] ) & service=$!
    ( [ "$(cmd settings --user 0 get secure assistant)" = "$g" ] ) & selected=$!
    dumpsys audio 2>/dev/null | grep -m 1 -F 'Actual mode = MODE_NORMAL' >/dev/null & audio=$!
    guard=0
    screen_route || guard=21
    wait "$selected" || guard=22
    wait "$service" || guard=22
    wait "$audio" || guard=23
    wait "$route" || guard=24
    return "$guard"
}
# /proc/uptime in centiseconds, independent of wall-clock changes.
ticks() {
    read -r up rest </proc/uptime || exit 7
    now=$((${up%.*}*100+1${up#*.}-100))
}
skip() {
    if [ "${source_mode:-voice}" = voice ]; then voice_result=$1; fi
    if [ "${source_mode:-voice}" = power ]; then
        log -p i -t PowerFixRelay "trigger=power step=skip result=$1"
    else
        log -p i -t PowerFixRelay "trigger=xiaoai step=skip result=$1"
    fi
}
launch() {
    # Never inject a touch, Back or a second power press, even on failure.
    if ! preflight; then skip RECHECK; return; fi
    if [ "${1:-voice}" = power ] && [ "$screen" != locked ]; then skip NOT_LOCKED; return; fi
    if [ "$screen" = asleep ]; then
        # WAKEUP cannot turn off an already waking display.
        cmd input keyevent KEYCODE_WAKEUP || { skip WAKE_FAILED; return; }
        tries=0
        while [ "$tries" -lt 6 ]; do
            sleep 0.08
            tries=$((tries+1))
            if screen_route && [ "$screen" != asleep ]; then break; fi
        done
        if ! preflight; then skip RECHECK; return; fi
    fi
    if ! screen_route || [ "$screen" = asleep ]; then skip NOT_AWAKE; return; fi
    if [ "${1:-voice}" = power ] && [ "$screen" != locked ]; then skip NOT_LOCKED; return; fi
    status=0
    cmd input keyevent --duration 650 KEYCODE_POWER || status=$?
    if [ "${1:-voice}" = voice ]; then
        if [ "$status" = 0 ]; then voice_result=SENT; else voice_result=INPUT_FAILED; fi
    fi
    log -p i -t PowerFixRelay "trigger=${1:-xiaoai} step=input route=power exit=$status screen=$screen"
}
detector_ready() {
    dumpsys activity services com.miui.voicetrigger 2>/dev/null | grep -q -E 'ServiceRecord[{][^}]*[[:space:]]u0[[:space:]]+com[.]miui[.]voicetrigger/(com[.]miui[.]voicetrigger)?[.]VoiceTriggerService([[:space:]}]|$)'
}
# Locked use requires first unlock after boot, opt-in, and Google lock-screen permission.
ready || exit 6
if [ "$voice" = true ] || [ "$allow_lock" = 1 ]; then
    power_ready || exit "${power_error:-6}"
elif [ "$allow_circle" != 1 ]; then
    exit 6
fi
if [ "$voice" = true ]; then
    [ "$(cmd settings get global voice_trigger_enabled)" = 1 ] || exit 14
fi
t=$(date +%s.%3N)
logcat -b main -b system -b events -v tag -T "$t" --uid="$uids" \
    -e '^onRecognition: *recognitionEvent|^(notifyPreWakeup|startVoiceService)[:, ]+([bB]undle[:= {]|[bB]undle$)|^addRootLayout:|^PF_(PING|STOP)$|^Waking up from .*WAKE_REASON_POWER_BUTTON|^Going to sleep due|^enter startAudioVisual with android.intent.action.KEYCODE_POWER_UP$|^showSessionForActiveService' \
    -s PowerManagerService:I AudioService:D VoiceInteractionManager:D VT_LegacyWakeupSession:D VT_VoiceAssistStartUtils:D VA_FloatManager:D PowerFixRelay:I 9>&- |&
reader=$!
circle_pid=
cleanup() {
    if [ -n "$circle_pid" ]; then kill "$circle_pid" 2>/dev/null; wait "$circle_pid" 2>/dev/null; fi
    kill "$reader" 2>/dev/null
    wait "$reader" 2>/dev/null
}
trap cleanup EXIT
trap 'exit' HUP INT TERM
if [ "$allow_circle" = 1 ]; then
    CLASSPATH="$apk" /system/bin/app_process /system/bin --nice-name=pf-circle com.operit.powerfix.CircleSearch "$hold_ms" 9>&- </dev/null >/dev/null 2>&1 &
    circle_pid=$!
    # Do not leave a relay running on its own when the only requested helper fails.
    if [ "$voice" = false ] && [ "$allow_lock" != 1 ]; then
        sleep 0.6
        kill -0 "$circle_pid" 2>/dev/null || exit 7
    fi
fi
last=-300
voice_result=IDLE
source_mode=voice
power_at=-300
checked=-300
shown=-300
# Dispatch can arrive well after recognition. Reuse the
# in-flight check, then revalidate before injecting the power key.
valid_for=55
while IFS= read -pr line; do
    [ -r "$apk" ] || break
    case "$line" in
        'I/PowerFixRelay: PF_STOP') notify false; break ;;
        'I/PowerFixRelay: PF_PING') notify true; continue ;;
        'I/PowerManagerService: Waking up from '*'WAKE_REASON_POWER_BUTTON'*)
            [ "$allow_lock" = 1 ] || continue
            ticks
            power_at=$now
            continue ;;
        'I/PowerManagerService: Going to sleep due'*|'D/VoiceInteractionManager: showSessionForActiveService'*)
            power_at=-300
            continue ;;
        'D/AudioService: enter startAudioVisual with android.intent.action.KEYCODE_POWER_UP')
            [ "$power_at" -ge 0 ] || continue
            ticks
            held=$((now-power_at))
            power_at=-300
            # Some systems ignore the long press that woke the display. Only recover
            # an unhandled, bounded hold released on an already lit keyguard.
            [ "$held" -ge 65 ] && [ "$held" -le 300 ] || continue
            [ $((now-last)) -ge 150 ] || continue
            screen_route && [ "$screen" = locked ] || continue
            last=$now
            source_mode=power
            launch power
            source_mode=voice
            continue ;;
        [ID]/VA_FloatManager:\ addRootLayout:*)
            unset line
            ticks
            shown=$now
            if [ "$voice_result" = IDLE ] || [ "$voice_result" = PRE ]; then voice_result=WINDOW_ONLY; fi
            continue ;;
        [ID]'/VT_LegacyWakeupSession: onRecognition: recognitionEvent'*|[ID]'/VT_LegacyWakeupSession: onRecognition:recognitionEvent'*|[ID]'/VT_VoiceAssistStartUtils: notifyPreWakeup'[:\ ,]*[bB]undle*)
            [ "$voice" = true ] || continue
            unset line
            ticks
            voice_result=PRE
            if [ $((now-checked)) -gt "$valid_for" ]; then
                preflight & checking=$!
                checked=$now
            fi
            continue ;;
        'I/VT_VoiceAssistStartUtils: startVoiceService bundle:'*)
            [ "$voice" = true ] || continue
            power_at=-300 ;;
        [ID]'/VT_VoiceAssistStartUtils: startVoiceService'[:\ ,]*[bB]undle*)
            # Alternate log formats require a recent recognition or pre-wake event.
            [ "$voice" = true ] || continue
            ticks
            if [ $((now-checked)) -gt "$valid_for" ]; then
                if [ $((now-last)) -ge 150 ]; then voice_result=UNCONFIRMED; fi
                continue
            fi
            power_at=-300 ;;
        *) continue ;;
    esac
    unset line
    ticks
    [ $((now-last)) -ge 150 ] || continue
    last=$now
    if [ $((now-checked)) -gt "$valid_for" ]; then
        preflight & checking=$!
    fi
    checked=-300
    guard=0
    wait "$checking" || guard=$?
    case "$guard" in
        0) ;;
        21) skip SCREEN_GUARD; continue ;;
        22) skip ASSISTANT_GUARD; continue ;;
        23) skip AUDIO_GUARD; continue ;;
        24) skip POWER_GUARD; continue ;;
        *) skip GUARD; continue ;;
    esac
    # A late stop can strand the launcher's Xiaomi overlay flag and block
    # swipe-up. Let an already opening window close normally instead.
    ticks
    if [ $((now-shown)) -lt 150 ]; then skip WINDOW_OPEN; continue; fi
    if [ $((now-last)) -gt 6 ]; then skip LATE; continue; fi
    if cmd activity stop-app --user 0 com.miui.voiceassist; then
        launch
    else
        skip STOP_FAILED
    fi
done
