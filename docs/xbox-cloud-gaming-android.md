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

1. The activity requests a device code from `https://login.live.com/oauth20_connect.srf` with the
   Xbox client id and the `service::user.auth.xboxlive.com::MBI_SSL` scope.
2. The code and verification URL are shown in the sign-in dialog (`microsoft.com/link`), where it
   can be copied or opened directly.
3. While the dialog is open the activity polls `oauth20_token.srf`, which answers
   `authorization_pending` until the code is approved in the browser.
4. The approved Microsoft access token is exchanged at `user.auth.xboxlive.com/user/authenticate`
   (`RpsTicket: d=<token>`) for an Xbox user token. XSTS rejects the raw MSA token, so this step is
   required before `xsts.auth.xboxlive.com/xsts/authorize`.
5. The XSTS token resolves the gamertag through `profile.xboxlive.com`.

Tokens are stored in `SharedPreferences` (`XboxSessionStore`). Signing out clears the store; nothing
else on the device is touched.

## Catalog

Shelves are fetched with `https://catalog.gamepass.com/sigls/v3?id=<sigl>`, where `id` must be the
published shelf GUID — the friendly keys (`most-popular`, `all-games`, …) are rejected with
`400 The value 'most-popular' is not valid`. The response carries the shelf metadata entry followed
by `{"id": "<productId>"}` entries. Titles are hydrated in batches of 20 through
`catalog.gamepass.com/v3/products` and searched with the autosuggest endpoint. Only the fields the
UI renders are materialised: title, publisher, art (poster/hero/tile), product id, launch slug,
supported inputs, and whether the product is cloud playable.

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

## Standalone test build

`xbox-android/` is a self-contained Gradle project with only this surface: catalog, sign-in, and
the Play handoff. It reuses the OpenNOW design tokens (palette, Inter typography, shelves, pill
search) with Xbox green as the accent, and packages as `com.opencloudgaming.opennow.xbox` so it
installs beside the full app. Use it to iterate on the Xbox screen without rebuilding the GeForce
NOW shell and its native runtime. See `xbox-android/README.md`.

The standalone app also carries the surface's own settings (accent, card size, poster titles,
storefront region and language, catalog reload, player mode, sign out), local favourites with a
Favourites shelf and page, and an in-app WebView player so a launch behaves like play.xbox.com
without leaving the app.

## The site hosted as an app

`xbox-webapp/` packages `https://play.xbox.com/` itself: WebView with JavaScript, DOM storage,
persistent cookies, media playback without a gesture, a user agent without `; wv`, and HTML5
fullscreen. Everything the site offers — sign-in, catalog, library, cloud session, touch controls —
comes from the site, so there is no second catalog/auth implementation to drift. Native additions
are limited to back navigation, keep-screen-on in fullscreen, an offline retry card, and a menu
(reload, home, open in browser, desktop site, clear data and sign out).

Known limit: Android's WebView has no Gamepad API, so physical controllers do not reach the page;
touch controls do. See `xbox-webapp/README.md`.

## XboxONE — the native client

`xboxone/` is a WebView-free Android client for Xbox Cloud Gaming, built the way LunaONE serves
Amazon Luna: Microsoft device-code sign-in, the cloud library, and a native WebRTC stream rendered
onto a `SurfaceView` with a low-latency hardware decoder, native controller input over xCloud's
binary DataChannel, rumble, and a telemetry HUD.

It starts from [xcloud-tv-native](https://github.com/Leryud/xcloud-tv-native) (MIT), rebranded and
restructured to `com.opencloudgaming.opennow.xboxone`; see `xboxone/THIRD_PARTY_NOTICES.md`.
Android 11+ (`miniSdk 30`), arm64-v8a and armeabi-v7a.

This is the only path to real controller support, because Android's WebView does not implement the
Gamepad API. The hosted-site app (`xbox-webapp/`) stays the reliable fallback when a native session
misbehaves on a given device.
