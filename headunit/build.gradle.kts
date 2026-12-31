import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val signingPropsFile = listOfNotNull(
    System.getenv("YUANAV_SIGNING_PROPS")?.let { file(it) },
    file("${System.getProperty("user.home")}/.yuanav-signing/signing.properties")
).firstOrNull { it.exists() }

val releaseSigningProps = Properties().apply {
    signingPropsFile?.inputStream()?.use { load(it) }
}
val hasExternalReleaseKeystore = releaseSigningProps.getProperty("storeFile")?.let { file(it).exists() } == true

android {
    namespace = "com.yuanav.headunit"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.yuanav.headunit"
        minSdk = 29
        targetSdk = 37
        versionCode = 8
        versionName = "0.1.0-alpha.8"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasExternalReleaseKeystore) {
            create("release") {
                storeFile = file(releaseSigningProps.getProperty("storeFile"))
                storePassword = releaseSigningProps.getProperty("storePassword")
                keyAlias = releaseSigningProps.getProperty("keyAlias")
                keyPassword = releaseSigningProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasExternalReleaseKeystore) {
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

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core-protocol"))
    implementation(project(":transport-ble"))
    implementation(project(":transport-lan"))
    implementation(project(":link-resolver"))
    implementation(project(":navigation-core"))
    implementation(project(":backend-adapter"))
    implementation(project(":map-renderer"))
    implementation(project(":navigation-web"))
    implementation(project(":ui-core"))
    implementation(project(":route-filter"))
    implementation(project(":updater"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.material)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
