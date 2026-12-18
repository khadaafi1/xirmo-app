#!/bin/bash
# Real screenshots of the companies' app on an emulator (debug build + sample data). Output: shots/*.png
set -x
mkdir -p shots
APK=$(ls app/build/outputs/apk/company/debug/*.apk | head -1)
PKG=so.xirmo.auto
adb install -r -g "$APK"
adb shell settings put global hide_error_dialogs 1 || true
adb shell cmd overlay enable com.android.internal.systemui.navbar.threebutton 2>/dev/null; sleep 3
adb shell am force-stop com.google.android.apps.nexuslauncher || true
close_dlg() { adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true; sleep 1; }
for perm in POST_NOTIFICATIONS RECEIVE_SMS READ_SMS READ_PHONE_STATE CALL_PHONE; do adb shell pm grant $PKG android.permission.$perm 2>/dev/null; done
for s in home waiting select pay customers profile add send history bundles login; do
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity --es demo $s
  sleep 7
  close_dlg; adb exec-out screencap -p > shots/$s.png
done
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es demo home; sleep 6
adb shell input swipe 540 1700 540 500 300; sleep 2; close_dlg; adb exec-out screencap -p > shots/home2.png
# swipe a waiting card halfway (finger still down) to show the Send / Reject colours
for dir in right left; do
  adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es demo waiting; sleep 6
  if [ $dir = right ]; then X1=250; X2=650; else X1=850; X2=450; fi
  adb shell input motionevent DOWN $X1 1150; sleep 0.3
  for x in $(seq $X1 $(( (X2-X1)/8 )) $X2); do adb shell input motionevent MOVE $x 1150; done
  sleep 0.5; close_dlg; adb exec-out screencap -p > shots/swipe_$dir.png
  adb shell input motionevent CANCEL $X2 1150 2>/dev/null || true
done
# settings: Sound & display section
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es demo settings; sleep 7
adb shell input swipe 540 1800 540 700 400; sleep 2; adb exec-out screencap -p > shots/settings.png
# pay rent (changes the demo rental date, so near the end)
for d in rent rentsheet rentwait; do adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es demo $d; sleep 8; adb exec-out screencap -p > shots/$d.png; done
# big text mode (last: it stays on)
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es demo big; sleep 10
adb exec-out screencap -p > shots/big.png
# rent ended (last: it locks the demo app)
adb shell settings put system font_scale 1.0; adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es demo rentlock; sleep 9; adb exec-out screencap -p > shots/rentlock.png
ls -la shots
