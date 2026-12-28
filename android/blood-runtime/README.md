# OpenNOW Blood Android runtime

This module is the wholesale-cutover beta target. It packages the Blood
`ui.android` `NativeActivity` host as an arm64-v8a APK with no Java/Kotlin
runtime in the module.

```sh
export PATH="$HOME/.blood/bin:$PATH"
export ANDROID_HOME="$HOME/android-sdk"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/29.0.14206865"
./gradlew :blood-runtime:assembleDebug
```

The generated APK is `build/outputs/apk/debug/blood-runtime-debug.apk`.
`blood-runtime` uses application ID `com.opencloudgaming.opennow.blood`,
requires Android API 28+, and is intentionally separate from the legacy
OpenNOW application ID while the Blood feature gaps are being implemented.
