plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.yuanav.renderer"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        minSdk = 29
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":navigation-core"))
    api(project(":route-filter"))
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit)
}
