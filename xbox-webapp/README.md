# Xbox Cloud Gaming — play.xbox.com as an app

The standalone web app: rather than reimplementing Xbox's catalog and player, this hosts
`https://play.xbox.com/` in a WebView configured so the site behaves the way it does in a browser.
Everything the site does comes from the site: sign-in, the cloud catalog and library, game pages,
the cloud session, touch controls, and fullscreen.

- Package: `com.opencloudgaming.opennow.xboxweb`
- Launcher: `com.opencloudgaming.opennow.xboxweb.MainActivity` (phone and Android TV)

## Host configuration

| Setting | Why |
| --- | --- |
| JavaScript, DOM storage, database | The player is a single-page app |
| `mediaPlaybackRequiresUserGesture = false` | Stream audio and video start without a tap |
| Persistent cookies (`CookieManager`, third-party accepted) | The Microsoft sign-in survives restarts |
| User agent without `; wv` | Xbox hides the player when it detects an embedded WebView |
| Wide viewport, no zoom | Matches the mobile browser layout |
| `setSupportMultipleWindows(false)` | Sign-in popups open in the same view |
| `WebChromeClient` custom views | HTML5 fullscreen for the game, system bars hidden |

Links that leave `xbox.com`, `xboxlive.com`, `microsoft.com`, `live.com`, the Microsoft auth and
storefront hosts open in the user's browser instead, so external help pages do not hijack the
player.

## Native chrome

- Progress bar while a page loads; an offline card with Retry when the main frame fails.
- Back walks the site's history, then leaves the app.
- Keep-screen-on while a game is fullscreen.
- Menu (⋮): Reload, Back to Xbox home, Open in browser, Desktop site, Clear data and sign out,
  Close app.

## What it cannot do

- **Controllers.** Android's WebView does not implement the Gamepad API, so a physical Xbox
  controller does not reach the page. Xbox's touch controls, which the site draws for touch games,
  do work.
- **Offline.** Nothing is cached for playback; the catalog and the stream need a connection.

## Build

```bash
cd xbox-webapp
./gradlew :app:assembleDebug
```

APK lands in `xbox-webapp/app/build/outputs/apk/debug/app-debug.apk` (debug signed). Requirements:
JDK 17, Android SDK with `platforms;android-37.1` and `build-tools;37.0.0`.
