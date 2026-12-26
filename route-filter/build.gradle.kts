plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(project(":navigation-core"))
    implementation(libs.kotlin.stdlib)
    testImplementation(project(":test-fixtures"))
    testImplementation(libs.junit)
}
