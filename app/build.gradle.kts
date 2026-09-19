plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.osm_map"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        // Distinct from the original FrontNavigationApp's "com.example.osm_map"
        // on purpose: same applicationId would make Android treat this as an
        // update to that app (overwriting it on install) instead of a second,
        // separate app the two can sit on the phone side by side. Everything
        // else in this file (namespace, the actual com.example.osm_map
        // package the Kotlin lives in) is left alone -- only the install
        // identity needs to differ, not the source layout.
        applicationId = "com.example.osm_map.routemate"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    // Réseau & Concurrence
    implementation(libs.play.services.location)
    implementation(libs.retrofit)
    implementation(libs.converter.moshi)
    implementation(libs.converter.gson)
    implementation(libs.logging.interceptor)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)

    // Découverte mDNS (remplace NsdManager, peu fiable sur certains appareils
    // Samsung — voir ServiceDiscovery.kt). JmDNS gère ses propres sockets
    // multicast en pur Java, indépendamment du service système Android.
    implementation("org.jmdns:jmdns:3.5.9")

    // Serveur IA : service audio/WebSocket en foreground + prise de photo (CameraX)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    // UI
    implementation(libs.androidx.recyclerview)

    // Cartographie
    implementation(libs.maplibre.android.sdk)

    // Tests
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}