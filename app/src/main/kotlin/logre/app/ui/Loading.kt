package logre.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import logre.app.R
import kotlin.time.Duration.Companion.milliseconds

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

/** Empty at first. Most loading is over before anybody sees it, and to draw the dog takes time from what is loading. */
@Composable
internal fun LoadingPage(
    modifier: Modifier = Modifier,
    lasts: Boolean = lastsAWhile(),
) {
    if (!lasts) return
    Column(
        modifier.fillMaxWidth().padding(LogreTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LogresDog(Wag.WHILE_SHOWN, 120.dp)
        LoadingWord()
    }
}

/** The dog of the start picture, in the same place. */
@Composable
internal fun StartLoading(lasts: Boolean = lastsAWhile()) =
    Surface(Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.Center) {
            if (lasts) {
                LogresDog(Wag.WHILE_SHOWN, 191.dp, Modifier.offset((-13).dp, (-12).dp))
                Box(Modifier.offset(y = 120.dp)) { LoadingWord() }
            }
        }
    }

@Composable
internal fun lastsAWhile(): Boolean {
    var lasts by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(300.milliseconds)
        lasts = true
    }
    return lasts
}

@Composable
internal fun LoadingWord() = Small(stringResource(R.string.loading))

/** In a button, before its word. */
@Composable
internal fun SmallLoading(color: Color) {
    val words = stringResource(R.string.loading)
    LogresDogInButton(24.dp, color, Modifier.semantics { contentDescription = words })
}
