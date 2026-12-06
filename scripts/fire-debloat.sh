#!/bin/bash
# Fire TV (Fire OS 7): turns off Amazon's telemetry, ads and unused apps, and speeds up animations.
# Only `pm disable-user --user 0`: nothing is uninstalled, and --restore turns everything back on.
# Never touches the launcher, settings, setup, input, Bluetooth/remote, OTA updates, Wi-Fi, Alexa or live TV.
#
#   scripts/fire-debloat.sh [--dry-run]     apply
#   scripts/fire-debloat.sh --restore       re-enable every package below, animations back to 1.0
#
# SERIAL (default 192.168.1.9:5555) and ADB (default the Android SDK's adb) can be set in the environment.
set -u

ADB=${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}
SERIAL=${SERIAL:-192.168.1.9:5555}
MODE=apply
[ "${1:-}" = "--restore" ] && MODE=restore
[ "${1:-}" = "--dry-run" ] && MODE=dry

# Telemetry and logging (crash reports, metrics, log uploads)
TELEMETRY=(
  com.amazon.device.crashmanager
  com.amazon.client.metrics.api
  com.amazon.device.metrics
  com.amazon.tv.fw.metrics
  com.amazon.perfc
  com.amazon.device.logmanager
  com.amazon.dp.logger
  com.amazon.logan
  com.amazon.neo.minerva
  com.amazon.neo.minerva.logcat
  com.amazon.wirelessmetrics.service
)
# Ads, promotions, shopping and automatic content recognition
ADS=(
  com.amazon.tv.acr
  com.amazon.ftvads.deeplinking
  com.amazon.hybridadidservice
  com.amazon.shoptv.client
  com.amazon.shoptv.firetv.client
  com.amazon.sneakpeek
  com.amazon.media.recommendations
)
# Screensaver ads, Amazon's own music, photos, games and mini-TV app (none is used by Glance)
UNUSED=(
  com.amazon.ftv.screensaver
  com.amazon.bueller.photos
  com.amazon.bueller.music
  com.amazon.gamehub
  com.amazon.minitv.android.app
)

PACKAGES=("${TELEMETRY[@]}" "${ADS[@]}" "${UNUSED[@]}")

# Refused even if someone adds them above: the TV's own system pieces.
PROTECTED_RE='^(com\.amazon\.tv\.launcher|com\.amazon\.firehomestarter|com\.amazon\.tv\.settings|com\.amazon\.android\.settings|com\.amazon\.tv\.ime|com\.amazon\.fireinputdevices|com\.amazon\.device\.blepa|com\.amazon\.device\.bluetooth|com\.amazon\.tv\.oobe|com\.amazon\.device\.software\.ota|com\.amazon\.tv\.forcedotaupdater|com\.amazon\.venezia|com\.amazon\.alexa|com\.amazon\.tv\.livetv|com\.amazon\.tv\.devicecontrol|com\.amazon\.tv\.keypolicymanager|com\.amazon\.wifi|com\.amazon\.wifilocker)'

adb_() { "$ADB" -s "$SERIAL" "$@"; }

if ! adb_ get-state >/dev/null 2>&1; then
  echo "No ADB connection to $SERIAL" >&2
  exit 1
fi

if [ "$MODE" = restore ]; then
  for p in "${PACKAGES[@]}"; do
    out=$(adb_ shell pm enable --user 0 "$p" 2>&1 | tr -d '\r')
    echo "enable $p: $out"
  done
  adb_ shell settings put global window_animation_scale 1 >/dev/null
  adb_ shell settings put global transition_animation_scale 1 >/dev/null
  adb_ shell settings put global animator_duration_scale 1 >/dev/null
  echo "animations back to 1.0"
  exit 0
fi

# Animations: half the time everywhere (screens open and close faster; the Home press too).
if [ "$MODE" = apply ]; then
  adb_ shell settings put global window_animation_scale 0.5
  adb_ shell settings put global transition_animation_scale 0.5
  adb_ shell settings put global animator_duration_scale 0.5
fi

present=$(adb_ shell pm list packages | tr -d '\r' | sed 's/^package://')
ok=0; skipped=0; failed=0
for p in "${PACKAGES[@]}"; do
  if [[ $p =~ $PROTECTED_RE ]]; then echo "refused (protected): $p"; failed=$((failed+1)); continue; fi
  if ! grep -qx "$p" <<<"$present"; then skipped=$((skipped+1)); continue; fi
  if [ "$MODE" = dry ]; then echo "would disable: $p"; ok=$((ok+1)); continue; fi
  out=$(adb_ shell pm disable-user --user 0 "$p" 2>&1 | tr -d '\r')
  if [[ $out == *disabled* ]]; then ok=$((ok+1)); else echo "not disabled $p: $out"; failed=$((failed+1)); fi
done
[ "$MODE" = apply ] && adb_ shell am kill-all >/dev/null 2>&1
echo "disabled: $ok, not installed: $skipped, failed: $failed"
