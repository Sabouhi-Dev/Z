import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    // Package/namespace stays as the historical source package; the published
    // app id below is the Z identity, which is what Android shows to users.
    namespace = "com.aral.vpn"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.z.vpn"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("z-release.jks")
            storePassword = "ZVpn2026Release"
            keyAlias = "z"
            keyPassword = "ZVpn2026Release"
        }
    }

    buildTypes {
        release {
            // Kept off: memory-constrained build hosts fail on R8 with the
            // bundled 33 MB gojni core. Safe to re-enable locally.
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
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
        compose = true
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        jniLibs.useLegacyPackaging = true
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDirs("libs")
        }
    }
}

// ---------------------------------------------------------------------------
// Xray core (libv2ray.aar)
// The prebuilt gomobile binding is ~60 MB, so it is not stored in git. It is
// fetched once into app/libs/ the first time the project is configured; if the
// download is blocked, put the AAR there manually (any 2dust release works).
// ---------------------------------------------------------------------------
val libV2RayVersion = "v26.12.2"
val libV2RayAar = layout.projectDirectory.file("libs/libv2ray.aar").asFile

dependencies {
    if (!libV2RayAar.exists() || libV2RayAar.length() < 1_000_000L) {
        libV2RayAar.parentFile?.mkdirs()
        val url = "https://github.com/2dust/AndroidLibXrayLite/releases/" +
            "download/$libV2RayVersion/libv2ray.aar"
        logger.lifecycle("Z: downloading Xray core $libV2RayVersion")
        try {
            URI(url).toURL().openStream().use { input ->
                libV2RayAar.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (e: Exception) {
            throw GradleException(
                "Could not download $url\n" +
                    "Download it manually and save it as ${libV2RayAar.path}.",
                e
            )
        }
    }

    // libv2ray.aar — the SAME prebuilt gomobile binding v2rayNG 2.3.x ships
    // (2dust/AndroidLibXrayLite release): in-process Xray-core with the
    // gVisor `tun` inbound + go.Seq bridge. Also provides libgojni.so.
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.activity:activity-compose:1.9.0")

    implementation(platform("androidx.compose:compose-bom:2024.05.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}
