package com.example.night

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.camera2.CameraManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

class NightService : AccessibilityService() {

    private var overlay: View? = null
    private var enhancer: LoudnessEnhancer? = null
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }

    private var screenWasOn = false
    private var brightnessSetByUs = -1
    private var savedBrightness = -1
    private var savedBrightnessMode = -1
    private var disabledByObserver = false

    private var lastScreenOffElapsed = 0L
    private var observerSettleUntil = 0L
    private var screenReceiverRegistered = false
    private val warmupReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON) {
                TileWarmup.pokeAll(this@NightService)
            }
        }
    }
    private val autoOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    lastScreenOffElapsed = SystemClock.elapsedRealtime()
                }
                Intent.ACTION_SCREEN_ON -> {
                    val off = lastScreenOffElapsed
                    lastScreenOffElapsed = 0L
                    if (off <= 0L) return
                    val elapsed = SystemClock.elapsedRealtime() - off
                    if (elapsed < AUTO_OFF_THRESHOLD_MS) return
                    var changed = false
                    if (Prefs.screenOn(this@NightService)) {
                        Prefs.setScreenOn(this@NightService, false)
                        changed = true
                    }
                    if (Prefs.volumeOn(this@NightService)) {
                        Prefs.setVolumeOn(this@NightService, false)
                        changed = true
                    }
                    if (changed) {
                        refresh()
                        ScreenTile.refreshIfListening()
                        VolumeTile.refreshIfListening()
                    }
                }
            }
        }
    }

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        registerReceiver(autoOffReceiver, filter)
        screenReceiverRegistered = true
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        runCatching { unregisterReceiver(autoOffReceiver) }
        screenReceiverRegistered = false
        lastScreenOffElapsed = 0L
    }

    private val cameraManager by lazy {
        getSystemService(CAMERA_SERVICE) as CameraManager
    }
    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            TorchTile.available = true
            if (Prefs.torchOn(this@NightService) != enabled) {
                Prefs.setTorchOn(this@NightService, enabled)
            }
            TorchTile.refreshIfListening()
            runCatching {
                TileService.requestListeningState(
                    this@NightService,
                    ComponentName(this@NightService, TorchTile::class.java)
                )
            }
        }
        override fun onTorchModeUnavailable(cameraId: String) {
            TorchTile.available = false
            if (Prefs.torchOn(this@NightService)) {
                Prefs.setTorchOn(this@NightService, false)
            }
            TorchTile.refreshIfListening()
            runCatching {
                TileService.requestListeningState(
                    this@NightService,
                    ComponentName(this@NightService, TorchTile::class.java)
                )
            }
        }
    }

    private val brightnessObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (!Prefs.screenOn(this@NightService)) return
            val cur = currentBrightness()
            if (SystemClock.elapsedRealtime() < observerSettleUntil) {
                brightnessSetByUs = cur
                return
            }
            if (cur == brightnessSetByUs) return
            disabledByObserver = true
            Prefs.setScreenOn(this@NightService, false)
            refresh()
            ScreenTile.refreshIfListening()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        runCatching {
            cameraManager.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
        }
        refresh()
        TileWarmup.pokeAll(this)
        runCatching {
            registerReceiver(warmupReceiver, IntentFilter(Intent.ACTION_SCREEN_ON))
        }
        runCatching { Torch.preWarm(this) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
        applyScreen()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        instance = null
        return super.onUnbind(intent)
    }

    fun refresh() {
        applyScreen()
        applyVolume()
        updateAutoOffReceiver()
    }

    private fun updateAutoOffReceiver() {
        val needed = Prefs.screenOn(this) || Prefs.volumeOn(this)
        if (needed) registerScreenReceiver() else unregisterScreenReceiver()
    }

    private fun applyScreen() {
        val on = Prefs.screenOn(this)
        val a = Prefs.screenAlpha(this).coerceIn(0f, 0.95f)

        if (on != screenWasOn) {
            if (on) onScreenEnabled() else onScreenDisabled()
            screenWasOn = on
            AutoBrightnessTile.refreshIfListening()
        }

        if (!on || a <= 0f) {
            overlay?.let { runCatching { wm.removeView(it) } }
            overlay = null
            return
        }
        if (overlay == null) {
            val bounds = wm.maximumWindowMetrics.bounds
            val lp = WindowManager.LayoutParams(
                bounds.width(),
                bounds.height(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
                x = 0
                y = 0
                fitInsetsTypes = 0
                fitInsetsSides = 0
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            overlay = View(this).apply {
                setBackgroundColor(Color.BLACK)
                fitsSystemWindows = false
            }
            runCatching { wm.addView(overlay, lp) }
        }
        overlay?.alpha = a
    }

    private fun onScreenEnabled() {
        if (Settings.System.canWrite(this)) {
            runCatching {
                savedBrightness = Settings.System.getInt(
                    contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1
                )
                savedBrightnessMode = Settings.System.getInt(
                    contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1
                )
                Settings.System.putInt(
                    contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 0)
                brightnessSetByUs = currentBrightness()
            }
        }
        observerSettleUntil = SystemClock.elapsedRealtime() + 1500
        runCatching {
            contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
                false,
                brightnessObserver
            )
        }
    }

    private fun onScreenDisabled() {
        runCatching { contentResolver.unregisterContentObserver(brightnessObserver) }
        if (Settings.System.canWrite(this)) {
            runCatching {
                val restoringAuto =
                    savedBrightnessMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                if (savedBrightnessMode >= 0) {
                    Settings.System.putInt(
                        contentResolver,
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        savedBrightnessMode
                    )
                }
                if (!disabledByObserver && !restoringAuto && savedBrightness >= 0) {
                    Settings.System.putInt(
                        contentResolver, Settings.System.SCREEN_BRIGHTNESS, savedBrightness
                    )
                }
            }
        }
        disabledByObserver = false
        brightnessSetByUs = -1
        savedBrightness = -1
        savedBrightnessMode = -1
    }

    private fun currentBrightness(): Int =
        runCatching {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(0)

    private fun applyVolume() {
        val on = Prefs.volumeOn(this)
        if (!on) {
            runCatching { enhancer?.enabled = false }
            runCatching { enhancer?.release() }
            enhancer = null
            return
        }
        val mb = (Prefs.volumeDb(this) * 100).toInt()
        if (enhancer == null) {
            enhancer = runCatching { LoudnessEnhancer(0) }.getOrNull()
        }
        runCatching {
            enhancer?.setTargetGain(mb)
            enhancer?.enabled = true
        }
    }

    private fun teardown() {
        runCatching { contentResolver.unregisterContentObserver(brightnessObserver) }
        unregisterScreenReceiver()
        runCatching { unregisterReceiver(warmupReceiver) }
        runCatching { cameraManager.unregisterTorchCallback(torchCallback) }
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
        runCatching { enhancer?.release() }
        enhancer = null
    }

    private fun handleAutoBrightnessChanged(auto: Boolean) {
        if (!Prefs.screenOn(this) || savedBrightness < 0) return
        savedBrightnessMode =
            if (auto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
    }

    private fun pendingAutoBrightnessImpl(): Boolean? {
        if (!Prefs.screenOn(this)) return null
        if (savedBrightnessMode < 0) return null
        return savedBrightnessMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }

    companion object {
        private const val AUTO_OFF_THRESHOLD_MS = 5L * 60L * 60L * 1000L

        @Volatile
        var instance: NightService? = null
        fun refreshIfRunning() = instance?.refresh()
        fun onAutoBrightnessChanged(auto: Boolean) {
            instance?.handleAutoBrightnessChanged(auto)
        }
        fun pendingAutoBrightness(): Boolean? = instance?.pendingAutoBrightnessImpl()
    }
}
