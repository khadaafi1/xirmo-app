#!/bin/bash
# Real screenshots of XIRMO Rental (emulator, debug build + sample rent). Output: shots/r_*.png
set -x
mkdir -p shots
APK=$(ls app/build/outputs/apk/rental/debug/*.apk | head -1)
PKG=so.xirmo.rental
adb install -r -g "$APK"
adb shell settings put global hide_error_dialogs 1 || true
adb shell am force-stop com.google.android.apps.nexuslauncher || true
close_dlg() { adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true; sleep 1; }
for s in rlink rmain rmenu; do
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/so.xirmo.auto.MainActivity --es demo $s
  sleep 7
  close_dlg; adb exec-out screencap -p > shots/r_$s.png
done
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/so.xirmo.auto.MainActivity --es demo rmain; sleep 6
adb shell input swipe 540 1800 540 600 300; sleep 2; close_dlg; adb exec-out screencap -p > shots/r_rmain2.png
ls -la shots
