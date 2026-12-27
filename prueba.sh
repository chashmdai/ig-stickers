#!/usr/bin/env bash
# Pruebas de códecs en el teléfono conectado. Uso: ./prueba.sh [Clase#método]
set -e
export MSYS_NO_PATHCONV=1
ADB="${ANDROID_HOME:?}/platform-tools/adb.exe"; D="${IGS_DEVICE:?serie del teléfono}"
./gradlew.bat :media:assembleDebugAndroidTest --console=plain -q 2>&1 | grep -E "^e:|error:|FAILED|What went" || true
"$ADB" -s "$D" install -r -t media/build/outputs/apk/androidTest/debug/media-debug-androidTest.apk | tail -1
"$ADB" -s "$D" logcat -c
"$ADB" -s "$D" shell am instrument -w ${1:+-e class app.igstickers.media.MediaOnDeviceTest#$1} app.igstickers.media.test/androidx.test.runner.AndroidJUnitRunner | grep -E "^OK|^[0-9]+\)|Error|Exception|Tests run" || true
"$ADB" -s "$D" logcat -d -s IGStickersPrueba:I | grep -v beginning | cut -c1-600
