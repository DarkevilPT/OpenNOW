plugins {
    id("com.android.application")
}

val bloodHome = providers.environmentVariable("BLOOD_HOME")
    .orElse(providers.systemProperty("user.home").map { "$it/.blood" })
val bloodExecutable = providers.gradleProperty("blood").orElse(
    bloodHome.map { "$it/bin/blood" },
)
val androidNdkHome = providers.environmentVariable("ANDROID_NDK_HOME")
    .orElse(providers.environmentVariable("ANDROID_NDK_ROOT"))
    .orElse(
        providers.environmentVariable("ANDROID_HOME").map {
            "$it/ndk/29.0.14206865"
        },
    )
val bloodOutput = layout.buildDirectory.file("generated/bloodJniLibs/arm64-v8a/libapp.so")

val buildBloodRuntime = tasks.register<Exec>("buildBloodRuntime") {
    inputs.files(fileTree(rootProject.file("blood")) { exclude("libapp.so") })
    outputs.file(bloodOutput)
    workingDir(rootProject.file("blood"))
    bloodOutput.get().asFile.parentFile.mkdirs()
    environment("ANDROID_NDK_HOME", androidNdkHome.get())
    commandLine(
        bloodExecutable.get(),
        "build",
        "opennow_android_blood.main",
        "--emit",
        "cdylib",
        "--target",
        "android-arm64",
        "--dev",
        "-o",
        bloodOutput.get().asFile.absolutePath,
    )
}

android {
    namespace = "com.opencloudgaming.opennow.blood"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.opencloudgaming.opennow.blood"
        minSdk = 28
        targetSdk = 37
        versionCode = 2
        versionName = "0.1.0-blood.2"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add(bloodOutput.get().asFile.parentFile.parentFile.absolutePath)
        }
    }

    packaging {
        jniLibs.useLegacyPackaging = false
    }
}

tasks.named("preBuild").configure { dependsOn(buildBloodRuntime) }
