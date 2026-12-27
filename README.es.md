<picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/cover-dark.es.webp"><img alt="IG Stickers: stickers nativos para Instagram Direct, fijos o animados, hechos por completo en tu teléfono" src="docs/images/cover-light.es.webp"></picture>

[Descargar el APK](https://github.com/chashmdai/ig-stickers/releases/download/v1.0.2/IG-Stickers-1.0.2.apk) | [Todas las versiones](https://github.com/chashmdai/ig-stickers/releases) | [Cambios](CHANGELOG.md) | [English](README.md)

IG Stickers es una app Android que convierte una foto, un video, un GIF o un audio en un sticker y lo guarda en la
colección «Tus stickers» de Instagram Direct. Los animados se siguen moviendo y el fondo se queda, salvo que decidas
otra cosa.

> [!IMPORTANT]
> Es un cliente no oficial, ajeno a Instagram y a Meta. Depende de servicios privados que pueden cambiar o dejar de
> funcionar en cualquier momento. Lee [las limitaciones](#limitaciones) antes de conectar una cuenta.

## Demostración

<p align="center"><img alt="Creación de un sticker: recortar un video, encuadrarlo con dos dedos, elegir un fondo desenfocado, revisar el bucle y codificarlo" src="docs/images/demo.webp" width="300"></p>

<p align="center">App real, grabada en un Galaxy S24 Ultra con ilustraciones propias. Los círculos marcan los dedos. No hay ninguna cuenta conectada, así que termina en el inicio de sesión.</p>

## Qué la hace diferente

- **Stickers nativos.** El resultado aparece en «Tus stickers», listo para volver a enviarlo desde cualquier chat. No es una foto ni un GIF adjunto a un mensaje.
- **La animación se conserva.** El archivo se sube byte a byte. Después, la app descarga lo que sirve Instagram y lo compara con el original.
- **Tu encuadre, con el fondo incluido.** Nada se recorta de forma automática. Llena el cuadrado o encaja la imagen completa sobre un fondo transparente, desenfocado o de color.
- **Lo que ves es lo que exportas.** La vista previa y el codificador comparten el plan de fotogramas y el renderizador.
- **El trabajo lo hace tu teléfono.** También puedes editar y exportar sin conexión. El proyecto no tiene servidor, anuncios, analítica ni cuotas propias.

## Funciones

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screens-dark.webp"><img alt="Cuatro pantallas del editor: la línea de tiempo, el último y el primer fotograma superpuestos, un limón sobre un fondo de color y una onda de audio sobre la portada de un vinilo" src="docs/images/screens-light.webp"></picture>

- **Tramo.** Miniaturas, tiradores precisos y una ventana de duración fija que puedes desplazar.
- **Bucle.** Compara el último fotograma con el primero y elige corte directo, fundido o ida y vuelta.
- **Encuadre.** Desplaza, pellizca y gira. Elige el fondo entre los colores de la imagen.
- **Del sonido a la imagen.** Anima la onda de un fragmento de audio, con portada opcional.
- Importa desde Compartir o desde el selector del sistema, sin dar acceso a toda la galería.
- Los borradores se guardan solos. El historial queda en el teléfono y cada creación se puede volver a editar.
- Guarda el WebP terminado en la galería, con o sin cuenta de Instagram.
- Si se corta la conexión durante una subida, la app busca el sticker en la colección antes de reintentar, para no duplicarlo.
- Tema claro y oscuro, texto grande y etiquetas para TalkBack.

## Formatos compatibles

| Tipo | Probado en el teléfono | Resultado |
| --- | --- | --- |
| Foto | JPG, PNG, HEIC, WebP estático | Sticker fijo, con transparencia si el original la tiene |
| Animación | GIF, WebP animado | Sticker animado que conserva los tiempos originales |
| Video | MP4, MOV, MKV y WebM con H.264, HEVC o VP9, incluido HDR HLG | Sticker animado de hasta 30 fps |
| Audio | MP3, WAV, M4A | Onda animada, sin sonido |

Otros formatos pueden funcionar si el teléfono tiene el códec. Todos los stickers se exportan como WebP de 512 × 512.

## Instalación

Necesitas Android 14 o posterior en un teléfono ARM de 64 bits.

1. Descarga [IG-Stickers-1.0.2.apk](https://github.com/chashmdai/ig-stickers/releases/download/v1.0.2/IG-Stickers-1.0.2.apk) en el teléfono.
2. Ábrelo y, si Android lo pide, permite instalar desde ese navegador o gestor de archivos.
3. En la galería, comparte una foto o un video con **IG Stickers**. También puedes abrir la app y elegir un archivo.
4. Ajústalo y toca **Añadir a Instagram**. La primera vez inicias sesión en la página de Instagram.

Para actualizar, instala el APK nuevo encima del actual; se conservan el historial y la sesión. La app no busca
actualizaciones, así que sigue las versiones del repositorio si quieres recibir avisos.

<details>
<summary>Verificar la descarga</summary>

Cada versión incluye un archivo `.sha256`. En Windows, usa `Get-FileHash` en lugar de `sha256sum`:

```bash
sha256sum -c IG-Stickers-1.0.2.apk.sha256
apksigner verify --print-certs IG-Stickers-1.0.2.apk
```

La huella SHA-256 del certificado de firma debe ser:

```text
7ca00a438e4222f9118837d8793eb2d515df9788508370ad60f5ddbb1bbe93cf
```

</details>

## Privacidad

| Dato | Adónde va |
| --- | --- |
| Fotos, videos, audios y borradores | Se quedan en el almacenamiento privado de la app. Las copias de seguridad de Android los excluyen. |
| Sticker terminado | A Instagram, solo cuando tocas **Añadir a Instagram** y solo el archivo exportado. |
| Contraseña y código de verificación | Los escribes en instagram.com, dentro de un WebView. La app no los lee ni los guarda, y esa pantalla bloquea las capturas. |
| Sesión | Cifrada con una clave que custodia Android Keystore. Puedes cerrarla desde la cuenta. |
| Datos de uso | No se recogen. |

La app solo hace peticiones a servidores de Instagram y Meta. Como cualquier cliente, les envía tu dirección
IP, el modelo del teléfono, la versión de Android y el idioma. Nunca envía mensajes ni publica en tu perfil.

## Limitaciones

- **Puede dejar de funcionar.** Instagram no documenta estos servicios. Si cambian, las subidas pueden fallar hasta que se actualice la app. El editor y la exportación no dependen de ellos.
- **Tu cuenta es tu responsabilidad.** Las peticiones se identifican como una versión de Instagram para Android. Usar un cliente no oficial puede incumplir las condiciones de Instagram y acarrear restricciones. La app se detiene cuando Instagram pide una comprobación de seguridad; no intenta esquivarla.
- **Los límites los pone Instagram.** La app no añade cuotas, pero Instagram puede rechazar un archivo o frenar una cuenta. Se desconocen el tamaño y la duración máximos: el mayor sticker subido con esta app duraba 7 segundos y pesaba 1,3 MB. Si rechaza un archivo, la app propone ajustes para que elijas.
- **Se ha probado en un solo teléfono y una sola cuenta:** un Galaxy S24 Ultra con Android 17.
- **Los stickers no tienen sonido,** aunque salgan de un video o de un audio.

## Cómo funciona

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/flow-dark.es.png"><img alt="Leer, editar y codificar ocurre en el teléfono, también sin conexión. Con tu confirmación, el archivo va a Instagram Direct y la app comprueba lo que sirve Instagram" src="docs/images/flow-light.es.png"></picture>

| Módulo | Responsabilidad |
| --- | --- |
| [`media`](media) | Decodifica con MediaCodec, OpenGL ES y libwebp, planifica los fotogramas y codifica WebP en paralelo con el NDK. Sin interfaz ni red. |
| [`instagram`](instagram) | Gestiona la sesión cifrada, el cliente HTTP y las subidas sin duplicados. |
| [`app`](app) | Contiene el editor, el historial, la exportación y la interfaz, en Kotlin y Jetpack Compose. |

Una subida tiene tres pasos:

1. `messenger_gif` recibe los bytes del WebP y devuelve un identificador.
2. Una mutación GraphQL guarda ese identificador en la colección. Es el único paso que crea algo, y antes se anota en disco.
3. La app lee la colección, descarga el archivo servido y compara sus fotogramas, su duración y sus píxeles.

Los valores que más probablemente cambien están en [`instagram_profile.json`](instagram/src/main/assets/instagram_profile.json), separados del editor.

### Relación con instagrapi

La ruta de subida se resolvió primero en Python, en una contribución a [subzeroid/instagrapi](https://github.com/subzeroid/instagrapi/pull/3015) del autor de esta
app. Ese pull request seguía abierto y sin fusionar cuando se publicó la 1.0.2. IG Stickers reimplementa la ruta en
Kotlin y no depende de instagrapi ni de ese pull request.

## Compilar desde el código

Necesitas Git, JDK 21 o posterior y el SDK de Android con sus herramientas de línea de comandos. Define `ANDROID_HOME`
con la carpeta del SDK.

```bash
sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "ndk;27.1.12297006" "cmake;3.31.6"
git clone https://github.com/chashmdai/ig-stickers.git
cd ig-stickers
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

En Windows, usa `.\gradlew.bat`. La primera compilación descarga Gradle y las dependencias.

Las pruebas unitarias y el análisis estático se ejecutan con:

```bash
./gradlew :media:testDebugUnitTest :instagram:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug
```

`./gradlew :app:assembleRelease` genera un APK sin firmar, salvo que aportes [tu propia clave](CONTRIBUTING.md#releasing).
Android no instalará tu compilación sobre una versión oficial, porque las firmas son distintas.

## Contribuir y seguridad

[CONTRIBUTING.md](CONTRIBUTING.md) explica la preparación, las comprobaciones y qué encaja en el proyecto. Las
vulnerabilidades se comunican [en privado](https://github.com/chashmdai/ig-stickers/security/advisories/new), como indica [SECURITY.md](SECURITY.md).

## Licencia

[MIT](LICENSE). Los componentes incluidos y enlazados conservan sus licencias, detalladas en
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Instagram es una marca de Meta Platforms, Inc.
