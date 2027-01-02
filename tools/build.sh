#!/bin/bash
# Builds the APK without Gradle or the Android SDK, from parts on Maven Central and in Ubuntu.
# Normal way: open the project in Android Studio. This is for machines that can't reach Google's servers.
# Needs: JDK 17+, aapt2, zipalign, apksigner, and a folder TC with
#   android-api.jar (Robolectric android-all 16, classes only), res14.jar (android-all 14, for its resources),
#   (run tools/Desugar.java over shizuku-api.jar, and over the Kotlin library into kotlin-stdlib-plain.jar, with ASM on the classpath)
#   kotlin-*.jar (compiler 2.2.21), dalvik-dx-16.0.1.jar, shizuku-*.jar, pg/*.jar (ProGuard 7.7)
set -e
cd "$(dirname "$0")/.."
TC=${TC:?set TC to that folder}; ID=io.github.adrielggmotion.toolbox; O=build/offline; VER=1.0.1; CODE=22
unset JAVA_TOOL_OPTIONS
# NIGHTLY=5 makes the same as ./gradlew assembleRelease -Pnightly=5.
MORE=; if [ -n "$NIGHTLY" ]; then ID=$ID.nightly; CODE=$NIGHTLY; VER=$VER-nightly.$NIGHTLY; MORE="-R $O/more.zip --auto-add-overlay --rename-manifest-package $ID"; fi
rm -rf $O/gen $O/dex $O/res.zip $O/more.zip; mkdir -p $O/gen $O/dex
sed "s/\${applicationId}/$ID/g; s/<manifest /<manifest package=\"io.github.adrielggmotion.toolbox\" /" app/src/main/AndroidManifest.xml > $O/AndroidManifest.xml
TESTS=; if [ -n "$TEST" ]; then TESTS="tools/selftest/SelfTest.kt tools/selftest/FilterTest.kt tools/selftest/Poke.kt tools/selftest/Snap.kt"; VER=$VER-test
  sed -i 's|</application>|<activity android:name=".SelfTest" android:exported="true"/><activity android:name=".FilterTest" android:exported="true"/><activity android:name=".Snap" android:exported="true"/><receiver android:name=".Poke" android:exported="true"/></application>|; s|android:exported="false"|android:exported="true"|; s|".ToolActivity"|".ToolActivity" android:exported="true"|' $O/AndroidManifest.xml; fi
aapt2 compile --dir app/src/main/res -o $O/res.zip
aapt2 compile --dir app/src/nightly/res -o $O/more.zip
aapt2 link $MORE -I $TC/res14.jar --manifest $O/AndroidManifest.xml -A app/src/main/assets --java $O/gen --proguard $O/aapt.pro \
  --min-sdk-version 30 --target-sdk-version 36 --version-code $CODE --version-name $VER -o $O/base.apk $O/res.zip
CP=$TC/shizuku-api.jar:$TC/shizuku-provider.jar:$TC/shizuku-shared.jar:$TC/shizuku-aidl.jar
SRC="$(find app/src/main/kotlin -name '*.kt' | sort) $TESTS"
NEW=$(cat $SRC $O/gen/*/*/*/*/R.java | sha1sum | cut -d' ' -f1)
if [ "$(cat $O/classes.sha 2>/dev/null)" != "$NEW" ]; then
  rm -rf $O/classes $O/classes.sha; mkdir -p $O/classes
  javac -nowarn --release 8 -d $O/classes $(find $O/gen -name R.java) 2>&1 | grep -v 'warning' || true
  java -Xmx3g -cp "$TC/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 1.8 -Xjdk-release=1.8 \
    -Xlambdas=class -Xsam-conversions=class -Xstring-concat=inline -Xno-call-assertions -Xno-param-assertions -Xno-receiver-assertions \
    -Xsuppress-version-warnings -cp $TC/kotlin-stdlib-2.2.21.jar:$CP:$TC/android-api.jar:$O/classes -d $O/classes $SRC
  echo $NEW > $O/classes.sha
fi
java -Xmx2g -cp "$TC/pg/*:$TC/kotlin-stdlib-2.2.21.jar" proguard.ProGuard -injars $O/classes -injars $TC/kotlin-stdlib-plain.jar \
  -injars "$TC/shizuku-api.jar(!META-INF/**):$TC/shizuku-provider.jar(!META-INF/**):$TC/shizuku-shared.jar(!META-INF/**):$TC/shizuku-aidl.jar(!META-INF/**)" \
  -libraryjars $TC/android-api.jar -libraryjars "$(java -XshowSettings:properties -version 2>&1 | sed -n 's/ *java.home = //p')/jmods/java.base.jmod(!**.jar;!module-info.class)" \
  -outjars $O/small.jar -include app/proguard-rules.pro -include $O/aapt.pro -dontwarn -dontnote -ignorewarnings -optimizations '!class/merging/*,!code/allocation/variable' \
  -optimizationpasses 2 -allowaccessmodification -keepattributes '*Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable' > $O/proguard.log
java -Xmx2g -cp $TC/dalvik-dx-16.0.1.jar com.android.dx.command.Main --dex --min-sdk-version=28 --output=$O/dex/classes.dex $O/small.jar
# dx can't make lambdas that only appear at run time. If one slipped through, the app would crash there.
python3 - $O/dex/classes.dex <<'PY'
import struct, sys
d = open(sys.argv[1], 'rb').read(); at = struct.unpack_from('<I', d, 0x34)[0]
bad = [t for t in (struct.unpack_from('<H', d, at + 4 + i * 12)[0] for i in range(struct.unpack_from('<I', d, at)[0])) if t in (7, 8)]
if bad: sys.exit('invokedynamic left in the dex: run tools/Desugar.java over that library')
PY
cp $O/base.apk $O/raw.apk
(cd $O/dex && zip -q -0 ../raw.apk classes*.dex)
zipalign -f 4 $O/raw.apk $O/aligned.apk
[ -f tools/debug.keystore ] || keytool -genkeypair -keystore tools/debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10950 -dname "CN=Android Debug,O=Android,C=US"
apksigner sign --ks tools/debug.keystore --ks-pass pass:android --min-sdk-version 30 --out $O/android-toolbox-$VER.apk $O/aligned.apk
ls -la $O/android-toolbox-$VER.apk
