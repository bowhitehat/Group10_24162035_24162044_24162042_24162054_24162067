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
run_test() {
  local name="$1" selector="$2"
  local output="tablet-results/${name}.txt"
  timeout 8m adb shell am instrument -w \
    -e tv4Integration true \
    -e windowLanguage en \
    -e windowDark true \
    -e class "$selector" \
    vn.edu.course.helloworld.tv4review.test/androidx.test.runner.AndroidJUnitRunner \
    | tee "$output" || return $?
  grep -q 'OK (1 test)' "$output" || return 1
  if grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|Process crashed|AssumptionViolated' "$output"; then return 1; fi
  return 0
}

# Keep the two requested tablet regressions isolated so a stalled Activity test
# cannot hide whether the resize or Collaboration landscape scenario completed.
resize_status=0
run_test resize "vn.edu.course.helloworld.AdaptiveNavigationTest#conversationSelectionAndDraftSurviveCompactExpandedResize" || resize_status=$?
adb exec-out screencap -p > tablet-results/resize-final-screen.png || true
# Test-only isolated application; do not carry an unfinished activity or
# compact display override into the independent landscape case.
adb shell am force-stop vn.edu.course.helloworld.tv4review
adb shell wm size 1920x2200
adb shell wm density 320
landscape_status=0
run_test landscape "vn.edu.course.helloworld.CollaborationWindowTest#landscapePollAndTaskKeepSaveReachableWithKeyboard" || landscape_status=$?
printf 'resize_exit=%s\nlandscape_exit=%s\n' "$resize_status" "$landscape_status" | tee tablet-results/status.txt
if (( resize_status != 0 || landscape_status != 0 )); then exit 1; fi
