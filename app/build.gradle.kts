plugins {
    id("com.android.application")
}

dependencyLocking {
    lockAllConfigurations()
}

android {
    namespace = "app.junivpn"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.junivpn"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "0.4.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
