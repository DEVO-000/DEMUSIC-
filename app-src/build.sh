#!/usr/bin/env bash
# DEMUSIC+ build: compiles the app sources and splices them into the base APK (resources, native
# libraries, Python/ffmpeg/yt-dlp and the library dex come from the base; only the app's own
# classes, the manifest version and the page scripts are replaced).
#
# Requirements (see README.md): JDK 17, Android build-tools (aapt2 is not needed; apksigner +
# zipalign are), platform android.jar, apktool.jar (for dexlib2), the base APK and the keystore.
#
# Environment:
#   BASE_APK     APK to use as the base (default: the previous release)
#   JDK          JDK home (default: java on PATH)
#   BUILD_TOOLS  Android build-tools directory
#   ANDROID_JAR  platform android.jar
#   APKTOOL_JAR  apktool fat jar
#   VERSION      e.g. 2.9.2   VERSION_CODE e.g. 20
#   KS_PROPS     keystore/demusic-release.properties (storePass/keyPass/alias)
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BASE_APK="${BASE_APK:?set BASE_APK}"
JDK="${JDK:-}"
BUILD_TOOLS="${BUILD_TOOLS:?set BUILD_TOOLS}"
ANDROID_JAR="${ANDROID_JAR:?set ANDROID_JAR}"
DEX2JAR="${DEX2JAR:-}"
CP_JARS="${CP_JARS:-}"   # optional: pre-built compile classpath "lib1.jar:lib2.jar" (skips dex2jar)
VERSION="${VERSION:-2.9.2}"
VERSION_CODE="${VERSION_CODE:-20}"
BASE_VERSION="${BASE_VERSION:-2.9.1}"
KS_PROPS="${KS_PROPS:-$HERE/keystore/demusic-release.properties}"
YTDLP="${YTDLP:-}"            # optional: path to a newer yt-dlp zipapp
KS_FILE="${KS_FILE:-$HERE/keystore/demusic-release.jks}"
OUT="${OUT:-$HERE/build/out}"

if [ -n "$JDK" ]; then JAVA="$JDK/bin/java"; JAVAC="$JDK/bin/javac"; else JAVA=java; JAVAC=javac; fi
APKSIGNER="$BUILD_TOOLS/apksigner"
ZIPALIGN="$BUILD_TOOLS/zipalign"

WORK="$HERE/build/work"
rm -rf "$WORK" "$OUT"
mkdir -p "$WORK/base" "$WORK/lib" "$WORK/app" "$OUT"

echo "== 1/7 base APK"
unzip -q -o "$BASE_APK" -d "$WORK/base"

echo "== 2/7 library dex: drop the previous app classes, keep R* (AndroidX references them)"
mkdir -p "$WORK/cp" "$WORK/lib"
# Lossless: only the class_def entries are removed, the rest of the dex stays byte-identical.
python3 "$HERE/build/strip_dex.py" "$WORK/base/classes.dex" "$WORK/lib/classes2.dex" "Lapp/demusic/" "Lapp/demusic/R"
python3 "$HERE/build/strip_dex.py" "$WORK/base/classes2.dex" "$WORK/lib/classes3.dex" "Lapp/demusic/" "Lapp/demusic/R"
# Compile-time view of the same dex files (javac/d8 need class files; used only on the classpath).
if [ -n "$CP_JARS" ]; then
  # the classpath jars were built earlier from the same (stripped) library dex files
  IFS=':' read -r J1 J2 <<< "$CP_JARS"
  cp "$J1" "$WORK/cp/lib1.jar"; cp "$J2" "$WORK/cp/lib2.jar"
else
  [ -n "$DEX2JAR" ] || { echo "set DEX2JAR or CP_JARS" >&2; exit 1; }
  sh "$DEX2JAR" -f -o "$WORK/cp/lib1.jar" "$WORK/lib/classes2.dex" >/dev/null
  sh "$DEX2JAR" -f -o "$WORK/cp/lib2.jar" "$WORK/lib/classes3.dex" >/dev/null
fi
LIB_DEX="$WORK/lib/classes2.dex $WORK/lib/classes3.dex"

echo "== 3/7 compile app sources"
"$JAVAC" --release 8 -nowarn -encoding UTF-8 \
  -cp "$WORK/cp/lib1.jar:$WORK/cp/lib2.jar:$ANDROID_JAR" \
  -d "$WORK/app" $(find "$HERE/src/app/demusic" "$HERE/src/app/lame" -name '*.java')

echo "== 4/7 dex (d8)"
mkdir -p "$WORK/lib/app"
"$BUILD_TOOLS/d8" --release --min-api 24 --lib "$ANDROID_JAR" \
  --classpath "$WORK/cp/lib1.jar" --classpath "$WORK/cp/lib2.jar" \
  --output "$WORK/lib/app" $(find "$WORK/app" -name '*.class')

echo "== 5/7 manifest + assets"
cp "$WORK/base/AndroidManifest.xml" "$WORK/AndroidManifest.xml"
python3 "$HERE/build/patch_manifest.py" "$WORK/AndroidManifest.xml" "$BASE_VERSION" "$VERSION" "$VERSION_CODE"
python3 "$HERE/build/pack_apk.py" "$BASE_APK" "$WORK/unsigned.apk" "$WORK" \
  "$WORK/lib/app/classes.dex" $LIB_DEX -- "$HERE/src/app/assets"

if [ -n "$YTDLP" ]; then
  # the newest yt-dlp zipapp replaces the 2025 one from the base APK
  mkdir -p "$WORK/ytdlp/res/raw"
  cp "$YTDLP" "$WORK/ytdlp/res/raw/ytdlp"
  ( cd "$WORK/ytdlp" && zip -q -X "$WORK/unsigned.apk" res/raw/ytdlp ) && echo "yt-dlp: $(python3 -c "import zipfile,sys;print(zipfile.ZipFile(sys.argv[1]).read('yt_dlp/version.py').decode().split(chr(39))[1])" "$YTDLP")"
fi

echo "== 6/7 zipalign"
"$ZIPALIGN" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"

echo "== 7/7 sign"
storePass="$(grep '^storePass=' "$KS_PROPS" | cut -d= -f2-)"
keyPass="$(grep '^keyPass=' "$KS_PROPS" | cut -d= -f2-)"
alias="$(grep '^alias=' "$KS_PROPS" | cut -d= -f2-)"
"$APKSIGNER" sign --ks "$KS_FILE" --ks-key-alias "$alias" --ks-pass "pass:$storePass" --key-pass "pass:$keyPass" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --out "$OUT/DEMUSIC-$VERSION.apk" "$WORK/aligned.apk"
"$APKSIGNER" verify --print-certs "$OUT/DEMUSIC-$VERSION.apk" | head -4

echo "== done: $OUT/DEMUSIC-$VERSION.apk"
sha256sum "$OUT/DEMUSIC-$VERSION.apk"
