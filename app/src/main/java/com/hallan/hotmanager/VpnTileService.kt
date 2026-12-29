package com.hallan.hotmanager

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi

/**
 * Android Quick Settings Tile for one-tap MWCvpn connect/disconnect.
 */
@RequiresApi(Build.VERSION_CODES.N)
class VpnTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        if (MwcVpnEngine.connected || MwcVpnEngine.connecting) {
            MwcVpnService.stop(this)
            syncTile(forceState = Tile.STATE_INACTIVE, forceLabel = "MWCvpn Off")
            return
        }
        val prep = runCatching { VpnService.prepare(this) }.getOrNull()
        if (prep != null) {
            val open = Intent(this, MwcVpnActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching {
                if (Build.VERSION.SDK_INT >= 34) {
                    val pi = PendingIntent.getActivity(this, 730, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    startActivityAndCollapse(pi)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(open)
                }
            }
            return
        }
        MwcVpnService.start(this, MwcVpnEngine.getMode(this))
        syncTile(forceState = Tile.STATE_ACTIVE, forceLabel = "MWCvpn On")
    }

    private fun syncTile(forceState: Int? = null, forceLabel: String? = null) {
        val t = qsTile ?: return
        val on = MwcVpnEngine.connected || MwcVpnEngine.connecting
        t.state = forceState ?: if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = forceLabel ?: if (MwcVpnEngine.connected) "MWCvpn On" else if (MwcVpnEngine.connecting) "Connecting…" else "MWCvpn"
        t.updateTile()
    }
}
