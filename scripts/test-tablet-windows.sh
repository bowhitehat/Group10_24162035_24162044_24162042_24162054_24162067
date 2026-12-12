#!/usr/bin/env bash
set -euo pipefail
mkdir -p tablet-results
collect() {
  adb exec-out screencap -p > tablet-results/final-screen.png || true
  adb shell uiautomator dump /sdcard/tablet-window.xml || true
  adb pull /sdcard/tablet-window.xml tablet-results/ || true
  adb logcat -d > tablet-results/logcat.txt || true
  adb shell dumpsys activity activities > tablet-results/activities.txt || true
  adb pull /sdcard/Android/data/vn.edu.course.helloworld.tv4review/files/adaptive tablet-results/ || true
  adb pull /sdcard/Android/data/vn.edu.course.helloworld.tv4review/files/tv4-window-review tablet-results/ || true
}
trap collect EXIT
adb shell wm size 1920x2200
adb shell wm density 320
adb shell settings put system font_scale 1.0
adb shell settings put secure show_ime_with_hard_keyboard 1
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e tv4Integration true -e windowLanguage en -e windowDark true -e class vn.edu.course.helloworld.AdaptiveNavigationTest,vn.edu.course.helloworld.CollaborationWindowTest vn.edu.course.helloworld.tv4review.test/androidx.test.runner.AndroidJUnitRunner | tee tablet-results/instrumentation.txt
grep -q 'OK (6 tests)' tablet-results/instrumentation.txt
if grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|Process crashed|AssumptionViolated' tablet-results/instrumentation.txt; then exit 1; fi
