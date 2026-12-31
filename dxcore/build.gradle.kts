plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.dx.core"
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
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":dxapi"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
