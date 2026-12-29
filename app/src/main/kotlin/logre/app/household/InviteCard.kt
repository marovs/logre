package logre.app.household

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.app.data.NewInvite
import logre.app.ui.ButtonKind
import logre.app.ui.ButtonRow
import logre.app.ui.HiddenAmongRecentApps
import logre.app.ui.LogreButton
import logre.app.ui.Small
import logre.app.ui.day
import logre.app.ui.time
import logre.domain.household.InviteCode
import logre.domain.household.qrCode
import java.time.ZoneId
import kotlin.math.floor

@Composable
internal fun InviteCard(
    invite: NewInvite,
    zone: ZoneId,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val until = invite.expiresAt.atZone(zone)
    HiddenAmongRecentApps()
    Text(stringResource(R.string.invite_warning))
    Text(
        invite.code.grouped,
        autoSize = TextAutoSize.StepBased(maxFontSize = MaterialTheme.typography.headlineMedium.fontSize),
        maxLines = 1,
        style = MaterialTheme.typography.headlineMedium,
    )
    QrCode(invite.code)
    Text(stringResource(R.string.invite_how))
    Text(stringResource(R.string.invite_has_household))
    Small(stringResource(R.string.invite_until, day(until.toLocalDate()), time(until.toLocalTime())))
    ButtonRow {
        LogreButton(stringResource(R.string.copy_code), { context.copy(invite.code) }, kind = ButtonKind.FILLED)
        LogreButton(stringResource(R.string.hide_code), onClose, kind = ButtonKind.TEXT)
    }
}

/** Dark on white also when the app is dark, with the empty edge that readers need. */
@Composable
private fun QrCode(code: InviteCode) {
    val modules = remember(code) { qrCode(code.grouped) }
    val description = stringResource(R.string.qr_code)
    Canvas(
        Modifier
            .size(200.dp)
            .background(Color.White)
            .padding(28.dp)
            .semantics { contentDescription = description },
    ) {
        val side = floor(size.width / modules.size)
        val edge = floor((size.width - side * modules.size) / 2)
        modules.forEachIndexed { row, columns ->
            columns.forEachIndexed { column, isDark ->
                if (isDark) drawRect(Color.Black, Offset(edge + column * side, edge + row * side), Size(side, side))
            }
        }
    }
}

/** Only when asked to, and marked as secret so that Android doesn't show it. */
private fun Context.copy(code: InviteCode) {
    val clip = ClipData.newPlainText(getString(R.string.invite_code), code.grouped)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}
