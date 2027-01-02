plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val guitarSpecialistTest = providers.gradleProperty("guitarSpecialistTest").orNull == "true"

android {
    namespace = "com.rockmetalhunter"
    compileSdk = 35
    ndkVersion = "27.2.12479018"
    defaultConfig {
        applicationId = "com.rockmetalhunter"
        minSdk = 26
        targetSdk = 35
        versionCode = 47
        versionName = "1.6.2"
        if (guitarSpecialistTest) {
            applicationIdSuffix = ".guitarbeta"
            versionNameSuffix = "-guitar-beta"
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += listOf("-DANDROID_PLATFORM=android-29")
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
}
