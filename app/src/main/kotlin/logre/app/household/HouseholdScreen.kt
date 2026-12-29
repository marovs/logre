package logre.app.household

import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.R
import logre.app.data.Member
import logre.app.ui.ButtonKind
import logre.app.ui.ContactLine
import logre.app.ui.DialogButton
import logre.app.ui.Failed
import logre.app.ui.Field
import logre.app.ui.FormProblem
import logre.app.ui.ListRow
import logre.app.ui.Loading
import logre.app.ui.LoadingPage
import logre.app.ui.LogreButton
import logre.app.ui.LogreCard
import logre.app.ui.LogreDialog
import logre.app.ui.LostAccess
import logre.app.ui.Message
import logre.app.ui.MessageKind
import logre.app.ui.Page
import logre.app.ui.RowCard
import logre.app.ui.SectionHeading
import logre.app.ui.Small
import logre.app.ui.day
import logre.app.ui.rememberPageScroll
import logre.domain.contact.Contact
import logre.domain.household.personName
import java.time.ZoneId

@Composable
fun HouseholdScreen(
    onJoin: () -> Unit,
    viewModel: HouseholdViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val problem by viewModel.problem.collectAsStateWithLifecycle()
    val isWorking by viewModel.isWorking.collectAsStateWithLifecycle()
    val removal by viewModel.removal.collectAsStateWithLifecycle()
    HouseholdContent(state, problem, isWorking, removal, viewModel, onJoin)
}

@Composable
fun HouseholdContent(
    state: HouseholdState,
    problem: Int?,
    isWorking: Boolean,
    removal: Removal?,
    actions: HouseholdActions,
    onJoin: () -> Unit,
) = Page(
    stringResource(R.string.household),
    scroll = rememberPageScroll(warns = problem != null || (state as? HouseholdState.Ready).isUnsure()),
    line = {
        if (state is HouseholdState.Ready) ContactLine(state.contact, state.sent, state.today, state.zone)
    },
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
            if (state.incomplete) {
                Message(MessageKind.RED, stringResource(R.string.household_incomplete)) {
                    Text(stringResource(R.string.household_incomplete_help))
                }
            }
            FormProblem(problem?.let { stringResource(it) })
            if (isWorking) Loading(Modifier.align(Alignment.CenterHorizontally))
            Members(state, isWorking, actions)
            SectionHeading(stringResource(R.string.invite_someone))
            LogreCard { Invitation(state, isWorking, actions) }
            SectionHeading(stringResource(R.string.change_phone_or_household))
            Changes()
        }
    }
}

private fun HouseholdState.Ready?.isUnsure() = this != null && (incomplete || contact is Contact.NotUpToDate)

@Composable
private fun Members(
    state: HouseholdState.Ready,
    isWorking: Boolean,
    actions: HouseholdActions,
) {
    var isRenaming by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val me = state.me
    SectionHeading(stringResource(R.string.members))
    val rows =
        buildList<@Composable () -> Unit> {
            if (me != null) {
                add {
                    Person(stringResource(R.string.name_and_me, me.name), me, state.zone, isWorking) {
                        isRenaming = true
                    }
                }
            }
            for (member in state.others) {
                add { Person(member.name, member, state.zone, isWorking) { openId = member.uid } }
            }
        }
    if (rows.isNotEmpty()) RowCard(*rows.toTypedArray())
    if (state.removed.isNotEmpty()) {
        Small(stringResource(R.string.removed_members, state.removed.joinToString { it.name }))
    }
    if (isRenaming && me != null) Rename(me.name, actions::rename) { isRenaming = false }
    val open = state.others.find { it.uid == openId }
    if (open != null) {
        MemberDialog(
            open.name,
            isWorking,
            onAsk = {
                openId = null
                actions.ask(open, replacesPhone = it)
            },
            onClose = { openId = null },
        )
    }
}

@Composable
private fun Person(
    name: String,
    member: Member,
    zone: ZoneId,
    isWorking: Boolean,
    onClick: () -> Unit,
) = ListRow(
    name,
    text = stringResource(R.string.joined_on, day(member.joinedAt.atZone(zone).toLocalDate())),
    isEnabled = !isWorking,
    onClick = onClick,
)

@Composable
private fun MemberDialog(
    name: String,
    isWorking: Boolean,
    onAsk: (Boolean) -> Unit,
    onClose: () -> Unit,
) = LogreDialog(
    name,
    onClose,
    confirm = { DialogButton(stringResource(R.string.close), onClose) },
) {
    RowCard(
        { ListRow(stringResource(R.string.replace_phone), isEnabled = !isWorking) { onAsk(true) } },
        { ListRow(stringResource(R.string.remove_member), isEnabled = !isWorking) { onAsk(false) } },
    )
}

@Composable
private fun Rename(
    name: String,
    onRename: (String) -> Unit,
    onClose: () -> Unit,
) {
    var typed by rememberSaveable { mutableStateOf(name) }
    val checked = personName(typed)
    LogreDialog(
        stringResource(R.string.change_name),
        onClose,
        confirm = {
            DialogButton(
                stringResource(R.string.save),
                onClick = {
                    if (checked != null && checked != name) onRename(checked)
                    onClose()
                },
                isEnabled = checked != null,
            )
        },
        dismiss = { DialogButton(stringResource(R.string.cancel), onClose) },
    ) {
        Field(
            label = stringResource(R.string.your_name),
            value = typed,
            onChange = { typed = it },
            problem = if (checked == null) stringResource(R.string.name_problem) else null,
        )
    }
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
    LogreButton(stringResource(R.string.make_invite), actions::makeInvite, isEnabled = !isWorking)
}

private enum class Help(
    @StringRes val title: Int,
    vararg val text: Int,
) {
    NEW_PHONE(R.string.new_phone, R.string.new_phone_yours, R.string.new_phone_others),
    WRONG_HOUSEHOLD(R.string.wrong_household, R.string.wrong_household_help),
}

@Composable
private fun Changes() {
    var open by rememberSaveable { mutableStateOf<Help?>(null) }
    RowCard(
        { ListRow(stringResource(Help.NEW_PHONE.title)) { open = Help.NEW_PHONE } },
        { ListRow(stringResource(Help.WRONG_HOUSEHOLD.title)) { open = Help.WRONG_HOUSEHOLD } },
    )
    val shown = open ?: return
    val close = { open = null }
    LogreDialog(
        stringResource(shown.title),
        close,
        confirm = { DialogButton(stringResource(R.string.close), close) },
    ) { for (text in shown.text) Text(stringResource(text)) }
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
    val answer = if (removal.replacesPhone) R.string.replace_phone else R.string.remove_member
    LogreDialog(
        stringResource(title, removal.name),
        onClose = { onAnswer(false) },
        confirm = {
            if (!isGone) DialogButton(stringResource(answer), { onAnswer(true) }, kind = ButtonKind.REMOVING)
        },
        dismiss = {
            DialogButton(stringResource(if (isGone) R.string.close else R.string.cancel), { onAnswer(false) })
        },
    ) { Text(stringResource(help, removal.name)) }
}
