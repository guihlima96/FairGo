#!/usr/bin/env bash
set -euo pipefail
package=br.fairgo.driver
activity="$package/.MainActivity"
restore_apk="${1:-build/instrumentation-target.apk}"
dump_xml=/sdcard/map-probe.xml

cleanup() {
  adb shell rm -f "$dump_xml" >/dev/null 2>&1 || true
  if [[ -f "$restore_apk" ]]; then
    adb install -r "$restore_apk" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

adb install -r build/map-probe.apk
adb shell am force-stop "$package"
adb logcat -b crash -c
adb shell am start -W -n "$activity" >/dev/null

# Compute pan/zoom coordinates proportionally to screen resolution.
size=$(adb shell wm size | awk -F': ' '/Physical size/ {print $2}' | tr -d '\r')
width=${size%x*}
height=${size#*x}
test -n "$width" && test -n "$height"
x1=$((width * 60 / 100))
y1=$((height * 45 / 100))
x2=$((width * 30 / 100))
y2=$((height * 50 / 100))
zx=$((width * 50 / 100))
zy=$((height * 45 / 100))

wait_label() {
  local expected="$1"
  for _ in {1..15}; do
    adb shell rm -f "$dump_xml" >/dev/null 2>&1 || true
    if adb shell uiautomator dump "$dump_xml" >/dev/null 2>&1; then
      if adb shell cat "$dump_xml" 2>/dev/null | grep -F "$expected" >/dev/null; then
        return 0
      fi
    fi
    sleep 1
  done
  echo "Controle esperado ausente: $expected" >&2
  return 1
}

wait_wakefulness() {
  local expected="$1"
  for _ in {1..10}; do
    if adb shell dumpsys power | grep -F "mWakefulness=$expected" >/dev/null; then
      return 0
    fi
    sleep 1
  done
  echo "Estado de energia esperado ausente: $expected" >&2
  return 1
}

memory() {
  local current_pid
  current_pid=$(adb shell pidof -s "$package" | tr -d '\r')
  echo "PID=$current_pid"
  adb shell dumpsys meminfo "$package" | grep -E 'TOTAL PSS|TOTAL +[0-9]' | head -n 3
}

wait_label 'Obter localização'
pid=$(adb shell pidof -s "$package" | tr -d '\r')
test -n "$pid"
memory

for cycle in 1 2 3; do
  # Pan gesture + double-tap zoom gesture in map area.
  adb shell input swipe "$x1" "$y1" "$x2" "$y2" 350
  adb shell input tap "$zx" "$zy"
  adb shell input tap "$zx" "$zy"

  # Pause and resume via HOME -> MainActivity.
  adb shell input keyevent KEYCODE_HOME
  sleep 1
  adb shell am start -W -n "$activity" >/dev/null
  wait_label 'Obter localização'

  # Lock and unlock with explicit wakefulness verification.
  adb shell input keyevent KEYCODE_SLEEP
  wait_wakefulness 'Asleep'
  adb shell input keyevent KEYCODE_WAKEUP
  adb shell wm dismiss-keyguard
  wait_wakefulness 'Awake'
  wait_label 'Obter localização'

  # Unmount and remount Flutter DriverMap platform view.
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
