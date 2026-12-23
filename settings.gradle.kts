// Repositories default to google()/mavenCentral()/gradlePluginPortal().
// Regional mirrors are opt-in: list one repository URL per line in
// mirrors.local (git-ignored), mirrors first, defaults as fallback.
// (Computed inside each block: pluginManagement is hoisted by the Kotlin
// DSL settings script, so script-level vals are not visible inside it.)

pluginManagement {
    repositories {
        val mirrorsFile = java.io.File(rootDir, "mirrors.local")
        if (mirrorsFile.isFile) {
            for (line in mirrorsFile.readLines()) {
                val mirror = line.trim()
                if (mirror.isNotEmpty() && !mirror.startsWith("#")) {
                    maven { this.url = uri(mirror) }
                }
            }
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        val mirrorsFile = java.io.File(rootDir, "mirrors.local")
        if (mirrorsFile.isFile) {
            for (line in mirrorsFile.readLines()) {
                val mirror = line.trim()
                if (mirror.isNotEmpty() && !mirror.startsWith("#")) {
                    maven { this.url = uri(mirror) }
                }
            }
        }
        google()
        mavenCentral()
    }
}
includeBuild("build-logic")

rootProject.name = "OpenFileManager"
include(":app")
include(":core")
include(":ops")
include(":ui")
include(":reader")
include(":imageedit")
