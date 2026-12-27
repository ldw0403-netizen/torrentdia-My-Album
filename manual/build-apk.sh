#!/usr/bin/env bash
# MyAlbum v2.0.1 Android APK — direct build-tools build (Gradle daemon unavailable in sandbox)
set -euo pipefail

BUILD="$HOME/workspace/myalbum/build"
MANUAL="$BUILD/manual"
export JAVA_HOME="$HOME/workspace/tools/jdk-21.0.5+11"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$HOME/workspace/tools/android-sdk/build-tools/35.0.0"
ANDROID_JAR="$HOME/workspace/tools/android-sdk/platforms/android-35/android.jar"
KOTLINC="$HOME/workspace/tools/kotlinc/bin/kotlinc"
WORK="$MANUAL/work"
OUT="$BUILD/output/MyAlbum_v2.0.1_Android.apk"
mkdir -p "$WORK" "$BUILD/output"

echo "== extract AARs =="
rm -rf "$WORK/aar" "$WORK/jars" "$WORK/reslibs"
mkdir -p "$WORK/aar" "$WORK/jars" "$WORK/reslibs"
python3 - "$MANUAL/deps2" "$WORK" <<'EOF'
import os, sys, zipfile, re, shutil
deps, work = sys.argv[1], sys.argv[2]
packages = []
for fname in sorted(os.listdir(deps)):
    path = os.path.join(deps, fname)
    if fname.endswith('.jar'):
        shutil.copy(path, os.path.join(work, 'jars', fname))
        continue
    if not fname.endswith('.aar'):
        continue
    name = fname[:-4]
    dest = os.path.join(work, 'aar', name)
    os.makedirs(dest, exist_ok=True)
    with zipfile.ZipFile(path) as z:
        z.extractall(dest)
    cj = os.path.join(dest, 'classes.jar')
    if os.path.exists(cj):
        shutil.copy(cj, os.path.join(work, 'jars', name + '.jar'))
    # nested libs
    libs = os.path.join(dest, 'libs')
    if os.path.isdir(libs):
        for f in os.listdir(libs):
            if f.endswith('.jar'):
                shutil.copy(os.path.join(libs, f), os.path.join(work, 'jars', name + '-' + f))
    res = os.path.join(dest, 'res')
    if os.path.isdir(res) and os.listdir(res):
        shutil.copytree(res, os.path.join(work, 'reslibs', name))
    mf = os.path.join(dest, 'AndroidManifest.xml')
    if os.path.exists(mf):
        text = open(mf, encoding='utf-8', errors='ignore').read()
        m = re.search(r'package="([^"]+)"', text)
        if m:
            packages.append(m.group(1))
print(':'.join(sorted(set(packages))))
with open(os.path.join(work, 'extra-packages.txt'), 'w') as f:
    f.write(':'.join(sorted(set(packages))))
EOF
EXTRA_PACKAGES="$(cat "$WORK/extra-packages.txt"):com.getcapacitor.android"
echo "extra packages: $EXTRA_PACKAGES"

echo "== assets =="
rm -rf "$WORK/assets"
mkdir -p "$WORK/assets/public"
cp "$BUILD/www/"* "$WORK/assets/public/"
cp "$BUILD/capacitor.config.json" "$WORK/assets/"
cp "$BUILD/android/app/src/main/assets/capacitor.plugins.json" "$WORK/assets/"
cp "$BUILD/node_modules/@capacitor/android/capacitor/src/main/assets/native-bridge.js" "$WORK/assets/"
touch "$WORK/assets/public/cordova.js" "$WORK/assets/public/cordova_plugins.js"

echo "== manifest (add package attr for aapt2) =="
sed 's|<manifest xmlns:android="http://schemas.android.com/apk/res/android">|<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.myalbum.app">|' \
  "$BUILD/android/app/src/main/AndroidManifest.xml" > "$WORK/AndroidManifest.xml"

echo "== aapt2 compile resources =="
rm -rf "$WORK/compiled" "$WORK/gen"
mkdir -p "$WORK/compiled" "$WORK/gen"
RES_ZIPS=()
compile_res() {
  local dir="$1" name="$2"
  if [ -d "$dir" ] && [ -n "$(ls -A "$dir" 2>/dev/null)" ]; then
    "$BT/aapt2" compile --dir "$dir" -o "$WORK/compiled/$name.zip"
    RES_ZIPS+=("$WORK/compiled/$name.zip")
  fi
}
compile_res "$BUILD/node_modules/@capacitor/android/capacitor/src/main/res" capacitor
for d in "$WORK/reslibs"/*/; do
  compile_res "$d" "$(basename "$d")"
done
# app resources last so they overlay library resources (Gradle merge order)
compile_res "$BUILD/android/app/src/main/res" app
echo "res zips: ${#RES_ZIPS[@]}"

echo "== aapt2 link =="
rm -f "$WORK/unsigned.apk"
"$BT/aapt2" link -o "$WORK/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$WORK/AndroidManifest.xml" \
  -A "$WORK/assets" \
  --java "$WORK/gen" \
  --extra-packages "$EXTRA_PACKAGES" \
  --min-sdk-version 23 --target-sdk-version 35 \
  --version-code 20001 --version-name 2.0.1 \
  --auto-add-overlay \
  -0 png -0 jpg -0 webp \
  "${RES_ZIPS[@]}"

echo "== fix R styleable ordering to match AAR R.txt (precompiled lib index constants) =="
python3 "$MANUAL/fix-r-styleables.py" "$WORK"

echo "== compile Java (Capacitor + plugins + R) =="
rm -rf "$WORK/classes"
mkdir -p "$WORK/classes"
CP="$ANDROID_JAR:$(ls "$WORK/jars"/*.jar | paste -sd:)"
find "$BUILD/node_modules/@capacitor/android/capacitor/src/main/java" \
     "$BUILD/node_modules/@capacitor/app/android/src/main/java" \
     "$WORK/gen" -name '*.java' > "$WORK/java-sources.txt"
wc -l "$WORK/java-sources.txt"
"$JAVA_HOME/bin/javac" -encoding UTF-8 --release 17 -classpath "$CP" \
  -d "$WORK/classes" @"$WORK/java-sources.txt"

echo "== compile Kotlin =="
"$KOTLINC" -jvm-target 17 -classpath "$CP:$WORK/classes" -d "$WORK/classes" \
  "$BUILD/android/app/src/main/java/com/myalbum/app/ImportEngine.kt" \
  "$BUILD/android/app/src/main/java/com/myalbum/app/NativeFramePlugin.kt" \
  "$BUILD/android/app/src/main/java/com/myalbum/app/ImportService.kt" \
  "$BUILD/android/app/src/main/java/com/myalbum/app/InAppWebActivity.kt" \
  "$BUILD"/node_modules/@capacitor/filesystem/android/src/main/kotlin/com/capacitorjs/plugins/filesystem/*.kt

echo "== compile MainActivity =="
"$JAVA_HOME/bin/javac" -encoding UTF-8 --release 17 -classpath "$CP:$WORK/classes" \
  -d "$WORK/classes" \
  "$BUILD/android/app/src/main/java/com/myalbum/app/MainActivity.java"

echo "== d8 =="
rm -rf "$WORK/dex"
mkdir -p "$WORK/dex"
"$BT/d8" --lib "$ANDROID_JAR" --min-api 23 --output "$WORK/dex" \
  $(find "$WORK/classes" -name '*.class') "$WORK"/jars/*.jar
ls -lh "$WORK/dex"

echo "== pack dex + native libs =="
python3 - "$WORK" <<'EOF'
import os, sys, zipfile
work = sys.argv[1]
apk = os.path.join(work, 'unsigned.apk')
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    dexdir = os.path.join(work, 'dex')
    for f in sorted(os.listdir(dexdir)):
        if f.endswith('.dex'):
            z.write(os.path.join(dexdir, f), f)
            print('added', f)
    # native libs from AARs
    aardir = os.path.join(work, 'aar')
    for name in sorted(os.listdir(aardir)):
        jni = os.path.join(aardir, name, 'jni')
        if not os.path.isdir(jni):
            continue
        for abi in sorted(os.listdir(jni)):
            abidir = os.path.join(jni, abi)
            if not os.path.isdir(abidir):
                continue
            for f in sorted(os.listdir(abidir)):
                if f.endswith('.so'):
                    z.write(os.path.join(abidir, f), f'lib/{abi}/{f}')
                    print('added', f'lib/{abi}/{f}')
EOF

echo "== zipalign + sign =="
rm -f "$WORK/aligned.apk" "$OUT"
"$BT/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
KS_PASS="$(grep '^storePassword=' "$BUILD/android/keystore.properties" | cut -d= -f2-)"
printf '%s\n%s\n' "$KS_PASS" "$KS_PASS" > "$WORK/ks-pass.txt"
chmod 600 "$WORK/ks-pass.txt"
"$BT/apksigner" sign \
  --ks "$BUILD/myalbum-release.keystore" --ks-key-alias myalbum \
  --ks-pass "file:$WORK/ks-pass.txt" --key-pass "file:$WORK/ks-pass.txt" \
  --out "$OUT" "$WORK/aligned.apk"
rm -f "$WORK/ks-pass.txt"
echo "== done: $OUT =="
ls -lh "$OUT"
