import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing material is supplied only by CI/local environment, never committed.
val keystoreBase64 = System.getenv("VIGIL_KEYSTORE_B64").orEmpty().filterNot { it.isWhitespace() }
val keystorePassword = System.getenv("VIGIL_KEYSTORE_PASSWORD").orEmpty()
val keystoreAlias = System.getenv("VIGIL_KEY_ALIAS").orEmpty().ifEmpty { "vigil" }
val releaseSigningConfigured = keystoreBase64.isNotBlank() && keystorePassword.isNotBlank()
if (keystoreBase64.isNotBlank() != keystorePassword.isNotBlank()) {
    throw GradleException("Release signing is partially configured. Provide both keystore and password, or neither.")
}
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
versionCode = 17
        versionName = "1.0.16"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["devLauncher"] = "false"
        manifestPlaceholders["appLabel"] = "Vigil"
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
        }
        release {
            // Never sign a release variant with the debug key. Without release secrets the APK
            // is intentionally unsigned and cannot be mistaken for a production-ready artifact.
            signingConfig = if (releaseSigningConfigured) {
                signingConfigs.getByName("release")
            } else {
                null
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Preview: same code/design, different package + debug signature, so the owner can
        // install it side-by-side with the real app and it can never overwrite it.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            manifestPlaceholders["appLabel"] = "Vigil Preview"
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
    implementation("androidx.security:security-crypto:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
