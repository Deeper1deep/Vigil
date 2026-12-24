import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The release key is never stored in this repository. CI passes it as three secrets;
// when they are absent the release build falls back to the debug key so the branch still builds.
val keystoreBase64 = System.getenv("VIGIL_KEYSTORE_B64").orEmpty()
val keystorePassword = System.getenv("VIGIL_KEYSTORE_PASSWORD").orEmpty()
val keystoreAlias = System.getenv("VIGIL_KEY_ALIAS").orEmpty().ifEmpty { "vigil" }
val releaseKeystoreFile = layout.buildDirectory.file("vigil-release.jks").get().asFile
if (keystoreBase64.isNotEmpty()) {
    releaseKeystoreFile.parentFile?.mkdirs()
    releaseKeystoreFile.writeBytes(Base64.getDecoder().decode(keystoreBase64))
}

android {
    namespace = "com.deeper.vigil"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.deeper.vigil"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "1.0.3"
        manifestPlaceholders["devLauncher"] = "false"
    }

    signingConfigs {
        create("release") {
            if (keystoreBase64.isNotEmpty()) {
                storeFile = releaseKeystoreFile
                storePassword = keystorePassword
                keyAlias = keystoreAlias
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        debug {
            // Debug builds keep a launcher icon so the app can be opened while building it.
            manifestPlaceholders["devLauncher"] = "true"
        }
        release {
            signingConfig = if (keystoreBase64.isNotEmpty()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            manifestPlaceholders["devLauncher"] = "false"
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
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.02"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}
