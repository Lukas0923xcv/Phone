package io.github.lukas0923xcv.phonelauncher.safety

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import io.github.lukas0923xcv.phonelauncher.R

/**
 * The switch as a Quick Settings tile. It lives in the system's own pull-down
 * panel, so it stays reachable even if the launcher's screen does not work.
 */
class SwitchTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { toggle() }
        } else {
            toggle()
        }
    }

    private fun toggle() {
        if (HomeSwitch.isOn(this)) {
            if (HomeSwitch.turnOff(this)) {
                updateTile()
                launch(HomeSwitch.homeIntent())
            } else {
                Toast.makeText(this, R.string.switch_no_other_home, Toast.LENGTH_LONG).show()
            }
        } else {
            // Switching on needs Android's confirmation dialog, which only an activity can show.
            launch(
                Intent(this, SwitchActivity::class.java)
                    .putExtra(SwitchActivity.EXTRA_TURN_ON, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun launch(intent: Intent) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val pending = PendingIntent.getActivity(
                    this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                startActivityAndCollapse(pending)
            } else {
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            // The panel stays open. The switch itself has already been applied.
        }
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val on = HomeSwitch.isOn(this)
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = getString(if (on) R.string.tile_on else R.string.tile_off)
        }
        tile.updateTile()
    }
}
