set -eu
cd "$(dirname "$0")"
export JAVA_HOME=$(echo ~/.gradle/jdks/eclipse_adoptium-17-amd64-linux.2)
export PATH="$JAVA_HOME/bin:$HOME/Android/Sdk/build-tools/37.0.0:$PATH"
j=$HOME/Android/Sdk/platforms/android-37.0/android.jar
out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
javac --release 8 -cp "$j" -d "$out" Main.java Meter.java
javac -cp "$out" -d "$out" Check.java
java -ea -cp "$out" local.gearlink.Check
rm "$out/local/gearlink/Check.class"
d8 --lib "$j" --min-api 31 --output "$out" "$out"/local/gearlink/*.class
aapt2 link -I "$j" --manifest AndroidManifest.xml -o "$out/app.apk"
zip -jq "$out/app.apk" "$out/classes.dex"
zipalign -f 4 "$out/app.apk" "$out/aligned.apk"
apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --out GearLink.apk "$out/aligned.apk"
apksigner verify --verbose GearLink.apk
aapt dump permissions GearLink.apk