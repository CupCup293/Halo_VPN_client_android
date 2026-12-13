package app.halo.vpn

import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.halo.vpn.core.Engine
import app.halo.vpn.core.VpnState

/** Плитка «Halo VPN» в шторке быстрых настроек. */
class HaloTile : TileService() {
    override fun onTileAdded() {
        TileService.requestListeningState(this, android.content.ComponentName(this, HaloTile::class.java))
    }

    override fun onStartListening() {
        val tile = qsTile ?: return
        val s = Engine.state.value
        tile.state = if (s.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = when (s) {
            is VpnState.On -> Engine.currentServer?.let { app.halo.vpn.core.Countries.clean(it) } ?: "Подключено"
            else -> s.statusText
        }
        tile.updateTile()
    }

    override fun onClick() {
        toggleVpn(this) { i ->
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 2, i, PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(i)
            }
        }
    }
}
