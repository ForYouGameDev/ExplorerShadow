import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Public OAuth client id (not a secret). Resolution order:
// -PGITHUB_CLIENT_ID, env GITHUB_CLIENT_ID, local.properties, gradle.properties.
fun resolveClientId(): String {
    (findProperty("GITHUB_CLIENT_ID") as String?)?.takeIf { it.isNotBlank() }?.let { return it }
    System.getenv("GITHUB_CLIENT_ID")?.takeIf { it.isNotBlank() }?.let { return it }
    val lp = rootProject.file("local.properties")
    if (lp.exists()) {
        val p = Properties().apply { lp.inputStream().use { load(it) } }
        p.getProperty("GITHUB_CLIENT_ID")?.takeIf { it.isNotBlank() }?.let { return it }
    }
    return ""
}

android {
    namespace = "com.shadow.githubuploader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.shadow.githubuploader"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        buildConfigField("String", "GITHUB_CLIENT_ID", "\"${resolveClientId()}\"")
    }

    signingConfigs {
        // Release signing is read from environment / gradle properties so no
        // secrets live in the repo. See README "Release APK".
        create("release") {
            val ks = System.getenv("SHADOW_KEYSTORE") ?: (findProperty("SHADOW_KEYSTORE") as String?)
            if (ks != null) {
                storeFile = file(ks)
                storePassword = System.getenv("SHADOW_KEYSTORE_PASSWORD")
                    ?: (findProperty("SHADOW_KEYSTORE_PASSWORD") as String?)
                keyAlias = System.getenv("SHADOW_KEY_ALIAS") ?: (findProperty("SHADOW_KEY_ALIAS") as String?)
                keyPassword = System.getenv("SHADOW_KEY_PASSWORD")
                    ?: (findProperty("SHADOW_KEY_PASSWORD") as String?)
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val rel = signingConfigs.getByName("release")
            if (rel.storeFile != null) signingConfig = rel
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

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.foundation:foundation")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
