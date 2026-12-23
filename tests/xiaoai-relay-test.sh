#!/usr/bin/env bash
# Replay only the relay's event loop and guard functions with fake Android commands.
# Run with bash tests/xiaoai-relay-test.sh. No device or adb connection is used.
set -eu
cd "$(dirname "$0")/.."
file=assets/xiaoai-relay.sh
check=$(sed -n '/^notify() {/,/^ready || exit 6$/p' "$file" | sed '$d; /^ticks() {/,/^}/d; s@>/dev/null 9>\&- \&$@>/dev/null@')
loop=$(sed -n '/^last=-/,$p' "$file" | sed 's/read -pr line/read -r line/; /case "\$line" in$/a\        TEST_HOLD) clock=$((clock+93)); continue ;; TEST_COLD) clock=$((clock+40)); continue ;; TEST_LATE) clock=$((clock+28)); continue ;; TEST_DELAY) clock=$((clock+160)); continue ;; TEST_LOCK) locked=true; continue ;; TEST_CALL) mode=MODE_IN_CALL; continue ;; TEST_SWITCH) assistant=other; continue ;;
')
fail() { echo "Failed: $*" >&2; exit 1; }
grep -Fq 'logcat -b main -b system -b events' "$file" || fail "system wake event missing"
grep -Fq 'PowerManagerService:I AudioService:D VoiceInteractionManager:D' "$file" || fail "power event filters missing"
[ -n "$check" ] && [ -n "$loop" ] || fail "missing code"
detector_check=$(sed -n 's/^    static final String DETECTOR_CHECK = "\(.*\)";$/\1/p' src/com/operit/powerfix/XiaoAiRelay.java)
[ -n "$detector_check" ] && grep -Fqx "    $detector_check" "$file" || fail "owner detector checks differ"
pf=com.operit.powerfix
apk="$file"
g=google/Assistant
ticks() { now=$clock; }
log() {
    case "$*" in
        "-p i -t PowerFixRelay trigger=power step=input route=power exit="*|"-p i -t PowerFixRelay trigger=xiaoai step=input route=power exit="*) ;;
        "-p i -t PowerFixRelay trigger=xiaoai step=skip result="*|"-p i -t PowerFixRelay trigger=power step=skip result="*) ;;
        *) fail "bad log" ;;
    esac
}
cmd() {
    case "$*" in
        "appops get --user 0 com.google.android.googlequicksearchbox 10020") echo "MIUIOP(10020): $permission; time=1s" ;;
        "input keyevent KEYCODE_WAKEUP") echo wake_display; if [ "$wake_ok" = true ]; then display=AWAKE; fi ;;
        "settings --user 0 get secure assistant") echo "$assistant" ;;
        "settings --user 0 get secure voice_interaction_service") echo "$service_value" ;;
        "settings --user 0 get global power_button_long_press") echo "$power_value" ;;
        "settings --user 0 get system long_press_power_key") echo "$shortcut" ;;
        "settings --user 0 get global power_button_long_press_duration_ms") echo "$duration" ;;
        "input keyevent --duration 650 KEYCODE_POWER") echo power_hold; return "$input_result" ;;
        "activity stop-app --user 0 com.miui.voiceassist") echo stop; case "$after_stop" in lock) locked=true ;; conflict) shortcut=custom ;; fail) return 1 ;; esac ;;
        "activity broadcast "*"$pf.RELAY_STATUS -p $pf --ez running "*" --ez detector "*)
            if [ "${report_voice:-0}" = 1 ]; then echo "${21}" >&3; else echo "status ${12} ${15}" >&3; fi ;;
        *) echo "unexpected: $*" >&3; return 1 ;;
    esac
}
dumpsys() {
    case "$*" in
        "window policy") echo "showing=$locked inputRestricted=$locked interactiveState=INTERACTIVE_STATE_$display mCurrentUserId=$profile" ;;
        "audio") echo "Actual mode = $mode" ;;
        "activity services com.miui.voicetrigger") echo "${detector_service:-none}" ;;
        *) echo "unexpected: $*" >&3; return 1 ;;
    esac
}
pre='I/VT_VoiceAssistStartUtils: notifyPreWakeup bundle:'
candidate='I/VT_LegacyWakeupSession: onRecognition: recognitionEvent'
wake='I/VT_VoiceAssistStartUtils: startVoiceService bundle:'
added='I/VA_FloatManager: addRootLayout: GlobalWindow'
focus='I/input_focus: [Focus entering a3c voice_assist_root,reason=Window became focusable.]'
on='I/PowerFixRelay: PF_QUICK_ON'
off='I/PowerFixRelay: PF_QUICK_OFF'
halt='I/PowerFixRelay: PF_STOP'
ping='I/PowerFixRelay: PF_PING'
am() { [[ "$*" = "get-started-user-state 0" ]] || fail "unexpected am"; echo "$boot"; }
sleep() { [[ "$*" = "0.08" ]] || fail "unexpected sleep"; }
voice=true display=AWAKE permission=allow allow_lock=0 boot=RUNNING_UNLOCKED wake_ok=true
assistant=$g service_value=$g mode=MODE_NORMAL locked=false profile=0 clock=1000
eval "$check"
power_value=5 shortcut=none duration=350
after_stop='' input_result=0
ready && power_ready || fail "valid power assistant"
if power_value=1 power_ready; then fail "wrong action"; fi
if shortcut=launch_voice_assistant power_ready; then fail "XiaoAi conflict"; fi
shortcut=launch_google_search power_ready || fail "google assistant shortcut"
if shortcut=null power_ready; then fail "unset shortcut"; fi
if duration=750 power_ready; then fail "longer hold"; fi
default_hold=500 duration=null power_ready || fail "valid framework duration"
if default_hold=700 duration=null power_ready; then fail "long framework duration"; fi
if default_hold=400 duration=800 power_ready; then fail "explicit override takes priority"; fi
if default_hold=400 duration=broken power_ready; then fail "invalid setting"; fi
count=0
assert_replay() {
    local expected=$1 actual
    shift
    actual=$(exec 3>&1; eval "$loop" < <(printf '%s\n' "$@"))
    actual=$(echo "$actual" | paste -sd ' ' -)
    [[ "$actual" = "$expected" ]] || fail "$*: wanted '$expected', got '$actual'"
    count=$((count+1))
}
assert_replay "" "$pre" "ignored"
alt_pre='D/VT_VoiceAssistStartUtils: notifyPreWakeup: Bundle{'
alt_wake='D/VT_VoiceAssistStartUtils: startVoiceService: Bundle{'
report_voice=1 assert_replay "UNCONFIRMED" "$alt_wake" "$ping"
report_voice=1 assert_replay "UNCONFIRMED" "$pre" TEST_HOLD "$alt_wake" "$ping"
report_voice=1 assert_replay "stop power_hold SENT" "$alt_pre" "$alt_wake" "$wake" "$ping"
assert_replay "stop power_hold" "$candidate" 'I/VT_VoiceAssistStartUtils: startVoiceService bundle='
assert_replay "stop power_hold" "$pre" 'D/VT_VoiceAssistStartUtils: startVoiceService bundle:'
assert_replay "" "$alt_pre" 'D/VA_FloatManager: addRootLayout: GlobalWindow' "$alt_wake"
assert_replay "" "$alt_pre" "D/Other: startVoiceService bundle:"
report_voice=1 locked=true assert_replay "SCREEN_GUARD" "$alt_pre" "$alt_wake" "$ping"
report_voice=1 assistant=other assert_replay "ASSISTANT_GUARD" "$alt_pre" "$alt_wake" "$ping"
report_voice=1 shortcut=custom assert_replay "POWER_GUARD" "$alt_pre" "$alt_wake" "$ping"
report_voice=1 shortcut=launch_google_search assert_replay "stop power_hold SENT" "$alt_pre" "$alt_wake" "$ping"
report_voice=1 mode=MODE_IN_CALL assert_replay "AUDIO_GUARD" "$alt_pre" "$alt_wake" "$ping"
report_voice=1 assert_replay "IDLE" "$ping"
report_voice=1 assert_replay "PRE" "$pre" "$ping"
report_voice=1 assert_replay "WINDOW_ONLY" "$pre" "$added" "$ping"
report_voice=1 assert_replay "stop power_hold SENT" "$pre" "$wake" "$ping"
report_voice=1 assert_replay "WINDOW_OPEN" "$added" "$wake" "$ping"
report_voice=1 mode=MODE_IN_CALL assert_replay "AUDIO_GUARD" "$wake" "$ping"
report_voice=1 input_result=1 assert_replay "stop power_hold INPUT_FAILED" "$wake" "$ping"
assert_replay "" "I/Other: startVoiceService bundle:" "D/VT_VoiceAssistStartUtils: startVoiceService bundle:"
assert_replay "stop power_hold" "$wake"
assert_replay "stop power_hold" "$pre" "$pre" "$wake" "$wake"
locked=true assert_replay "" "$pre" "$wake"
profile=10 assert_replay "" "$wake"
assistant=other assert_replay "" "$wake"
assert_replay "stop power_hold" "$candidate" "$wake" "$wake"
service_value=other assert_replay "" "$wake"
mode=MODE_IN_CALL assert_replay "" "$wake"
shortcut=launch_voice_assistant assert_replay "" "$wake"
shortcut=custom assert_replay "" "$wake"
power_value=1 assert_replay "" "$wake"
duration=900 assert_replay "" "$wake"
duration=null assert_replay "" "$wake"
duration=null default_hold=500 assert_replay "stop power_hold" "$wake"
duration=null default_hold=551 assert_replay "" "$wake"
duration=900 default_hold=400 assert_replay "" "$wake"
duration=0 assert_replay "" "$wake"
mode=MODE_ASSISTANT_CONVERSATION assert_replay "" "$wake"
mode=MODE_IN_CALL assert_replay "" "$pre" "$wake"
locked=true assert_replay "" "$wake"
assert_replay "status false false" "$pre" "$halt" "$wake"
assert_replay "status true false status false false" "$ping" "$halt" "$wake"
assert_replay "" "$candidate" "$pre" "$added" "$focus"
assert_replay "stop power_hold" "$candidate" "$pre" "$wake" "$added" "$focus"
assert_replay "stop power_hold" "$on" "$candidate" "$pre" "$wake" "$added" "$focus"
assert_replay "stop power_hold" "$off" "$wake"
assert_replay "stop power_hold stop power_hold" "$wake" "$added" "$focus" TEST_DELAY "$wake" "$added" "$focus"
assert_replay "" "$on" "$added" "$focus"
assert_replay "" "$candidate" TEST_DELAY TEST_LOCK "$wake"
assert_replay "" "$pre" TEST_DELAY TEST_CALL "$wake"
assert_replay "" "$pre" TEST_DELAY TEST_SWITCH "$wake"
assert_replay "status true false" "$on" "$ping"
detector_service='ServiceRecord{123 u0 com.miui.voicetrigger/.VoiceTriggerService}' assert_replay "status true true" "$ping"
detector_service='ServiceRecord{123 u10 com.miui.voicetrigger/.VoiceTriggerService}' assert_replay "status true false" "$ping"
detector_service='ServiceRecord{123 u0   com.miui.voicetrigger/com.miui.voicetrigger.VoiceTriggerService extra}' assert_replay "status true true" "$ping"
detector_service='ServiceRecord{123 u0 com.miui.voicetrigger/.VoiceTriggerServiceStub}' assert_replay "status true false" "$ping"
detector_service='intent={cmp=com.miui.voicetrigger/.VoiceTriggerService}' assert_replay "status true false" "$ping"
assert_replay "status true false stop power_hold" "$ping" "$pre" "$wake"
assert_replay "stop power_hold" "$candidate" TEST_COLD "$wake"
assert_replay "stop power_hold" "$pre" TEST_LATE "$wake" "$wake"
assert_replay "" "$candidate" "$added" TEST_LATE "$wake"
assert_replay "stop power_hold" "$added" TEST_DELAY "$candidate" "$wake"
after_stop=lock assert_replay "stop" "$wake"
after_stop=conflict assert_replay "stop" "$wake"
after_stop=fail assert_replay "stop" "$wake"
input_result=1 assert_replay "stop power_hold" "$wake" "$wake"
locked=true allow_lock=1 display=SLEEP assert_replay "stop wake_display power_hold" "$pre" "$wake" "$wake"
locked=true allow_lock=1 display=AWAKE assert_replay "stop power_hold" "$pre" "$wake"
locked=true allow_lock=1 display=WAKING assert_replay "stop wake_display power_hold" "$candidate" "$wake"
locked=true allow_lock=1 display=SLEEP permission=ignore assert_replay "" "$pre" "$wake"
locked=true allow_lock=1 display=SLEEP profile=10 assert_replay "" "$pre" "$wake"
locked=true allow_lock=1 display=SLEEP boot=RUNNING_LOCKED assert_replay "" "$pre" "$wake"
locked=true allow_lock=1 display=SLEEP mode=MODE_IN_CALL assert_replay "" "$pre" "$wake"
locked=true allow_lock=1 display=SLEEP wake_ok=false assert_replay "stop wake_display" "$pre" "$wake"
locked=true allow_lock=1 display=UNKNOWN assert_replay "" "$pre" "$wake"
locked=true allow_lock=0 display=SLEEP assert_replay "" "$pre" "$wake"
down='I/PowerManagerService: Waking up from Dozing (uid=1000, reason=WAKE_REASON_POWER_BUTTON, details=android.policy:POWER)...'
up='D/AudioService: enter startAudioVisual with android.intent.action.KEYCODE_POWER_UP'
native='D/VoiceInteractionManager: showSessionForActiveService()'
locked=true allow_lock=1 assert_replay "power_hold" "$down" TEST_HOLD "$up" "$up"
locked=true allow_lock=1 assert_replay "" "$down" TEST_COLD "$up"
locked=true allow_lock=1 assert_replay "" "$down" TEST_HOLD "$native" "$up"
locked=true allow_lock=1 assert_replay "power_hold" "$down" TEST_HOLD TEST_DELAY "$up"
locked=true allow_lock=1 assert_replay "" "$down" TEST_HOLD TEST_DELAY TEST_DELAY "$up"
locked=true allow_lock=0 assert_replay "" "$down" TEST_HOLD "$up"
locked=false allow_lock=1 assert_replay "" "$down" TEST_HOLD "$up"
locked=true allow_lock=1 display=SLEEP assert_replay "" "$down" TEST_HOLD "$up"
locked=true allow_lock=1 mode=MODE_IN_CALL assert_replay "" "$down" TEST_HOLD "$up"
locked=true allow_lock=1 voice=false assert_replay "power_hold" "$wake" "$down" TEST_HOLD "$up"
if grep -Fq 'pidof "$vt"' "$file"; then fail "cold detector must not abort startup"; fi
[ "$(grep -c 'keyevent --duration 650 KEYCODE_POWER' "$file")" = 1 ] || fail "one power key injection site"
[ "$(grep -c 'keyevent KEYCODE_WAKEUP' "$file")" = 1 ] || fail "one display wake site"
if grep -Eq 'input_focus|touchscreen|swipe [0-9]|navigation_mode|gesture_line|KEYCODE_BACK|VOICE_SEARCH_HANDS_FREE|RELAY_WAKE|stop-app --user 0 com.miui.voicetrigger|cmd appops set|settings put|force-stop|dismiss-keyguard|KEYCODE_HOME' "$file"; then
    fail "unexpected side effect in relay"
fi
echo "$count relay replay tests passed"
