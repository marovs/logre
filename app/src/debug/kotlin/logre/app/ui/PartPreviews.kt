package logre.app.ui

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider

@Preview(name = "Light, Norwegian", locale = "nb")
@Preview(name = "Dark, English", uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "Large text, Norwegian", locale = "nb", fontScale = 2f)
@Preview(name = "Large text, dark, English", uiMode = UI_MODE_NIGHT_YES, fontScale = 2f)
private annotation class EveryLook

private class Sheets(
    override val values: Sequence<PartSheet> = partSheets.asSequence(),
) : PreviewParameterProvider<PartSheet>

@EveryLook
@Composable
private fun Parts(
    @PreviewParameter(Sheets::class) sheet: PartSheet,
) = LogreTheme { sheet.content() }
