package logre.app.ui

import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import logre.app.R
import logre.domain.contact.PageState
import kotlin.time.Duration.Companion.seconds

private const val LARGEST_IN_BAR = 1.3f
private const val LARGEST_WITH_SUBTITLE = 1.25f
private val heightWithSubtitle = 56.dp

/** Without [onBack], it is one of the parts in the [BottomBar]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TitleBar(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String? = null,
) = TopAppBar(
    title = {
        if (subtitle == null) OnlyTitle(title) else TitleAndSubtitle(title, subtitle)
    },
    navigationIcon = {
        if (onBack != null) LogreIconButton(R.drawable.ic_arrow_back, stringResource(R.string.back), onBack)
    },
    expandedHeight = if (subtitle == null) TopAppBarDefaults.TopAppBarExpandedHeight else heightWithSubtitle,
)

/** A long one gets smaller letters, because a second line would run into Android's own bar. */
@Composable
private fun OnlyTitle(title: String) =
    WordsInBar {
        val style = LocalTextStyle.current
        Text(
            title,
            Modifier.semantics { heading() },
            autoSize = TextAutoSize.StepBased(MaterialTheme.typography.titleSmall.fontSize, style.fontSize),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

/** Lower than the others, because Today needs the room for the meals. */
@Composable
private fun TitleAndSubtitle(
    title: String,
    subtitle: String,
) = WordsInBar(LARGEST_WITH_SUBTITLE) {
    Column {
        Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            subtitle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
internal fun Page(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    scroll: PageScroll = rememberPageScroll(),
    line: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = PageFrame(title, onBack, subtitle, modifier) { padding ->
    PageContent(Modifier.padding(padding), scroll, line, content)
}

/** Only the title, for a page that scrolls in its own way, as Today does. */
@Composable
internal fun PageFrame(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String?,
    modifier: Modifier = Modifier,
    content: @Composable (PaddingValues) -> Unit,
) = Scaffold(modifier, topBar = { TitleBar(title, onBack, subtitle) }, content = content)

/** How far a page has been scrolled, and when it last moved by itself, which the tap guard must know. */
internal class PageScroll(
    val state: ScrollState,
) {
    var movedAt = 0L
        private set

    suspend fun toTop() {
        if (state.value == 0 || state.isScrollInProgress) return
        movedAt = SystemClock.uptimeMillis()
        state.scrollTo(0)
    }

    /** When the page gets shorter than where it stands, it moves up under the finger. */
    suspend fun noticesWhenCutShort() {
        var before = state.value
        snapshotFlow { state.value to state.maxValue }.collect { (now, end) ->
            if (before > end) movedAt = SystemClock.uptimeMillis()
            before = now
        }
    }
}

/**
 * Where the page was left, but at the top when something there must be seen. [warnsAtOnce] counts only when the page
 * opens. [warns] may also come a moment later, if the page hasn't been read for a while. Never use it where a meal is
 * logged, because the page then moves under the finger.
 */
@Composable
internal fun rememberPageScroll(
    warns: Boolean = false,
    warnsAtOnce: Boolean = false,
): PageScroll {
    val state = rememberScrollState()
    val scroll = remember(state) { PageScroll(state) }
    val warnsNow by rememberUpdatedState(warns)
    LaunchedEffect(scroll) { scroll.noticesWhenCutShort() }
    LaunchedEffect(scroll) {
        val warned = warnsAtOnce || withTimeoutOrNull(1.seconds) { snapshotFlow { warnsNow }.first { it } } == true
        if (warned) scroll.toTop()
    }
    return scroll
}

/** Without a title, for the first pages. */
@Composable
internal fun BarePage(content: @Composable ColumnScope.() -> Unit) =
    Scaffold { padding -> PageContent(Modifier.padding(padding), content = content) }

@Composable
private fun PageContent(
    modifier: Modifier,
    scroll: PageScroll = rememberPageScroll(),
    line: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = Column(modifier.fillMaxSize().verticalScroll(scroll.state)) {
    line()
    GuardedColumn(
        Modifier.fillMaxWidth().padding(horizontal = LogreTheme.spacing.l, vertical = LogreTheme.spacing.s),
        Arrangement.spacedBy(LogreTheme.spacing.m),
        scroll,
        content,
    )
}

/**
 * [save] is always in sight, above the keyboard. [problem] is why saving failed, [mistake] that something typed is wrong,
 * and [obstacle] why [save] can't be tapped. They stand at the top, because beside [save] they take the room from the
 * field that must be corrected. The page moves to [problem] and [obstacle] when they come, but to [mistake] and the first
 * field that is wrong only after a tap on [save]. A number can be wrong for a moment while somebody types it.
 */
@Composable
internal fun FormPage(
    title: String,
    save: String,
    onSave: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    isSaveEnabled: Boolean = true,
    isSaving: Boolean = false,
    problem: String? = null,
    mistake: String? = null,
    obstacle: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val mistakes = remember { Mistakes() }
    val scope = rememberCoroutineScope()
    val scroll = rememberPageScroll()
    val isWrong by rememberUpdatedState(problem != null || mistake != null)
    val moves = remember { KeyboardMoves() }
    LaunchedEffect(problem, obstacle != null) {
        if (problem != null || obstacle != null) scroll.state.scrollTo(0)
    }
    val onTap: () -> Unit = {
        onSave()
        scope.launch {
            // Until the fields have been drawn with what is wrong in them.
            repeat(2) { withFrameNanos {} }
            if (isWrong) scroll.state.scrollTo(0)
            mistakes.showFirst()
        }
    }
    Scaffold(
        modifier,
        topBar = { TitleBar(title, onBack) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                LogreButton(
                    save,
                    onTap,
                    Modifier
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = LogreTheme.spacing.l, vertical = LogreTheme.spacing.m)
                        .fillMaxWidth()
                        .movesWithKeyboard(moves),
                    ButtonKind.FILLED,
                    isLarge = true,
                    isEnabled = isSaveEnabled,
                    isSaving = isSaving,
                )
            }
        },
    ) { padding ->
        CompositionLocalProvider(LocalMistakes provides mistakes, LocalKeyboardMoves provides moves) {
            PageContent(Modifier.padding(padding), scroll) {
                for (said in listOfNotNull(problem, mistake)) {
                    Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { FormProblem(said) }
                }
                obstacle?.invoke(this)
                content()
            }
        }
    }
}

/** Such as *Today*. Two icons, because the chosen one is filled. */
internal class BarPart(
    val name: String,
    @DrawableRes val icon: Int,
    @DrawableRes val chosenIcon: Int,
)

/** A second tap on the part that was just chosen does nothing. A later one may lead to its first page. */
@Composable
internal fun BottomBar(
    parts: List<BarPart>,
    chosen: Int,
    onChoose: (Int) -> Unit,
    modifier: Modifier = Modifier,
) = NavigationBar(modifier) {
    parts.forEachIndexed { index, part ->
        val isChosen = index == chosen
        NavigationBarItem(
            selected = isChosen,
            onClick = { onChoose(index) },
            modifier = Modifier.ignoresTapsForOthers(isChosen),
            icon = { Icon(painterResource(if (isChosen) part.chosenIcon else part.icon), contentDescription = null) },
            label = {
                WordsInBar {
                    Text(
                        part.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            },
        )
    }
}

/** Words in a bar can't wrap, so they only grow until there is no more room. */
@Composable
internal fun WordsInBar(
    largest: Float = LARGEST_IN_BAR,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val scale = minOf(density.fontScale, largest)
    CompositionLocalProvider(LocalDensity provides Density(density.density, scale), content = content)
}

/** A page that has nothing else to show: empty, failed or lost. [text] says what it means for the dog. */
@Composable
internal fun WholePage(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    hasLogresDog: Boolean = false,
    buttons: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier.fillMaxWidth().padding(LogreTheme.spacing.xl),
    verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.m),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    if (hasLogresDog) DogOnPage()
    Text(
        title,
        Modifier.semantics { heading() },
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(text, textAlign = TextAlign.Center)
    buttons()
}

/** [hasLogresDog] only when nothing on the page is a warning. */
@Composable
internal fun NoDogYet(
    hasLogresDog: Boolean,
    onAdd: () -> Unit,
) = WholePage(
    stringResource(R.string.no_dog_yet),
    stringResource(R.string.no_dog_yet_help),
    hasLogresDog = hasLogresDog,
) {
    LogreButton(stringResource(R.string.add_dog), onAdd, kind = ButtonKind.FILLED, isLarge = true)
}

@Composable
internal fun Small(
    text: String,
    modifier: Modifier = Modifier,
) = Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun Failed(
    title: String,
    text: String,
    onTryAgain: () -> Unit,
) = WholePage(title, text) {
    LogreButton(stringResource(R.string.try_again), onTryAgain, kind = ButtonKind.FILLED, isLarge = true)
}

/** The only thing a phone shows when it has been removed, or has lost who it is. */
@Composable
internal fun LostAccess(
    onTryAgain: () -> Unit,
    onJoin: () -> Unit,
) = WholePage(stringResource(R.string.access_lost), stringResource(R.string.access_lost_help)) {
    Text(stringResource(R.string.access_lost_alone), textAlign = TextAlign.Center)
    LogreButton(stringResource(R.string.have_invite), onJoin, kind = ButtonKind.FILLED, isLarge = true)
    LogreButton(stringResource(R.string.try_again), onTryAgain)
}

/** What every page shows until it is [ready]. */
@Composable
internal fun <T : Any> WhenReady(
    state: PageState<T>,
    onTryAgain: () -> Unit,
    onJoin: () -> Unit,
    ready: @Composable (T) -> Unit,
) = when (state) {
    PageState.Loading -> LoadingPage()
    PageState.CannotStart ->
        Failed(stringResource(R.string.cannot_start), stringResource(R.string.cannot_start_help), onTryAgain)
    PageState.AccessLost -> LostAccess(onTryAgain, onJoin)
    PageState.NoStorage ->
        Failed(stringResource(R.string.no_storage), stringResource(R.string.no_storage_help), onTryAgain)
    is PageState.Ready -> ready(state.page)
}

/** The only thing a phone shows when another one works out the food in a newer way. */
@Composable
internal fun UpdateNeeded() =
    WholePage(stringResource(R.string.update_needed), stringResource(R.string.update_needed_help)) {
        Text(stringResource(R.string.update_needed_before_feeding), textAlign = TextAlign.Center)
        Text(stringResource(R.string.update_needed_saved), textAlign = TextAlign.Center)
    }
