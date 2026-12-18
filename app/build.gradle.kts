plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "id.jntcargo.situraja.kurir"
    compileSdk = 34

    defaultConfig {
        applicationId = "id.jntcargo.situraja.kurir"
        minSdk = 26
        targetSdk = 34
        // PENTING: Naikkan versionCode & versionName setiap kali merilis pembaruan OTA!
        versionCode = 5
        versionName = "2.0.3"

        buildConfigField("String", "DEFAULT_VPS_URL", "\"http://139.190.108.37\"")
        buildConfigField("String", "DEFAULT_OUTLET_CODE", "\"SUM006A\"")
    }

    signingConfigs {
        create("release") {
            val ksFile = file("jnt-kurir-release.keystore")
            if (ksFile.exists()) {
                storeFile = ksFile
                storePassword = System.getenv("KEYSTORE_PASS") ?: "JntSituraja2026"
                keyAlias = System.getenv("KEY_ALIAS") ?: "jntkurir"
                keyPassword = System.getenv("KEY_PASS") ?: "JntSituraja2026"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val ksFile = file("jnt-kurir-release.keystore")
            if (ksFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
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
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.google.android.gms:play-services-location:21.3.0")
}
