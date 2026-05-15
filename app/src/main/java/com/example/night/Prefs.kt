package com.example.night

import android.content.Context
import androidx.core.content.edit

object Prefs {
    private const val NAME = "night"
    private const val SCREEN_ALPHA = "dim_alpha"
    private const val SCREEN_ON = "dim_on"
    private const val VOLUME_DB = "gain_db"
    private const val VOLUME_ON = "gain_on"
    private const val TORCH_LEVEL = "torch_level"
    private const val TORCH_ON = "torch_on"
    private const val TILES_PROMPTED = "tiles_prompted"

    private fun p(c: Context) = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun screenAlpha(c: Context) = p(c).getFloat(SCREEN_ALPHA, 0.47f)
    fun screenOn(c: Context) = p(c).getBoolean(SCREEN_ON, false)
    fun volumeDb(c: Context) = p(c).getFloat(VOLUME_DB, -10f)
    fun volumeOn(c: Context) = p(c).getBoolean(VOLUME_ON, false)
    fun torchLevel(c: Context) = p(c).getInt(TORCH_LEVEL, 1)
    fun torchOn(c: Context) = p(c).getBoolean(TORCH_ON, false)

    fun setScreenAlpha(c: Context, v: Float) = p(c).edit { putFloat(SCREEN_ALPHA, v) }
    fun setScreenOn(c: Context, v: Boolean) = p(c).edit { putBoolean(SCREEN_ON, v) }
    fun setVolumeDb(c: Context, v: Float) = p(c).edit { putFloat(VOLUME_DB, v) }
    fun setVolumeOn(c: Context, v: Boolean) = p(c).edit { putBoolean(VOLUME_ON, v) }
    fun setTorchLevel(c: Context, v: Int) = p(c).edit { putInt(TORCH_LEVEL, v) }
    fun setTorchOn(c: Context, v: Boolean) = p(c).edit { putBoolean(TORCH_ON, v) }

    fun tilesPrompted(c: Context) = p(c).getBoolean(TILES_PROMPTED, false)
    fun setTilesPrompted(c: Context, v: Boolean) = p(c).edit { putBoolean(TILES_PROMPTED, v) }
}
