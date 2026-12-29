package logre.app.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import logre.app.R

/** The only place that shows that something loads. */
@Composable
internal fun Loading(modifier: Modifier = Modifier) = CircularProgressIndicator(modifier.saysLoading())

/** In a button, in the colour of its text. */
@Composable
internal fun SmallLoading(modifier: Modifier = Modifier) =
    CircularProgressIndicator(
        modifier.size(20.dp).saysLoading(),
        color = LocalContentColor.current,
        strokeWidth = 2.dp,
    )

@Composable
private fun Modifier.saysLoading(): Modifier {
    val words = stringResource(R.string.loading)
    return semantics { contentDescription = words }
}
