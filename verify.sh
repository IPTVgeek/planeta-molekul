#!/usr/bin/env bash
# Проверка: собран ли APK именно из этого кода.
# Скрипт сам собирает код приложения и сравнивает его с тем, что лежит внутри APK.
# Нужны JDK 17 или новее, unzip и Android SDK (platforms;android-36, build-tools;36.0.0).
# Запуск: ANDROID_HOME=/путь/к/sdk ./verify.sh planeta-molekul.apk
set -euo pipefail
APK=$(realpath "$1"); cd "$(dirname "$0")"
BT=$ANDROID_HOME/build-tools/36.0.0; J=$ANDROID_HOME/platforms/android-36/android.jar; M=app/src/main; O=out
rm -rf $O; mkdir -p $O/gen $O/cls $O/dex $O/apk
VC=$(grep -oP 'versionCode \K\d+' app/build.gradle); VN=$(grep -oP "versionName '\K[^']+" app/build.gradle)
sed 's/<manifest /<manifest package="ru.planetamolekul.app" /' $M/AndroidManifest.xml > $O/AndroidManifest.xml
$BT/aapt2 compile --dir $M/res -o $O/res.zip
$BT/aapt2 link -o $O/a.apk -I $J --manifest $O/AndroidManifest.xml --java $O/gen --min-sdk-version 24 --target-sdk-version 36 --version-code $VC --version-name $VN $O/res.zip
javac -nowarn -source 11 -target 11 -cp $J -d $O/cls $O/gen/ru/planetamolekul/app/R.java $M/java/ru/planetamolekul/app/*.java 2>/dev/null
$BT/d8 --release --min-api 24 --lib $J --output $O/dex $(find $O/cls -name '*.class')
unzip -q -o "$APK" classes.dex AndroidManifest.xml resources.arsc -d $O/apk
unzip -q -o $O/a.apk AndroidManifest.xml resources.arsc -d $O/dex
bad=0
for f in classes.dex AndroidManifest.xml resources.arsc; do
  if cmp -s $O/dex/$f $O/apk/$f; then echo "совпадает   $f"; else echo "ОТЛИЧАЕТСЯ  $f"; bad=1; fi
done
echo; echo "Подпись:"; $BT/apksigner verify --print-certs "$APK" | grep SHA-256
echo; echo "Исполняемый код, кроме classes.dex:"; unzip -Z1 "$APK" | grep -E '\.(dex|so|jar)$' | grep -v '^classes.dex$' || echo "нет"
exit $bad
