plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("com.google.gms.google-services")
}

// Release signing. The keystore and its passwords are NOT in this repository.
// CI (.github/workflows/build-apk.yml) writes the keystore from a GitHub secret and sets these four variables.
// When they are not set, the release APK is signed with the debug key, exactly as before.
val releaseKeystorePath: String? = System.getenv("SHIVTEJ_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.shivtej.owner"
    compileSdk = 34

    signingConfigs {
        if (releaseKeystorePath != null) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = System.getenv("SHIVTEJ_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SHIVTEJ_KEY_ALIAS")
                keyPassword = System.getenv("SHIVTEJ_KEY_PASSWORD")
            }
        }
    }

    defaultConfig {
        applicationId = "com.shivtej.owner"
        minSdk = 26
        targetSdk = 34
        // On GitHub the build number always goes up, so every new APK is newer than the last one.
        // On a laptop (no GITHUB_RUN_NUMBER) it stays 1.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.0"

        // Same Supabase project as the website. Publishable key is public by design.
        buildConfigField("String", "SUPABASE_URL", "\"https://rvufigsdclnzelmepigb.supabase.co\"")
        buildConfigField("String", "SUPABASE_KEY", "\"sb_publishable_YFlygJkQiunpibtfKOBv5w_sR96do0w\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // The owner's release key when CI provides it; otherwise the debug key (the APK then installs only over
            // an APK signed with that same debug key, which is why an update can show "package conflicts").
            signingConfig = if (releaseKeystorePath != null) signingConfigs.getByName("release")
                else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.3")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation(platform("com.google.firebase:firebase-bom:33.5.1"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")   // encrypted storage for the optional AI API key
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.6.0")

    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    implementation("androidx.print:print:1.0.0")

    // QR codes on the bill (website / Instagram), drawn on the phone
    implementation("com.google.zxing:core:3.5.3")

    // JVM unit tests (app/src/test): money rules of the customer ledger and the offline assistant
    testImplementation("junit:junit:4.13.2")
}
