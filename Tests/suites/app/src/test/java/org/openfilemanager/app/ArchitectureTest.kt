package org.openfilemanager.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Architecture rules enforced from sources. Module sources are located relative to the repository
 * root, found by walking up from the test working directory.
 */
class ArchitectureTest {

    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "core").isDirectory) return dir
            dir = dir.parentFile
        }
        error("repository root not found from ${File("").absolutePath}")
    }

    private fun kotlinSources(moduleDir: File): List<File> {
        val main = File(moduleDir, "src/main")
        if (!main.isDirectory) return emptyList()
        return main.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    private val androidRef = Regex("""(?m)^\s*import\s+(android|androidx|com\.android)\.|(?<![\w.])(android|androidx|com\.android)\.""")

    private fun assertAndroidFree(module: String) {
        val root = repoRoot()
        val moduleDir = File(root, module)
        assertTrue(moduleDir.isDirectory, "module $module must exist")
        val sources = kotlinSources(moduleDir)
        assertTrue(sources.isNotEmpty(), "module $module has no Kotlin sources")
        val offenders = sources.filter { androidRef.containsMatchIn(it.readText()) }.map { f ->
            f.relativeTo(root).path
        }
        assertTrue(
            offenders.isEmpty(),
            ":$module must not reference Android types: ${offenders.joinToString()}"
        )
    }

    @Test
    fun `core is Android-free`() = assertAndroidFree("core")

    @Test
    fun `ops is Android-free`() = assertAndroidFree("ops")

    // --- Service locator and dispatcher rules -----------------------------------------------------

    /**
     * Files allowed to touch the service locator: the container itself,
     * system-instantiated Android components, and the shell
     * (OfmApp/Navigation/Hosts), which is the only place ViewModel
     * factories are built.
     */
    private val appContainerAllowed = setOf(
        "app/src/main/java/org/openfilemanager/app/AppContainer.kt",
        "app/src/main/java/org/openfilemanager/app/archive/ArchiveService.kt",
        "app/src/main/java/org/openfilemanager/app/ops/FileOperationService.kt",
        "app/src/main/java/org/openfilemanager/app/media/MusicPlaybackService.kt",
        "app/src/main/java/org/openfilemanager/app/platform/OfmDocumentsProvider.kt",
        "app/src/main/java/org/openfilemanager/app/platform/Intents.kt",
        "app/src/main/java/org/openfilemanager/app/ui/shell/OfmApp.kt",
        "app/src/main/java/org/openfilemanager/app/ui/shell/OfmActivity.kt",
        "app/src/main/java/org/openfilemanager/app/ui/shell/Navigation.kt",
        "app/src/main/java/org/openfilemanager/app/ui/shell/Hosts.kt"
    )

    @Test
    fun `appContainer is only used by Android components and the shell`() {
        val root = repoRoot()
        val offenders = kotlinSources(File(root, "app")).filter { f ->
            val rel = f.relativeTo(root).path
            rel !in appContainerAllowed && f.readText().contains("appContainer")
        }.map { it.relativeTo(root).path }
        assertTrue(
            offenders.isEmpty(),
            "appContainer must not be touched outside components/shell: ${offenders.joinToString()}"
        )
    }

    @Test
    fun `feature libraries do not depend on app`() {
        val root = repoRoot()
        // :ui (shared), :reader and :imageedit (features) sit below :app:
        // none may import org.openfilemanager.app.* (their own packages are
        // org.openfilemanager.ui / .reader / .imageedit).
        val offenders = listOf("ui", "reader", "imageedit")
            .flatMap { module -> kotlinSources(File(root, module)) }
            .filter { it.readText().contains("import org.openfilemanager.app.") }
            .map { it.relativeTo(root).path }
        assertTrue(offenders.isEmpty(), "feature libraries must not import :app types: ${offenders.joinToString()}")
    }

    @Test
    fun `no fallback container global exists`() {
        val root = repoRoot()
        val offenders = (kotlinSources(File(root, "app")) + kotlinSources(File(root, "ops")))
            .filter { it.readText().contains("fallbackContainer") }
            .map { it.relativeTo(root).path }
        assertTrue(offenders.isEmpty(), "mutable fallback container found: ${offenders.joinToString()}")
    }

    @Test
    fun `no direct Dispatchers outside AppDispatchers`() {
        val root = repoRoot()
        // (?<![A-Za-z]) excludes AppDispatchers.* usages; catches Dispatchers.*
        // and fully-qualified kotlinx.coroutines.Dispatchers.* alike.
        val direct = Regex("""(?<![A-Za-z])Dispatchers\.(IO|Default|Main|Unconfined)""")
        val offenders = (kotlinSources(File(root, "app")) + kotlinSources(File(root, "ops")))
            .filter { direct.containsMatchIn(it.readText()) }
            .map { it.relativeTo(root).path }
        assertTrue(
            offenders.isEmpty(),
            "use AppDispatchers (core) instead of Dispatchers.*: ${offenders.joinToString()}"
        )
    }
}
