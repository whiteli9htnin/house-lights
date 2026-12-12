#!/usr/bin/env bash
# Builds HouseLights.apk without Gradle. Tools live in ~/android-tools.
set -e
cd "$(dirname "$0")"
T=/c/Users/jwbak/android-tools
JDK=$(ls -d $T/jdk/*/ | head -1); export JAVA_HOME="$JDK"; export PATH="$JDK/bin:$PATH"
BT=$T/sdk/build-tools/34.0.0; AJ=$T/sdk/platforms/android-34/android.jar
KS=$T/houselights.keystore; PWF=$T/houselights.keystore.pass
rm -rf build; mkdir -p build/res build/classes build/dex
cp ../lights.htm assets/index.html
"$BT/aapt2.exe" compile --dir res -o build/res/res.zip
"$BT/aapt2.exe" link -o build/unsigned.apk -I "$AJ" --manifest AndroidManifest.xml -A assets \
  --java build/gen build/res/res.zip --min-sdk-version 24 --target-sdk-version 34
javac -source 8 -target 8 -nowarn -Xlint:-options -cp "$AJ" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8.bat" --release --min-api 24 --lib "$AJ" --output build/dex $(find build/classes -name '*.class')
python -I -c "import zipfile,sys; zipfile.ZipFile(sys.argv[1],'a',zipfile.ZIP_DEFLATED).write(sys.argv[2],'classes.dex')" build/unsigned.apk build/dex/classes.dex
"$BT/zipalign.exe" -f -p 4 build/unsigned.apk build/aligned.apk
if [ ! -f "$KS" ]; then
  head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' > "$PWF"
  keytool -genkeypair -keystore "$KS" -storepass "$(cat $PWF)" -keypass "$(cat $PWF)" -alias houselights \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=House Lights" >/dev/null 2>&1
fi
"$BT/apksigner.bat" sign --ks "$KS" --ks-pass "file:$(cygpath -m "$PWF")" --ks-key-alias houselights --out ../HouseLights.apk build/aligned.apk
"$BT/apksigner.bat" verify --print-certs ../HouseLights.apk | head -1
ls -la ../HouseLights.apk
