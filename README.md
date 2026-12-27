<picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/cover-dark.webp"><img alt="IG Stickers: native stickers for Instagram Direct, still or animated, made entirely on your phone" src="docs/images/cover-light.webp"></picture>

[Download the APK](https://github.com/chashmdai/ig-stickers/releases/download/v1.0.2/IG-Stickers-1.0.2.apk) | [All releases](https://github.com/chashmdai/ig-stickers/releases) | [Changelog](CHANGELOG.md) | [Español](README.es.md)

IG Stickers is an Android app that turns a photo, a video, a GIF or an audio clip into a sticker and saves it to the
"Your stickers" collection in Instagram Direct. Animated stickers keep moving, and the background stays unless you
decide otherwise.

> [!IMPORTANT]
> This is an unofficial client, not affiliated with Instagram or Meta. It relies on private endpoints that can change
> or stop working at any time. Read [the limitations](#limitations) before connecting an account.

## Demo

<p align="center"><img alt="A sticker being made: trimming a clip, framing it with two fingers, choosing a blurred background, checking the loop and encoding it" src="docs/images/demo.webp" width="300"></p>

<p align="center">Real app, recorded on a Galaxy S24 Ultra with original artwork. The circles mark the fingers. No account is connected, so it ends at the login step.</p>

## What makes it different

- **Native stickers.** The result appears in "Your stickers", ready to send again from any chat. It is not a photo or a GIF attached to a message.
- **Animation that survives.** The encoded file is uploaded byte for byte. After that, the app downloads what Instagram serves and compares it with the original.
- **Your framing, background included.** Nothing is cut out automatically. Fill the square, or fit the whole image over a transparent, blurred or solid background.
- **What you see is what you export.** The preview and the encoder share the same frame plan and the same renderer.
- **Your phone does the work.** Editing and exporting also work offline. The project has no server, no ads, no analytics and no quotas of its own.

## Features

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screens-dark.webp"><img alt="Four editor screens: the trimming timeline, the last and first frames overlaid, a lemon on a solid background and an audio waveform over a record cover" src="docs/images/screens-light.webp"></picture>

- **Trim.** Thumbnails, precise handles and a fixed-length window you can slide.
- **Loop.** Compare the last frame with the first, then use a cut, a crossfade or a back-and-forth pass.
- **Frame.** Pan, pinch and rotate. Pick a background from the colors of the image.
- **Sound to image.** Animate the waveform of an audio fragment, with an optional cover.
- Import from the Android share sheet or the system picker, without granting access to the whole gallery.
- Drafts save themselves. The history stays on the phone, and any creation can be edited again.
- Save the finished WebP to the gallery, with or without an Instagram account.
- If a connection drops during an upload, the app looks for the sticker in the collection before retrying, to avoid duplicates.
- Light and dark themes, large text and TalkBack labels.

The interface is currently available in Spanish only.

## Supported formats

| Type | Tested on the device | Result |
| --- | --- | --- |
| Photo | JPG, PNG, HEIC, still WebP | Still sticker, with transparency when the source has it |
| Animation | GIF, animated WebP | Animated sticker that keeps the original frame timing |
| Video | MP4, MOV, MKV and WebM with H.264, HEVC or VP9, including HLG HDR | Animated sticker at up to 30 fps |
| Audio | MP3, WAV, M4A | Silent animated waveform |

Other formats may work if the phone has the codec. Every sticker is exported as a 512 × 512 WebP file.

## Install

You need Android 14 or later on a 64-bit ARM phone.

1. Download [IG-Stickers-1.0.2.apk](https://github.com/chashmdai/ig-stickers/releases/download/v1.0.2/IG-Stickers-1.0.2.apk) on the phone.
2. Open it and, if Android asks, allow installs from that browser or file manager.
3. In your gallery, share a photo or a video with **IG Stickers**. You can also open the app and pick a file.
4. Adjust it and tap **Añadir a Instagram**. The first time, you sign in on Instagram's own page.

To update, install the newer APK over the current one; your history and session are kept. The app does not check for
updates, so watch the repository's releases if you want to be notified.

<details>
<summary>Verify the download</summary>

Each release includes a `.sha256` file. On Windows, use `Get-FileHash` instead of `sha256sum`:

```bash
sha256sum -c IG-Stickers-1.0.2.apk.sha256
apksigner verify --print-certs IG-Stickers-1.0.2.apk
```

The SHA-256 fingerprint of the signing certificate must be:

```text
7ca00a438e4222f9118837d8793eb2d515df9788508370ad60f5ddbb1bbe93cf
```

</details>

## Privacy

| Data | Where it goes |
| --- | --- |
| Photos, videos, audio and drafts | They stay in the app's private storage. Android backups exclude them. |
| Finished sticker | To Instagram, only when you tap **Añadir a Instagram** and only the exported file. |
| Password and two-factor code | You type them on instagram.com, inside a WebView. The app does not read or store them, and that screen blocks screenshots. |
| Session | Encrypted with a key held by Android Keystore. You can sign out from the account sheet. |
| Usage data | None is collected. |

The app only makes requests to Instagram and Meta servers. Like any client, it sends them your IP address, the
phone model, the Android version and the language. It never sends messages or publishes to your profile.

## Limitations

- **It can stop working.** Instagram does not document these endpoints. If they change, uploads may fail until the app is updated. The editor and the export do not depend on them.
- **Your account is your responsibility.** Requests identify themselves as an Instagram for Android version. Using an unofficial client may breach Instagram's terms and could lead to restrictions. The app stops when Instagram asks for a security check; it does not try to bypass it.
- **Instagram sets the limits.** The app adds no quotas, but Instagram may reject a file or slow down an account. The maximum size and duration are unknown: the largest sticker uploaded with this app lasted 7 seconds and weighed 1.3 MB. If a file is rejected, the app suggests adjustments for you to choose.
- **It has been tested on one phone and one account:** a Galaxy S24 Ultra with Android 17.
- **Stickers have no sound,** even when they come from a video or an audio clip.

## How it works

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/flow-dark.png"><img alt="Read, edit and encode happen on the phone, also offline. With your confirmation, the file goes to Instagram Direct and the app checks what Instagram serves" src="docs/images/flow-light.png"></picture>

| Module | Responsibility |
| --- | --- |
| [`media`](media) | Decodes with MediaCodec, OpenGL ES and libwebp, plans the frames and encodes WebP in parallel through the NDK. No interface and no network. |
| [`instagram`](instagram) | Handles the encrypted session, the HTTP client and duplicate-safe uploads. |
| [`app`](app) | Contains the editor, history, export and interface, in Kotlin and Jetpack Compose. |

An upload has three steps:

1. `messenger_gif` receives the WebP bytes and returns a media ID.
2. A GraphQL mutation saves that ID to the collection. This is the only step that creates something, and it is recorded on disk first.
3. The app reads the collection, downloads the served file and compares its frames, duration and pixels.

The values most likely to change live in [`instagram_profile.json`](instagram/src/main/assets/instagram_profile.json), apart from the editor.

### Relation to instagrapi

The upload route was first worked out in Python, in a contribution to
[subzeroid/instagrapi](https://github.com/subzeroid/instagrapi/pull/3015) by the author of this app. That pull request was open and had not been merged when 1.0.2 was
published. IG Stickers reimplements the route in Kotlin and does not depend on instagrapi or on that pull request.

## Building from source

You need Git, JDK 21 or later, and the Android SDK with its command-line tools. Set `ANDROID_HOME` to the SDK folder.

```bash
sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "ndk;27.1.12297006" "cmake;3.31.6"
git clone https://github.com/chashmdai/ig-stickers.git
cd ig-stickers
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `.\gradlew.bat`. The first build downloads Gradle and the dependencies.

Run the unit tests and the static analysis with:

```bash
./gradlew :media:testDebugUnitTest :instagram:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug
```

`./gradlew :app:assembleRelease` produces an unsigned APK unless you provide [your own key](CONTRIBUTING.md#releasing).
Android will not install your build over an official release, because the signatures differ.

## Contributing and security

[CONTRIBUTING.md](CONTRIBUTING.md) explains the setup, the checks and what fits in the project. Report vulnerabilities
[privately](https://github.com/chashmdai/ig-stickers/security/advisories/new), as described in [SECURITY.md](SECURITY.md).

## License

[MIT](LICENSE). Bundled and linked components keep their own licenses, listed in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Instagram is a trademark of Meta Platforms, Inc.
