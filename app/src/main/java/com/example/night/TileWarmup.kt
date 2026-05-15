package com.example.night

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService

object TileWarmup {
    private val all = listOf(
        ScreenTile::class.java,
        VolumeTile::class.java,
        TorchTile::class.java,
        AutoBrightnessTile::class.java,
    )

    fun pokeSiblings(self: Context, exclude: Class<*>) {
        all.forEach { cls ->
            if (cls === exclude) return@forEach
            runCatching {
                TileService.requestListeningState(self, ComponentName(self, cls))
            }
        }
    }

    fun pokeAll(ctx: Context) {
        all.forEach { cls ->
            runCatching {
                TileService.requestListeningState(ctx, ComponentName(ctx, cls))
            }
        }
    }
}
