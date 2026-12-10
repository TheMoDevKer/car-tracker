#!/bin/bash
# CarTracker build: aapt2 -> javac -> d8 -> zipalign -> apksigner (no Gradle).
# Signs with release.keystore when present, else a debug keystore.
set -e
cd "$(dirname "$0")"
SDK=~/workspace/tools/android-sdk
BT=$SDK/build-tools/34.0.0
export PATH=~/workspace/tools/jdk17/bin:$PATH
APP=app
OUT=out
rm -rf $OUT/compiled.zip $OUT/compiled-aar $OUT/aar $OUT/gen $OUT/classes $OUT/dex $OUT/CarTracker-unsigned.apk $OUT/CarTracker.apk $OUT/sources.txt
mkdir -p $OUT/gen $OUT/classes $OUT/dex $OUT/compiled-aar $OUT/aar

# 1. compile resources
"$BT/aapt2" compile --dir $APP/src/main/res -o $OUT/compiled.zip

# 1b. AndroidX AARs vendored under libs/androidx (resolved
# dependency tree of recyclerview 1.3.2 — see
# libs/androidx/VERSIONS.txt). Each AAR is unpacked, its
# res/ (when present) is aapt2-compiled, and its
# classes.jar goes on the javac/d8 classpath. The link
# step gets --extra-packages for the AAR packages whose
# classes reference their own R class (recyclerview,
# core, lifecycle.runtime, customview.poolingcontainer —
# verified by scanning classes.jar for R$ refs; the
# other AARs reference no R class).
AAR_PKGS="androidx.recyclerview androidx.core androidx.lifecycle.runtime androidx.customview.poolingcontainer"
ANDROIDX_JARS=""
AAR_COMPILED=""
for aar in libs/androidx/*.aar; do
    name=$(basename "$aar" .aar)
    mkdir -p "$OUT/aar/$name"
    unzip -q -o "$aar" -d "$OUT/aar/$name"
    ANDROIDX_JARS="$ANDROIDX_JARS:$OUT/aar/$name/classes.jar"
    if [ -d "$OUT/aar/$name/res" ] && [ -n "$(ls -A "$OUT/aar/$name/res" 2>/dev/null)" ]; then
        "$BT/aapt2" compile --dir "$OUT/aar/$name/res" -o "$OUT/compiled-aar/$name.zip"
        AAR_COMPILED="$AAR_COMPILED $OUT/compiled-aar/$name.zip"
    fi
done
for jar in libs/androidx/*.jar; do
    ANDROIDX_JARS="$ANDROIDX_JARS:$jar"
done
EXTRA_PKGS=""
for pkg in $AAR_PKGS; do
    EXTRA_PKGS="$EXTRA_PKGS --extra-packages $pkg"
done

# 2. link (also generates R.java)
"$BT/aapt2" link -o $OUT/CarTracker-unsigned.apk \
    --manifest $APP/src/main/AndroidManifest.xml \
    -I "$SDK/platforms/android-34/android.jar" \
    $OUT/compiled.zip $AAR_COMPILED --auto-add-overlay --java $OUT/gen $EXTRA_PKGS

# 3. javac (ZXing core + AndroidX on the classpath for QR generation / RecyclerView)
find $APP/src/main/java -name "*.java" > $OUT/sources.txt
javac -encoding UTF-8 \
    -cp "$SDK/platforms/android-34/android.jar:libs/zxing-core-3.5.3.jar$ANDROIDX_JARS" \
    -d $OUT/classes @$OUT/sources.txt $(find $OUT/gen -name "*.java")

# 4. d8 (app classes + ZXing core + AndroidX)
"$BT/d8" --output $OUT/dex $(find $OUT/classes -name "*.class") libs/zxing-core-3.5.3.jar $(echo "$ANDROIDX_JARS" | tr ':' ' ')

# 5. add classes.dex and assets to the apk
(cd $OUT/dex && zip -q ../CarTracker-unsigned.apk classes.dex)
(cd $APP/src/main && zip -q -r ../../../out/CarTracker-unsigned.apk assets)

# 6. zipalign
"$BT/zipalign" -f 4 $OUT/CarTracker-unsigned.apk $OUT/CarTracker.apk

# 7. sign
if [ -f release.keystore ]; then
    "$BT/apksigner" sign --ks release.keystore \
        --ks-pass pass:"$(cat release.keystore.pass)" \
        --ks-key-alias car-tracker-release \
        --out $OUT/CarTracker-signed.apk $OUT/CarTracker.apk
    mv $OUT/CarTracker-signed.apk $OUT/CarTracker.apk
else
    if [ ! -f debug.keystore ]; then
        keytool -genkeypair -v -keystore debug.keystore -alias androiddebugkey \
            -keyalg RSA -keysize 2048 -validity 10000 \
            -dname "CN=Android Debug, O=Android, C=US" \
            -storepass android -keypass android >/dev/null 2>&1
    fi
    "$BT/apksigner" sign --ks debug.keystore \
        --ks-pass pass:android --ks-key-alias androiddebugkey \
        --out $OUT/CarTracker-signed.apk $OUT/CarTracker.apk
    mv $OUT/CarTracker-signed.apk $OUT/CarTracker.apk
fi

ls -l $OUT/CarTracker.apk
