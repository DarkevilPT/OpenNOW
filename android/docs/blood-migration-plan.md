# Blood Android migration plan

This is the first migration checkpoint for replacing the Android implementation
with Blood. It is intentionally additive: the shipping Kotlin app remains the
reference implementation until each replacement slice passes behavioral and
device acceptance checks.

## Current inventory

The `android/` app currently contains:

- 297 Kotlin source files and about 92,000 lines in `app/src/main`.
- 254 JVM/instrumentation test files.
- One Java entry point, one C++ JNI library, and 36 Rust NVST source files.
- 67 Android resource files plus generated localization and changelog assets.
- Compose UI and Android lifecycle integration.
- WebRTC, Media3, OkHttp/DoH, Firebase/AdMob/UMP, Play updates, ML Kit,
  Android Keystore, browser sign-in, microphone capture, controllers, touch
  input, MediaCodec/HDR, and NVST transport.

The current Android build targets API 37, has a minimum API 24, and packages
`arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86`.

## Blood feasibility

Blood 0.0.25 provides:

- `ui.android`, a Vulkan-backed Android `NativeActivity` surface driver.
- An `android-arm64` `cdylib` target for Android API 28+.
- `pkg/jni` for explicit JNI bindings.
- Blood `http`, JSON, structured concurrency, image, audio, GPU and motion
  packages.

That is enough to migrate the pure state, layout, rendering and protocol model
incrementally. It is not a drop-in replacement for the current Android
ecosystem. The existing app relies on APIs that need new Blood bindings or
native replacements: WebRTC/Media3/MediaCodec, Play Services/Firebase/AdMob,
ML Kit, Keystore, permissions, browser custom tabs, foreground services,
controller HID, and the NVST Rust transport.

The official Blood Android driver itself requires API 28+, a C23 host shell,
JNI text integration and Vulkan. Therefore a direct whole-app rewrite would
silently drop API-24 support and production streaming behavior if done in one
change.

## Migration slices

1. **State and contracts (this checkpoint).** Move navigation, authentication
   state, provider selection, stream lifecycle and appearance preferences into
   pure Blood. Keep the Kotlin UI consuming the existing state until the
   contract tests cover both implementations.
2. **Blood Android shell.** Add the official `ui.android` host, API-28 gating,
   edge-to-edge/insets, accessibility projection, keyboard/back handling and
   a Blood Compose-equivalent shell. Run it beside the Kotlin shell behind a
   development build flag.
3. **Pure services.** Port DTOs, JSON, pagination, retry, catalog and
   diagnostics to Blood `http`/`std.json` with deterministic Blood tests.
4. **Platform adapters.** Implement narrowly scoped JNI services for Keystore,
   browser sign-in, permissions, lifecycle, media, controllers and Play
   services. Keep platform handles out of the Blood state model.
5. **Streaming.** Do not port the Rust NVST transport by textual translation.
   First define a Blood transport boundary and replay fixtures, then replace
   each protocol/queue/feedback stage with bounded Blood code or a documented
   native adapter. Validate reconnect, loss, decoder and surface recreation
   on physical ARM64 hardware.
6. **Release cutover.** Only after parity tests and device acceptance pass:
   remove the Kotlin shell, change the minimum supported API if approved, and
   make Blood the sole application runtime. Keep the App Bundle/APK packaging
   and all release signing outside the Blood source.

## Gates before deleting Kotlin

- Blood builds a signed ARM64 debug APK through the official Android host.
- Login, catalog, settings, queue, stream attach, reconnect, input, audio,
  HDR/MediaCodec, permissions, rotation and process recreation pass on device.
- Existing Android tests have Blood equivalents or are covered by device tests.
- NVST and WebRTC behavior has no regression in captured protocol fixtures.
- API-24 behavior is either preserved through a supported adapter or explicitly
  removed in a versioned product decision.

## Toolchain

The local Blood compiler is installed by the official installer. From this
directory:

```sh
export PATH="$HOME/.blood/bin:$PATH"
cd android/blood
blood test
blood check
blood build --dev
```

The `android/blood` package is the first pure-Blood model slice. It is not
wired into the shipping APK yet; wiring the Android host comes after the model
contract and API-28 support decision are accepted by the acceptance matrix.
