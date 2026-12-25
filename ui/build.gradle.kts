plugins {
    id("ofm.android.library")
    alias(libs.plugins.detekt)
}

android {
    namespace = "org.openfilemanager.ui"
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.activity.compose)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.core.ktx)
    testImplementation(kotlin("test"))
}
