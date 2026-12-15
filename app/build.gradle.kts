plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vyra.motion"
    compileSdk = 34

    // Pinned so every machine (and GitHub Actions) builds the native code with the same toolchain.
    ndkVersion = "26.1.10909125"

    defaultConfig {
        applicationId = "com.vyra.motion"
        minSdk = 26
        targetSdk = 34
        versionCode = 5
        versionName = "0.4.1-phase4b1"

        ndk {
            // 64-bit ARM covers all current mid-range phones. Add "armeabi-v7a" (32-bit)
            // or "x86_64" (emulator) here if you ever need them; build time grows with each ABI.
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                arguments("-DANDROID_STL=c++_static")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // Plain-JVM tests of the editing model (app/src/test).
    testImplementation("junit:junit:4.13.2")
}

// The APK is only built when the unit tests pass, so a broken editing rule can never reach the phone.
afterEvaluate {
    tasks.named("assembleDebug") { dependsOn("testDebugUnitTest") }
}
