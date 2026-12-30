package logre.app.dog

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.R
import logre.app.ui.ButtonKind
import logre.app.ui.ContactLine
import logre.app.ui.DialogButton
import logre.app.ui.Failed
import logre.app.ui.FormProblem
import logre.app.ui.ListRow
import logre.app.ui.LoadingPage
import logre.app.ui.LogreButton
import logre.app.ui.LogreCard
import logre.app.ui.LogreDialog
import logre.app.ui.LogreTheme
import logre.app.ui.LostAccess
import logre.app.ui.Page
import logre.app.ui.RowCard
import logre.app.ui.SectionHeading
import logre.app.ui.Small
import logre.app.ui.UndoButton
import logre.app.ui.day
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.rememberPageScroll
import logre.domain.contact.Contact
import logre.domain.dog.BodyCheck
import logre.domain.dog.BodyChecks
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import java.time.ZoneId

@Composable
fun BodyScreen(
    onBack: () -> Unit,
    onJoin: () -> Unit,
    viewModel: BodyViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val open = form
    if (open == null || state is BodyState.AccessLost) {
        BodyContent(state, viewModel, onJoin, onBack)
    } else {
        val ready = state as? BodyState.Ready
        key(open.id) {
            BodyFormScreen(
                open,
                ready?.recordFor(open),
                ready?.today ?: open.openedOn,
                viewModel::save,
                viewModel::tryAgain,
                viewModel::closeForm,
            )
        }
    }
}

@Composable
fun BodyContent(
    state: BodyState,
    actions: BodyActions,
    onJoin: () -> Unit,
    onBack: () -> Unit,
) {
    val ready = state as? BodyState.Ready
    val isUnsure = ready?.incomplete == true || ready?.contact is Contact.NotUpToDate
    Page(
        stringResource(R.string.body_check),
        onBack = onBack,
        subtitle = ready?.record?.dog?.name,
        scroll = rememberPageScroll(warns = isUnsure),
        line = { if (ready != null) ContactLine(ready.contact, ready.sent, ready.today, ready.session.timeZone) },
    ) {
        when (state) {
            BodyState.Loading -> LoadingPage()
            BodyState.CannotStart ->
                Failed(
                    stringResource(R.string.cannot_start),
                    stringResource(R.string.cannot_start_help),
                    actions::tryAgain,
                )
            BodyState.AccessLost -> LostAccess(actions::tryAgain, onJoin)
            BodyState.NoStorage ->
                Failed(
                    stringResource(R.string.no_storage),
                    stringResource(R.string.no_storage_help),
                    actions::tryAgain,
                )
            is BodyState.Ready -> {
                val record = state.record
                val checks = state.checks
                when {
                    record == null || (checks == null && !state.incomplete) -> LoadingPage()
                    checks == null -> key(record.dog.id) { WithoutChecks(record, actions::tryAgain) }
                    else -> key(record.dog.id) { Body(state, record, checks, actions) }
                }
            }
        }
    }
}

@Composable
private fun Body(
    state: BodyState.Ready,
    record: DogRecord,
    checks: BodyChecks,
    actions: BodyActions,
) {
    val zone = record.householdZone
    if (state.incomplete) FormProblem(stringResource(R.string.body_checks_incomplete))
    LogreButton(
        stringResource(R.string.check_body),
        { actions.open(record.dog.id) },
        Modifier.fillMaxWidth(),
        ButtonKind.FILLED,
        isLarge = true,
    )
    LogreCard {
        val latest = checks.latest
        when {
            latest != null -> {
                Text(stringResource(R.string.body_score, latest.score), style = MaterialTheme.typography.titleLarge)
                Small(stringResource(R.string.checked_on_day, day(latest.day(zone))))
                Text(bodyScore(latest.score))
                latest.note?.let { Text(it) }
            }
            state.incomplete -> Unit
            state.current -> Text(stringResource(R.string.no_body_checks))
            else -> Text(stringResource(R.string.body_checks_not_here))
        }
    }
    Growing(record)
    if (checks.listed.isNotEmpty() || checks.deletedEarlier.isNotEmpty()) {
        AllChecks(record.dog.id, checks, zone, actions)
    }
    AboutTheScale(record)
}

@Composable
private fun WithoutChecks(
    record: DogRecord,
    onTryAgain: () -> Unit,
) {
    FormProblem(stringResource(R.string.body_checks_unreadable))
    LogreButton(stringResource(R.string.try_again), onTryAgain)
    Growing(record)
    AboutTheScale(record)
}

/** Beside the score, because a puppy that is fed too much doesn't always score higher. */
@Composable
private fun Growing(record: DogRecord) {
    val review = record.review ?: return
    SectionHeading(stringResource(R.string.weight_and_growth))
    RowCard({ ListRow(weightNow(record, review.inUse), text = growthNow(record, review.inUse)) })
    if (record.lifeStage == LifeStage.Puppy) Small(stringResource(R.string.body_scale_puppy))
}

@Composable
private fun AllChecks(
    dogId: String,
    checks: BodyChecks,
    zone: ZoneId,
    actions: BodyActions,
) {
    var showsDeleted by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }

    fun rows(all: List<BodyCheck>) =
        all
            .map<_, @Composable () -> Unit> { check ->
                { key(check.id) { CheckRow(dogId, check, zone, actions) { openId = check.id } } }
            }.toTypedArray()

    SectionHeading(stringResource(R.string.body_checks))
    if (checks.listed.isNotEmpty()) RowCard(*rows(checks.listed))
    if (checks.deletedEarlier.isNotEmpty()) {
        LogreButton(
            stringResource(if (showsDeleted) R.string.hide_deleted_checks else R.string.show_deleted_checks),
            { showsDeleted = !showsDeleted },
            kind = ButtonKind.TEXT,
        )
        if (showsDeleted) RowCard(*rows(checks.deletedEarlier))
    }
    checks.listed.find { it.id == openId && !it.deleted }?.let { check ->
        CheckDialog(check, zone, { actions.setDeleted(dogId, check, deleted = true) }) { openId = null }
    }
}

private fun BodyCheck.day(zone: ZoneId) = checkedAt.atZone(zone).toLocalDate()

@Composable
private fun BodyCheck.title(zone: ZoneId) =
    stringResource(R.string.label_and_value, day(day(zone)), stringResource(R.string.body_score, score))

@Composable
private fun CheckRow(
    dogId: String,
    check: BodyCheck,
    zone: ZoneId,
    actions: BodyActions,
    onOpen: () -> Unit,
) = Column(Modifier.ignoresTapsForOthers(check.id to check.deleted)) {
    val what = check.title(zone)
    if (check.deleted) {
        ListRow(what, text = stringResource(R.string.body_check_is_deleted))
        Box(Modifier.padding(start = LogreTheme.spacing.l)) {
            UndoButton(what, isRestore = true, check.version) { actions.setDeleted(dogId, check, deleted = false) }
        }
    } else {
        ListRow(what, text = check.note, onClick = onOpen)
    }
}

@Composable
private fun CheckDialog(
    check: BodyCheck,
    zone: ZoneId,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) = LogreDialog(
    check.title(zone),
    onClose,
    confirm = { DialogButton(stringResource(R.string.close), onClose) },
) {
    Text(bodyScore(check.score))
    check.note?.let { Text(it) }
    RowCard({
        ListRow(stringResource(R.string.delete)) {
            onClose()
            onDelete()
        }
    })
}

@Composable
private fun AboutTheScale(record: DogRecord) {
    val links = LocalUriHandler.current
    val address = stringResource(R.string.fediaf_link)
    var cannotOpen by rememberSaveable { mutableStateOf(false) }
    SectionHeading(stringResource(R.string.body_scale))
    Text(stringResource(R.string.body_scale_help))
    Text(stringResource(R.string.body_changes_nothing, record.dog.name))
    LogreButton(
        stringResource(R.string.read_at_fediaf),
        { cannotOpen = runCatching { links.openUri(address) }.isFailure },
        kind = ButtonKind.TEXT,
    )
    if (cannotOpen) Small(stringResource(R.string.cannot_open_link, address))
}
