#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="$HOME/.gradle/jdks/eclipse_adoptium-17-amd64-linux.2"
export PATH="$JAVA_HOME/bin:$HOME/Android/Sdk/build-tools/37.0.0:$PATH"
j=$HOME/Android/Sdk/platforms/android-37.0/android.jar
out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
production=()
checks=(Check.java)
shopt -s nullglob
for source in *.java; do
    case "$source" in
        Check.java) ;;
        *Check.java) checks+=("$source") ;;
        *) production+=("$source") ;;
    esac
done

while IFS= read -r source; do production+=("$source"); done < <(find third_party/zxing -name '*.java' | sort)

aapt2 compile --dir res -o "$out/res.zip"
aapt2 link -I "$j" --manifest AndroidManifest.xml "$out/res.zip" -o "$out/app.apk"
mkdir -p "$out/classes" "$out/checks"
javac --release 8 -nowarn -cp "$j" -d "$out/classes" "${production[@]}"
javac --release 8 -cp "$out/classes:$j" -d "$out/checks" "${checks[@]}"
for source in "${checks[@]}"; do
    # Keep test counts and timings visible without overriding the packaging gate summary.
    java -Xmx96m -ea -cp "$out/classes:$out/checks" "local.gearlink.${source%.java}" |
        awk -v check="${source%.java}" '{
            if (match($0, / in [0-9.]+s$/))
                $0 = substr($0, 1, RSTART - 1) " (elapsed: " substr($0, RSTART + 4) ")"
            print "JVM " check ": " $0
        }'
done
# Only the production class directory goes to dex, even for nested test classes.
jar cf "$out/classes.jar" -C "$out/classes" .
d8 --lib "$j" --min-api 31 --output "$out" "$out/classes.jar"
if "$HOME/Android/Sdk/build-tools/37.0.0/dexdump" "$out/classes.dex" | grep -Eq "Class descriptor *: 'Llocal/gearlink/[A-Za-z]*Check(\$[^;]*)?;'"; then echo "FAIL: check class in dex" >&2; exit 1; fi
zip -jq "$out/app.apk" "$out/classes.dex"
zipalign -f 4 "$out/app.apk" "$out/aligned.apk"
apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --out GearLink.apk "$out/aligned.apk"
apksigner verify --verbose GearLink.apk
aapt dump permissions GearLink.apk