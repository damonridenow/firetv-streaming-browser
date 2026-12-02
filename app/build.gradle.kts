plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Firma: in CI il keystore arriva dai secret del repository (vedi .github/workflows/build.yml).
// In locale, senza variabili d'ambiente, la build "release" usa la chiave di debug.
val keystorePath: String? = System.getenv("SIGNING_KEYSTORE_PATH")

android {
    namespace = "com.damonridenow.streamingbrowser"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.damonridenow.streamingbrowser"
        minSdk = 22          // Fire OS 5 (Fire TV Stick di prima/seconda generazione)
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    signingConfigs {
        create("release") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (keystorePath != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
