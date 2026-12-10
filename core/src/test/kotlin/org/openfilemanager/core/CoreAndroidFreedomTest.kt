package org.openfilemanager.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoreAndroidFreedomTest {

    private fun sourceRoots(): List<File> =
        listOf(File("src/main/kotlin"), File("src/main/java")).filter { it.isDirectory }

    @Test
    fun `core sources contain no android imports or qualified references`() {
        val roots = sourceRoots()
        assertTrue(roots.isNotEmpty(), "core main sources not found from ${File(".").absoluteFile}")
        val importRegex = Regex("""(?m)^\s*import\s+(android|androidx|com\.android)\.""")
        val fqnRegex = Regex("""(?<![\w.])(android|androidx|com\.android)\.""")
        val offenders = roots.flatMap { root ->
            root.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                .mapNotNull { f ->
                    val text = f.readText()
                    if (importRegex.containsMatchIn(text) || fqnRegex.containsMatchIn(text)) f.path else null
                }.toList()
        }
        assertEquals(emptyList<String>(), offenders, "core must not reference the Android SDK: $offenders")
    }

    @Test
    fun `compiled core classes contain no android references`() {
        val dir = mainClassesDir()
        assertTrue(dir != null, "compiled core classes not found")
        val offenders = dir!!.walkTopDown()
            .filter { it.isFile && it.extension == "class" }
            .mapNotNull { f ->
                val bytes = String(f.readBytes(), Charsets.ISO_8859_1)
                if (bytes.contains("android/")) f.path else null
            }.toList()
        assertEquals(emptyList<String>(), offenders, "compiled core classes must not reference android/*: $offenders")
    }

    private fun mainClassesDir(): File? {
        val codeSource = runCatching {
            CoreAndroidFreedomTest::class.java.protectionDomain.codeSource?.location?.toURI()
        }.getOrNull()
        val candidate = codeSource?.let { File(it).resolveSibling("main") }
        if (candidate != null && candidate.isDirectory) return candidate
        val fallback = File("build/classes/kotlin/main")
        return fallback.takeIf { it.isDirectory }
    }
}
