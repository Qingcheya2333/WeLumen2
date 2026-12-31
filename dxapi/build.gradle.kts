plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.dx.api"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    buildFeatures { buildConfig = true }
    buildTypes {
        debug {
            buildConfigField("boolean", "DX_SENSITIVE_LOG", "true")
        }
        release {
            buildConfigField("boolean", "DX_SENSITIVE_LOG", "false")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    compileOnly("de.robv.android.xposed:api:82")
    api("org.luckypray:dexkit:2.3.0")
}
