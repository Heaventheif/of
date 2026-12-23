plugins {
    id("ofm.jvm")
    alias(libs.plugins.detekt)
}

dependencies {
    api(libs.commons.compress)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.xz)
    testImplementation(kotlin("test"))
}
