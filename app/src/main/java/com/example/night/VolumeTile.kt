package com.example.night

import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class VolumeTile : TileService() {
    private val main = Handler(Looper.getMainLooper())
    private val icon by lazy { Icon.createWithResource(this, R.drawable.ic_tile_volume) }

    override fun onStartListening() {
        instance = this
        update(Prefs.volumeOn(this))
    }

    override fun onStopListening() {
        if (instance === this) instance = null
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onClick() {
        val on = !Prefs.volumeOn(this)
        Prefs.setVolumeOn(this, on)
        update(on)
        main.post {
            NightService.refreshIfRunning()
            TileWarmup.pokeAll(this)
        }
    }

    fun update(on: Boolean = Prefs.volumeOn(this)) {
        val t = qsTile ?: return
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "Night volume"
        t.icon = icon
        t.updateTile()
    }

    companion object {
        @Volatile
        private var instance: VolumeTile? = null
        fun refreshIfListening() = instance?.update()
    }
}
