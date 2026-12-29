# Building

Open the folder in Android Studio and press Run, or:

```
./gradlew assembleDebug
```

`tools/build.sh` builds the same app without the Android SDK. The ready-made APK came from there.

No signing key is in this repository. Android Studio uses its own test key, and `tools/build.sh` makes one the first time. To always sign with the same key, keep it in `tools/debug.keystore`. Git ignores that file. An app signed with another key can't be installed over this one.

## Releases

GitHub builds every push. Pushing a tag like `v1.18` also builds that version from its source, signs it, and puts the APK and its SHA-256 in a draft release. The draft stays hidden until someone publishes it. The tag has to match `versionName`.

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
