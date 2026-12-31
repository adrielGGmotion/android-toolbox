# Building

Open the folder in Android Studio and press Run, or:

```
./gradlew assembleDebug
```

`tools/build.sh` builds the same app without the Android SDK.

No signing key is in this repository. Android Studio uses its own test key, and `tools/build.sh` makes one the first time. To always sign with the same key, keep it in `tools/debug.keystore`. Git ignores that file. An app signed with another key can't be installed over this one.

## Releases

GitHub builds every push. For a release:

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts` and in `tools/build.sh`.
2. Write what's new in `docs/releases/`, in a file named like the version, and a short one for F-Droid in `fastlane/metadata/android/en-US/changelogs/`, named like the `versionCode` and with 500 characters at most.
3. On GitHub, open **Actions**, **Release**, and press **Run workflow**.

It takes my newest GitHub photo for the "Made by" card, saves it in the source if it changed, builds the app from its source, signs it, and puts the APK and its SHA-256 in a draft release. The draft stays hidden until someone publishes it, and publishing makes the tag.

It needs four repository secrets:

| Secret | What it is |
|---|---|
| `SIGNING_KEY` | The keystore file, as base64 |
| `SIGNING_STORE_PASSWORD` | The password of the keystore |
| `SIGNING_KEY_ALIAS` | The name of the key in it |
| `SIGNING_KEY_PASSWORD` | The password of the key |

```
keytool -genkeypair -v -keystore release.keystore -alias toolbox -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 release.keystore
```

Keep a copy of the keystore somewhere safe. Without it, no update can be installed over the app.

## F-Droid

The texts and pictures for F-Droid are in `fastlane/metadata/android/en-US`. F-Droid builds each version from its tag and compares it with the APK of the release, so the two must be the same.
