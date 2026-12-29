package logre.app

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Only `ui` decides how something looks. The rules are in CLAUDE.md, and there are no exceptions. */
class LookRulesTest {
    private val rules =
        mapOf(
            "Material's own parts. Use those in ui" to
                Regex("""\bandroidx\.compose\.material\w*\.(?!(Text|MaterialTheme)\b)[\w*]+"""),
            "colours, shapes, shadows and what shows through" to
                Regex(
                    """\bandroidx\.compose\.(ui\.(graphics|draw)|foundation\.shape|foundation\.(background|border|Border\w+))\b""",
                ),
            "text styles" to
                Regex(
                    """\bandroidx\.compose\.(ui\.text\.(font\b|(Text|Span|Paragraph)Style\b|\*)|foundation\.text\.(Basic|TextAuto)\w+)""",
                ),
            "looks set in place" to
                Regex(
                    """\b(alpha|fontSize|fontWeight|fontStyle|fontFamily|lineHeight|letterSpacing|textDecoration)\s*=""",
                ),
            "sizes" to
                Regex("""\bandroidx\.compose\.ui\.unit\.(dp|sp|em|Dp\w*|TextUnit\w*|times|\*)(?!\w)"""),
            "values from resources" to
                Regex("""\bR\.(color|dimen|font|style)\b|\b(colorResource|dimensionResource)\b"""),
            "a value from the theme that is changed" to
                Regex(
                    """\b(spacing\.\w+\s*[-+*/]|(colorScheme|meanings|typography|text)\.\w+\s*\.\s*(copy|merge|plus)\b)""",
                ),
        )

    private fun broken(text: String) = rules.filterValues { it.containsMatchIn(text) }.keys

    private val screens =
        listOf("main", "debug", "release").flatMap { type ->
            val root = File("src/$type/kotlin/logre/app")
            root
                .walk()
                .filter { it.extension == "kt" && !it.relativeTo(root).startsWith("ui") }
                .map { "$type: ${it.relativeTo(root).invariantSeparatorsPath}" to it.readText() }
        }

    @Test
    fun `no screen sets a colour, text size or spacing itself, or uses Material's own parts`() =
        assertEquals(
            emptyMap(),
            screens
                .associate { (name, text) ->
                    name to broken(text)
                }.filterValues { it.isNotEmpty() },
        )

    @Test
    fun `the check sees the screens`() {
        val names = screens.map { it.first }
        assertTrue(names.containsAll(listOf("main: Logre.kt", "main: today/MealCard.kt", "main: food/FoodScreen.kt")))
        assertTrue(names.none { "/ui/" in it || ": ui/" in it })
    }

    @Test
    fun `the check sees every way of breaking the rules`() {
        val ways =
            listOf(
                "import androidx.compose.material3.Button",
                "import androidx.compose.material3.Card as Box",
                "import androidx.compose.material3.TextButton",
                "import androidx.compose.material3.*",
                "import androidx.compose.material.Text2",
                "androidx.compose.material3.OutlinedTextField(value, {})",
                "import androidx.compose.ui.graphics.Color",
                "import androidx.compose.ui.graphics.*",
                "import androidx.compose.ui.graphics.graphicsLayer",
                "import androidx.compose.ui.draw.alpha",
                "import androidx.compose.ui.draw.shadow",
                "import androidx.compose.ui.draw.*",
                "Modifier.graphicsLayer(alpha = 0.5f)",
                "import androidx.compose.foundation.background",
                "import androidx.compose.foundation.border",
                "import androidx.compose.foundation.BorderStroke",
                "import androidx.compose.foundation.shape.RoundedCornerShape",
                "import androidx.compose.ui.text.TextStyle",
                "import androidx.compose.ui.text.SpanStyle",
                "import androidx.compose.ui.text.font.FontWeight",
                "import androidx.compose.ui.text.*",
                "import androidx.compose.foundation.text.BasicText",
                "import androidx.compose.foundation.text.BasicTextField",
                "import androidx.compose.ui.unit.dp",
                "import androidx.compose.ui.unit.sp",
                "import androidx.compose.ui.unit.Dp",
                "import androidx.compose.ui.unit.*",
                "Text(text, fontSize = MaterialTheme.typography.titleLarge.fontSize)",
                "colorResource(R.color.page)",
                "Modifier.padding(LogreTheme.spacing.s * 3)",
                "MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)",
                "LogreTheme.text.grams.copy(color = error)",
            )
        assertEquals(emptyList(), ways.filter { broken(it).isEmpty() })
    }

    @Test
    fun `the check lets the theme and the shared parts be used`() {
        val allowed =
            listOf(
                "import androidx.compose.material3.Text",
                "import androidx.compose.material3.MaterialTheme",
                "import androidx.compose.ui.text.style.TextOverflow",
                "import androidx.compose.ui.text.input.KeyboardType",
                "import androidx.compose.ui.unit.IntSize",
                "import androidx.compose.foundation.text.KeyboardOptions",
                "Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)",
                "Modifier.padding(top = LogreTheme.spacing.xs)",
                "draft.copy(name = it)",
            )
        assertEquals(emptyMap(), allowed.associateWith { broken(it) }.filterValues { it.isNotEmpty() })
    }
}
