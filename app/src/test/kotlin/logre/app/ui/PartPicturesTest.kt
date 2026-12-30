package logre.app.ui

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner

@RunWith(ParameterizedRobolectricTestRunner::class)
internal class PartPicturesTest(
    setup: PhoneSetup,
    private val isWindow: Boolean,
) : Pictures(setup) {
    override val withFields = setOf("fields", "form", "dialog-field", "dialog-form")

    @Test
    fun looksAndWorksAsDecided() = assertLookAndWorkAsDecided(partSheets.filter { it.isWindow == isWindow })

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}, in a window: {1}")
        fun setups() =
            listOf(false to 5000, true to 640).flatMap { (isWindow, height) ->
                listOf(
                    PhoneSetup("nb", isDark = false, fontScale = 1f, height = height),
                    PhoneSetup("en", isDark = true, fontScale = 1f, height = height),
                    PhoneSetup("nb", isDark = true, fontScale = 2f, width = 360, height = height),
                ).map { arrayOf(it, isWindow) }
            }
    }
}
