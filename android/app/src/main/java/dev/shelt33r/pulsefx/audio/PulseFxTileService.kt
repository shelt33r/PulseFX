package dev.shelt33r.pulsefx.audio

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.shelt33r.pulsefx.PulseFXApplication

/**
 * Android Quick Settings tile for one-tap PulseFX A/B bypass.
 * Zero background polling — updates only when opened or clicked.
 */
class PulseFxTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val app = application as PulseFXApplication
        PulseFxService.start(this)
        app.fxController.ensureStarted()
        app.fxController.toggleGlobalBypass()
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val app = application as PulseFXApplication
        val dsp = app.fxController.dspSettings.value
        val mode = app.fxController.processingMode.value
        val modeLabel = if (mode == ProcessingMode.FULL_COREDSP) "CoreDSP" else "Standard"

        val bypassed = dsp.globalBypass
        tile.label = "PulseFX"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                bypassed -> "BYPASS · $modeLabel"
                dsp.isZeroCpuBypass -> "Zero-CPU · $modeLabel"
                else -> "ON · $modeLabel"
            }
        }
        tile.state = if (bypassed) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        tile.updateTile()
    }
}
