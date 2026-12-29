package logre.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.launch
import logre.app.R

private const val LARGEST_IN_BAR = 1.3f

/** Without [onBack], it is one of the parts in the [BottomBar]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TitleBar(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) = TopAppBar(
    title = {
        if (subtitle == null) Text(title, Modifier.semantics { heading() }) else TitleAndSubtitle(title, subtitle)
    },
    navigationIcon = {
        if (onBack != null) LogreIconButton(R.drawable.ic_arrow_back, stringResource(R.string.back), onBack)
    },
    actions = actions,
)

/** The bar has a fixed height, so the letters only grow until there is no more room. */
@Composable
private fun TitleAndSubtitle(
    title: String,
    subtitle: String,
) = WordsInBar {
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

/** In a [TitleBar]. */
@Composable
internal fun BarButton(
    text: String,
    onClick: () -> Unit,
) = WordsInBar { LogreButton(text, onClick, kind = ButtonKind.TEXT) }

/** [bottom] is for the [BottomBar]. */
@Composable
internal fun Page(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    bottom: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = Scaffold(modifier, topBar = { TitleBar(title, onBack) }, bottomBar = bottom) { padding ->
    PageContent(Modifier.padding(padding), content)
}

@Composable
private fun PageContent(
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = LogreTheme.spacing.l, vertical = LogreTheme.spacing.s),
    verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.m),
    content = content,
)

/** [save] is always in sight, above the keyboard. When something is wrong, the page moves to the first mistake. */
@Composable
internal fun FormPage(
    title: String,
    save: String,
    onSave: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    isSaveEnabled: Boolean = true,
    isSaving: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val mistakes = remember { Mistakes() }
    val scope = rememberCoroutineScope()
    val onTap: () -> Unit = {
        onSave()
        scope.launch { mistakes.showFirst() }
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
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = LogreTheme.spacing.l, vertical = LogreTheme.spacing.m),
                    ButtonKind.FILLED,
                    isLarge = true,
                    isEnabled = isSaveEnabled,
                    isSaving = isSaving,
                )
            }
        },
    ) { padding ->
        CompositionLocalProvider(LocalMistakes provides mistakes) { PageContent(Modifier.padding(padding), content) }
    }
}

/** Such as *Today*. Two icons, because the chosen one is filled. */
internal class BarPart(
    val name: String,
    @DrawableRes val icon: Int,
    @DrawableRes val chosenIcon: Int,
)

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
internal fun WordsInBar(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val scale = minOf(density.fontScale, LARGEST_IN_BAR)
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
internal fun Section(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) = LogreCard {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    content()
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
