# Xbox Cloud Gaming on Android

The Android app (`android/`, branch `android-native`) ships Xbox Cloud Gaming as a separate
activity next to the GeForce NOW shell. Nothing in the existing shell flow is modified: the Xbox
surface boots on its own, keeps its own session state, and hands playback to the Xbox web player.

## Surfaces

| Entry point | Purpose |
| --- | --- |
| `com.opencloudgaming.opennow.XboxCloudGamingActivity` | Launcher and Leanback launcher activity, labelled `OpenNOW Xbox`. Hosts the Compose Xbox shell. |

Both `MAIN`/`LAUNCHER` and `MAIN`/`LEANBACK_LAUNCHER` filters are declared, so the activity shows
up in the phone launcher and on Android TV home screens.

## Sign-in

Microsoft's device-code flow is the passwordless equivalent of the NVIDIA device login the shell
already uses:

1. The activity requests a device code from `https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode`.
2. The code and verification URL are shown in the sign-in dialog (`microsoft.com/link`).
3. While the dialog is open the activity polls the token endpoint for the delegated refresh token.
4. The refresh token is exchanged for an Xbox Live user token, then an XSTS token, then the
   gamertag profile resolved from `profile.xboxlive.com`.

Tokens are stored in `SharedPreferences` (`XboxSessionStore`). Signing out clears the store; nothing
else on the device is touched.

## Catalog

The catalog is fetched with the XSTS authorization header against
`https://catalog.gamepass.com/sigls/v3` using the `CFQ7TTC0KFWW` (console) SIGL, hydrated in
batches through `displaycatalog.mp.microsoft.com` product lookups, and searched with the
autosuggest endpoint. Only the fields the UI renders are materialised: title, publisher, art
(poster/hero/box), product id, launch slug, and playable state.

## Playback

`Play` is a validated deep link into the web player:

```
https://play.xbox.com/play/games/{slug}/{productId}
```

It opens through `ACTION_VIEW` in the user's browser or the Xbox app when installed. Streaming
itself stays on Microsoft's player — the app does not attempt to bring up a native NVST session
for Xbox titles, which keeps codec, DRM, and region handling with the platform that supports it.

## Building

From the `android/` directory on the `android-native` branch:

```bash
./gradlew :app:assembleDebug
```

The debug APK lands in `android/app/build/outputs/apk/debug/app-debug.apk` and is signed with the
debug key, so it cannot upgrade a release install (same `applicationId`, different signature).
For a side-by-side test build, add `applicationIdSuffix = ".xboxtest"` to the `debug` build type in
`android/app/build.gradle.kts` and register the matching package in `google-services.json`.
