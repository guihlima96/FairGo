#!/usr/bin/env bash
set -euo pipefail
package=br.fairgo.driver
activity="$package/.MainActivity"
restore_apk="${1:-build/instrumentation-target.apk}"
dump_xml=/sdcard/map-probe.xml
restored=0

restore_target() {
  adb shell rm -f "$dump_xml" >/dev/null 2>&1 || true
  if [[ "$restored" -eq 0 ]]; then
    if [[ ! -f "$restore_apk" ]]; then
      echo "APK de restauração ausente: $restore_apk" >&2
      return 1
    fi
    if ! adb install -r "$restore_apk"; then
      echo "Falha em adb install ao restaurar APK alvo: $restore_apk" >&2
      return 1
    fi
    restored=1
  fi
}

cleanup() {
  local status=$?
  if ! restore_target; then
    echo "Falha ao restaurar APK alvo: $restore_apk" >&2
    exit 1
  fi
  exit "$status"
}
trap cleanup EXIT

test -f "$restore_apk"
adb install -r build/map-probe.apk
adb shell am force-stop "$package"
adb logcat -b crash -c
adb shell am start -W -n "$activity" >/dev/null

# Use effective screen resolution (Override size takes precedence over Physical size).
size=$(adb shell wm size | tr -d '\r' | awk -F': ' '/Override size/ {s=$2} /Physical size/ && !s {s=$2} END {print s}')
width=${size%x*}
height=${size#*x}
test -n "$width" && test -n "$height"
x1=$((width * 60 / 100))
y1=$((height * 45 / 100))
x2=$((width * 30 / 100))
y2=$((height * 50 / 100))
zx=$((width * 50 / 100))
zy=$((height * 45 / 100))

dump_ui() {
  adb shell rm -f "$dump_xml" >/dev/null 2>&1 || true
  adb shell uiautomator dump "$dump_xml" >/dev/null 2>&1
  adb shell cat "$dump_xml" 2>/dev/null
}

wait_label() {
  local expected="$1"
  for _ in {1..15}; do
    if dump_ui | grep -F "$expected" >/dev/null; then
      return 0
    fi
    sleep 1
  done
  echo "Controle esperado ausente: $expected" >&2
  return 1
}

read_camera() {
  dump_ui | grep -oE 'camera=[-0-9.,pending]+' | head -n 1
}

wait_camera_ready() {
  for _ in {1..15}; do
    local cam
    cam=$(read_camera || true)
    if [[ -n "$cam" && "$cam" != "camera=pending" ]]; then
      echo "$cam"
      return 0
    fi
    sleep 1
  done
  echo "Câmera inicial não estabilizou" >&2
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
  local label="$1"
  local current_pid
  sleep 3
  current_pid=$(adb shell pidof -s "$package" | tr -d '\r')
  echo "[$label] PID=$current_pid"
  adb shell dumpsys meminfo "$package" | grep -E 'Native Heap|Dalvik Heap|EGL mtrack|GL mtrack|TOTAL PSS|TOTAL +[0-9]' | head -n 8
}

wait_label 'Obter localização'
pid=$(adb shell pidof -s "$package" | tr -d '\r')
test -n "$pid"
cam_initial=$(wait_camera_ready)
echo "Câmera inicial: $cam_initial"
memory "inicial"

for cycle in 1 2 3 4 5; do
  cam_before=$(wait_camera_ready)
  # Pan gesture + double-tap zoom gesture inside the map surface.
  adb shell input swipe "$x1" "$y1" "$x2" "$y2" 350
  adb shell input tap "$zx" "$zy"
  adb shell input tap "$zx" "$zy"
  cam_after=""
  for _ in {1..8}; do
    cam_after=$(read_camera || true)
    if [[ -n "$cam_after" && "$cam_after" != "camera=pending" && "$cam_after" != "$cam_before" ]]; then
      break
    fi
    sleep 1
  done
  if [[ -z "$cam_after" || "$cam_after" == "camera=pending" || "$cam_after" == "$cam_before" ]]; then
    echo "Gestos de arraste/zoom não alteraram a câmera no ciclo $cycle ($cam_before -> $cam_after)" >&2
    exit 1
  fi
  echo "Ciclo $cycle gestos comprovados: $cam_before -> $cam_after"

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
  memory "ciclo-$cycle"
done

if adb logcat -b crash -d | grep -F "$package" >/dev/null; then
  echo "Falha do processo cartográfico" >&2
  exit 1
fi

restore_target
