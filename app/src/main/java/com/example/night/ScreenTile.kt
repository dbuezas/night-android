package com.example.night

import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class ScreenTile : TileService() {
    private val main = Handler(Looper.getMainLooper())
    private val icon by lazy { Icon.createWithResource(this, R.drawable.ic_tile_screen) }

    override fun onStartListening() {
        instance = this
        update(Prefs.screenOn(this))
    }

    override fun onStopListening() {
        if (instance === this) instance = null
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onClick() {
        val on = !Prefs.screenOn(this)
        Prefs.setScreenOn(this, on)
        update(on)
        main.post {
            NightService.refreshIfRunning()
            TileWarmup.pokeAll(this)
        }
    }

    fun update(on: Boolean = Prefs.screenOn(this)) {
        val t = qsTile ?: return
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "Night screen"
        t.icon = icon
        t.updateTile()
    }

    companion object {
        @Volatile
        private var instance: ScreenTile? = null
        fun refreshIfListening() = instance?.update()
    }
}
