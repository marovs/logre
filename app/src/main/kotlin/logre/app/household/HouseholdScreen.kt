package logre.app.household

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.R
import logre.app.data.Member
import logre.app.ui.Failed
import logre.app.ui.Field
import logre.app.ui.Loading
import logre.app.ui.LoadingPage
import logre.app.ui.LostAccess
import logre.app.ui.Section
import logre.app.ui.Small
import logre.app.ui.TitleBar
import logre.app.ui.day
import logre.domain.household.personName
import java.time.ZoneId

@Composable
fun HouseholdScreen(
    onBack: () -> Unit,
    onJoin: () -> Unit,
    viewModel: HouseholdViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val problem by viewModel.problem.collectAsStateWithLifecycle()
    val isWorking by viewModel.isWorking.collectAsStateWithLifecycle()
    val removal by viewModel.removal.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)
    HouseholdContent(state, problem, isWorking, removal, viewModel, onJoin, onBack)
}

@Composable
fun HouseholdContent(
    state: HouseholdState,
    problem: Int?,
    isWorking: Boolean,
    removal: Removal?,
    actions: HouseholdActions,
    onJoin: () -> Unit,
    onBack: () -> Unit,
) = Scaffold(topBar = { TitleBar(stringResource(R.string.household), onBack) }) { padding ->
    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (state) {
            HouseholdState.Loading -> LoadingPage()
            HouseholdState.CannotStart ->
                Failed(
                    stringResource(R.string.cannot_start),
                    stringResource(R.string.cannot_start_help),
                    actions::tryAgain,
                )
            HouseholdState.AccessLost -> LostAccess(actions::tryAgain, onJoin)
            HouseholdState.NoStorage ->
                Failed(
                    stringResource(R.string.no_storage),
                    stringResource(R.string.no_storage_help),
                    actions::tryAgain,
                )
            is HouseholdState.Ready -> {
                if (removal != null) RemovalDialog(removal, state, actions::answer)
                if (!state.sent) Small(stringResource(R.string.not_synced))
                if (!state.current) Small(stringResource(R.string.dog_not_current))
                if (state.incomplete) {
                    Text(stringResource(R.string.household_incomplete), color = MaterialTheme.colorScheme.error)
                }
                if (problem != null) Text(stringResource(problem), color = MaterialTheme.colorScheme.error)
                if (isWorking) Loading(Modifier.align(Alignment.CenterHorizontally))
                Section(stringResource(R.string.members)) { Members(state, isWorking, actions) }
                Section(stringResource(R.string.invite_someone)) { Invitation(state, isWorking, actions) }
                Section(stringResource(R.string.new_phone)) {
                    Text(stringResource(R.string.new_phone_yours))
                    Text(stringResource(R.string.new_phone_others))
                }
                Section(stringResource(R.string.wrong_household)) {
                    Text(stringResource(R.string.wrong_household_help))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.Members(
    state: HouseholdState.Ready,
    isWorking: Boolean,
    actions: HouseholdActions,
) {
    val me = state.me
    if (me != null) {
        Person(stringResource(R.string.name_and_me, me.name), me, state.zone)
        Rename(me.name, isWorking, actions::rename)
    }
    for (member in state.others) {
        HorizontalDivider()
        Person(member.name, member, state.zone)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = !isWorking, onClick = { actions.ask(member, replacesPhone = true) }) {
                Text(stringResource(R.string.replace_phone))
            }
            TextButton(enabled = !isWorking, onClick = { actions.ask(member, replacesPhone = false) }) {
                Text(stringResource(R.string.remove_member))
            }
        }
    }
    if (state.removed.isNotEmpty()) {
        HorizontalDivider()
        Small(stringResource(R.string.removed_members, state.removed.joinToString { it.name }))
    }
}

@Composable
private fun Person(
    name: String,
    member: Member,
    zone: ZoneId,
) {
    Text(name)
    Small(stringResource(R.string.joined_on, day(member.joinedAt.atZone(zone).toLocalDate())))
}

@Composable
private fun Rename(
    name: String,
    isWorking: Boolean,
    onRename: (String) -> Unit,
) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    TextButton(enabled = !isWorking, onClick = { isOpen = true }) { Text(stringResource(R.string.change_name)) }
    if (!isOpen) return
    var typed by rememberSaveable { mutableStateOf(name) }
    val checked = personName(typed)
    AlertDialog(
        onDismissRequest = { isOpen = false },
        title = { Text(stringResource(R.string.change_name)) },
        text = {
            Field(
                label = stringResource(R.string.your_name),
                value = typed,
                onChange = { typed = it },
                problem = if (checked == null) stringResource(R.string.name_problem) else null,
            )
        },
        confirmButton = {
            TextButton(
                enabled = checked != null,
                onClick = {
                    if (checked != null && checked != name) onRename(checked)
                    isOpen = false
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = { isOpen = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Invitation(
    state: HouseholdState.Ready,
    isWorking: Boolean,
    actions: HouseholdActions,
) {
    val invite = state.invite
    if (invite != null) {
        InviteCard(invite, state.zone, actions::closeInvite)
        return
    }
    state.joined?.let { Text(stringResource(R.string.has_joined, it.name)) }
    Text(stringResource(R.string.invite_help))
    Button(enabled = !isWorking, onClick = actions::makeInvite) { Text(stringResource(R.string.make_invite)) }
}

@Composable
private fun RemovalDialog(
    removal: Removal,
    state: HouseholdState.Ready,
    onAnswer: (Boolean) -> Unit,
) {
    val isGone = state.others.none { it.uid == removal.uid }
    val title = if (removal.replacesPhone) R.string.replace_question else R.string.remove_question
    val help =
        when {
            isGone -> R.string.already_removed
            removal.replacesPhone -> R.string.replace_help
            else -> R.string.remove_help
        }
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        title = { Text(stringResource(title, removal.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { Text(stringResource(help, removal.name)) }
        },
        confirmButton = {
            if (!isGone) {
                TextButton(onClick = { onAnswer(true) }) {
                    Text(stringResource(if (removal.replacesPhone) R.string.replace_phone else R.string.remove_member))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(false) }) {
                Text(stringResource(if (isGone) R.string.close else R.string.cancel))
            }
        },
    )
}
