#!/usr/bin/env bash
set -euo pipefail
started=$EPOCHREALTIME
cd "$(dirname "$0")"
export PATH="$HOME/Android/Sdk/build-tools/37.0.0:$PATH"
j=$HOME/Android/Sdk/platforms/android-37.0/android.jar
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT

# Link independently of Java and signing. Fall back to a manifest-only APK
# when checking a baseline that does not yet ship resources.
resources=()
if [[ -d res ]]; then
    aapt2 compile --dir res -o "$out/res.zip"
    resources=("$out/res.zip")
fi
apk=$out/app.apk
aapt2 link -I "$j" --manifest AndroidManifest.xml "${resources[@]}" -o "$apk"

badging=$(aapt dump badging "$apk")
permissions=$(aapt dump permissions "$apk")
manifest=$(aapt2 dump xmltree --file AndroidManifest.xml "$apk")
table=$(aapt2 dump resources "$apk")
passed=0
check() {
    local label=$1
    shift
    if ! "$@"; then
        printf 'FAIL: %s\n' "$label" >&2
        exit 1
    fi
    ((passed += 1))
}
contains() { grep -Eq -- "$2" <<< "$1"; }
xml() { aapt2 dump xmltree --file "$1" "$apk"; }

check 'version is 10 / 0.7.1' contains "$badging" "^package: name='local.gearlink' versionCode='10' versionName='0\.7\.1' "
check 'API 31 minimum' contains "$badging" "^sdkVersion:'31'$"
expected_permissions=""
for n in ACCESS_COARSE_LOCATION ACCESS_FINE_LOCATION BLUETOOTH_CONNECT CAMERA FOREGROUND_SERVICE FOREGROUND_SERVICE_CONNECTED_DEVICE FOREGROUND_SERVICE_LOCATION POST_NOTIFICATIONS; do
    expected_permissions+="uses-permission: name='android.permission.$n'"$'\n'
done
expected_permissions=${expected_permissions%$'\n'}
actual_permissions=$(grep '^uses-permission' <<< "$permissions" | sort)
check 'exact permission set is declared' test "$actual_permissions" = "$expected_permissions"
check 'camera is optional' contains "$badging" "^ *uses-feature-not-required: name='android.hardware.camera'$"
check 'ZXing licence ships' test -s third_party/zxing/LICENSE -a -s third_party/zxing/NOTICE
check 'target SDK 35' contains "$badging" "^targetSdkVersion:'35'$"
check 'recorder service is declared' contains "$manifest" 'E: service'
service=$(awk '/E: service/{f=1} f' <<< "$manifest")
check 'service name' contains "$service" ':name\(0x[[:xdigit:]]+\)=".*RecorderService"'
check 'service not exported' contains "$service" ':exported\(0x[[:xdigit:]]+\)=false$'
check 'service type connectedDevice|location' contains "$service" ':foregroundServiceType\(0x[[:xdigit:]]+\)=0x0*18$'
check 'backup disabled' contains "$manifest" ':allowBackup\(0x[[:xdigit:]]+\)=false$'
check 'launcher uses the adaptive icon' contains "$badging" "^application: .* icon='res/mipmap-anydpi-v26/gearlink\.xml'$"
icon=$(xml res/mipmap-anydpi-v26/gearlink.xml)
check 'adaptive launcher icon is packaged' contains "$icon" 'E: adaptive-icon'
resource_id() { awk -v name="$1" '$1 == "resource" && $3 == name { print $2 }' <<< "$table"; }
layer_points_to() {
    local id
    id=$(resource_id "$2")
    [[ -n $id ]] && grep -A1 "E: $1" <<< "$icon" | grep -F "=@$id" >/dev/null
}
check 'adaptive icon background is black' layer_points_to background color/launch_black
check 'adaptive icon foreground uses supplied artwork' layer_points_to foreground drawable/gearlink_foreground
check 'foreground artwork is packaged' contains "$table" 'res/drawable-nodpi-v4/gearlink_foreground\.png type=PNG'
check 'manifest uses the launch theme' contains "$manifest" ":theme\\(0x[[:xdigit:]]+\\)=@$(resource_id style/GearLinkTheme)$"
# aapt2 reports framework attribute IDs rather than names in app styles.
check 'splash uses the black background' contains "$table" '0x0101062c=@color/launch_black$'
check 'launch background is black' contains "$(grep -A1 'resource .* color/launch_black$' <<< "$table")" '#ff000000$'
check 'splash icon is configured' contains "$table" '0x0101062d=@drawable/splash_mark$'
check 'no splash branding text or image' test "$(grep -c '0x0101062f=' <<< "$table" || true)" -eq 0
check 'splash animation duration declared' contains "$table" '0x0101062e=300$'
splash=$(xml res/drawable/splash_mark.xml)
check 'splash uses animated vector' contains "$splash" 'E: animated-vector'
check 'splash targets the needle' contains "$splash" ':name\(0x[[:xdigit:]]+\)="needle"'
vector=$(xml res/drawable/splash_vector.xml)
check 'needle exists in the splash vector' contains "$vector" ':name\(0x[[:xdigit:]]+\)="needle"'
sweep=$(xml res/animator/needle_sweep.xml)
check 'needle animation rotates' contains "$sweep" ':propertyName\(0x[[:xdigit:]]+\)="rotation"'
check 'needle animation plays once' contains "$sweep" ':repeatCount\(0x[[:xdigit:]]+\)=0$'
check 'needle rests in the artwork position' contains "$sweep" ':valueTo\(0x[[:xdigit:]]+\)=0$'
finished=$EPOCHREALTIME
elapsed_ms=$(( (10#${finished/./} - 10#${started/./}) / 1000 ))
printf '%d passed in %d.%03ds\n' "$passed" "$((elapsed_ms / 1000))" "$((elapsed_ms % 1000))"
