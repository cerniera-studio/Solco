#!/usr/bin/env bash
# Posa (20 Dec 2026), end to end: Solco as the real wallpaper under Banco (the Kit's audit home screen), with
# Fold Widgets' Live mode on. Widgets are placed, moved and cleared, and the grain must settle round them each
# time and come to rest. Photographs and the log go to the release.
set -u
S=com.fergusonconsultancy.solco; FW=com.fergusonconsultancy.foldwidgets; B=com.cerniera.banco
BF=/sdcard/Android/data/$B/files; SEQ=0; BAD=0
fail() { echo "::error::Posa: $*" | tee -a posa.txt; BAD=1; }
say() { echo "$*" | tee -a posa.txt; }
q() { local a out=""; for a in "$@"; do out="$out '${a//\'/}'"; done; printf '%s' "$out"; }
adb root >/dev/null 2>&1; sleep 3; adb wait-for-device
for a in Solco.apk FoldWidgets.apk banco-debug.apk; do adb install -r -g $a >/dev/null 2>&1 && say "installed $a" || fail "could not install $a"; done
adb shell appops set $FW MANAGE_EXTERNAL_STORAGE allow
adb logcat -G 8M; adb logcat -c; (adb logcat -v time > posa-all.txt) &
# Live mode, switched on until Fold Widgets says it is on: on API 35 a busy emulator sometimes never starts the
# service from the first switch, and then every page below "never settles" (24 and 25 Dec 2026)
live=0
for try in 1 2 3 4 5 6; do
  adb shell settings put secure enabled_accessibility_services $FW/$FW.LiveService
  adb shell settings put secure accessibility_enabled 1
  for i in $(seq 1 15); do adb logcat -d -s FoldWidgets:I | grep -q "Live mode on" && { live=1; break; }; sleep 1; done
  [ $live = 1 ] && { say "ok: Live mode on, switch $try"; break; }
  adb shell settings put secure accessibility_enabled 0; adb shell settings delete secure enabled_accessibility_services >/dev/null
  adb shell am force-stop $FW; sleep 3
done
[ $live = 1 ] || fail "Fold Widgets' Live mode never came on in this emulator, so nothing below can settle"
adb shell appwidget grantbind --package $B --user 0
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher >/dev/null 2>&1
adb shell cmd package set-home-activity --user 0 $B/.Bench

prefs() { # style finish extra
  # Forty-seven days of real-looking use, so Tronco's trunk fills the glass as it does on the phone
  local rec; rec=$(python3 - <<'PY'
import datetime, random
random.seed(5); t = datetime.date.today(); m = []; hr = []
for i in range(47):
    d = t - datetime.timedelta(days=46 - i); a = [0] * 24
    for x in range(24): a[x] = random.randint(15, 55) if x in (7, 8, 12, 13, 19, 20, 21, 22) else random.randint(0, 6) if 9 <= x <= 18 else 0
    k = random.uniform(.2, 1); a = [int(v * k) for v in a]; m.append(f"{d}={sum(a)}"); hr.append(f"{d}=" + ",".join(map(str, a)))
print('<string name="growth">' + ";".join(m) + '</string><string name="growth_h">' + ";".join(hr) + '</string>')
PY
)
  printf '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><string name="style">%s</string><string name="finish">%s</string><string name="growth_start">%s</string>%s%s</map>\n' "$1" "$2" "$(date -d '-46 days' +%F)" "$rec" "${3:-}" > solco.xml
  adb push solco.xml /data/local/tmp/solco.xml >/dev/null; adb shell chmod 644 /data/local/tmp/solco.xml
  adb shell am force-stop $S
  adb shell run-as $S mkdir -p shared_prefs; adb shell run-as $S cp /data/local/tmp/solco.xml shared_prefs/solco.xml
}
# Closing Solco makes Android drop it as the wallpaper, so it is set again after every change
wear() {
  prefs "$@"
  adb shell am start -a android.service.wallpaper.CHANGE_LIVE_WALLPAPER --ecn android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT $S/.SolcoWallpaperService >/dev/null
  sleep 8; tap_text "Set wallpaper" || fail "no Set wallpaper button"
  sleep 2; tap_text "Home and lock screens" || tap_text "Home screen" || true
  sleep 4; adb shell input keyevent KEYCODE_HOME; sleep 2
  adb shell dumpsys wallpaper | grep -q SolcoWallpaperService || fail "Solco isn't the wallpaper"
}
# Banco has no pages to swipe, so nothing tells Live mode that the page changed: leaving home and coming back does
nudge() { adb shell am start -W -n $FW/.SettingsActivity >/dev/null 2>&1; sleep 1; adb shell input keyevent KEYCODE_HOME; sleep 1; }
cmd() {
  SEQ=$((SEQ + 1)); adb shell "$(q am start -n $B/.Bench --es seq $SEQ "$@")" >/dev/null
  for i in $(seq 1 40); do adb shell "[ -f $BF/done-$SEQ ]" && break; sleep 0.5; done
}
shot() { adb exec-out screencap -p > "shot-posa-$1.png"; }
tap_text() {
  local b; for i in 1 2 3 4; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    b=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -iE "(text|content-desc)=\"$1\"" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$b" ]; then set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); return 0; fi; sleep 1
  done; return 1
}
mark() { adb logcat -c; }
# Waits for Solco to say it has settled round $1 widgets and come to rest
settled() { # count what
  local l=""
  for i in $(seq 1 30); do
    l=$(adb logcat -d -v time -s Solco:D FoldWidgets:D)
    if echo "$l" | grep -q "Posa: .* settles round $1 on" && echo "$l" | sed -n "/settles round $1 on/,\$p" | grep -q "Posa: at rest"; then
      say "ok: $2"; echo "$l" | grep -E "Places:|Posa:|still saved" | sed 's/^/    /' | tee -a posa.txt; return 0; fi
    sleep 0.5
  done
  fail "$2: never settled round $1"; echo "$l" | tail -25 | tee -a posa.txt
  return 1
}

adb shell wm size 1080x2520; adb shell wm density 420; sleep 4
wear TRONCO CARBONIO
cmd --es cmd providers; adb pull $BF/providers.txt . >/dev/null
P() { grep -m1 "$1" providers.txt | cut -f1; }
MU=$(P "/.MusicSmall"); WE=$(P "/.WeatherSmall"); AG=$(P "/.AgendaLarge"); MO=$(P "/.MonthLarge")
say "widgets: $MU $WE $AG $MO"

COVER1="music|$MU|25|77|362|182;agenda|$AG|25|629|255|202"; COVER2="weather|$WE|148|115|238|240;month|$MO|25|619|246|216"
MAIN1="music|$MU|37|62|315|187;agenda|$AG|450|553|247|191"; MAIN2="month|$MO|45|449|240|241;weather|$WE|420|100|270|233"
pages() { # style shape page1 page2; counts the widgets each page asks for
  local n1 n2; n1=$(echo "$3" | tr ";" "\n" | grep -c "|"); n2=$(echo "$4" | tr ";" "\n" | grep -c "|")
  cmd --es cmd clear; nudge; sleep 3; shot "$1-$2-none"
  mark; cmd --es cmd place --es spec "$3"; nudge; settled $n1 "$1 $2, first page"; sleep 3; shot "$1-$2-page1"
  mark; cmd --es cmd place --es spec "$4"; nudge; settled $n2 "$1 $2, second page"; sleep 3; shot "$1-$2-page2"
  mark; cmd --es cmd clear; nudge; settled 0 "$1 $2, a page with none"; sleep 1; shot "$1-$2-cleared"
  # Nothing may move once at rest
  mark; nudge; sleep 5; adb logcat -d -s Solco:I | grep -q "settles round" && fail "$1 $2: stirred with nothing changed"
}
pages Tronco cover "$COVER1" "$COVER2"
# The lock screen: home while locked, settled again once the home screen is back
cmd --es cmd place --es spec "$COVER1"; nudge; sleep 5
adb shell locksettings set-pin 1234 >/dev/null
mark; adb shell input keyevent KEYCODE_SLEEP; sleep 4; adb shell input keyevent KEYCODE_WAKEUP; sleep 3; shot Tronco-cover-locked
adb shell wm dismiss-keyguard; sleep 2; adb shell input text 1234; adb shell input keyevent KEYCODE_ENTER; settled 2 "Tronco, after unlocking"
adb shell locksettings clear --old 1234 >/dev/null
# Off in Settings: nothing settles
wear TRONCO CARBONIO '<boolean name="posa" value="false" />'; mark; cmd --es cmd place --es spec "$COVER2"; nudge; sleep 5
adb logcat -d -s Solco:I | grep -q "settles round 2" && fail "settled with the setting off" || say "ok: off means off"

wear STAGIONE VISCONTI; pages Stagione cover "$COVER1" "$COVER2"
adb shell wm size 1968x2184; sleep 5; adb shell input keyevent KEYCODE_HOME; sleep 3
pages Stagione main "$MAIN1" "$MAIN2"
wear TRONCO NOTTE; pages Tronco main "$MAIN1" "$MAIN2"
adb shell wm size 2520x1080; sleep 5; adb shell input keyevent KEYCODE_HOME; sleep 3
pages Tronco cover-turned "music|$MU|48|41|346|214;agenda|$AG|652|41|250|247" "weather|$WE|67|41|250|247"
wear ORBITA VISCONTI; mark; cmd --es cmd place --es spec "weather|$WE|67|41|250|247"; nudge; sleep 5
adb logcat -d -s Solco:I | grep -q "settles round" && fail "Orbita settled; only Tronco and Stagione should" || say "ok: Orbita is left as it was"
# Velatura (24 Dec 2026), in the wallpaper itself: under an overcast, the glaze is turned off in Settings and the
# disc must be seen gliding clear on the way home, then gliding back under the cloud when it is turned on again
adb shell wm size 1080x2520; sleep 3
wear ORBITA VISCONTI "<boolean name=\"notturno\" value=\"false\" /><string name=\"wx\">0:0:3:100:3:250:$(date +%s):0</string>"; cmd --es cmd clear; nudge; sleep 3; shot velatura-overcast
flip() { # what it should say, name
  adb shell am start -W -n $S/.SettingsActivity >/dev/null; sleep 5
  local b=""; for i in $(seq 1 14); do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    b=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep 'text="Velatura"' | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    # Well clear of the foot, so the tap lands on the switch and not on the gesture bar (24 Dec: it missed there)
    [ -n "$b" ] && [ "$(echo $b | cut -d' ' -f4)" -lt 2150 ] && break; adb shell input swipe 8 1800 8 1300 400; sleep 1; done
  [ -z "$b" ] && { fail "no Velatura in Solco's settings"; return; }
  set -- "$1" "$2" $b; adb shell input tap 940 $(( ($4 + $6) / 2 + 40 )); sleep 1; shot "velatura-$2-setting"
  mark; adb shell input keyevent KEYCODE_HOME
  for i in 1 2 3 4 5; do shot "velatura-$2-$i"; done; sleep 3; shot "velatura-$2-rest"
  adb logcat -d -s Solco:I | grep "Velatura: cloud $1" | tee -a posa.txt | grep -q . && say "ok: Velatura glides, $2" || fail "Velatura did not glide, $2"
}
flip "100% to 0%" lifts; flip "0% to 100%" closes
# The setting, as it reads with Live mode on and off
adb shell wm size 1080x2520; sleep 3; wear TRONCO CARBONIO
adb shell am start -W -n $S/.SettingsActivity >/dev/null; sleep 6
for i in $(seq 1 14); do adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -q "Settles round your widgets" && break; adb shell input swipe 8 1800 8 900 300; sleep 1; done
adb shell cat /sdcard/ui.xml | grep -q "Settles round your widgets" || fail "no setting in Solco's settings"
adb shell cat /sdcard/ui.xml | grep -qE "Waiting for Live mode|Needs the latest" && fail "the setting says Live mode is missing, and it is on"
adb shell input swipe 8 1500 8 1000 400; sleep 1
shot settings
adb logcat -b crash -d > posa-crash.txt; grep -qE "$S|$FW" posa-crash.txt && { fail "a crash"; head -40 posa-crash.txt; }
exit $BAD
