package logre.app.start

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.R
import logre.app.data.SavedHousehold
import logre.app.ui.BarePage
import logre.app.ui.ButtonKind
import logre.app.ui.Failed
import logre.app.ui.Field
import logre.app.ui.FormPage
import logre.app.ui.FormProblem
import logre.app.ui.HiddenAmongRecentApps
import logre.app.ui.LogreButton
import logre.app.ui.StartLoading
import logre.app.ui.WholePage
import logre.domain.household.InviteCode
import logre.domain.household.personName

/** Shows [content] once the phone has a household, and until then its own pages, which are put in [around]. */
@Composable
fun StartScreen(
    viewModel: StartViewModel,
    around: @Composable (@Composable () -> Unit) -> Unit = { page -> page() },
    content: @Composable (SavedHousehold.Present) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val step by viewModel.step.collectAsStateWithLifecycle()
    val present = (state as? StartState.Read)?.household as? SavedHousehold.Present
    if (present == null || step == StartStep.JOIN || step == StartStep.JOINED) {
        around { StartPage(viewModel, state, step) }
    } else {
        key(present) { content(present) }
    }
}

@Composable
private fun StartPage(
    viewModel: StartViewModel,
    state: StartState,
    step: StartStep?,
) {
    val problem by viewModel.problem.collectAsStateWithLifecycle()
    val isWorking by viewModel.isWorking.collectAsStateWithLifecycle()
    val household = (state as? StartState.Read)?.household
    val name = (household as? SavedHousehold.Unfinished)?.name.orEmpty()
    when {
        state == StartState.NoStorage ->
            BarePage {
                Failed(
                    stringResource(R.string.no_storage),
                    stringResource(R.string.no_storage_help),
                    viewModel::readAgain,
                )
            }
        state is StartState.Damaged -> DamagedScreen(state.hasCopy, problem, isWorking, viewModel::repair)
        household == null -> StartLoading()
        step == StartStep.JOIN -> JoinScreen(name, problem, isWorking, viewModel::join, viewModel::close)
        step == StartStep.JOINED && household is SavedHousehold.Present -> JoinedScreen(viewModel::close)
        step == StartStep.FOUND -> FoundScreen(name, problem, isWorking, viewModel::found, viewModel::close)
        else -> ChooseScreen(viewModel::open)
    }
}

@Composable
fun ChooseScreen(onChoose: (StartStep) -> Unit) =
    BarePage {
        WholePage(stringResource(R.string.welcome), stringResource(R.string.welcome_help), hasLogresDog = true) {
            Text(stringResource(R.string.join_first_help), textAlign = TextAlign.Center)
            LogreButton(
                stringResource(R.string.join_household),
                { onChoose(StartStep.JOIN) },
                Modifier.fillMaxWidth(),
                ButtonKind.FILLED,
                isLarge = true,
            )
            LogreButton(
                stringResource(R.string.found_household),
                { onChoose(StartStep.FOUND) },
                Modifier.fillMaxWidth(),
                isLarge = true,
            )
        }
    }

/** What was logged is in other files, which nothing here touches. */
@Composable
internal fun DamagedScreen(
    hasCopy: Boolean,
    problem: Int?,
    isWorking: Boolean,
    onRepair: () -> Unit,
) = BarePage {
    val help = if (hasCopy) R.string.settings_damaged_copy else R.string.settings_damaged_no_copy
    WholePage(stringResource(R.string.settings_damaged), stringResource(help)) {
        if (!hasCopy) Text(stringResource(R.string.settings_damaged_alone), textAlign = TextAlign.Center)
        Text(stringResource(R.string.settings_damaged_logs), textAlign = TextAlign.Center)
        FormProblem(problem?.let { stringResource(it) })
        LogreButton(
            stringResource(if (hasCopy) R.string.use_copy else R.string.set_up_again),
            onRepair,
            kind = ButtonKind.FILLED,
            isLarge = true,
            isSaving = isWorking,
        )
    }
}

/** Shown once, so that the person sees that it worked. */
@Composable
internal fun JoinedScreen(onGoOn: () -> Unit) {
    BackHandler(onBack = onGoOn)
    BarePage {
        WholePage(stringResource(R.string.joined), stringResource(R.string.joined_help), hasLogresDog = true) {
            LogreButton(stringResource(R.string.go_to_today), onGoOn, kind = ButtonKind.FILLED, isLarge = true)
        }
    }
}

@Composable
fun FoundScreen(
    savedName: String,
    problem: Int?,
    isWorking: Boolean,
    onFound: (String) -> Unit,
    onClose: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(savedName) }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    FormPage(
        stringResource(R.string.found_household),
        save = stringResource(R.string.found_now),
        onSave = {
            isChecked = true
            personName(name)?.let(onFound)
        },
        onBack = onClose,
        isSaving = isWorking,
        problem = problem?.let { stringResource(it) },
    ) {
        Text(stringResource(R.string.found_help))
        PersonField(name, isChecked) { name = it }
    }
}

@Composable
fun JoinScreen(
    savedName: String,
    problem: Int?,
    isWorking: Boolean,
    onJoin: (InviteCode, String) -> Unit,
    onClose: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(savedName) }
    var code by rememberSaveable { mutableStateOf("") }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    HiddenAmongRecentApps()
    BackHandler(onBack = onClose)
    FormPage(
        stringResource(R.string.join_household),
        save = stringResource(R.string.join_now),
        onSave = {
            isChecked = true
            val typed = InviteCode.from(code)
            val person = personName(name)
            if (typed != null && person != null) onJoin(typed, person)
        },
        onBack = onClose,
        isSaving = isWorking,
        problem = problem?.let { stringResource(it) },
    ) {
        Text(stringResource(R.string.join_help))
        val isWrong = isChecked && InviteCode.from(code) == null
        Field(
            label = stringResource(R.string.invite_code),
            value = code,
            onChange = { code = it },
            problem = if (isWrong) stringResource(R.string.invite_code_problem) else null,
            help = stringResource(R.string.invite_code_help),
            options =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                ),
        )
        PersonField(name, isChecked) { name = it }
    }
}

@Composable
private fun PersonField(
    name: String,
    isChecked: Boolean,
    onChange: (String) -> Unit,
) = Field(
    label = stringResource(R.string.your_name),
    value = name,
    onChange = onChange,
    problem = if (isChecked && personName(name) == null) stringResource(R.string.name_problem) else null,
)
