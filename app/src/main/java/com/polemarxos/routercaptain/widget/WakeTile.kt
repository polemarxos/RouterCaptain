package com.polemarxos.routercaptain.widget

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.polemarxos.routercaptain.Captain
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.data.Prefs
import kotlinx.coroutines.launch

/** Quick Settings tile: wakes the first device of the Home screen. */
class WakeTile : TileService() {
    override fun onStartListening() = show(null)

    override fun onClick() {
        val f = Prefs.favourites.value.firstOrNull() ?: return show(null)
        if (isLocked) unlockAndRun { wake(f.mac) } else wake(f.mac)
    }

    private fun wake(mac: String) {
        show(getString(R.string.wake_sending))
        Captain.scope.launch {
            val ok = Captain.sendWake(mac)
            show(getString(if (ok) R.string.wake_sent_short else R.string.widget_failed))
        }
    }

    private fun show(note: String?) {
        val t = qsTile ?: return
        val f = Prefs.favourites.value.firstOrNull()
        t.label = f?.let { getString(R.string.wake_name, it.name) } ?: getString(R.string.tile_label)
        t.subtitle = note ?: if (f == null) getString(R.string.tile_empty) else null
        t.state = if (f == null) Tile.STATE_UNAVAILABLE else Tile.STATE_INACTIVE
        t.updateTile()
    }
}
