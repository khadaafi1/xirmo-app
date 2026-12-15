#!/bin/bash
# Real screenshots of the companies' app on an emulator (debug build + sample data). Output: shots/*.png
set -x
mkdir -p shots
APK=$(ls app/build/outputs/apk/company/debug/*.apk | head -1)
PKG=so.xirmo.auto
adb install -r -g "$APK"
for perm in POST_NOTIFICATIONS RECEIVE_SMS READ_SMS READ_PHONE_STATE CALL_PHONE; do adb shell pm grant $PKG android.permission.$perm 2>/dev/null; done
for s in home waiting pay customers add send history bundles; do
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity --es demo $s
  sleep 7
  adb exec-out screencap -p > shots/$s.png
done
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es demo home; sleep 6
adb shell input swipe 540 1700 540 500 300; sleep 2; adb exec-out screencap -p > shots/home2.png
ls -la shots
