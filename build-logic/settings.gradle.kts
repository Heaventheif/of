pluginManagement {
    repositories {
        val mirrorsFile = java.io.File(rootDir, "../mirrors.local")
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
        val mirrorsFile = java.io.File(rootDir, "../mirrors.local")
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
rootProject.name = "build-logic"
