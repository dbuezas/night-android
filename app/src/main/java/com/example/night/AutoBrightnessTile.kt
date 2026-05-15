package com.example.night

import android.graphics.drawable.Icon
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class AutoBrightnessTile : TileService() {
    private val icon by lazy { Icon.createWithResource(this, R.drawable.ic_tile_autobrightness) }

    override fun onStartListening() {
        instance = this
        update()
    }

    override fun onStopListening() {
        if (instance === this) instance = null
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onClick() {
        val newAuto = !effectiveAuto()
        if (!Settings.System.canWrite(this)) { update(); return }
        if (NightService.pendingAutoBrightness() != null) {
            NightService.onAutoBrightnessChanged(newAuto)
        } else {
            Settings.System.putInt(
                contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                if (newAuto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
        }
        update()
        TileWarmup.pokeAll(this)
    }

    private fun systemAuto(): Boolean = runCatching {
        Settings.System.getInt(
            contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }.getOrDefault(false)

    private fun effectiveAuto(): Boolean =
        NightService.pendingAutoBrightness() ?: systemAuto()

    fun update() {
        val t = qsTile ?: return
        t.state = if (effectiveAuto()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "Auto brightness"
        t.icon = icon
        t.updateTile()
    }

    companion object {
        @Volatile
        private var instance: AutoBrightnessTile? = null
        fun refreshIfListening() = instance?.update()
    }
}
