package com.example.night

import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class TorchTile : TileService() {
    private val main = Handler(Looper.getMainLooper())
    private val icon by lazy { Icon.createWithResource(this, R.drawable.ic_tile_torch) }

    override fun onStartListening() {
        instance = this
        update(Prefs.torchOn(this))
    }

    override fun onStopListening() {
        if (instance === this) instance = null
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onClick() {
        val on = !Prefs.torchOn(this)
        Prefs.setTorchOn(this, on)
        update(on)
        main.post {
            Torch.apply(this)
            TileWarmup.pokeAll(this)
        }
    }

    fun update(on: Boolean = Prefs.torchOn(this)) {
        val t = qsTile ?: return
        t.state = when {
            !available -> Tile.STATE_UNAVAILABLE
            on -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        t.label = "Night torch"
        t.icon = icon
        t.updateTile()
    }

    companion object {
        @Volatile
        private var instance: TorchTile? = null
        @Volatile
        var available: Boolean = true
        fun refreshIfListening() = instance?.update()
    }
}
