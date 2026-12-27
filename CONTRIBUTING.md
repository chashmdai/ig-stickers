# Contributing

Bug reports, fixes and documentation improvements are welcome, in English or Spanish. The interface, the code
comments and the tests are written in Spanish; please keep new code consistent with them.

## Before you start

- **Bugs:** open an [issue](https://github.com/chashmdai/ig-stickers/issues/new/choose) with the app version, the phone,
  the Android version and the kind of file you used.
- **Larger changes:** open an issue first, so that nobody works on something that will not be merged.
- **Security problems:** follow [SECURITY.md](SECURITY.md) instead of opening an issue.

The project is a sticker editor. Features that send messages, publish to a profile, automate an account, read data
from other people or bypass an Instagram check will not be accepted.

## Setting up

Follow [Building from source](README.md#building-from-source). A debug build and an official release have different
signatures, so Android will not install one over the other. Uninstalling the app deletes its history and session.

## Where things live

| Module | Responsibility |
| --- | --- |
| `media` | Reading media, planning frames and encoding WebP. No interface and no network. |
| `instagram` | Session, HTTP client and duplicate-safe uploads. The only module that talks to Instagram. |
| `app` | Editor, history, export and Compose interface. |

Two rules keep the project maintainable:

1. The preview and the exported file must use the same `FramePlan` and the same `StickerPainter`.
2. Nothing outside `instagram` may depend on how Instagram's private endpoints work.

## Checks

```bash
./gradlew :media:testDebugUnitTest :instagram:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug
./gradlew :media:connectedDebugAndroidTest
```

The second command needs an arm64 phone, because it exercises real codecs, OpenGL and libwebp.

The tests in `app/src/androidTest` drive the installed app. Run them on a phone without personal data, or with
`am instrument`: `:app:connectedDebugAndroidTest` uninstalls the app when it finishes and deletes its history.
They create `files/pruebas/sin-subidas`, which blocks uploads in debug builds.

**Automated tests must never upload to a real account.** `StickerPublisherTest` covers the upload logic against a
local server.

## Pull requests

- Keep each pull request to one topic and explain how you checked it.
- Add a test when you fix a bug that a test can catch.
- For interface changes, attach a screenshot in light and dark mode.
- Do not commit personal media, sessions, keys or captures that show an account. Test samples must be synthetic.

## Releasing

Gradle signs the build when `~/.android-keys/ig-stickers/keystore.properties` exists. The key stays outside the
repository and must never be committed:

```properties
storeFile=/absolute/path/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts` and add an entry to `CHANGELOG.md`.
2. Commit, then create the tag `vX.Y.Z`.
3. Build from a clean clone of that tag, so that the APK matches the published source.
4. On Windows, `herramientas\instalar.ps1` builds, verifies the signature and installs over the current version.
5. Publish the APK, its `.sha256` file and `THIRD_PARTY_NOTICES.md` in a GitHub release.

## License

By contributing, you agree that your work is distributed under the [MIT License](LICENSE).
