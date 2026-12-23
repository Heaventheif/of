package org.openfilemanager.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * REV-H3 source-level guard: every enum that is serialized/deserialized by
 * name (valueOf/enumValueOf) must be covered by a -keepclassmembers enum rule
 * in app/proguard-rules.pro, otherwise R8 renames its constants and release
 * builds lose drafts, history rows or crash SaveDialog on restore.
 *
 * Static L1 check: it cannot prove the R8 release behavior itself (that stays
 * NOT VERIFIED without an authorized release build); it proves the rules and
 * the code stay in sync.
 */
class ProguardEnumKeepTest {

    private val root = File(System.getProperty("user.dir")!!).let { dir ->
        // user.dir is <module>/app; the rules live at the project root.
        generateSequence(dir) { it.parentFile }.firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("project root not found from $dir")
    }

    private val sourceDirs = listOf(
        File(root, "app/src/main/java"),
        File(root, "core/src/main/kotlin"),
        File(root, "ops/src/main/kotlin"),
        File(root, "reader/src/main/kotlin"),
        File(root, "imageedit/src/main/kotlin"),
        File(root, "ui/src/main/kotlin"),
    )

    private fun kotlinSources(): List<File> = sourceDirs
        .filter { it.isDirectory }
        .flatMap { it.walkTopDown().toList() }
        .filter { it.isFile && it.extension == "kt" }

    /** Enums decoded by name: valueOf(EnumType, ...) / EnumType.valueOf(...) / enumValueOf<EnumType>(). */
    private fun enumsDecodedByName(): Map<String, List<String>> {
        val pattern =
            Regex("""(?:([A-Za-z_][A-Za-z0-9_]*)\.)?valueOf\b|enumValueOf\s*<\s*([A-Za-z_][A-Za-z0-9_]*)""")
        val found = LinkedHashMap<String, MutableList<String>>() // enum -> list of "file:line"
        for (f in kotlinSources()) {
            val lines = f.readLines()
            lines.forEachIndexed { i, line ->
                // Skip comments and declarations of the guard itself.
                val code = line.substringBefore("//")
                for (m in pattern.findAll(code)) {
                    val name = (m.groupValues[1].ifEmpty { m.groupValues[2] })
                    if (name.isEmpty() || name == "Enum") continue
                    // Resolve only simple enum class names declared in the tree.
                    found.getOrPut(name) { ArrayList() }.add("${f.relativeToOrSelf(root).path}:${i + 1}")
                }
            }
        }
        return found
    }

    /** enum class X -> fully-qualified org.openfilemanager... name (single declaration wins). */
    private fun declaredEnums(): Map<String, String> {
        val decl = Regex("""^enum\s+class\s+([A-Za-z_][A-Za-z0-9_]*)""", RegexOption.MULTILINE)
        val bySimple = HashMap<String, String>()
        for (f in kotlinSources()) {
            val text = f.readText()
            val pkg = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)
                ?: continue
            for (m in decl.findAll(text)) {
                val fq = "$pkg.${m.groupValues[1]}"
                // Same simple name in two packages: keep it unresolvable so it
                // cannot be matched against a single keep rule by accident.
                bySimple[m.groupValues[1]] = if (m.groupValues[1] in bySimple && bySimple[m.groupValues[1]] != fq) {
                    "AMBIGUOUS"
                } else fq
            }
        }
        return bySimple
    }

    @Test
    fun `every enum decoded by name has a proguard keep rule`() {
        val rules = File(root, "app/proguard-rules.pro").readText()
        val kept = Regex(
            """-keepclassmembers\s+enum\s+([\w.]+)\s*\{"""
        ).findAll(rules).map { it.groupValues[1] }.toSet()

        val missing = ArrayList<String>()
        for ((simple, sites) in enumsDecodedByName()) {
            val fq = declaredEnums()[simple] ?: continue // not an app enum (e.g. AndroidOS one)
            if (fq == "AMBIGUOUS") continue
            if (fq !in kept) missing += "$fq  (decoded at ${sites.joinToString()})"
        }
        assertTrue(
            missing.isEmpty(),
            "enums deserialized by name without -keepclassmembers enum rule:\n${missing.joinToString("\n")}"
        )
    }

    @Test
    fun `image editor and operation history enums are covered`() {
        val rules = File(root, "app/proguard-rules.pro").readText()
        val required = listOf(
            "org.openfilemanager.imageedit.model.ExportFormat",
            "org.openfilemanager.imageedit.model.PipFit",
            "org.openfilemanager.imageedit.model.PipMask",
            "org.openfilemanager.imageedit.model.TextAlignment",
            "org.openfilemanager.imageedit.model.EditorFontFamily",
            "org.openfilemanager.imageedit.model.BrushStyle",
            "org.openfilemanager.imageedit.model.ShapeKind",
            "org.openfilemanager.ops.history.OperationOutcomeState",
        )
        val absent = required.filter { "-keepclassmembers enum $it" !in rules }
        assertEquals(emptyList(), absent, "missing keep rules: $absent")
    }
}
