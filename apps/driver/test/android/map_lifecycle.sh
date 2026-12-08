#!/usr/bin/env bash
set -euo pipefail
package=br.fairgo.driver
activity="$package/.MainActivity"
adb install -r build/map-probe.apk
adb shell am force-stop "$package"
adb logcat -b crash -c
adb shell am start -W -n "$activity"
sleep 4
pid=$(adb shell pidof -s "$package" | tr -d '\r')
test -n "$pid"

wait_label() {
  for _ in {1..8}; do
    adb shell uiautomator dump /sdcard/map-probe.xml >/dev/null
    if adb shell cat /sdcard/map-probe.xml | grep -F "$1" >/dev/null; then return; fi
    sleep 1
  done
  echo "Controle esperado ausente: $1" >&2
  return 1
}
memory() {
  adb shell dumpsys meminfo "$package" | grep -E 'TOTAL PSS|TOTAL +[0-9]' | head -n 3
}
wait_label 'Obter localização'
memory
for cycle in 1 2 3; do
  adb shell input swipe 220 400 90 420 350
  adb shell input keyevent KEYCODE_HOME
  sleep 1
  adb shell am start -W -n "$activity"
  adb shell input keyevent KEYCODE_SLEEP
  sleep 2
  adb shell input keyevent KEYCODE_WAKEUP
  adb shell wm dismiss-keyguard
  wait_label 'Obter localização'
  adb shell input keyevent KEYCODE_BACK
  wait_label 'Mapa desmontado'
  adb shell input keyevent KEYCODE_BACK
  wait_label 'Obter localização'
  test "$(adb shell pidof -s "$package" | tr -d '\r')" = "$pid"
  echo "Ciclo $cycle concluído"
  memory
done
if adb logcat -b crash -d | grep -F "$package" >/dev/null; then
  echo "Falha do processo cartográfico" >&2
  exit 1
fi
