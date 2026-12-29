package logre.app.start

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.R
import logre.app.data.SavedHousehold
import logre.app.ui.ButtonKind
import logre.app.ui.DogOnPage
import logre.app.ui.Failed
import logre.app.ui.Field
import logre.app.ui.Form
import logre.app.ui.HiddenAmongRecentApps
import logre.app.ui.LoadingWord
import logre.app.ui.LogreButton
import logre.app.ui.LogresDog
import logre.app.ui.Wag
import logre.app.ui.WholePage
import logre.app.ui.lastsAWhile
import logre.domain.household.InviteCode
import logre.domain.household.personName

/** Shows [content] once the phone has a household. */
@Composable
fun StartScreen(
    viewModel: StartViewModel,
    content: @Composable (SavedHousehold.Present) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val step by viewModel.step.collectAsStateWithLifecycle()
    val problem by viewModel.problem.collectAsStateWithLifecycle()
    val isWorking by viewModel.isWorking.collectAsStateWithLifecycle()
    val household = (state as? StartState.Read)?.household
    val present = household as? SavedHousehold.Present
    val name = (household as? SavedHousehold.Unfinished)?.name.orEmpty()
    when {
        state == StartState.NoStorage ->
            Plain {
                Failed(
                    stringResource(R.string.no_storage),
                    stringResource(R.string.no_storage_help),
                    viewModel::readAgain,
                )
            }
        household == null -> StartLoading()
        step == StartStep.JOIN -> JoinScreen(name, problem, isWorking, viewModel::join, viewModel::close)
        step == StartStep.JOINED && present != null -> JoinedScreen(viewModel::close)
        present != null -> key(present) { content(present) }
        step == StartStep.FOUND -> FoundScreen(name, problem, isWorking, viewModel::found, viewModel::close)
        else -> ChooseScreen(viewModel::open)
    }
}

@Composable
private fun Plain(content: @Composable ColumnScope.() -> Unit) =
    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) { content() }
    }

@Composable
fun ChooseScreen(onChoose: (StartStep) -> Unit) =
    Plain {
        Box(Modifier.align(Alignment.CenterHorizontally)) { DogOnPage() }
        Text(stringResource(R.string.welcome), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.welcome_help))
        Text(stringResource(R.string.join_first_help))
        Button(onClick = { onChoose(StartStep.JOIN) }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.join_household))
        }
        OutlinedButton(onClick = { onChoose(StartStep.FOUND) }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.found_household))
        }
    }

/** Shown once, so that the person sees that it worked. */
@Composable
internal fun JoinedScreen(onGoOn: () -> Unit) {
    BackHandler(onBack = onGoOn)
    Plain {
        WholePage(stringResource(R.string.joined), stringResource(R.string.joined_help), hasLogresDog = true) {
            LogreButton(stringResource(R.string.go_to_today), onGoOn, kind = ButtonKind.FILLED, isLarge = true)
        }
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
fun FoundScreen(
    savedName: String,
    problem: Int?,
    isWorking: Boolean,
    onFound: (String) -> Unit,
    onClose: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(savedName) }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    Form(stringResource(R.string.found_household), onClose) {
        Text(stringResource(R.string.found_help))
        PersonField(name, isChecked) { name = it }
        Attempt(stringResource(R.string.found_now), problem, isWorking) {
            isChecked = true
            personName(name)?.let(onFound)
        }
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
    Form(stringResource(R.string.join_household), onClose) {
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
        Attempt(stringResource(R.string.join_now), problem, isWorking) {
            isChecked = true
            val typed = InviteCode.from(code)
            val person = personName(name)
            if (typed != null && person != null) onJoin(typed, person)
        }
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

@Composable
private fun Attempt(
    label: String,
    problem: Int?,
    isWorking: Boolean,
    onStart: () -> Unit,
) {
    if (problem != null) Text(stringResource(problem), color = MaterialTheme.colorScheme.error)
    LogreButton(label, onStart, kind = ButtonKind.FILLED, isSaving = isWorking)
}
