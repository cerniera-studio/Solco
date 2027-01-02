#!/usr/bin/env bash
# Solco as the real wallpaper, on a real home screen: Banco, the Kit's audit one, which is plain ground. Velatura's
# glaze gliding there (24 Dec 2026), and Scia's water and Crinale's week as they lie at home and on the lock screen
# (25 Dec 2026). It was Posa's walk until Posa went with the two styles it served. Photographs and the log go to the release.
set -u
S=com.fergusonconsultancy.solco; B=com.cerniera.banco
BF=/sdcard/Android/data/$B/files; SEQ=0; BAD=0
fail() { echo "::error::Home: $*" | tee -a home.txt; BAD=1; }
say() { echo "$*" | tee -a home.txt; }
q() { local a out=""; for a in "$@"; do out="$out '${a//\'/}'"; done; printf '%s' "$out"; }
adb root >/dev/null 2>&1; sleep 3; adb wait-for-device
for a in Solco.apk banco-debug.apk; do adb install -r -g $a >/dev/null 2>&1 && say "installed $a" || fail "could not install $a"; done
adb logcat -G 8M; adb logcat -c; (adb logcat -v time > home-all.txt) &
adb shell appwidget grantbind --package $B --user 0
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher >/dev/null 2>&1
adb shell cmd package set-home-activity --user 0 $B/.Bench

prefs() { # style finish extra
  printf '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><string name="style">%s</string><string name="finish">%s</string>%s</map>\n' "$1" "$2" "${3:-}" > solco.xml
  adb push solco.xml /data/local/tmp/solco.xml >/dev/null; adb shell chmod 644 /data/local/tmp/solco.xml
  adb shell am force-stop $S
  adb shell run-as $S mkdir -p shared_prefs; adb shell run-as $S cp /data/local/tmp/solco.xml shared_prefs/solco.xml
}
# Closing Solco makes Android drop it as the wallpaper, so it is set again after every change
wear() {
  local BUILT=$1; case $1 in TRONCO) BUILT=CRINALE;; STAGIONE) BUILT=SCIA;; esac
  prefs "$@"
  adb shell am start -a android.service.wallpaper.CHANGE_LIVE_WALLPAPER --ecn android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT $S/.SolcoWallpaperService >/dev/null
  # The system's own picker is sometimes slow to open here, whatever the style (2 Jan 2027): asked once more before it counts
  sleep 8; tap_text "Set wallpaper" || { say "note: the picker was slow to open for $1; asked again"
    adb shell am start -a android.service.wallpaper.CHANGE_LIVE_WALLPAPER --ecn android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT $S/.SolcoWallpaperService >/dev/null; sleep 12; tap_text "Set wallpaper" || fail "no Set wallpaper button"; }
  sleep 2; tap_text "Home and lock screens" || tap_text "Home screen" || true
  sleep 4; adb shell input keyevent KEYCODE_HOME; sleep 2
  adb shell dumpsys wallpaper | grep -q SolcoWallpaperService || fail "Solco isn't the wallpaper"
  # On Android 13 this emulator sometimes gives a newly set wallpaper no surface until the screen has been off and on
  # (25 Dec 2026: Solco's threads all idle; Scia and Crinale alike, never on Android 15). Said, so it is never hidden
  local at now; at=$(adb logcat -d -v epoch | grep "setWallpaperComponent name=.*Solco" | tail -1 | awk '{print $1}'); now=$(adb logcat -d -v epoch -s Solco:D | grep "built $BUILT" | tail -1 | awk '{print $1}')
  if [ -n "$at" ] && python3 -c "import sys; sys.exit(0 if float('${now:-0}') < float('$at') else 1)"; then
    say "note: Android gave $1 no surface after it was set; screen off and on"
    adb shell dumpsys window -a 2>/dev/null | grep -iE "wallpaper|mCurrentFocus|mFocusedApp|topResumed" | head -40 >> home-threads.txt; adb shell dumpsys activity activities | grep -E "ResumedActivity|\* Task|Hist" | head -20 >> home-threads.txt
    adb shell input keyevent KEYCODE_SLEEP; sleep 3; adb shell input keyevent KEYCODE_WAKEUP; sleep 1; adb shell wm dismiss-keyguard; sleep 1; adb shell input keyevent KEYCODE_HOME; sleep 4
  fi
}
cmd() {
  SEQ=$((SEQ + 1)); adb shell "$(q am start -n $B/.Bench --es seq $SEQ "$@")" >/dev/null
  for i in $(seq 1 40); do adb shell "[ -f $BF/done-$SEQ ]" && break; sleep 0.5; done
}
shot() { adb exec-out screencap -p > "shot-home-$1.png"; }
tap_text() {
  local b; for i in 1 2 3 4; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    b=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -iE "(text|content-desc)=\"$1\"" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$b" ]; then set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); return 0; fi; sleep 1
  done; return 1
}
mark() { adb logcat -c; }
adb shell wm size 1080x2520; adb shell wm density 420; sleep 4
# Velatura (24 Dec 2026), in the wallpaper itself: under an overcast, the glaze is turned off in Settings and the
# disc must be seen gliding clear on the way home, then gliding back under the cloud when it is turned on again
wear ORBITA VISCONTI "<boolean name=\"notturno\" value=\"false\" /><string name=\"wx\">0:0:3:100:3:250:$(date +%s):0</string>"; cmd --es cmd clear; sleep 3; shot velatura-overcast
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
  adb logcat -d -s Solco:I | grep "Velatura: cloud $1" | tee -a home.txt | grep -q . && say "ok: Velatura glides, $2" || fail "Velatura did not glide, $2"
}
flip "100% to 0%" lifts; flip "0% to 100%" closes
# Scia at home: the water runs when you look, and the lock screen has it too
WX="<string name=\"wx\">0:0:3:0:4:250:$(date +%s):0</string>"
# If the water stands still or never comes, what every thread is doing goes to the release
threads() { adb shell debuggerd -b $(adb shell pidof $S) > home-threads.txt 2>&1; say "$1: threads kept"; }
wear SCIA CARBONIO "$WX"; shot scia-cover; shot scia-cover-2
cmp -s shot-home-scia-cover.png shot-home-scia-cover-2.png && { fail "Scia's water doesn't move on the cover"; threads cover; } || say "ok: Scia's water moves on the cover"
adb shell wm size 1968x2184; sleep 5; adb shell input keyevent KEYCODE_HOME; sleep 1; for i in 1 2 3; do shot scia-main-$i; done
cmp -s shot-home-scia-main-1.png shot-home-scia-main-2.png && fail "Scia's water doesn't move at home" || say "ok: Scia's water moves at home"
adb shell input swipe 500 1500 1300 1700 600; shot scia-finger
adb shell locksettings set-pin 1234 >/dev/null; adb shell input keyevent KEYCODE_SLEEP; sleep 3; adb shell input keyevent KEYCODE_WAKEUP; sleep 3; shot scia-locked
adb shell wm dismiss-keyguard; sleep 2; adb shell input text 1234; adb shell input keyevent KEYCODE_ENTER; sleep 3; adb shell locksettings clear --old 1234 >/dev/null
# A week of use, each day its own, so Crinale has ridges to raise
WEEK=$(python3 - <<'PY'
import datetime, random
random.seed(5); t = datetime.date.today(); now = datetime.datetime.now().hour; hr = []
for i in range(7):
    a = [0] * 24
    for (x, spread) in ((random.randint(7, 9), 1), (random.randint(12, 14), 1), (random.randint(18, 21), 2)):
        k = random.uniform(.3, 1)
        for y in range(x, min(24, x + spread + 1)): a[y] = max(a[y], int(58 * k * (1 if y == x else .7)))
    hr.append(f"{t - datetime.timedelta(days=6 - i)}=" + ",".join(map(str, a)))
print('<string name="growth_h">' + ";".join(hr) + '</string>')
PY
)
OVER="<string name=\"wx\">0:0:3:100:4:250:$(date +%s):0</string>"
wear CRINALE CARBONIO "$WX$WEEK"; shot crinale-main
wear CRINALE CARBONIO "$OVER$WEEK"; shot crinale-main-overcast; wear SCIA CARBONIO "$OVER"; shot scia-main-overcast
adb shell wm size 2520x1080; sleep 4; wear SCIA CARBONIO "$WX"; shot scia-turned; wear CRINALE CARBONIO "$WX$WEEK"; shot crinale-turned
adb shell wm size 1080x2520; sleep 4; wear CRINALE CARBONIO "$WX$WEEK"; shot crinale-cover
# A choice made before 25 Dec opens as the style that took its place
adb shell wm size 1080x2520; sleep 3; wear TRONCO VISCONTI "$WX"; adb logcat -d -s Solco:D | grep -q "built CRINALE" && say "ok: Tronco opens as Crinale" || fail "a saved Tronco didn't open as Crinale"
mark; wear STAGIONE VISCONTI "$WX"; adb logcat -d -s Solco:D | grep -q "built SCIA" && say "ok: Stagione opens as Scia" || fail "a saved Stagione didn't open as Scia"
# Quiete (31 Dec 2026): Battery Saver, then Riserva's own lamp, bring everything to rest; and each gives it back
adb install -r -g Riserva.apk >/dev/null 2>&1 && say "installed Riserva" || fail "could not install Riserva"
# Two raw pictures a second apart, without the status bar and the gesture bar: 0 when the glass between is the same
same() { # asked up to four times (or $1), since the sun moves on the minute
  local i; for i in $(seq 1 ${1:-4}); do
    adb exec-out screencap > q1.raw; sleep 1.2; adb exec-out screencap > q2.raw
    python3 - <<'PY' && return 0
import struct, sys
a, b = open('q1.raw', 'rb').read(), open('q2.raw', 'rb').read()
w, h = struct.unpack('<II', a[:8]); at = len(a) - w * h * 4
lo, hi = at + w * 4 * 160, len(a) - w * 4 * 160
sys.exit(0 if len(a) == len(b) and a[lo:hi] == b[lo:hi] else 1)
PY
  done; return 1
}
heard() { local i; for i in $(seq 1 20); do adb logcat -d -s Solco:I | grep -q "$1" && { say "ok: $2"; return 0; }; sleep 1; done; fail "$2: never heard"; return 1; }
# One sky over smooth sand (1 Jan 2027): folded and unfolded at home, the scene is up at once over the last picture, never
# bare ground; the sand is caught moving; and at rest nothing moves at all
bare() { # a picture with (almost) one colour across its middle is bare ground
  python3 - "shot-home-$1.png" <<'PY'
import sys, zlib, struct
d = open(sys.argv[1], 'rb').read(); w, h = struct.unpack('>II', d[16:24]); n = {2: 3, 6: 4}[d[25]]; i = 8; z = b''
while i < len(d):
    k = struct.unpack('>I', d[i:i+4])[0]
    if d[i+4:i+8] == b'IDAT': z += d[i+8:i+8+k]
    i += 12 + k
# A flat picture packs to almost nothing; sand and sky never do
sys.exit(0 if len(z) < w * h * n * .02 else 1)
PY
}
for st in DESERTO ORMA SENTIERO; do
  adb shell wm size 1080x2520; sleep 3; mark; wear $st TABACCO "$WX"; shot sand-$st-cover
  adb shell wm size 1968x2184; sleep 14; shot sand-$st-main; adb shell wm size 1080x2520; sleep 12
  mark; adb shell wm size 1968x2184; for i in 1 2 3 4; do shot sand-$st-unfold-$i; done
  adb logcat -d -s Solco:D | grep -E "picture first|still true|painted" | tail -4 | tee -a home.txt
  adb logcat -d -s Solco:D | grep -q "kept picture" && say "ok: $st unfolds onto its kept picture" || fail "$st unfolded with no kept picture"
  sleep 12; shot sand-$st-rest; bare sand-$st-rest && fail "$st is bare ground at rest" || say "ok: $st stands"
  same && say "ok: $st is still at rest" || fail "$st moves at rest"
  # A finger drawn slowly through it (2 Jan 2027): seen ploughing, then closing, then still again, and answered by the motor
  (adb shell input swipe 500 1900 1400 1500 3500) & sleep 1.6; shot sand-$st-finger; wait $!; shot sand-$st-finger-after
  sleep 9; same && say "ok: $st closes after a finger" || fail "$st never settles after a finger"
done
adb shell dumpsys vibrator_manager 2>/dev/null | grep -i "$S" | tail -4 | cut -c1-400 | tee -a home.txt
# The same in Settings' live view, which reads the picture through another program
adb shell wm size 1080x2520; sleep 2
for st in DESERTO SENTIERO; do
  prefs $st TABACCO "$WX"; mark; adb shell am start -W -n $S/.SettingsActivity >/dev/null; sleep 7
  (adb shell input swipe 400 1000 680 1150 3500) & sleep 1.6; shot sand-$st-finger-settings; wait $!
  adb logcat -d | grep -E "FATAL EXCEPTION|RuntimeShader|[EW]/Solco|[EW] Solco" | head -5 | grep . && fail "$st: Settings fell over under a finger" || say "ok: $st answers a finger in Settings"
done
adb shell wm size 1080x2520; sleep 3
adb shell dumpsys battery unplug; adb shell dumpsys battery set level 60; adb shell cmd power set-mode 0; adb shell settings put global low_power_trigger_level 0
wear SCIA CARBONIO "$WX"; same 1 && fail "Quiete: the water should run before Battery Saver" || say "ok: the water runs before Battery Saver"
mark; adb shell cmd power set-mode 1; heard "Quiete: still, for Battery Saver" "Battery Saver is heard"
sleep 14; same && say "ok: the water has come to rest" || fail "Quiete: the water still moves"
shot quiete-scia
adb shell input swipe 500 1500 800 1700 400; same && say "ok: a finger gets no answer" || fail "Quiete: a finger moved the water"
mark; adb shell wm size 1968x2184; heard "Quiete: the fold passes in stillness" "the fold passes in stillness"; sleep 3
same && say "ok: still after the fold" || fail "Quiete: moving after the fold"
adb shell am start -W -n $S/.SettingsActivity >/dev/null; sleep 4
for i in $(seq 1 16); do adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -q "Still now, because Power saving is on" && break; adb shell input swipe 1960 1700 1960 900 400; sleep 1; done
adb shell cat /sdcard/ui.xml | grep -q "Still now, because Power saving is on" && say "ok: Settings says why" || fail "Quiete: Settings doesn't say why"; shot quiete-settings
adb shell input keyevent KEYCODE_HOME; sleep 2
mark; adb shell cmd power set-mode 0; heard "Quiete: moving again" "Battery Saver off sets it free"
same 1 && fail "Quiete: the water didn't start again" || say "ok: the water runs again"
# The lamp: under a tenth of the battery always lights it
# Riserva's meter is Fold Taskbar, so the reading is sent as it sends one: the battery's own level can't be faked here
reading() { adb shell am broadcast -n com.cerniera.riserva/.Reading -a com.cerniera.riserva.READING --el t "$(adb shell date +%s | tr -d '\r')000" --es state cover --ei level "$1" --ei charge 0 --ei current -400000 --ez charging false >/dev/null; }
adb shell am start -W -n com.cerniera.riserva/.MainActivity >/dev/null; sleep 4; adb shell input keyevent KEYCODE_HOME; sleep 2
mark; reading 7
heard "Quiete: still, for the reserve lamp" "Riserva's reserve lamp is heard"; sleep 14; same && say "ok: still by the lamp" || fail "Quiete: moving under the lamp"
mark; adb shell dumpsys battery set ac 1; heard "Quiete: moving again" "plugging in sets it free"
mark; adb shell dumpsys battery unplug; heard "Quiete: still, for the reserve lamp" "unplugged, the lamp still lit stills it again"
mark; reading 70; heard "Quiete: moving again" "the lamp out sets it free"
# Sipario, and a style that folds, under Battery Saver from the start
adb shell cmd power set-mode 1; adb shell wm size 1080x2520; sleep 3; mark; wear ORBITA VISCONTI "$WX"
adb shell wm size 1968x2184; heard "Quiete: the fold passes in stillness" "Orbita's fold passes in stillness"; same && say "ok: Orbita still" || fail "Quiete: Orbita moves"; shot quiete-orbita
adb shell wm size 1080x2520; sleep 3
adb shell am start -a android.service.wallpaper.CHANGE_LIVE_WALLPAPER --ecn android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT $S/.SiparioWallpaperService >/dev/null
sleep 8; tap_text "Set wallpaper" || fail "no Set wallpaper button for Sipario"; sleep 2; tap_text "Home and lock screens" || tap_text "Home screen" || true
sleep 4; adb shell input keyevent KEYCODE_HOME; sleep 2
# Android 13's emulator can leave a new wallpaper with no surface until the screen has been off and on (see wear)
adb shell input keyevent KEYCODE_SLEEP; sleep 3; adb shell input keyevent KEYCODE_WAKEUP; sleep 1; adb shell wm dismiss-keyguard; sleep 1; adb shell input keyevent KEYCODE_HOME; sleep 4
mark; adb shell wm size 1968x2184
heard "Quiete: Sipario's fold passes in stillness" "Sipario's fold passes in stillness"; adb shell input tap 1400 1400; same && say "ok: Sipario still" || fail "Quiete: Sipario moves"; shot quiete-sipario
adb shell cmd power set-mode 0; adb shell dumpsys battery reset; adb shell wm size 1080x2520; rm -f q1.raw q2.raw
adb logcat -b crash -d > home-crash.txt; grep -q "$S" home-crash.txt && { fail "a crash"; head -40 home-crash.txt; }
exit $BAD
