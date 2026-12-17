# Xbox Cloud Gaming (standalone)

A small Android app that is only the Xbox Cloud Gaming surface: the cloud catalog from
play.xbox.com, Microsoft device-code sign-in, and a Play button that hands the title to the Xbox
web player. It carries no GeForce NOW shell, no streaming runtime, and no ads, so it builds and
installs in seconds while the Xbox surface is being worked on.

- Package: `com.opencloudgaming.opennow.xbox`
- Launcher: `com.opencloudgaming.opennow.xbox.MainActivity` (phone and Android TV)
- Design: the OpenNOW dark shell (palette, Inter typography, poster rails, pill search) with Xbox
  green (#107C10 / #9BF00B) as the accent

## Build

```bash
cd xbox-android
./gradlew :app:assembleDebug
```

The debug APK lands in `xbox-android/app/build/outputs/apk/debug/app-debug.apk` and is signed with
the debug key. Install it directly — it has its own package name, so it does not collide with the
full OpenNOW app.

Requirements: JDK 17, Android SDK with `platforms;android-37.1` and `build-tools;37.0.0`.

## What it talks to

| Surface | Endpoint |
| --- | --- |
| Device code | `login.live.com/oauth20_connect.srf` (`service::user.auth.xboxlive.com::MBI_SSL`) |
| Token poll | `login.live.com/oauth20_token.srf` (`authorization_pending` until approved) |
| Xbox user token | `user.auth.xboxlive.com/user/authenticate` (`RpsTicket: d=<token>`) |
| XSTS | `xsts.auth.xboxlive.com/xsts/authorize` (RP `http://xboxlive.com`) |
| Profile | `profile.xboxlive.com/users/me/profile/settings` |
| Shelves | `catalog.gamepass.com/sigls/v3?id=<shelf GUID>` |
| Product details | `catalog.gamepass.com/v3/products` (batched, 20 per request) |
| Search | `displaycatalog.mp.microsoft.com/v7.0/productFamilies/autosuggest` |
| Playback | `play.xbox.com/play/games/{slug}/{productId}` via `ACTION_VIEW` |

The shelf ids are GUIDs; the friendly keys (`most-popular`, `all-games`, …) are rejected by the
catalog service with `400`. Market and language come from the device locale, falling back to `US`
/ `en-US` when Xbox has no catalog for that market.

Streaming stays in the Xbox web player. Xbox negotiates its own WebRTC session there, which keeps
codec, DRM, and region handling with the platform that supports it.

## Fonts

Inter Variable, SIL Open Font License 1.1. See `Inter-OFL-1.1.txt`.
