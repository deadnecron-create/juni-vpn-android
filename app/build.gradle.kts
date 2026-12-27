plugins {
    id("com.android.application")
}

dependencyLocking {
    lockAllConfigurations()
}

// Release signing is enabled only when all four values are supplied by the
// protected CI environment. Debug builds never consume the release key.
val releaseStoreFile = System.getenv("JUNI_RELEASE_STORE_FILE")
val releaseStorePassword = System.getenv("JUNI_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = System.getenv("JUNI_RELEASE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("JUNI_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "app.junivpn"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.junivpn"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("appVersionCode").orElse("12").get().toInt()
        versionName = providers.gradleProperty("appVersionName").orElse("0.8.5").get()
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storeType = "PKCS12"
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation(files("libs/libXray.aar"))
}
