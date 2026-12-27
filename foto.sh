#!/usr/bin/env bash
# Captura del S24 solo si IG Stickers está delante y no es la pantalla de inicio de sesión. Recorta la barra de estado.
set -e
export MSYS_NO_PATHCONV=1
ADB="${ANDROID_HOME:?}/platform-tools/adb.exe"; D="${IGS_DEVICE:?}"; OUT="$1"
FOCUS=$("$ADB" -s "$D" shell dumpsys window displays | awk '/mDisplayId=0 /{d=1} /mDisplayId=[1-9]/{d=0} d && /mCurrentFocus/{print; exit}')
case "$FOCUS" in
  *LoginActivity*) echo "inicio de sesión en pantalla: no capturo"; exit 1;;
  *app.igstickers/*) ;;
  *) echo "IG Stickers no está delante: no capturo"; exit 1;;
esac
"$ADB" -s "$D" exec-out screencap -p > "$OUT"
head -c 8 "$OUT" | grep -q PNG || { echo "captura no válida"; exit 1; }
