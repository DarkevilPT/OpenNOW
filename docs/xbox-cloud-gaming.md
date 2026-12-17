# Xbox Cloud Gaming

OpenNOW's Xbox surface is a native catalog and account layer in front of the
same `play.xbox.com` player the Xbox apps use. The core owns sign-in, the cloud
catalog, and the launch descriptor; the Qt shell owns every pixel; the stream
itself stays on Xbox's own WebRTC client.

This document records the contracts, the endpoints behind them, and what is
deliberately not implemented yet.

## Why the player stays on the web

Xbox Cloud Gaming streams through a private signalling stack
(`gssv.xboxlive.com` plus a WebRTC session the page negotiates itself). Unlike
GeForce NOW, there is no published ABI to speak, and the negotiated session is
tied to the page's own authenticated context. Reimplementing it would mean
shipping an unverifiable libwebrtc client.

So the split is:

| Layer | Owner | Why |
|---|---|---|
| Microsoft sign-in | `opennow-core` | Device code, token refresh, XSTS, profile |
| Cloud catalog | `opennow-core` | Public Xbox catalog, paging, caching, search |
| Settings | `opennow-core` | Bounded values shared by shell and player |
| Launcher | `opennow-core` | Validated `play.xbox.com` deep link |
| Player | Xbox web client | The only client Xbox authorizes to stream |

## Sign-in

The flow mirrors the GeForce NOW device flow OpenNOW already ships: a short code
and one URL, no password or MFA secret inside the app.

1. `POST https://login.live.com/oauth20_connect.srf` with the public Xbox Live
   client id and `service::user.auth.xboxlive.com::MBI_SSL` returns
   `user_code`, `device_code`, `interval`, and `expires_in`.
2. The shell shows the code and `https://www.microsoft.com/link` (the URL is
   fixed by the core, never taken from the answer).
3. `POST https://login.live.com/oauth20_token.srf` with the device code and
   `urn:ietf:params:oauth:grant-type:device_code` returns the user tokens or
   `authorization_pending` / `slow_down` / `expired_token`.
4. `POST https://xsts.auth.xboxlive.com/xsts/authorize` exchanges the user token
   for an XSTS token scoped to `http://xboxlive.com`, plus the user hash.
5. `GET https://profile.xboxlive.com/users/me/profile/settings` reads the
   gamertag, gamerpic, gamerscore, and account tier.

Only the refresh token is persisted, in `<data dir>/xbox-session.json` with mode
`0600`. Protocol answers carry the public account view and never a token.

XSTS failures are mapped to actionable errors instead of a generic failure:

| `XErr` | Code | Meaning |
|---|---|---|
| 2148916233 | `xbox_sign_in_no_profile` | Microsoft account has no Xbox profile |
| 2148916235 | `xbox_sign_in_region` | Xbox Live unavailable in the account region |
| 2148916238 | `xbox_sign_in_family` | Account is managed by a family group |
| 2148916227, 2148916229 | `xbox_sign_in_banned` | Account suspended |

Poll pacing belongs to the core: a poll faster than the issued interval returns
`retryAfterMs` without a network request, and `slow_down` widens the interval.

## Catalog

The catalog is public and works signed out.

- Galleries: `GET https://catalog.gamepass.com/sigls/v3?id=<sigl>&market=<M>&language=<L>&subscriptionContext=none&platformContext=PC`
  returns the shelf's product ids.
- Hydration: `POST https://catalog.gamepass.com/v3/products?market=<M>&language=<L>&hydration=RemoteHighSapphire0`
  with `{"Products": [...]}` returns titles, publishers, descriptions, artwork,
  release dates, ratings, input types, and cloud availability.
- Search: `GET https://displaycatalog.mp.microsoft.com/v7.0/productFamilies/autosuggest?…&productFamilyNames=Games&query=<q>`,
  then hydration, keeping only titles Xbox lists on the cloud platform.

Galleries are cached for ten minutes and hydrated products for six hours, capped
at 1024 entries. A page is at most 60 titles; the shell asks for 24. Hydration is
sent in batches of 20 so a full page or a 40-result search stays inside the
request deadline.

| Key | Xbox shelf |
|---|---|
| `most-popular` | Most popular |
| `all-games` | All cloud games |
| `recently-added` | Recently added |
| `leaving-soon` | Leaving soon |
| `touch` | Touch controls |
| `native-mkb` | Keyboard and mouse |

## Launch

`xbox.launch.describe` resolves the product and returns:

```json
{
  "launch": {
    "productId": "9NBLGGH5R558",
    "title": "Halo Infinite",
    "slug": "haloinfinite",
    "url": "https://play.xbox.com/play/games/haloinfinite/9NBLGGH5R558",
    "origin": "https://play.xbox.com",
    "target": "embedded",
    "fullscreen": true,
    "flags": { "guideButtonRemap": true, "resolution": "auto" }
  }
}
```

The product id is validated (alphanumeric, bounded length) and the origin is a
core constant, so a compromised catalog answer cannot redirect the shell to
another host. `flags` is the player-facing projection of the settings below.

## Settings

`<data dir>/xbox-settings.json`, normalized on load and on write. Unknown keys
are ignored, out-of-range values are clamped, and invalid market or language
values keep the previous value.

| Key | Values | Default |
|---|---|---|
| `market` | two-letter code | `US` |
| `language` | BCP-47-ish tag | `en-US` |
| `resolution` | `auto`, `720p`, `1080p`, `1080p-hq` | `auto` |
| `maxFps` | `0`, `30`, `60`, `120` | `0` |
| `maxBitrateMbps` | `0` or 5–200 | `0` |
| `codecProfile` | `default`, `low`, `normal`, `high` | `default` |
| `preventResolutionDrops` | bool | `true` |
| `combineAudioSources` | bool | `false` |
| `preferIpv6` | bool | `false` |
| `serverRegion` | bounded token, empty for automatic | empty |
| `launchTarget` | `embedded`, `browser` | `embedded` (core-only until the in-app player lands) |
| `fullscreen` | bool | `true` |
| `guideButtonRemap` | bool | `true` |

`guideButtonRemap` and `fullscreen` apply to the in-app player surface.
`resolution`, `maxFps`, `maxBitrateMbps`, `codecProfile`,
`preventResolutionDrops`, `combineAudioSources`, and `preferIpv6` are stored and
handed to the player through the launch descriptor; until the embedded surface
exists they have no effect on the browser player.

## Protocol

Every method is additive under the `xbox.cloudGaming.v1` capability. The
protocol version and the native streaming ABI are unchanged.

| Method | Params | Result |
|---|---|---|
| `xbox.galleries.list` | none | `{galleries:[{key,label}]}` |
| `xbox.catalog.gallery` | `{gallery,page,pageSize}` | `{gallery,market,language,total,page,pageSize,hasMore,titles}` |
| `xbox.catalog.title` | `{productId}` | `{market,language,title,playerSlug}` |
| `xbox.catalog.search` | `{query}` | `{query,titles}` |
| `xbox.auth.start` | none | `{status:"pending",signIn:{userCode,verificationUri,expiresInSeconds,intervalSeconds}}` |
| `xbox.auth.poll` | none | pending as above plus `retryAfterMs`, or `{status:"signed-in",account}` |
| `xbox.auth.cancel` | none | `{cancelled:true}` |
| `xbox.auth.session` | none | public account view or `{signedIn:false}` |
| `xbox.auth.refresh` | none | `{status:"signed-in",account}` |
| `xbox.auth.signOut` | none | `{signedIn:false}` |
| `xbox.settings.get` | none | `{settings}` |
| `xbox.settings.set` | `{settings:{…}}` | `{settings,changed}` |
| `xbox.settings.reset` | none | `{settings}` |
| `xbox.launch.describe` | `{productId}` | `{launch}` |

`xbox.auth.poll` also publishes `xbox.auth.changed` with the public account
view, and the settings methods publish `xbox.settings.changed`.

Error codes: `xbox_catalog_failed`, `xbox_catalog_empty`, `xbox_catalog_offline`,
`xbox_sign_in_unavailable`, `xbox_sign_in_failed`, `xbox_sign_in_expired`,
`xbox_sign_in_declined`, `xbox_sign_in_idle`, `xbox_sign_in_required`,
`xbox_settings_invalid`, `xbox_launch_failed`, `xbox_unavailable`.

## Shell integration

- Route `xbox`, reachable from the desktop sidebar and from a quiet action on
  the GeForce NOW sign-in screen.
- The route is exempt from the NVIDIA sign-in gate: the catalog and catalog
  settings are usable without a GeForce NOW account.
- `qml/state/xbox/XboxState.qml` owns request tracking, paging, search
  debouncing, the sign-in poll timer, and the account view.
- `ShellStore.xboxOwnerState` owns the single `XboxState` instance, so a
  catalog page or a pending sign-in poll survives navigation. Requests are only
  issued once the core handshake reports ready.
- Pages: `DesktopXboxScreen` (hero, shelves, grid, states),
  `DesktopXboxDetail`, `DesktopXboxSignIn`, `DesktopXboxSettingsSheet`.
- Console mode has no Xbox surface yet; the console route table falls back to
  Home.

## Verification

- `cargo test --bin opennow-core xbox` covers device-code parsing and pacing,
  XSTS error mapping, profile completion, session persistence and permissions,
  settings normalization and clamping, catalog paging, search filtering, and the
  launch URL contract.
- `opennow-xboxstate-tests` (`tests/xbox/tst_xboxstate.qml`) drives the QML state
  machine against a stub core client: gallery paging, failure surfacing,
  sign-in polling, search, launch emission, and settings round trips.

## Not implemented yet

- An in-app player surface (embedded web view). The deep link opens the default
  browser today; `launchTarget` is stored for that phase but not exposed in the
  shell.
- Stream-quality overrides inside the player: resolution, bitrate, frame rate,
  codec profile, and resolution-drop prevention are stored and forwarded but the
  Xbox player decides the session itself.
- Cloud library of owned titles (`xccs.xboxlive.com`), console remote play, and
  achievements need the XSTS token that sign-in already produces; the plumbing
  is present and unused.
