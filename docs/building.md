# Building

Open the folder in Android Studio and press Run, or:

```
./gradlew assembleDebug
```

`tools/build.sh` builds the same app without the Android SDK.

No signing key is in this repository. Android Studio uses its own test key, and `tools/build.sh` makes one the first time. To always sign with the same key, keep it in `tools/debug.keystore`. Git ignores that file. An app signed with another key can't be installed over this one.

## Nightlies

New things land in the `nightly` branch first. Each push there that changes the app starts **Nightly** in Actions. It builds the app, signs it with the same key as a release, and puts it in one public pre-release called [nightly-build](https://github.com/adrielGGmotion/android-toolbox/releases/tag/nightly-build), in place of the build before it. A push that only changes words or the website builds nothing.

A nightly is the normal app with a blue icon. It installs over the app and keeps its settings. It has the same version code as the next release, so that release installs over it too. Never give `nightly` a higher `versionCode` than the next release will have. To make one by hand:

```
./gradlew assembleRelease -Pnightly=1
```

When a fix has proven itself, its own branch goes into `main`. After a release, bring `main` back into `nightly`. The list of what's new starts over by itself, because it counts from the newest release.

## Releases

GitHub builds every push. For a release:

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts` and in `tools/build.sh`.
2. Write what's new in `docs/releases/`, in a file named like the version.
3. On GitHub, open **Actions**, **Release**, and press **Run workflow**.

It takes my newest GitHub photo for the "Made by" card, builds the app from its source, signs it, and puts the APK and its SHA-256 in a draft release. The draft stays hidden until someone publishes it, and publishing makes the tag.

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
