package com.example.night

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build

object Torch {
    @Volatile private var cachedId: String? = null
    @Volatile private var cachedMax: Int = -1

    fun apply(c: Context) {
        val cm = c.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val id = resolveId(cm) ?: return
        val on = Prefs.torchOn(c)
        runCatching {
            if (!on) {
                cm.setTorchMode(id, false)
            } else if (Build.VERSION.SDK_INT >= 33) {
                val level = Prefs.torchLevel(c).coerceIn(1, resolveMax(cm, id))
                cm.turnOnTorchWithStrengthLevel(id, level)
            } else {
                cm.setTorchMode(id, true)
            }
        }
    }

    fun preWarm(c: Context) {
        val cm = c.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val id = resolveId(cm) ?: return
        if (Build.VERSION.SDK_INT >= 33) resolveMax(cm, id)
        // Touch torch state to open the camera-service connection so the first
        // user-driven setTorchMode doesn't pay that cost.
        runCatching { cm.setTorchMode(id, Prefs.torchOn(c)) }
    }

    fun maxLevel(c: Context): Int {
        val cm = c.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return 1
        val id = resolveId(cm) ?: return 1
        return resolveMax(cm, id)
    }

    private fun resolveId(cm: CameraManager): String? {
        cachedId?.let { return it }
        val id = runCatching {
            cm.cameraIdList.firstOrNull {
                val ch = cm.getCameraCharacteristics(it)
                ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK &&
                    ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull()
        cachedId = id
        return id
    }

    private fun resolveMax(cm: CameraManager, id: String): Int {
        if (Build.VERSION.SDK_INT < 33) return 1
        if (cachedMax > 0) return cachedMax
        val m = runCatching {
            cm.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL)
        }.getOrNull() ?: 1
        cachedMax = m
        return m
    }
}
