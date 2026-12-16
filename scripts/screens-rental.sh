#!/bin/bash
# Real screenshots of XIRMO Rental (emulator, debug build + sample rent). Output: shots/r_*.png
set -x
mkdir -p shots
APK=$(ls app/build/outputs/apk/rental/debug/*.apk | head -1)
PKG=so.xirmo.rental
adb install -r -g "$APK"
for s in rlink rmain rmenu; do
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/so.xirmo.auto.MainActivity --es demo $s
  sleep 7
  adb exec-out screencap -p > shots/r_$s.png
done
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/so.xirmo.auto.MainActivity --es demo rmain; sleep 6
adb shell input swipe 540 1800 540 600 300; sleep 2; adb exec-out screencap -p > shots/r_rmain2.png
ls -la shots
