package logre.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The rules are in CLAUDE.md. `internal` can't keep them, because it covers the whole module. */
class ImportRulesTest {
    private class Source(
        val name: String,
        val folders: List<String>,
        val text: String,
    ) {
        val part = folders.firstOrNull().orEmpty()
    }

    private val sources =
        listOf("main", "debug", "release").flatMap { type ->
            val root = File("src/$type/kotlin/logre/app")
            root.walk().filter { it.extension == "kt" }.map { file ->
                val folders =
                    file
                        .relativeTo(root)
                        .invariantSeparatorsPath
                        .split('/')
                        .dropLast(1)
                Source("$type: ${file.relativeTo(root)}", folders, file.readText())
            }
        }
    private val parts = sources.map { it.part }.toSet()

    /** Also names written out in full in the code. Everything may use `R`. The top package is an empty name. */
    private fun Source.used(): Set<String> =
        Regex("""\blogre\.app\.(\w+)""")
            .findAll(text)
            .map { it.groupValues[1] }
            .filter { it != "R" }
            .map { if (it in parts) it else "" }
            .toSet() - part

    private fun mayUse(part: String) =
        when (part) {
            "" -> parts
            "ui", "data" -> emptySet()
            else -> setOf("ui", "data")
        }

    private fun usersOf(library: String) = sources.filter { library in it.text }.map { it.part }.toSet()

    @Test
    fun `no part reaches into another, and ui and data know neither the parts nor each other`() {
        val broken = sources.associate { it.name to it.used() - mayUse(it.part) }.filterValues { it.isNotEmpty() }
        assertEquals(emptyMap(), broken)
    }

    @Test
    fun `only data and the top package use Firebase`() = assertEquals(setOf("", "data"), usersOf("com.google.firebase"))

    @Test
    fun `only debug builds know the emulators`() {
        val emulator = Regex("""useEmulator|demo-|127\.0\.0\.1|10\.0\.2\.2|localhost""")
        val knows = sources.filter { emulator.containsMatchIn(it.text) }.map { it.name }
        assertEquals(listOf("debug: Backend.kt"), knows)
    }

    @Test
    fun `data shows nothing`() = assertTrue("data" !in usersOf("androidx.compose"))

    @Test
    fun `ui has no view models`() = assertTrue("ui" !in usersOf("androidx.lifecycle.ViewModel"))

    @Test
    fun `every file lies in the folder of its package`() {
        val misplaced =
            sources.filterNot { source ->
                val expected = (listOf("package logre.app") + source.folders).joinToString(".")
                source.text.lineSequence().first { it.startsWith("package ") } == expected
            }
        assertEquals(emptyList(), misplaced.map { it.name })
    }

    @Test
    fun `the check sees the code`() {
        assertTrue(parts.containsAll(setOf("", "ui", "data", "today")))
        assertTrue(sources.first { it.name == "main: Logre.kt" }.used().contains("today"))
    }
}
