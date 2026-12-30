package com.polemarxos.routercaptain.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.polemarxos.routercaptain.MainActivity
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.core.FirebaseConfig
import com.polemarxos.routercaptain.data.DebugLog
import com.polemarxos.routercaptain.data.Prefs
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Alerts from the user's own server through the user's own Firebase project. Without one, Firebase never starts. */
object Push {
    const val CHANNEL = "outage"

    /** Private key for the server, only in memory and only until the app is closed. */
    var serverKey: String? = null

    /** Runs whenever the process starts, also when Google wakes it for a message. */
    fun init(context: Context) {
        val c = Prefs.firebase.value ?: return
        runCatching { start(context, c) }.onFailure { DebugLog.error("firebase start", it) }
    }

    private fun start(context: Context, c: FirebaseConfig) {
        channel(context)
        FirebaseApp.getApps(context).forEach { it.delete() }
        FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder().setProjectId(c.project).setApplicationId(c.appId).setApiKey(c.apiKey).setGcmSenderId(c.sender).build(),
        )
    }

    fun channel(context: Context) {
        val ch = NotificationChannel(CHANNEL, context.getString(R.string.watch_channel), NotificationManager.IMPORTANCE_HIGH)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    /** Starts Firebase with this project and listens to the server's channel. Kept only when Google accepted it. */
    suspend fun connect(context: Context, c: FirebaseConfig) {
        val old = Prefs.firebase.value
        try {
            start(context, c)
            withTimeout(30_000) {
                val m = FirebaseMessaging.getInstance()
                m.token.await()
                m.subscribeToTopic(Prefs.watchTopic()).await()
            }
            Prefs.setFirebase(c)
            DebugLog.log("firebase: connected")
        } catch (e: Exception) {
            FirebaseApp.getApps(context).forEach { it.delete() }
            if (old != null) runCatching { start(context, old) }
            throw e
        }
    }

    suspend fun disconnect(context: Context) {
        runCatching {
            withTimeout(10_000) {
                val m = FirebaseMessaging.getInstance()
                m.unsubscribeFromTopic(Prefs.watchTopic()).await()
                m.deleteToken().await()
            }
        }.onFailure { DebugLog.log("firebase: sign-off ${it.javaClass.simpleName}") }
        FirebaseApp.getApps(context).forEach { it.delete() }
        Prefs.setFirebase(null)
        serverKey = null
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { k ->
        addOnCompleteListener { t ->
            val e = t.exception
            if (e != null) k.resumeWithException(e) else if (t.isCanceled) k.cancel() else k.resume(t.result)
        }
    }
}

/** Android shows the message by itself while the app is closed; this does it while the app is open. */
class AlertService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val n = message.notification ?: return
        Push.channel(this)
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(this, Push.CHANNEL).setSmallIcon(R.drawable.ic_tile).setContentTitle(n.title).setContentText(n.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(n.body)).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).setContentIntent(open)
        runCatching { getSystemService(NotificationManager::class.java).notify(n.tag ?: "home", 0, b.build()) }
    }
}
