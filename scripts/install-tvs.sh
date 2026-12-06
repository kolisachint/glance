#!/usr/bin/env bash
# Build or install an APK to one or more Google TV / Android TV / Fire TV devices.
set -uo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
APK=''
IPS_FILE="$ROOT/scripts/tvs.txt"
UNINSTALL=()
IPS=()
usage() {
  echo "Usage: $0 [--apk FILE] [--ips-file FILE] [--uninstall PACKAGE] [IP ...]" >&2
}
while (($#)); do
  case "$1" in
    --apk) (($# >= 2)) || { usage; exit 2; }; APK=$2; shift 2 ;;
    --ips-file) (($# >= 2)) || { usage; exit 2; }; IPS_FILE=$2; shift 2 ;;
    --uninstall) (($# >= 2)) || { usage; exit 2; }; UNINSTALL+=("$2"); shift 2 ;;
    -h|--help) usage; exit 0 ;;
    -*) usage; exit 2 ;;
    *) IPS+=("$1"); shift ;;
  esac
done
command -v adb >/dev/null || { echo 'install: adb not found on PATH' >&2; exit 2; }
if [[ -z "$APK" ]]; then
  (cd "$ROOT" && ./build.sh) || exit $?
  APK="$ROOT/Glance.apk"
elif [[ "$APK" != /* ]]; then
  APK="$PWD/$APK"
fi
[[ -f "$APK" ]] || { echo "install: APK not found: $APK" >&2; exit 2; }

# Explicit IPs take precedence. Otherwise read config lines, then discover ADB mDNS endpoints.
if ((${#IPS[@]} == 0)) && [[ -f "$IPS_FILE" ]]; then
  while IFS= read -r line || [[ -n "$line" ]]; do
    line=${line%%#*}; line=${line//[$'\t\r ']/}
    [[ -n "$line" ]] && IPS+=("$line")
  done < "$IPS_FILE"
fi
if ((${#IPS[@]} == 0)); then
  while IFS= read -r line; do
    [[ "$line" == *'_adb-tls-connect._tcp'* ]] || continue
    read -r -a fields <<< "$line"
    last=${fields[${#fields[@]}-1]}
    if [[ "$last" == *:* ]]; then
      IPS+=("$last")
    elif ((${#fields[@]} >= 4)); then
      IPS+=("${fields[${#fields[@]}-2]%\.}:$last")
    fi
  done < <(adb mdns services 2>/dev/null)
fi
((${#IPS[@]})) || { echo 'install: no TVs found; pass IPs, configure scripts/tvs.txt, or enable adb mdns discovery' >&2; exit 1; }

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
install_one() {
  local target=$1 logfile=$2 pkg result=0
  {
    echo "[$target] connecting"
    adb connect "$target"
    if [[ "$target" == *:* ]]; then serial=$target; else serial="$target:5555"; fi
    for pkg in "${UNINSTALL[@]}"; do
      adb -s "$serial" uninstall "$pkg" || result=1
    done
    adb -s "$serial" install -r "$APK" || result=1
    # Fire TV: the Home-button service needs WRITE_SECURE_SETTINGS (granted here) and is put on the list; the app is
    # started once so the service binds (a force-stopped app gets no boot broadcast).
    if [[ "$(adb -s "$serial" shell getprop ro.product.manufacturer 2>/dev/null | tr -d '\r')" == "Amazon" ]]; then
      adb -s "$serial" shell pm grant io.glance.tv android.permission.WRITE_SECURE_SETTINGS || result=1
      adb -s "$serial" shell "settings put secure enabled_accessibility_services io.glance.tv/io.glance.tv.FireHomeService" || result=1
      adb -s "$serial" shell settings put secure accessibility_enabled 1 || result=1
      adb -s "$serial" shell am start -n io.glance.tv/.SettingsActivity >/dev/null 2>&1 || true
    fi
    if ((result == 0)); then echo "[$target] SUCCESS"; else echo "[$target] FAILED"; fi
  } >"$logfile" 2>&1
  return "$result"
}
pids=(); targets=(); i=0
for target in "${IPS[@]}"; do
  logfile="$tmp/$i.log"
  install_one "$target" "$logfile" & pids+=("$!"); targets+=("$target"); i=$((i + 1))
done
status=0
for i in "${!pids[@]}"; do
  if wait "${pids[$i]}"; then :; else status=1; fi
  cat "$tmp/$i.log"
done
exit "$status"
