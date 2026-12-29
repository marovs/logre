package logre.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import logre.app.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TitleBar(
    title: String,
    onBack: () -> Unit,
) = TopAppBar(
    title = { Text(title) },
    navigationIcon = {
        IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
    },
)

@Composable
internal fun Section(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
internal fun Small(
    text: String,
    modifier: Modifier = Modifier,
) = Text(text, modifier, style = MaterialTheme.typography.bodySmall)

@Composable
internal fun Problem(
    text: String,
    onTryAgain: () -> Unit,
) {
    Text(text)
    Button(onClick = onTryAgain) { Text(stringResource(R.string.try_again)) }
}

/** The only thing a phone shows when it has been removed, or has lost who it is. */
@Composable
internal fun LostAccess(
    onTryAgain: () -> Unit,
    onJoin: () -> Unit,
) {
    Text(stringResource(R.string.access_lost))
    Text(stringResource(R.string.access_lost_help))
    Text(stringResource(R.string.access_lost_alone))
    Button(onClick = onJoin) { Text(stringResource(R.string.have_invite)) }
    OutlinedButton(onClick = onTryAgain) { Text(stringResource(R.string.try_again)) }
}
