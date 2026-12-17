plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "so.xirmo.auto"
    compileSdk = 35

    defaultConfig {
        applicationId = "so.xirmo.auto"
        minSdk = 26
        targetSdk = 35
        versionCode = 157
        versionName = "2.7.17"
    }
    buildFeatures { buildConfig = true }
    // two apps from one code base: the companies' app and the owner's rent receiver
    flavorDimensions += "app"
    productFlavors {
        create("company") {
            dimension = "app"
            buildConfigField("boolean", "RENTAL", "false")
        }
        create("rental") {
            dimension = "app"
            applicationId = "so.xirmo.rental"
            buildConfigField("boolean", "RENTAL", "true")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true          // R8: smaller APK (≈ half) → faster download, Play Protect scan and install
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.biometric:biometric:1.1.0")
}
