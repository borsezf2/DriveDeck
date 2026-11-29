#!/bin/bash
# Installs the APK on the emulator, opens every screen with sample data, screenshots each, and prints crashes.
P=com.harsh.drivedeck
mkdir -p shots
adb install -r DriveDeck.apk
for perm in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $P android.permission.$perm 2>/dev/null; done
adb shell settings put system screen_off_timeout 600000
adb shell wm size 1920x1200; adb shell wm density 240
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1
adb logcat -c
shot() { sleep ${2:-5}; adb exec-out screencap -p > shots/$1.png; echo "shot $1"; }
start() { adb shell am start -W -n $P/.MainActivity --ez smoke true "$@" > /dev/null; }
adb shell am force-stop $P
start --ez seed true
shot 00_home 8
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell pm grant com.harsh.drivedeck android.permission.RECORD_AUDIO 2>/dev/null || true
adb shell cmd package set-home-activity $P/.MainActivity 2>/dev/null
for scr in SetupActivity QuickTagActivity RoadMapActivity ReviewActivity EventDetailActivity ClusterDetailActivity SettingsActivity RoadSettingsActivity AlertSettingsActivity CalibrationActivity DriveHistoryActivity AppsActivity ObdSetupActivity WidgetPickerActivity; do
  start --es open $scr
  shot "$scr" 6
  adb shell input keyevent KEYCODE_BACK; sleep 1
done
# edit mode
start --es open SettingsActivity; sleep 3
adb shell am start -W -n $P/.MainActivity --ez edit true > /dev/null
shot 99_editmode 5
echo "===== CRASH BUFFER ====="
adb logcat -d -b crash
echo "===== END CRASH ====="
adb logcat -d | grep -E "E AndroidRuntime|W System.err" | head -80
