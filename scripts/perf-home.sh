#!/usr/bin/env bash
# Repeatable Fire TV Home launch and D-pad performance protocol.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APK="${1:-$ROOT/Glance.apk}"
DEVICE="${TV_DEVICE:-192.168.1.9:5555}"
ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
LOCK="/tmp/fmt-tv.lock"
PACKAGE="io.glance.tv"
ACTIVITY="io.glance.tv/.SettingsActivity"

# This protocol is deliberately Fire TV-only; never let an override target Sony.
if [[ "$DEVICE" != "192.168.1.9:5555" ]]; then
  echo "Refusing non-Fire-TV device: $DEVICE" >&2
  exit 2
fi
[[ -x "$ADB" ]] || { echo "adb not found: $ADB" >&2; exit 2; }
[[ -f "$APK" ]] || { echo "APK not found: $APK" >&2; exit 2; }
while ! mkdir "$LOCK" 2>/dev/null; do sleep 2; done
cleanup() { rmdir "$LOCK" 2>/dev/null || true; }
trap cleanup EXIT INT TERM

adb() { "$ADB" -s "$DEVICE" "$@"; }
adb get-state >/dev/null
printf 'APK_SHA256='
shasum -a 256 "$APK" | awk '{print $1}'
adb install -r "$APK" >/dev/null
# A fresh install is recompiled in the background; let that finish so it does not count as jank.
adb shell cmd package compile -m speed -f "$PACKAGE" >/dev/null 2>&1 || true

# Force-stop each time, show Fire OS launcher, then use the real in-app route.
starts=()
totals=()
for run in 1 2 3 4 5; do
  adb shell am force-stop "$PACKAGE"
  adb shell input keyevent KEYCODE_HOME
  sleep 1
  adb logcat -c
  start_output="$(adb shell am start -W -n "$ACTIVITY" -c android.intent.category.LEANBACK_LAUNCHER)"
  total="$(printf '%s\n' "$start_output" | sed -n 's/^TotalTime: //p' | tail -1 | tr -d '\r')"
  [[ "$total" =~ ^[0-9]+$ ]] || { echo "missing am start TotalTime on run $run" >&2; exit 1; }
  sleep 4
  displayed="$(adb logcat -d -v brief | python3 -c '
import re,sys
s=sys.stdin.read(); b=chr(92)
pattern="Displayed io"+b+".glance"+b+".tv/"+b+".FireHomeActivity: "+b+"+((?:[0-9]+s)?[0-9]+ms)"
m=re.search(pattern,s)
if not m: sys.exit(1)
parts=re.fullmatch("([0-9]+s)?([0-9]+)ms",m.group(1))
sec=int(parts.group(1)[:-1])*1000 if parts.group(1) else 0
print(sec+int(parts.group(2)))
')" || { echo "missing FireHomeActivity Displayed on run $run" >&2; exit 1; }
  starts+=("$displayed")
  totals+=("$total")
  printf 'cold_run_%s displayed_ms=%s total_ms=%s\n' "$run" "$displayed" "$total"
done

# Keep the fifth launch alive; let the rows load (network data) before the burst; clear only gfxinfo's aggregated stats.
sleep "${PERF_SETTLE:-15}"
[[ -n "$(adb shell pidof "$PACKAGE:home" | tr -d '\r')" ]] || { echo "Home process not running" >&2; exit 1; }
adb shell dumpsys gfxinfo "$PACKAGE:home" reset >/dev/null
# Device-side loop avoids per-event host/ADB startup jitter. Events are 120ms apart.
adb shell 'i=0; while [ "$i" -lt 40 ]; do input keyevent KEYCODE_DPAD_RIGHT; sleep 0.12; i=$((i+1)); done; i=0; while [ "$i" -lt 10 ]; do input keyevent KEYCODE_DPAD_DOWN; sleep 0.12; i=$((i+1)); done'
sleep 2
gfx="$(adb shell dumpsys gfxinfo "$PACKAGE:home")"
metrics="$(printf '%s\n' "$gfx" | python3 -c '
import re,sys
s=sys.stdin.read(); b=chr(92)
section=s.split("Profile data in ms:",1)[0]
def field(pattern):
    m=re.search(pattern,section)
    if not m: raise SystemExit("missing gfxinfo field: "+pattern)
    return m.group(1)
frames=field("Total frames rendered:"+b+"s*("+b+"d+)")
jank=field("Janky frames:"+b+"s*"+b+"d+"+b+"s*"+b+"(([0-9.]+)%"+b+")")
values=[field(str(p)+"th percentile:"+b+"s*([0-9]+)ms") for p in (50,90,95,99)]
print(frames,jank,*values)
')" || { echo "could not parse gfxinfo aggregated metrics" >&2; exit 1; }
read -r frames jank p50 p90 p95 p99 <<<"$metrics"
read -r med_display med_total <<<"$(python3 - "${starts[*]}" "${totals[*]}" <<'PY'
import statistics,sys
for arg in sys.argv[1:]:
    print(int(statistics.median(map(int,arg.split()))),end=' ')
print()
PY
)"
printf 'summary median_displayed_ms=%s median_total_ms=%s dpad_frames=%s janky_pct=%s p50_ms=%s p90_ms=%s p95_ms=%s p99_ms=%s\n' \
  "$med_display" "$med_total" "$frames" "$jank" "$p50" "$p90" "$p95" "$p99"
