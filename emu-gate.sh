#!/usr/bin/env bash
# Emulator smoke gate for GearLink v0.5 via `orca emulator` on AVD orca35 (API 35, 1080x2400, 420 dpi). Run after build.sh: bash emu-gate.sh [avd]
# No Bluetooth bike: checks launch, three tabs, Bike sub-screens, Edit dashboard, recreation, Back, touch-target sizes, labels and crashes.
set -u
cd "$(dirname "$0")"
W="--worktree path:$PWD"; ADB="$HOME/Android/Sdk/platform-tools/adb -s emulator-5554"; O=.scratch/emu; mkdir -p $O
AVD=${1:-orca35}
orca emulator attach "$AVD" $W --json >/dev/null || { echo "FAIL attach $AVD"; exit 1; }
orca emulator install GearLink.apk --reinstall $W --json >/dev/null || { echo "FAIL install"; exit 1; }
for p in BLUETOOTH_CONNECT POST_NOTIFICATIONS ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do $ADB shell pm grant local.gearlink android.permission.$p >/dev/null 2>&1; done
fail=0; pass=0
ok(){ if [ "$1" = 0 ]; then pass=$((pass+1)); echo "ok   $2"; else fail=$((fail+1)); echo "FAIL $2"; fi; }
ax(){ orca emulator ax $W --json | jq '.result' > $O/$1.json; }
# flat list: clickable nodes with size and label
audit(){ python3 - "$O/$1.json" <<'PY'
import json,sys
t=json.load(open(sys.argv[1])); bad=[]; n=0
def text(x): return (x.get('contentDesc') or x.get('text') or '').strip() or any(text(c) for c in x.get('children',[]))
def walk(x,view):
    global n
    b=x.get('bounds',{}); w=b.get('right',0)-b.get('left',0); h=b.get('bottom',0)-b.get('top',0)
    if 'ScrollView' in x.get('className',''): view=b
    clipped = view is not None and x is not None and (b.get('bottom',0)>=view['bottom']-1 or b.get('top',0)<=view['top']+1) and 'ScrollView' not in x.get('className','')
    if x.get('clickable') and x.get('packageName')=='local.gearlink' and not clipped:
        n+=1; lab=x.get('contentDesc') or x.get('text') or ''
        if min(w,h)<126: bad.append(f"small {w}x{h} {lab!r}")
        if not text(x): bad.append(f"unlabelled {x['className']} {w}x{h}")
    for c in x.get('children',[]): walk(c,view)
walk(t,None); print(n, len(bad)); [print('  ',m) for m in bad]
PY
}
center(){ python3 - "$O/$1.json" "$2" <<'PY'
import json,sys
t=json.load(open(sys.argv[1])); want=sys.argv[2]
def walk(x):
    lab=(x.get('contentDesc') or '')+'|'+(x.get('text') or '')
    if x.get('clickable') and want in lab:
        b=x['bounds']; print((b['left']+b['right'])/2/1080,(b['top']+b['bottom'])/2/2400); sys.exit()
    for c in x.get('children',[]): walk(c)
walk(t); sys.exit(1)
PY
}
tap(){ local c; c=$(center "$1" "$2") || { echo "  no clickable '$2'"; return 1; }; orca emulator tap $c $W --json >/dev/null; sleep 1.5; }
alive(){ $ADB shell pidof local.gearlink >/dev/null; }
has(){ grep -q -- "$2" $O/$1.json; }

$ADB logcat -c
$ADB shell am force-stop local.gearlink; orca emulator launch local.gearlink $W --json >/dev/null; sleep 4
alive; ok $? "app launches and stays running"
$ADB shell dumpsys window windows | grep -A40 'local.gearlink/local.gearlink.Main' | grep -q 'KEEP_SCREEN_ON'; ok $? "keeps the screen on"
for t in Ride Trips Bike; do
  ax cur; tap cur "$t"; r=$?; ax $t; $ADB exec-out screencap -p > $O/$t.png
  ok $r "tap $t tab"; alive; ok $? "$t: still running"
  a=$(audit $t); echo "$a" | sed 's/^/  /'; [ "$(echo "$a" | head -1 | cut -d' ' -f2)" = 0 ]; ok $? "$t: every clickable >= 48 dp and labelled (top)"
  $ADB shell input swipe 540 1800 540 400 300; sleep 1; ax $t-end; $ADB exec-out screencap -p > $O/$t-end.png
  a=$(audit $t-end); echo "$a" | sed 's/^/  /'; [ "$(echo "$a" | head -1 | cut -d' ' -f2)" = 0 ]; ok $? "$t: every clickable >= 48 dp and labelled (scrolled)"
  $ADB shell input swipe 540 400 540 1800 300; sleep 1
done
! has Ride '"Devices"\|"Data"'; ok $? "only three tabs (no Devices/Data)"
has Trips 'Trip settings'; ok $? "Trips shows Trip settings"
! grep -qi '"EXP"' $O/Ride.json; ok $? "no EXP pills"
# Bike sub-screens
tobike(){ for _ in 1 2 3; do ax cur; if center cur Trips >/dev/null; then tap cur Trips; break; fi; $ADB shell input keyevent KEYCODE_BACK; sleep 1.2; done; ax cur; tap cur Bike; }
for sc in "Connection settings:Connection" "Throttle calibration:Calibration" "Battery:Battery" "Engine:Engine" "Live data:Data" "Bike info:Info"; do
  n=${sc%%:*}; f=${sc##*:}
  tobike; ax cur; tap cur "$n"; r=$?; ax bike-$f; $ADB exec-out screencap -p > $O/bike-$f.png
  ok $r "Bike > $n opens"; alive; ok $? "$n: still running"
  a=$(audit bike-$f); echo "$a" | sed 's/^/  /'; [ "$(echo "$a" | head -1 | cut -d' ' -f2)" = 0 ]; ok $? "$n: every clickable >= 48 dp and labelled"
  $ADB shell input keyevent KEYCODE_BACK; sleep 1.5
done
# Edit dashboard (reachable offline from the Dashboard row under the offline card)
ax cur; tap cur Ride; ax cur; tap cur 'Edit dashboard'; r=$?; ax custom; $ADB exec-out screencap -p > $O/edit.png
ok $r "open Edit dashboard (offline)"; has custom 'Done'; ok $? "edit screen has Done"; has custom 'Caution from'; ok $? "edit screen has the redline stepper"
has custom 'Economy · est.'; ok $? "derived tiles labelled est."
a=$(audit custom); echo "$a" | sed 's/^/  /'; [ "$(echo "$a" | head -1 | cut -d' ' -f2)" = 0 ]; ok $? "Edit dashboard: every clickable >= 48 dp and labelled (top)"
for _ in 1 2 3; do $ADB shell input swipe 540 1800 540 400 300; sleep 0.8; done; sleep 1; ax custom-end; has custom-end 'Reset to default'; ok $? "edit screen has Reset (scrolled)"
a=$(audit custom-end); echo "$a" | sed 's/^/  /'; [ "$(echo "$a" | head -1 | cut -d' ' -f2)" = 0 ]; ok $? "Edit dashboard: every clickable >= 48 dp and labelled (scrolled)"
# recreation while editing, then Back exits
$ADB shell cmd uimode night yes; sleep 2; $ADB shell cmd uimode night no; sleep 2
alive; ok $? "survives recreation in Edit dashboard"; ax rec; has rec 'Reset to default\|Caution from'; ok $? "edit mode restored after recreation"
$ADB shell input keyevent KEYCODE_BACK; sleep 1.5; ax back; ! has back 'Reset to default\|Caution from'; ok $? "Back exits Edit dashboard"
has back 'Edit dashboard'; ok $? "Back returns to Ride"; alive; ok $? "still running after Back"
# recreation on a Bike sub-screen, then Back
tobike; ax cur; tap cur Battery; r=$?; ax bat; has bat 'Cranking dip'; ok $? "Bike > Battery opens for recreation"
$ADB shell cmd uimode night yes; sleep 2; $ADB shell cmd uimode night no; sleep 2
alive; ok $? "survives recreation on Battery"; ax bat-rec; has bat-rec 'Cranking dip'; ok $? "Battery screen restored after recreation"
$ADB shell input keyevent KEYCODE_BACK; sleep 1.5; ax bat-back; ! has bat-back 'Cranking dip'; ok $? "Back leaves Battery"
has bat-back 'Throttle calibration'; ok $? "Back returns to Bike"; alive; ok $? "still running after Back"
# animations off
$ADB shell settings put global animator_duration_scale 0; ax cur; tap cur Trips; tap cur Ride; alive; ok $? "runs with animations off"; $ADB shell settings put global animator_duration_scale 1
# Bike login sheet and scanner (seeded synthetic remembered bike; google_apis image allows adb root)
$ADB root >/dev/null 2>&1; sleep 2
$ADB shell am force-stop local.gearlink
$ADB shell "d=/data/data/local.gearlink/no_backup; mkdir -p \$d && echo 00:11:22:33:44:55 > \$d/recent-devices && chown -R \$(stat -c %u:%g /data/data/local.gearlink) \$d && restorecon -R \$d"
$ADB shell pm grant local.gearlink android.permission.CAMERA
orca emulator launch local.gearlink $W --json >/dev/null; sleep 4
ax cur; tobike; ax cur; tap cur 'Connection settings'; ax dev; has dev 'Not set · needed if the bike sends no data'; ok $? "Connection shows Bike login line"
tap dev 'Add bike login'; r=$?; ax login; $ADB exec-out screencap -p > $O/login.png; ok $r "open Bike login sheet"
has login 'QR text or passkey'; ok $? "sheet has the field"
has login 'Stored only on this phone'; ok $? "sheet privacy note"
a=$(audit login); echo "$a" | sed 's/^/  /'; [ "$(echo "$a" | head -1 | cut -d' ' -f2)" = 0 ]; ok $? "login sheet: every clickable >= 48 dp and labelled"
tap login Save; ax err; has err '6-character passkey'; ok $? "empty Save shows the format error"
tap err 'Scan QR code'; r=$?; sleep 3; ax scan; $ADB exec-out screencap -p > $O/scanner.png
ok $r "open scanner"; has scan 'Point at the QR code'; ok $? "scanner hint"; alive; ok $? "scanner: still running"
tap scan Cancel; r=$?; ax after; ok $r "cancel scanner"; has after 'Bike login'; ok $? "back on the sheet"; alive; ok $? "still running after Cancel"
$ADB shell input keyevent KEYCODE_BACK; sleep 1.5
# crashes
$ADB logcat -d > $O/logcat.txt; ! grep -E 'FATAL EXCEPTION|AndroidRuntime: Process: local.gearlink|ANR in local.gearlink' $O/logcat.txt; ok $? "no crash or ANR in logcat"
echo "$pass passed, $fail failed"; [ $fail = 0 ]
