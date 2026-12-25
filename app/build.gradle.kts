import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.detekt)
}

fun releaseSigningCredential(envVar: String, gradleProp: String): String? {
    System.getenv(envVar)?.takeIf { it.isNotBlank() }?.let { return it }
    providers.gradleProperty(gradleProp).orNull?.takeIf { it.isNotBlank() }?.let { return it }
    val local = rootProject.file("local.properties")
    if (local.isFile) {
        val props = Properties()
        local.inputStream().use { props.load(it) }
        return props.getProperty(gradleProp)?.takeIf { it.isNotBlank() }
    }
    return null
}

val ofmStorePassword: String? = releaseSigningCredential("OFM_STORE_PASSWORD", "ofm.storePassword")
val ofmKeyAlias: String? = releaseSigningCredential("OFM_KEY_ALIAS", "ofm.keyAlias")
val ofmKeyPassword: String? = releaseSigningCredential("OFM_KEY_PASSWORD", "ofm.keyPassword")

android {
    namespace = "org.openfilemanager.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.openfilemanager.app"
        minSdk = 30
        targetSdk = 36
        versionCode = 25
        versionName = "0.8.8"
    }

    androidResources {
        localeFilters += listOf("ar", "en")
    }

    signingConfigs {
        create("release") {
            val ks = rootProject.file("release.keystore")
            if (ks.exists()) {
                storeFile = ks
                storePassword = ofmStorePassword
                keyAlias = ofmKeyAlias
                keyPassword = ofmKeyPassword ?: ofmStorePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (rootProject.file("release.keystore").exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/{AL2.0,LGPL2.1}",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
            "META-INF/*.kotlin_module",
            "DebugProbesKt.bin",
            "kotlin-tooling-metadata.json"
        )
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    bundle {
        language { enableSplit = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        disable += "ScopedStorage"
        disable += "UsableSpace"
        disable += "GradleDependency"
        disable += "AndroidGradlePluginVersion"
        disable += "PluralsCandidate"
    }
}

val allowUnsignedRelease = providers.gradleProperty("ofmAllowUnsignedRelease").map { it == "true" }.getOrElse(false)
tasks.register("checkReleaseSigning") {
    group = "verification"
    description = "Fails release builds when the original release.keystore or its credentials are missing."
    doLast {
        if (allowUnsignedRelease) {
            logger.warn(
                "WARNING: ofmAllowUnsignedRelease=true - building an UNSIGNED release APK on purpose. " +
                    "It will NOT install over an existing installation; sign it with the original keystore before distribution."
            )
            return@doLast
        }
        val ks = rootProject.file("release.keystore")
        if (!ks.exists()) {
            throw GradleException(
                "release.keystore is MISSING: a release build would be unsigned and Android would refuse to " +
                    "update it over an existing installation (INSTALL_FAILED_UPDATE_INCOMPATIBLE).\n" +
                    "Copy the ORIGINAL keystore from the previous release to the project root - never generate a " +
                    "replacement if users install updates over an existing app.\n" +
                    "If you really want an unsigned release build (e.g. CI on the source archive), pass " +
                    "-PofmAllowUnsignedRelease=true, then sign it with the original keystore."
            )
        }
        val effectiveKeyPassword = ofmKeyPassword ?: ofmStorePassword
        val missing = buildList {
            if (ofmStorePassword == null) add("OFM_STORE_PASSWORD (or gradle property 'ofm.storePassword')")
            if (ofmKeyAlias == null) add("OFM_KEY_ALIAS (or gradle property 'ofm.keyAlias')")
            if (effectiveKeyPassword == null) add("OFM_KEY_PASSWORD (or gradle property 'ofm.keyPassword')")
        }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Release signing credentials are MISSING: ${missing.joinToString()}.\n" +
                    "Provide them via environment variables, ~/.gradle/gradle.properties or local.properties " +
                    "(ofm.storePassword / ofm.keyAlias / ofm.keyPassword; the key password falls back to the store password).\n" +
                    "Never commit credentials or keystores. Debug builds do not need release credentials."
            )
        }
    }
}
tasks.matching { it.name == "assembleRelease" || it.name == "packageRelease" || it.name == "bundleRelease" }.configureEach {
    dependsOn("checkReleaseSigning")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ops"))
    implementation(project(":ui"))
    implementation(project(":reader"))
    implementation(project(":imageedit"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.viewmodel.savedstate)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.core.ktx)
    implementation(libs.material)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.datastore.preferences)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}
