#!/usr/bin/env bash
# Build the TgBarProbe LSPosed module APK.
# Plain javac + d8 + aapt2 + apksigner pipeline, no Gradle.
# Defaults point at the company PC toolchain (~/mika-build); override via env:
#   JDK_HOME, ANDROID_SDK, BT_VERSION, XAPI_JAR
set -euo pipefail

PROJ="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT="$PROJ/build"

JDK_HOME="${JDK_HOME:-$HOME/mika-build/jdk}"
ANDROID_SDK="${ANDROID_SDK:-$HOME/mika-build/sdk}"
BT_VERSION="${BT_VERSION:-35.0.0}"
PLATFORM="$ANDROID_SDK/platforms/android-36/android.jar"
BT="$ANDROID_SDK/build-tools/$BT_VERSION"
XAPI_JAR="${XAPI_JAR:-$PROJ/tools/libxposed-api-102.jar}"
[ -e "$XAPI_JAR" ] || XAPI_JAR="$HOME/tgbar-probe-build/tools/libxposed-api-102.jar"

export PATH="$JDK_HOME/bin:$PATH"
for f in "$PLATFORM" "$BT/aapt2" "$BT/zipalign" "$BT/lib/d8.jar" "$BT/lib/apksigner.jar" "$XAPI_JAR"; do
    [ -e "$f" ] || { echo "missing: $f" >&2; exit 1; }
done
command -v javac >/dev/null || { echo "javac not found (JDK_HOME=$JDK_HOME)" >&2; exit 1; }

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex"

echo "[1/6] javac"
find "$PROJ/src" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 --release 11 -Xlint:-options \
    -classpath "$PLATFORM:$XAPI_JAR" \
    -d "$OUT/classes" \
    @"$OUT/sources.txt"

echo "[2/6] jar + d8"
(cd "$OUT/classes" && jar cf "$OUT/classes.jar" .)
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
    --release --lib "$PLATFORM" --min-api 26 \
    --output "$OUT/dex" \
    "$OUT/classes.jar"

echo "[3/6] aapt2 link (manifest only, no res)"
"$BT/aapt2" link \
    -o "$OUT/base.apk" \
    -I "$PLATFORM" \
    --manifest "$PROJ/AndroidManifest.xml" \
    --min-sdk-version 26 --target-sdk-version 34 \
    --version-code "${VERSION_CODE:-2}" --version-name "${VERSION_NAME:-0.2}"

echo "[4/6] inject classes.dex + META-INF/xposed"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
python3 - "$OUT/dex/classes.dex" "$PROJ/META-INF" "$OUT/unsigned.apk" <<'PYZIP'
import os, sys, zipfile
dex, meta, apk = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(apk, 'a') as z:
    z.write(dex, 'classes.dex', compress_type=zipfile.ZIP_DEFLATED)
    for root, _, files in os.walk(meta):
        for f in sorted(files):
            full = os.path.join(root, f)
            z.write(full, os.path.relpath(full, os.path.dirname(meta)),
                    compress_type=zipfile.ZIP_DEFLATED)
PYZIP

echo "[5/6] zipalign"
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[6/6] sign + verify"
KS="$PROJ/debug.keystore"
if [ ! -f "$KS" ]; then
    keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -validity 10000 \
        -dname 'CN=Android Debug,O=Android,C=US'
fi
FINAL="$PROJ/${OUT_NAME:-TgBarProbe-v0.2.apk}"
java -cp "$BT/lib/apksigner.jar" com.android.apksigner.ApkSignerTool sign \
    --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey \
    --out "$FINAL" "$OUT/aligned.apk"
java -cp "$BT/lib/apksigner.jar" com.android.apksigner.ApkSignerTool verify \
    --print-certs "$FINAL" | head -3
ls -la "$FINAL"
