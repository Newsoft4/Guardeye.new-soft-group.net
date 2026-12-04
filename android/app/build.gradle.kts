import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Public key that verifies the risk list. The default is the DEVELOPMENT key from tools/dev-keys.
// A release must be built with Newsoft's production key:  -PguardeyeListKey=<base64>
val devListKey =
    "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEfYjcnlIqXWxrD6gi70WKtS7U2dBn47kv4GZqFMYWWAU2i5OoBR14Q0MqBSdKeFOq50NeLP3jpRLZSvEtffGQWQ=="
val listKey = (findProperty("guardeyeListKey") as String?) ?: devListKey
val listUrl = (findProperty("guardfraud247ListUrl") as String?) ?: "https://new-soft-group.net/v1/risklist.json"

// Release signing comes from android/keystore.properties (never committed) or from CI secrets.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secret(name: String): String? = keystoreProps.getProperty(name) ?: System.getenv("GUARDEYE_" + name.uppercase())

android {
    namespace = "com.newsoftplc.guardfraud247"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.newsoftplc.guardfraud247"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.1.0"
        buildConfigField("String", "LIST_PUBLIC_KEY", "\"$listKey\"")
        buildConfigField("String", "LIST_URL", "\"$listUrl\"")
    }

    signingConfigs {
        create("release") {
            val store = secret("storeFile")
            if (store != null) {
                storeFile = rootProject.file(store)
                storePassword = secret("storePassword")
                keyAlias = secret("keyAlias")
                keyPassword = secret("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (secret("storeFile") != null) signingConfig = signingConfigs.getByName("release")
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
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    lint {
        // Lint reports are uploaded by CI for review; they do not stop a build.
        abortOnError = false
        disable += "NullSafeMutableLiveData"
    }
}

// A release built with the development key would trust a list anyone can sign. Refuse to build it.
tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
    doFirst {
        if (listKey == devListKey) {
            throw GradleException(
                "Release builds need the production risk-list key: add -PguardeyeListKey=<base64 public key>. " +
                    "Also sign assets/risklist.json with that key. See docs/RELEASE.md."
            )
        }
    }
}

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    // The fingerprint dialog on Android 8 needs an AppCompat theme.
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
