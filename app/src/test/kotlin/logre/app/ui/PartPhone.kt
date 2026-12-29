package logre.app.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.robolectric.RuntimeEnvironment

/** How a phone is set up. Dialogs have windows of their own, so it must be set before the app starts. */
internal class PhoneSetup(
    val language: String,
    val isDark: Boolean,
    val fontScale: Float,
    val width: Int = 411,
    val height: Int = 914,
    val density: String = "mdpi",
) {
    val name =
        listOf(language, if (isDark) "dark" else "light", if (fontScale == 1f) "normal" else "large").joinToString("-")

    override fun toString() = name
}

/** Shows one [PartSheet] after the other in the same app, because starting it takes the most time. */
internal class PartPhone(
    private val setup: PhoneSetup,
) {
    val compose = createAndroidComposeRule<ComponentActivity>()
    val context: Context get() = compose.activity

    val rule: RuleChain =
        RuleChain
            .outerRule(
                object : ExternalResource() {
                    override fun before() {
                        val night = if (setup.isDark) "night" else "notnight"
                        val size = "w${setup.width}dp-h${setup.height}dp"
                        RuntimeEnvironment.setQualifiers("${setup.language}-$size-$night-${setup.density}")
                        RuntimeEnvironment.setFontScale(setup.fontScale)
                    }
                },
            ).around(compose)

    private var shown by mutableStateOf<PartSheet?>(null)

    fun start() =
        compose.setContent {
            LogreTheme {
                shown?.let { sheet ->
                    val size = if (sheet.isWindow) Modifier.fillMaxSize() else Modifier
                    key(sheet.id) {
                        Surface(size.testTag(SHEET), color = MaterialTheme.colorScheme.surface) { sheet.content() }
                    }
                }
            }
        }

    fun show(sheet: PartSheet?) {
        shown = sheet
        compose.waitForIdle()
    }

    companion object {
        const val SHEET = "sheet"
    }
}
