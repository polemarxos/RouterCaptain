package com.polemarxos.routercaptain.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.polemarxos.routercaptain.Captain
import com.polemarxos.routercaptain.MainActivity
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.data.Prefs
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.DateFormat
import java.util.Date

/** Home-screen widget: one tap wakes a device. Shows the first four devices of the Home screen. */
class WakeWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_WAKE) return
        val mac = intent.getStringExtra("mac") ?: return
        if (Prefs.favourites.value.none { it.mac == mac }) return refresh(context)
        val pending = goAsync()
        note = mac to context.getString(R.string.wake_sending)
        refresh(context)
        Captain.scope.launch {
            try {
                // Android gives a widget tap about ten seconds.
                val ok = withTimeoutOrNull(9_000) { Captain.sendWake(mac) } == true
                val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
                note = mac to if (ok) context.getString(R.string.widget_sent, time) else context.getString(R.string.widget_failed)
                refresh(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_WAKE = "com.polemarxos.routercaptain.WAKE"
        private var note: Pair<String, String>? = null

        private val rows = listOf(R.id.row1, R.id.row2, R.id.row3, R.id.row4)
        private val names = listOf(R.id.name1, R.id.name2, R.id.name3, R.id.name4)
        private val notes = listOf(R.id.note1, R.id.note2, R.id.note3, R.id.note4)

        fun views(context: Context): RemoteViews {
            val v = RemoteViews(context.packageName, R.layout.widget_wake)
            val favs = Prefs.favourites.value
            v.setViewVisibility(R.id.empty, if (favs.isEmpty()) View.VISIBLE else View.GONE)
            v.setOnClickPendingIntent(
                R.id.empty,
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
            rows.indices.forEach { i ->
                val f = favs.getOrNull(i)
                v.setViewVisibility(rows[i], if (f == null) View.GONE else View.VISIBLE)
                if (f == null) return@forEach
                val text = note?.takeIf { it.first == f.mac }?.second
                v.setTextViewText(names[i], f.name)
                v.setTextViewText(notes[i], text.orEmpty())
                v.setViewVisibility(notes[i], if (text == null) View.GONE else View.VISIBLE)
                v.setContentDescription(rows[i], context.getString(R.string.wake_name, f.name))
                val tap = Intent(context, WakeWidget::class.java).setAction(ACTION_WAKE).putExtra("mac", f.mac)
                v.setOnClickPendingIntent(
                    rows[i],
                    PendingIntent.getBroadcast(context, 10 + i, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
            }
            return v
        }

        fun refresh(context: Context) {
            val m = AppWidgetManager.getInstance(context) ?: return
            val ids = m.getAppWidgetIds(ComponentName(context, WakeWidget::class.java))
            if (ids.isNotEmpty()) m.updateAppWidget(ids, views(context))
        }
    }
}
