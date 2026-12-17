# XboxONE — Xbox Cloud Gaming, natively

A native Xbox Cloud Gaming client for Android and Android TV. No WebView, no browser: the app talks
to Xbox's own services, opens the stream over WebRTC, decodes it on the device's hardware decoder,
and sends controller input straight down the binary input channel the way the console clients do.

Built the same way LunaONE serves Amazon Luna: sign in, browse your cloud library, press Play, and
play with a real controller, a keyboard and mouse, or the touch screen.

## What it does

- **Sign-in without a browser.** Microsoft consumer device-code flow: the app shows a code, you
  approve it on any phone or computer, and the tokens refresh silently afterwards.
- **Your cloud library.** Titles come from Xbox's lightweight catalog endpoint, with covers cached
  in low-RAM RGB_565 and recently played games pinned first. Favourites are kept on the device.
- **Native streaming.** `libwebrtc` (io.github.webrtc-sdk) renders straight onto a `SurfaceView`,
  with a low-latency `MediaCodec` path (KEY_LOW_LATENCY, low-latency vendor hooks where the device
  offers them) instead of a Chromium `<video>` element.
- **Native input.** Android `KeyEvent`/`MotionEvent` are serialised into xCloud's little-endian
  binary input DataChannel, with a configurable inner deadzone; `Select + Start` toggles the
  in-stream menu. Rumble is driven through the Android vibrator.
- **Live telemetry.** Decoder name, low-latency indicator, resolution, decode time, FPS, ping,
  bitrate and frame loss, toggled from the in-stream menu.
- **TV first.** Landscape layout, D-pad focus, leanback launcher entry and banner.

## Requirements

- Android 11 (API 30) or newer, `arm64-v8a` and/or `armeabi-v7a`.
- An Xbox Game Pass Ultimate account for cloud titles.
- A controller (Bluetooth or USB) is recommended; the stream also accepts a touch layout.

## Build

```bash
cd xboxone
./gradlew :app:assembleDebug
```

APK lands in `xboxone/app/build/outputs/apk/debug/app-debug.apk`. Requires JDK 17, Android SDK
`platforms;android-34` and `build-tools;34.0.0`.

## Credits

The streaming, auth, catalog and input layers started from
[xcloud-tv-native](https://github.com/Leryud/xcloud-tv-native) (MIT), which does the same job for
Android TV sticks; this project rebrands it, restructures the packages, and carries it toward the
OpenNOW family. LunaONE (GPL-3.0) is the model for what an unofficial cloud client should feel like
on a TV — sign in once, browse covers, press Play, controller in hand. See `THIRD_PARTY_NOTICES.md`.

Not affiliated with Microsoft or Xbox. You sign in with your own account and play what your
subscription includes.

## Phones and tablets

The library and the sign-in card adapt to the screen: no orientation lock on the library, a
responsive cover grid (two columns on a phone in portrait, more on a tablet or a TV), edge padding
that follows the density class, system-bar insets honoured, a scrollable sign-in card that keeps
the code readable, and a top bar that scrolls instead of clipping when the screen is narrow. Only
the stream itself stays landscape, because games do.

Sign-in is self-service: **Open login page** launches `microsoft.com/link` in the browser, **Copy
code** puts the code on the clipboard (the code text is selectable too), and **New code** requests
another one when the first expires. Once the code is approved the app notices by itself, says
"Approved — syncing your library…" and loads the catalog.
