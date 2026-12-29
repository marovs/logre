package logre.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import logre.app.R
import logre.app.today.Small

/** Takes the same space whether or not there is something to say, so that no button moves away under a finger. */
@Composable
internal fun SyncLines(
    sent: Boolean,
    current: Boolean,
    @StringRes notCurrent: Int = R.string.dog_not_current,
) = Column {
    Line(R.string.not_synced, isShown = !sent)
    Line(notCurrent, isShown = !current)
}

@Composable
private fun Line(
    @StringRes text: Int,
    isShown: Boolean,
) = Small(stringResource(text), if (isShown) Modifier else Modifier.alpha(0f).clearAndSetSemantics {})
