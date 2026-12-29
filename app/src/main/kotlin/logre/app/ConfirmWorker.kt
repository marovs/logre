package logre.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import kotlin.time.Duration.Companion.minutes

/** Sends and confirms logs after the app has been closed. It doesn't run while nothing is waiting. */
class ConfirmWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val writes = (applicationContext as LogreApplication).writes
        val isSettled = withTimeoutOrNull(LONGEST) { writes.confirm() } ?: false
        return if (isSettled) Result.success() else Result.retry()
    }

    companion object {
        private const val NAME = "confirm"
        private val LONGEST = 2.minutes

        /** An open app is usually done before this, and then the job finds nothing to do. */
        private val START_AFTER = Duration.ofSeconds(10)
        private val WAIT_BETWEEN = Duration.ofSeconds(30)

        fun schedule(context: Context) {
            val request =
                OneTimeWorkRequestBuilder<ConfirmWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setInitialDelay(START_AFTER)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, WAIT_BETWEEN)
                    .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
