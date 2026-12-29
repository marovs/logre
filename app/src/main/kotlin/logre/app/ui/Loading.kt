package logre.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import logre.app.R

/** Beside something else on a page. The word is there for a phone where the dog stands still. */
@Composable
internal fun Loading(modifier: Modifier = Modifier) =
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LogresDog(Wag.WHILE_SHOWN, 40.dp)
        LoadingWord()
    }

@Composable
internal fun LoadingPage(modifier: Modifier = Modifier) =
    Column(
        modifier.fillMaxWidth().padding(LogreTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LogresDog(Wag.WHILE_SHOWN, 120.dp)
        LoadingWord()
    }

@Composable
internal fun LoadingWord() = Small(stringResource(R.string.loading))

/** In a button, before its word. */
@Composable
internal fun SmallLoading(color: Color) {
    val words = stringResource(R.string.loading)
    LogresDogInButton(24.dp, color, Modifier.semantics { contentDescription = words })
}
