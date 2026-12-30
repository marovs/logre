package logre.domain

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The rules are in CLAUDE.md. A new package needs a line here. */
class ImportRulesTest {
    private val mayUse =
        mapOf(
            "dog" to setOf("food"),
            "food" to setOf("dog"),
            "meal" to setOf("dog", "food"),
            "event" to setOf("dog", "food"),
            "household" to setOf("dog"),
            "unsaved" to emptySet(),
            "contact" to emptySet(),
        )

    @Test
    fun `each package uses only those it builds on`() {
        val root = File("src/main/kotlin/logre/domain")
        val files = root.walk().filter { it.extension == "kt" }.toList()
        val folders = files.groupBy { it.parentFile.relativeTo(root).invariantSeparatorsPath }
        assertEquals(mayUse.keys, folders.keys)
        val broken =
            folders.flatMap { (folder, inside) ->
                inside.mapNotNull { file ->
                    val used = Regex("""\blogre\.domain\.(\w+)""").findAll(file.readText()).map { it.groupValues[1] }
                    val wrong = used.toSet() - folder - mayUse.getValue(folder)
                    if (wrong.isEmpty()) null else "$folder/${file.name} uses $wrong"
                }
            }
        assertEquals(emptyList(), broken)
    }
}
