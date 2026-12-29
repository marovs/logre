package logre.app.ui

import androidx.compose.ui.test.onNodeWithTag
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import java.io.File

/** Draws every part for a person to look at. Does nothing in an ordinary run. README has the command. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
internal class GalleryTest(
    private val setup: PhoneSetup,
    private val isWindow: Boolean,
) {
    private val phone = PartPhone(setup)
    private val folder = System.getProperty("logre.gallery")?.let(::File)

    @get:Rule
    val rule = phone.rule

    @Test
    fun draw() {
        assumeTrue(folder != null)
        phone.start()
        val options = RoborazziOptions(taskType = RoborazziTaskType.Record)
        for (sheet in partSheets.filter { it.isWindow == isWindow }) {
            phone.show(sheet)
            val picture = File(folder, "${sheet.id}-${setup.name}.png")
            if (isWindow) {
                captureScreenRoboImage(picture, options)
            } else {
                phone.compose.onNodeWithTag(PartPhone.SHEET).captureRoboImage(picture, options)
            }
            phone.show(null)
        }
        File(folder, "index.html").writeText(page())
    }

    private fun page(): String {
        val sheets =
            partSheets.joinToString("\n") { sheet ->
                val pairs =
                    looks.joinToString("\n") { (name, language, size) ->
                        val pictures =
                            listOf("light", "dark").joinToString("") {
                                """<img loading="lazy" src="${sheet.id}-$language-$it-$size.png" alt="${sheet.title}, $name, $it">"""
                            }
                        """<div class="$language-$size">$pictures</div>"""
                    }
                "<h2>${sheet.title}</h2>\n$pairs"
            }
        val choices =
            looks.withIndex().joinToString("\n") { (index, look) ->
                val checked = if (index == 0) " checked" else ""
                val id = "${look.second}-${look.third}"
                """<input type="radio" name="look" id="$id"$checked><label for="$id">${look.first}</label>"""
            }
        val shown =
            looks.joinToString("\n") { (_, language, size) ->
                "body:has(#$language-$size:checked) div.$language-$size { display: flex }"
            }
        return """
            |<!DOCTYPE html>
            |<html lang="en">
            |<meta charset="utf-8">
            |<meta name="viewport" content="width=device-width">
            |<title>The parts of Logre</title>
            |<style>
            |body { font: 16px/1.5 sans-serif; margin: 24px auto; max-width: 900px; padding: 0 16px; background: #fff; color: #222 }
            |nav { position: sticky; top: 0; background: #fff; padding: 12px 0 }
            |label { margin-right: 16px }
            |div { display: none; gap: 16px; align-items: flex-start }
            |img { width: calc(50% - 8px); border: 1px solid #ccc }
            |$shown
            |</style>
            |<h1>The parts of Logre</h1>
            |<p>Light to the left, dark to the right. The sign that something loads turns round in the app, but stands still here.</p>
            |<nav>$choices</nav>
            |$sheets
            |</html>
            |
            """.trimMargin()
    }

    companion object {
        private val looks =
            listOf(
                Triple("Norwegian", "nb", "normal"),
                Triple("English", "en", "normal"),
                Triple("Norwegian, largest text", "nb", "large"),
                Triple("English, largest text", "en", "large"),
            )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}, in a window: {1}")
        fun setups() =
            looks.flatMap { (_, language, size) ->
                listOf(false, true).flatMap { isDark ->
                    listOf(false to 5000, true to 640).map { (isWindow, height) ->
                        val scale = if (size == "large") 2f else 1f
                        arrayOf(PhoneSetup(language, isDark, scale, height = height, density = "xhdpi"), isWindow)
                    }
                }
            }
    }
}
