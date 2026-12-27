# Compila la versión final, comprueba firma y ajustes, y la instala por USB conservando los datos.
param([switch]$SinCompilar, [string]$Serie)
$ErrorActionPreference = 'Stop'
$raiz = Split-Path $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$adb = "$sdk\platform-tools\adb.exe"
$herramientas = (Get-ChildItem "$sdk\build-tools" | Sort-Object { [version]$_.Name } | Select-Object -Last 1).FullName

if (-not $SinCompilar) {
    & "$raiz\gradlew.bat" -p $raiz :app:assembleRelease --console=plain -q
    if ($LASTEXITCODE) { throw 'La compilación falló.' }
}
$origen = "$raiz\app\build\outputs\apk\release\app-release.apk"
$firma = & "$herramientas\apksigner.bat" verify --print-certs $origen
if ($LASTEXITCODE) { throw 'El APK no está firmado correctamente.' }
$datos = & "$herramientas\aapt2.exe" dump badging $origen
if ($datos -match 'application-debuggable') { throw 'El APK es depurable: no es la versión final.' }
$version = [regex]::Match(($datos -join "`n"), "versionName='([^']+)'").Groups[1].Value
$apk = "$raiz\entrega\IG-Stickers-$version.apk"
New-Item -ItemType Directory -Force "$raiz\entrega" | Out-Null
Copy-Item $origen $apk -Force
"APK $version verificado: $apk"
$firma | Select-String 'SHA-256 digest' | Select-Object -First 1 | ForEach-Object { $_.Line.Trim() }

$conectados = @(& $adb devices | Select-String '^(\S+)\s+device$' | ForEach-Object { $_.Matches[0].Groups[1].Value })
if (-not $Serie) {
    if ($conectados.Count -gt 1) { throw 'Hay varios dispositivos conectados. Indica cuál con -Serie.' }
    $Serie = $conectados | Select-Object -First 1
}
if (-not $Serie -or $Serie -notin $conectados) { throw 'No hay ningún teléfono conectado y autorizado. El APK queda listo en la carpeta entrega.' }
& $adb -s $Serie install -r $apk
if ($LASTEXITCODE) { throw 'No se pudo instalar.' }
& $adb -s $Serie shell am start -W -n app.igstickers/.MainActivity | Select-String 'Status|LaunchState|TotalTime' | ForEach-Object { $_.Line }
