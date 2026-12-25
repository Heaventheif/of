plugins {
    id("ofm.android.library")
    alias(libs.plugins.detekt)
}

android {
    namespace = "org.openfilemanager.reader"
    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ui"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.datastore.preferences)
    implementation(libs.core.ktx)
    testImplementation(kotlin("test"))
    // Test package (Tests/): Main-dispatcher control for PDF search
    // delivery tests (H3).
    testImplementation(libs.kotlinx.coroutines.test)
}
