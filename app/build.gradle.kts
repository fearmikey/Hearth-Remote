plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.fearmikey.hearthremote"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.fearmikey.hearthremote"
        minSdk = 26            // must be >= 24: the release is signed with v2+v3 only
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            // No signingConfig: the build must produce app-release-unsigned.apk.
            // scripts/build-release.sh signs it; F-Droid compares against the unsigned build.
            isMinifyEnabled = true
            isShrinkResources = true
            // Reproducible builds: don't embed META-INF/version-control-info.textproto (the git
            // commit hash), so the APK depends only on the source, not on the checkout.
            vcsInfo {
                include = false
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }

    // F-Droid: don't embed the Google-signed dependency metadata blob in the APK/AAB.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// Reproducible builds: AGP's compiled ART baseline profile (assets/dexopt/baseline.prof[m]) is not
// byte-stable across machines, so F-Droid's build would not match the signed GitHub APK. Don't
// generate or package it (the F-Droid-recommended workaround); costs a little first-launch speed.
tasks.whenTaskAdded {
    if (name.contains("ArtProfile")) enabled = false
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    // Branded launch screen on all API levels (Apache-2.0, Google Maven)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    debugImplementation(libs.androidx.ui.tooling)
}
