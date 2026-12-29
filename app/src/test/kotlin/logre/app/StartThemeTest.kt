package logre.app

import android.content.Context
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.ui.darkColors
import logre.app.ui.lightColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class StartThemeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun colorsAtStart(): List<String> {
        val activity =
            context.packageManager.getActivityInfo(
                android.content.ComponentName(context, MainActivity::class.java),
                0,
            )
        val theme = context.resources.newTheme().apply { applyStyle(activity.themeResource, true) }
        return listOf(android.R.attr.windowSplashScreenBackground, android.R.attr.windowBackground).map {
            val values = theme.obtainStyledAttributes(intArrayOf(it))
            hex(values.getColor(0, 0)).also { values.recycle() }
        }
    }

    private fun assertStartsWith(page: Color) {
        val expected = hex(page.toArgb())
        assertEquals(listOf(expected, expected), colorsAtStart())
    }

    private fun hex(color: Int) = "#%08X".format(color)

    @Test
    fun theStartHasTheColourOfThePage() = assertStartsWith(lightColors.surface)

    @Test
    @Config(qualifiers = "+night")
    fun theStartHasTheColourOfThePageInDarkMode() = assertStartsWith(darkColors.surface)

    @Test
    fun theIconIsBlueberryAndHasAOneColourVersion() {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        assertEquals("#FF7C87D4", hex((icon.background as ColorDrawable).color))
        assertNotNull(icon.monochrome)
    }
}
