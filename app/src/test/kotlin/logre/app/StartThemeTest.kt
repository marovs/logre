package logre.app

import android.content.Context
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The colours are `surface` and the middle blueberry in docs/design.md. */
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

    private fun hex(color: Int) = "#%08X".format(color)

    @Test
    fun theStartHasTheColourOfThePage() = assertEquals(listOf("#FFF8EFDC", "#FFF8EFDC"), colorsAtStart())

    @Test
    @Config(qualifiers = "+night")
    fun theStartHasTheColourOfThePageInDarkMode() = assertEquals(listOf("#FF291C13", "#FF291C13"), colorsAtStart())

    @Test
    fun theIconIsBlueberryAndHasAOneColourVersion() {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        assertEquals("#FF7C87D4", hex((icon.background as ColorDrawable).color))
        assertNotNull(icon.monochrome)
    }
}
