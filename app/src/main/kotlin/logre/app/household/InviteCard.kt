package logre.app.household

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.data.NewInvite
import logre.app.ui.ButtonKind
import logre.app.ui.ButtonRow
import logre.app.ui.HiddenAmongRecentApps
import logre.app.ui.LogreButton
import logre.app.ui.QrCode
import logre.app.ui.Small
import logre.app.ui.day
import logre.app.ui.time
import logre.domain.household.InviteCode
import java.time.ZoneId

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

/** Only when asked to, and marked as secret so that Android doesn't show it. */
private fun Context.copy(code: InviteCode) {
    val clip = ClipData.newPlainText(getString(R.string.invite_code), code.grouped)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}
