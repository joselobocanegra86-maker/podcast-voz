#!/bin/bash
set -e
BASE=$(cd "$(dirname "$0")/.." && pwd)
export JAVA_HOME=$BASE/tools/jdk17
export PATH=$JAVA_HOME/bin:$PATH
SDK=$BASE/tools/sdk
BT=$SDK/build-tools/34.0.0
PROJ=$BASE/project
OUT=$BASE/build
rm -rf $OUT; mkdir -p $OUT/classes $OUT/dex $OUT/res
# recursos
$BT/aapt2 compile --dir $PROJ/app/src/main/res -o $OUT/res.zip
sed 's/<manifest /<manifest package="mx.joselo.podcastvoz" /' $PROJ/app/src/main/AndroidManifest.xml > $OUT/AndroidManifest.xml
$BT/aapt2 link -o $OUT/unsigned.apk -I $SDK/platforms/android-34/android.jar --manifest $OUT/AndroidManifest.xml --auto-add-overlay $OUT/res.zip --java $OUT/gen --min-sdk-version 26 --target-sdk-version 34 --version-code 4 --version-name 4.0
# java
find $PROJ/app/src/main/java $OUT/gen -name "*.java" > $OUT/sources.txt
javac -encoding UTF-8 -source 17 -target 17 -cp $SDK/platforms/android-34/android.jar -d $OUT/classes @$OUT/sources.txt
# dex
$BT/d8 --lib $SDK/platforms/android-34/android.jar --min-api 26 --output $OUT/dex $(find $OUT/classes -name "*.class")
cd $OUT && zip -q unsigned.apk -j dex/classes.dex
$BT/zipalign -f -p 4 $OUT/unsigned.apk $OUT/aligned.apk
# keystore debug propio
if [ ! -f $BASE/debug.keystore ]; then
 keytool -genkeypair -keystore $BASE/debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=PodcastVoz,O=Joselo,C=MX"
fi
mkdir -p $HOME/workspace/your_files
$BT/apksigner sign --ks $BASE/debug.keystore --ks-pass pass:android --key-pass pass:android --out $HOME/workspace/your_files/podcast-voz.apk $OUT/aligned.apk
$BT/apksigner verify --verbose $HOME/workspace/your_files/podcast-voz.apk
ls -lh $HOME/workspace/your_files/podcast-voz.apk
$BT/aapt2 dump badging $HOME/workspace/your_files/podcast-voz.apk | head -20
