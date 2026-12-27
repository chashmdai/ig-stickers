# IG Stickers

App Android personal, en español, para crear stickers cuadrados y guardarlos en «Tus stickers» de Instagram Direct.
Cliente no oficial, ajeno a Instagram y a Meta.

Todo el procesamiento ocurre en el teléfono. Solo el inicio de sesión y la subida usan Internet, directamente con
servidores de Instagram y Meta. Sin backend propio, telemetría ni servicios de conversión.

## Instalar o actualizar

Con el S24 conectado por USB y autorizado:

```powershell
.\herramientas\instalar.ps1            # compila, verifica la firma e instala conservando los datos
.\herramientas\instalar.ps1 -SinCompilar   # instala el último APK ya compilado
```

Antes de publicar una versión nueva, sube `versionCode` y `versionName` en `app/build.gradle.kts`.

La clave de firma está en `%USERPROFILE%\.android-keys\ig-stickers\`, fuera de Git. **Haz una copia en un lugar
seguro**: sin ella no se puede actualizar la app, solo desinstalarla (y con ella el historial) y volver a empezar.

## Módulos

| Módulo | Contenido |
| --- | --- |
| `media` | Lectura de fotos, GIF, WebP, video y audio; plan de fotogramas; codificación WebP con libwebp (NDK). |
| `instagram` | Integración no oficial, aislada: sesión cifrada, cliente HTTP y subida sin duplicados. |
| `app` | Editor, historial, exportación e interfaz en Compose. |

La vista previa y el archivo exportado recorren el mismo `FramePlan` y los dibuja el mismo `StickerPainter`.

## Si Instagram deja de aceptar subidas

El editor no depende de la integración y sigue funcionando. Lo habitual es que baste con actualizar
`instagram/src/main/assets/instagram_profile.json` (versión de la app que se declara e identificadores de las dos
operaciones GraphQL) y reinstalar. La ruta está documentada en
[subzeroid/instagrapi#3015](https://github.com/subzeroid/instagrapi/pull/3015):

1. `POST rupload.facebook.com/messenger_gif/…` con los bytes WebP sin recodificar. Devuelve un `media_id`.
2. `IGDirectConfigureCutoutStickerMutation` en `/graphql_www` guarda ese `media_id` en la colección.
3. `IGStickerConsolidatedQuery` lee la colección para comprobar el resultado.

Solo el paso 2 crea algo. `StickerPublisher` anota en disco cada paso y, si se pierde la respuesta, busca el sticker
en la colección antes de volver a pedirlo.

## Pruebas

```powershell
.\gradlew.bat :media:testDebugUnitTest :instagram:testDebugUnitTest :app:lintDebug
.\gradlew.bat :media:connectedDebugAndroidTest      # códecs, OpenGL y libwebp reales
```

Las pruebas de `app` en el dispositivo usan la app instalada: ejecútalas con `am instrument`, no con
`connectedAndroidTest`, que desinstala la app y borraría la sesión y el historial. En compilaciones de depuración,
el archivo `files/pruebas/sin-subidas` impide que cualquier toque automático llegue a la cuenta.

## Licencias

libwebp 1.6.0 (BSD, `media/src/main/cpp/libwebp/COPYING`) e Instrument Sans (OFL, `app/OFL-InstrumentSans.txt`).
