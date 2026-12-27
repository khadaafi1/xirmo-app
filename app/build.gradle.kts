plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "so.xirmo.auto"
    compileSdk = 35

    defaultConfig {
        applicationId = "so.xirmo.auto"
        if (project.hasProperty("expiryTest")) applicationIdSuffix = ".expirytest"
        minSdk = 26
        targetSdk = 35
        versionCode = 170
        versionName = "2.9.4-test"
        // Unfinished work: off unless a test build asks for it (-PpayRent=true / -PexpiryStop=true).
        buildConfigField("boolean", "PAY_RENT", (project.findProperty("payRent") == "true").toString())
        buildConfigField("boolean", "EXPIRY_STOP", (project.findProperty("expiryStop") == "true").toString())
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { buildConfig = true }
    // one app (the separate XIRMO Rental receiver app was removed in 2.9.0)
    flavorDimensions += "app"
    productFlavors {
        create("company") { dimension = "app" }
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
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
