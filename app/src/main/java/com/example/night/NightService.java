package com.example.night;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.camera2.CameraManager;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

public class NightService extends AccessibilityService {

    private static final long AUTO_OFF_THRESHOLD_MS = 5L * 60L * 60L * 1000L;

    private static volatile NightService sInstance;

    public static void refreshIfRunning() {
        NightService i = sInstance;
        if (i != null) i.refresh();
    }

    public static void onAutoBrightnessChanged(boolean auto) {
        NightService i = sInstance;
        if (i != null) i.handleAutoBrightnessChanged(auto);
    }

    public static Boolean pendingAutoBrightness() {
        NightService i = sInstance;
        return (i != null) ? i.pendingAutoBrightnessImpl() : null;
    }

    private View overlay;
    private LoudnessEnhancer enhancer;
    private WindowManager wm;
    private CameraManager cameraManager;

    private boolean screenWasOn = false;
    private int brightnessSetByUs = -1;
    private int savedBrightness = -1;
    private int savedBrightnessMode = -1;
    private boolean disabledByObserver = false;

    private long lastScreenOffElapsed = 0L;
    private long observerSettleUntil = 0L;
    private boolean screenReceiverRegistered = false;

    private final BroadcastReceiver warmupReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent != null && Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                TileWarmup.pokeAll(NightService.this);
            }
        }
    };

    private final BroadcastReceiver autoOffReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                lastScreenOffElapsed = SystemClock.elapsedRealtime();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                long off = lastScreenOffElapsed;
                lastScreenOffElapsed = 0L;
                if (off <= 0L) return;
                long elapsed = SystemClock.elapsedRealtime() - off;
                if (elapsed < AUTO_OFF_THRESHOLD_MS) return;
                boolean changed = false;
                if (Prefs.screenOn(NightService.this)) {
                    Prefs.setScreenOn(NightService.this, false);
                    changed = true;
                }
                if (Prefs.volumeOn(NightService.this)) {
                    Prefs.setVolumeOn(NightService.this, false);
                    changed = true;
                }
                if (changed) {
                    refresh();
                    ScreenTile.refreshIfListening();
                    VolumeTile.refreshIfListening();
                }
            }
        }
    };

    private final CameraManager.TorchCallback torchCallback = new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String cameraId, boolean enabled) {
            TorchTile.available = true;
            if (Prefs.torchOn(NightService.this) != enabled) {
                Prefs.setTorchOn(NightService.this, enabled);
            }
            TorchTile.refreshIfListening();
            try {
                TileService.requestListeningState(
                    NightService.this,
                    new ComponentName(NightService.this, TorchTile.class)
                );
            } catch (Throwable ignored) {}
        }
        @Override public void onTorchModeUnavailable(String cameraId) {
            TorchTile.available = false;
            if (Prefs.torchOn(NightService.this)) {
                Prefs.setTorchOn(NightService.this, false);
            }
            TorchTile.refreshIfListening();
            try {
                TileService.requestListeningState(
                    NightService.this,
                    new ComponentName(NightService.this, TorchTile.class)
                );
            } catch (Throwable ignored) {}
        }
    };

    private final ContentObserver brightnessObserver =
        new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override public void onChange(boolean selfChange) {
                if (!Prefs.screenOn(NightService.this)) return;
                int cur = currentBrightness();
                if (SystemClock.elapsedRealtime() < observerSettleUntil) {
                    brightnessSetByUs = cur;
                    return;
                }
                if (cur == brightnessSetByUs) return;
                disabledByObserver = true;
                Prefs.setScreenOn(NightService.this, false);
                refresh();
                ScreenTile.refreshIfListening();
            }
        };

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        sInstance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        cameraManager = (CameraManager) getSystemService(CAMERA_SERVICE);
        try {
            cameraManager.registerTorchCallback(torchCallback, new Handler(Looper.getMainLooper()));
        } catch (Throwable ignored) {}
        refresh();
        TileWarmup.pokeAll(this);
        try {
            registerReceiver(warmupReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
        } catch (Throwable ignored) {}
        try { Torch.preWarm(this); } catch (Throwable ignored) {}
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (overlay != null) {
            try { wm.removeView(overlay); } catch (Throwable ignored) {}
        }
        overlay = null;
        applyScreen();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        teardown();
        sInstance = null;
        return super.onUnbind(intent);
    }

    public void refresh() {
        applyScreen();
        applyVolume();
        updateAutoOffReceiver();
    }

    private void registerScreenReceiver() {
        if (screenReceiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(autoOffReceiver, filter);
        screenReceiverRegistered = true;
    }

    private void unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return;
        try { unregisterReceiver(autoOffReceiver); } catch (Throwable ignored) {}
        screenReceiverRegistered = false;
        lastScreenOffElapsed = 0L;
    }

    private void updateAutoOffReceiver() {
        boolean needed = Prefs.screenOn(this) || Prefs.volumeOn(this);
        if (needed) registerScreenReceiver();
        else unregisterScreenReceiver();
    }

    private void applyScreen() {
        boolean on = Prefs.screenOn(this);
        float a = Math.max(0f, Math.min(0.95f, Prefs.screenAlpha(this)));

        if (on != screenWasOn) {
            if (on) onScreenEnabled();
            else onScreenDisabled();
            screenWasOn = on;
            AutoBrightnessTile.refreshIfListening();
        }

        if (!on || a <= 0f) {
            if (overlay != null) {
                try { wm.removeView(overlay); } catch (Throwable ignored) {}
            }
            overlay = null;
            return;
        }
        if (overlay == null) {
            Rect bounds = wm.getMaximumWindowMetrics().getBounds();
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                bounds.width(),
                bounds.height(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            );
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            lp.setFitInsetsTypes(0);
            lp.setFitInsetsSides(0);
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;

            View v = new View(this);
            v.setBackgroundColor(Color.BLACK);
            v.setFitsSystemWindows(false);
            overlay = v;
            try { wm.addView(overlay, lp); } catch (Throwable ignored) {}
        }
        if (overlay != null) overlay.setAlpha(a);
    }

    private void onScreenEnabled() {
        if (Settings.System.canWrite(this)) {
            try {
                savedBrightness = Settings.System.getInt(
                    getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1
                );
                savedBrightnessMode = Settings.System.getInt(
                    getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, -1
                );
                Settings.System.putInt(
                    getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                );
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 0);
                brightnessSetByUs = currentBrightness();
            } catch (Throwable ignored) {}
        }
        observerSettleUntil = SystemClock.elapsedRealtime() + 1500;
        try {
            getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
                false,
                brightnessObserver
            );
        } catch (Throwable ignored) {}
    }

    private void onScreenDisabled() {
        try { getContentResolver().unregisterContentObserver(brightnessObserver); } catch (Throwable ignored) {}
        if (Settings.System.canWrite(this)) {
            try {
                boolean restoringAuto =
                    savedBrightnessMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
                if (savedBrightnessMode >= 0) {
                    Settings.System.putInt(
                        getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        savedBrightnessMode
                    );
                }
                if (!disabledByObserver && !restoringAuto && savedBrightness >= 0) {
                    Settings.System.putInt(
                        getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, savedBrightness
                    );
                }
            } catch (Throwable ignored) {}
        }
        disabledByObserver = false;
        brightnessSetByUs = -1;
        savedBrightness = -1;
        savedBrightnessMode = -1;
    }

    private int currentBrightness() {
        try {
            return Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private void applyVolume() {
        boolean on = Prefs.volumeOn(this);
        if (!on) {
            try { if (enhancer != null) enhancer.setEnabled(false); } catch (Throwable ignored) {}
            try { if (enhancer != null) enhancer.release(); } catch (Throwable ignored) {}
            enhancer = null;
            return;
        }
        int mb = (int) (Prefs.volumeDb(this) * 100);
        if (enhancer == null) {
            try { enhancer = new LoudnessEnhancer(0); } catch (Throwable ignored) {}
        }
        try {
            if (enhancer != null) {
                enhancer.setTargetGain(mb);
                enhancer.setEnabled(true);
            }
        } catch (Throwable ignored) {}
    }

    private void teardown() {
        try { getContentResolver().unregisterContentObserver(brightnessObserver); } catch (Throwable ignored) {}
        unregisterScreenReceiver();
        try { unregisterReceiver(warmupReceiver); } catch (Throwable ignored) {}
        try { if (cameraManager != null) cameraManager.unregisterTorchCallback(torchCallback); } catch (Throwable ignored) {}
        if (overlay != null) {
            try { wm.removeView(overlay); } catch (Throwable ignored) {}
        }
        overlay = null;
        try { if (enhancer != null) enhancer.release(); } catch (Throwable ignored) {}
        enhancer = null;
    }

    private void handleAutoBrightnessChanged(boolean auto) {
        if (!Prefs.screenOn(this) || savedBrightness < 0) return;
        savedBrightnessMode = auto
            ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL;
    }

    private Boolean pendingAutoBrightnessImpl() {
        if (!Prefs.screenOn(this)) return null;
        if (savedBrightnessMode < 0) return null;
        return savedBrightnessMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
    }
}
