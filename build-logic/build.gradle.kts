plugins {
    `kotlin-dsl`
}

// Versions must stay in sync with gradle/libs.versions.toml (agp/kotlin
// in the main build); build-logic is a separate build and cannot share
// the root catalog.
dependencies {
    implementation("com.android.tools.build:gradle:8.10.1")
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.0.21")
    implementation("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.0.21")
}
