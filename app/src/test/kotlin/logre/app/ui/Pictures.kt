package logre.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityCheckOptions
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityChecker
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.checkRoboAccessibility
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityViewCheckResult
import com.google.android.apps.common.testing.accessibility.framework.checks.DuplicateSpeakableTextCheck
import com.google.android.apps.common.testing.accessibility.framework.checks.TextContrastCheck
import com.google.android.apps.common.testing.accessibility.framework.uielement.ViewHierarchyElement
import org.hamcrest.Description
import org.hamcrest.TypeSafeMatcher
import org.junit.Rule
import org.junit.rules.ErrorCollector

/**
 * Fails when something looks different from its picture in src/test/pictures, can't be read, is too small to tap or has
 * no words. README says how to accept a new look.
 */
@OptIn(ExperimentalRoborazziApi::class)
internal abstract class Pictures(
    private val setup: PhoneSetup,
) {
    private val phone = PartPhone(setup)

    @get:Rule
    val rule = phone.rule

    @get:Rule
    val problems = ErrorCollector()

    /** Those with a field, where the edge is taken for the text. PartColoursTest covers that one. */
    protected abstract val withFields: Set<String>

    protected fun assertLookAndWorkAsDecided(sheets: List<PartSheet>) {
        phone.start()
        for (sheet in sheets) {
            phone.show(sheet)
            assertCanBeUsed(sheet)
            val picture = "src/test/pictures/${sheet.id}-${setup.name}.png"
            problems.checkSucceeds {
                if (sheet.isWindow) {
                    captureScreenRoboImage(picture)
                } else {
                    phone.compose.onNodeWithTag(PartPhone.SHEET).captureRoboImage(picture)
                }
            }
            phone.show(null)
        }
    }

    private fun assertCanBeUsed(sheet: PartSheet) {
        problems.checkSucceeds {
            phone.compose.onAllNodes(isRoot()).onLast().checkRoboAccessibility(
                roborazziATFAccessibilityCheckOptions =
                    RoborazziATFAccessibilityCheckOptions(
                        checker = RoborazziATFAccessibilityChecker(suppressions = isMisread(sheet)),
                        failureLevel = RoborazziATFAccessibilityChecker.CheckLevel.Warning,
                    ),
            )
        }
        val buttons =
            phone.compose
                .onAllNodes(canBeTapped)
                .fetchSemanticsNodes()
                .groupBy { it.window().id }
        for (inIt in buttons.values) {
            // What covers the whole window closes it, and lies behind the rest.
            val alone = inIt.filter { it.size != it.window().size }
            for ((index, one) in alone.withIndex()) {
                for (other in alone.drop(index + 1)) {
                    if (one.isCutOff() == other.isCutOff()) problems.checkSucceeds { assertApart(sheet, one, other) }
                }
            }
        }
    }

    private fun SemanticsNode.window() = generateSequence(this) { it.parent }.last()

    /** Scrolled partly or wholly out of sight, under what lies beside the list. */
    private fun SemanticsNode.isCutOff() = boundsInRoot.height < size.height - 1

    /** Compose lets every button be touched on 48 dp, so one that is too small reaches into the next. */
    private fun assertApart(
        sheet: PartSheet,
        one: SemanticsNode,
        other: SemanticsNode,
    ) = check(!one.touchBoundsInRoot.deflate(1f).overlaps(other.touchBoundsInRoot)) {
        "${sheet.id}: ${said(one)} is too close to ${said(other)}"
    }

    /** Words may be repeated, such as a name in a list and in the bar, and what is off may be pale. */
    private fun isMisread(sheet: PartSheet) =
        object : TypeSafeMatcher<AccessibilityViewCheckResult>() {
            override fun describeTo(description: Description) = Unit

            override fun matchesSafely(result: AccessibilityViewCheckResult): Boolean {
                val isContrast = result.accessibilityHierarchyCheck == TextContrastCheck::class.java
                val isOff = isOff(result.element)
                return result.accessibilityHierarchyCheck == DuplicateSpeakableTextCheck::class.java ||
                    isContrast &&
                    (isOff || sheet.id in withFields)
            }
        }

    private fun isOff(element: ViewHierarchyElement?): Boolean =
        element != null && (element.isEnabled == false || isOff(element.parentView))

    private val canBeTapped =
        SemanticsMatcher("can be tapped") {
            SemanticsActions.OnClick in it.config && SemanticsProperties.Disabled !in it.config
        }

    private fun said(node: SemanticsNode) =
        "${node.config.getOrNull(SemanticsProperties.Text)} ${node.touchBoundsInRoot}"
}
