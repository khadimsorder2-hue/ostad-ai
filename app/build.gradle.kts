plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.khademul.voiceagent"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.khademul.voiceagent"
        minSdk = 24
        targetSdk = 35
        versionCode = 32
        versionName = "11.4"
    }

    // Dual-ABI Release Splits: produces ARM 32-bit (armeabi-v7a), ARM 64-bit (arm64-v8a),
    // and Universal APKs cleanly. Release APKs are zipaligned and signed (v1 + v2 + v3)
    // via apksigner in .github/workflows/build-apk.yml.
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // v11.4 — x86/x86_64 নেটিভ বাদ: রিয়েল ডিভাইসে (ARM) লাগে না, universal APK অর্ধেক হয়ে যায়
        jniLibs {
            excludes += "lib/x86/**"
            excludes += "lib/x86_64/**"
            // armeabi-v7a libs সব APK-তে থাকবে (v7a split এ ৩২-বিট, universal এ ৩২-বিট compat প্রসেস,
            // arm64 split এ শুধু arm64 নেটিভ — সেখানে libostad_espeak.so আরম্ভ বানানো হয়েছে)
            pickFirsts += "lib/**/libc++_shared.so"
        }
    }
}

dependencies {
    implementation(files("libs/sherpa-onnx-1.12.36.aar"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
