#!/bin/bash
# بناء APK تومة جانبي من غير Gradle: aapt2 → R.kt → kotlinc → d8 → zipalign → apksigner
set -e
SDK=/tmp/sdk
BT=$SDK/android-14
AJ=$SDK/android-34-ext12/android.jar
REPO=/workspace/toma-side
APP=$REPO/app
OUT=/tmp/build
VC=${1:?versionCode}; VN=${2:?versionName}
rm -rf $OUT/res.zip $OUT/base.apk $OUT/gen $OUT/classes $OUT/classes.jar $OUT/dex $OUT/unsigned.apk $OUT/aligned.apk $OUT/signed.apk
mkdir -p $OUT/gen $OUT/dex $OUT/classes
$BT/aapt2 compile --dir $APP/res -o $OUT/res.zip
$BT/aapt2 link -I $AJ --manifest $APP/AndroidManifest.xml -R $OUT/res.zip \
  --output-text-symbols $OUT/symbols.txt -o $OUT/base.apk \
  --version-code $VC --version-name $VN --min-sdk-version 26 --target-sdk-version 34 \
  --auto-add-overlay
python3 - "$OUT/symbols.txt" "$OUT/gen/R.kt" <<'PY'
import sys, collections
src, dst = sys.argv[1], sys.argv[2]
groups = collections.OrderedDict()
for line in open(src, encoding='utf-8'):
    parts = line.split()
    if len(parts) < 4 or parts[0] != 'int':
        continue
    typ, name, val = parts[1], parts[2], parts[3]
    groups.setdefault(typ, []).append((name, val))
with open(dst, 'w', encoding='utf-8') as f:
    f.write('package com.tamer.tomaside\n\nobject R {\n')
    for typ, items in groups.items():
        f.write('    object %s {\n' % typ)
        for name, val in items:
            f.write('        const val %s: Int = %s\n' % (name, val))
        f.write('    }\n')
    f.write('}\n')
PY
find $APP/src -name '*.kt' > $OUT/srcs.txt
echo "$OUT/gen/R.kt" >> $OUT/srcs.txt
$SDK/kotlinc/bin/kotlinc -nowarn -classpath $AJ -d $OUT/classes.jar @$OUT/srcs.txt 2>&1 | grep -v "^warning:" | head -20
$BT/d8 --lib $AJ --min-api 26 --output $OUT/dex $OUT/classes.jar $SDK/kotlinc/lib/kotlin-stdlib.jar
cd $OUT && cp base.apk unsigned.apk && cd $OUT/dex && zip -q ../unsigned.apk classes.dex
cd $OUT && $BT/zipalign -f -p 4 unsigned.apk aligned.apk
PASS=$(cat $REPO/keys/ks_pass.txt)
KS_PASS="$PASS" $BT/apksigner sign --ks $REPO/keys/toma-side.jks --ks-pass env:KS_PASS \
  --out /tmp/build/toma-side-$VN.apk aligned.apk
$BT/apksigner verify --print-certs /tmp/build/toma-side-$VN.apk | head -3
ls -l /tmp/build/toma-side-$VN.apk
sha256sum /tmp/build/toma-side-$VN.apk
