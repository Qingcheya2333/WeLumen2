plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.dx.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.dx.opensource"
        minSdk = 26
        targetSdk = 35
        versionCode = 105
        versionName = "1.0.5-opensource"
    }
    androidResources {
        noCompress += listOf("lzma", "m4a")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":dxapi"))
    implementation(project(":dxcore"))
    compileOnly("io.github.libxposed:api:102.0.0")
    compileOnly("de.robv.android.xposed:api:82")
}
