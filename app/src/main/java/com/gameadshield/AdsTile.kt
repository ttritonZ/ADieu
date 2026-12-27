package com.gameadshield

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: tap to allow or block ads for the chosen apps, without any overlay permission. */
class AdsTile : TileService() {

    override fun onStartListening() = render()

    override fun onClick() {
        if (!ShieldService.running) {
            // Not running: open the app so the person can switch ADieu on.
            val intent = android.content.Intent(this, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 0, intent, android.app.PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
            return
        }
        ShieldService.setBlocking(!ShieldService.blocking)
        // The service posts the change; show it straight away too.
        qsTile?.let {
            val block = !ShieldService.blocking
            apply(it, true, block)
        }
    }

    private fun render() {
        val t = qsTile ?: return
        apply(t, ShieldService.running, ShieldService.blocking)
    }

    private fun apply(t: Tile, running: Boolean, blocking: Boolean) {
        t.label = "ADieu"
        t.icon = android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_tile)
        t.state = if (running && blocking) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            t.subtitle = when {
                !running -> "Off"
                blocking -> "Ads blocked"
                else -> "Ads allowed"
            }
        }
        t.updateTile()
    }
}
