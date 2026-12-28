package logre.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import logre.domain.MealEntry
import logre.domain.MealStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun TodayScreen(
    onDogs: () -> Unit,
    viewModel: TodayViewModel = viewModel(factory = TodayViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refused by viewModel.refused.collectAsStateWithLifecycle()
    TodayContent(state, refused, onGiven = viewModel::given, onTryAgain = viewModel::tryAgain, onDogs)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayContent(
    state: TodayState,
    refused: Boolean,
    onGiven: (TodayState.Ready) -> Unit,
    onTryAgain: () -> Unit,
    onDogs: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.today)) },
                actions = { TextButton(onClick = onDogs) { Text(stringResource(R.string.dogs)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (refused) Text(stringResource(R.string.not_saved), color = MaterialTheme.colorScheme.error)
            when (state) {
                TodayState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                TodayState.CannotStart -> Problem(stringResource(R.string.cannot_start), onTryAgain)
                TodayState.AccessLost -> Problem(stringResource(R.string.access_lost), onTryAgain)
                is TodayState.Ready -> Dinner(state, onGiven)
            }
        }
    }
}

@Composable
internal fun Problem(
    text: String,
    onTryAgain: () -> Unit,
) {
    Text(text)
    Button(onClick = onTryAgain) { Text(stringResource(R.string.try_again)) }
}

@Composable
private fun Dinner(
    state: TodayState.Ready,
    onGiven: (TodayState.Ready) -> Unit,
) {
    val status = state.dinner.status
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.dinner), style = MaterialTheme.typography.titleLarge)
            Text(
                when (status) {
                    MealStatus.NotLogged -> stringResource(R.string.not_given_yet)
                    MealStatus.Unreadable -> stringResource(R.string.unreadable)
                    is MealStatus.Logged -> logged(status.entry, state.session.timeZone)
                    is MealStatus.LoggedBySeveral -> stringResource(R.string.logged_by_several)
                },
            )
            if (!state.sent) Text(stringResource(R.string.not_synced), style = MaterialTheme.typography.bodySmall)
            if (!state.current) Text(stringResource(R.string.not_current), style = MaterialTheme.typography.bodySmall)
            if (status == MealStatus.NotLogged) {
                Button(onClick = { onGiven(state) }) { Text(stringResource(R.string.mark_given)) }
            }
        }
    }
}

@Composable
private fun logged(
    entry: MealEntry,
    zone: ZoneId,
): String =
    when (entry.state) {
        MealEntry.State.GIVEN -> stringResource(R.string.given_at, time(entry.at, zone))
        MealEntry.State.SKIPPED -> stringResource(R.string.skipped_at, time(entry.at, zone))
    }

private fun time(
    instant: Instant,
    zone: ZoneId,
): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(instant.atZone(zone))
