package com.polemarxos.routercaptain.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.polemarxos.routercaptain.Captain
import com.polemarxos.routercaptain.core.BoxError
import com.polemarxos.routercaptain.data.DebugLog
import com.polemarxos.routercaptain.data.Prefs
import java.util.concurrent.TimeUnit

/**
 * "Bring the internet back at…" and "switch the guest Wi-Fi off at…". Work exists only while a timer is set.
 * If the box cannot be reached then (phone away), it tries again until it can.
 */
object Timers {
    private const val TAG = "timer"

    private fun set(context: Context, name: String, mac: String, at: Long) {
        val wm = WorkManager.getInstance(context)
        if (at <= 0) { wm.cancelUniqueWork(name); return }
        val req = OneTimeWorkRequestBuilder<TimerWorker>()
            .setInputData(workDataOf("mac" to mac, "at" to at))
            .setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES)
            .addTag(TAG).build()
        wm.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, req)
    }

    fun resumeAt(context: Context, mac: String, at: Long) = set(context, "resume-$mac", mac, at)
    fun guestOffAt(context: Context, at: Long) = set(context, "guest-off", "", at)

    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG)
        Prefs.pauses.value.keys.forEach { Prefs.setPause(it, null) }
        Prefs.setGuestOff(0)
    }

    /** Phones that hold back background work: opening the app catches up. */
    suspend fun runOverdue(context: Context) {
        val now = System.currentTimeMillis()
        Prefs.pauses.value.filterValues { it <= now }.keys.forEach { run(it, now) }
        if (Prefs.guestOff.value in 1..now) run("", now)
    }

    /** True = done or no longer wanted. */
    suspend fun run(mac: String, now: Long): Boolean = try {
        if (mac.isEmpty()) {
            if (Prefs.guestOff.value in 1..now) Captain.setGuest(false, 0)
        } else if ((Prefs.pauses.value[mac] ?: Long.MAX_VALUE) <= now) {
            Captain.resume(mac)
        }
        true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        DebugLog.log("timer: ${e.javaClass.simpleName} ${e.message}")
        e is BoxError && e.code == 714
    }
}

class TimerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (Timers.run(inputData.getString("mac").orEmpty(), System.currentTimeMillis())) Result.success() else Result.retry()
}
