#!/usr/bin/env bash
# Abre un archivo de prueba en el editor por la misma vía que Compartir. Solo compilación de depuración.
# Uso: ./abrir.sh ruta/local.ext tipo/mime
set -e
export MSYS_NO_PATHCONV=1
ADB="${ANDROID_HOME:?}/platform-tools/adb.exe"; D="${IGS_DEVICE:?}"; N=$(basename "$1")
"$ADB" -s "$D" push "$1" "/data/local/tmp/igs_$N" >/dev/null
"$ADB" -s "$D" shell "run-as app.igstickers sh -c 'mkdir -p files/pruebas; cat > files/pruebas/$N' < /data/local/tmp/igs_$N; rm /data/local/tmp/igs_$N; am start -W -n app.igstickers/.MainActivity -a android.intent.action.SEND -t '$2' --eu android.intent.extra.STREAM file:///data/user/0/app.igstickers/files/pruebas/$N" | grep -E "Status|TotalTime|Error" || true
