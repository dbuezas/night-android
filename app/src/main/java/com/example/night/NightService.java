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
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraManager;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

public class NightService extends AccessibilityService {


    private static volatile NightService sInstance;

    private View overlay;
    private LoudnessEnhancer enhancer;
    private WindowManager wm;
    private CameraManager cameraManager;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private TextView toastView;
    private final Runnable removeToast = () -> {
        if (toastView != null) {
            try { wm.removeView(toastView); } catch (Throwable ignored) {}
            toastView = null;
        }
    };
    private void toast(String msg) {
        uiHandler.post(() -> {
            uiHandler.removeCallbacks(removeToast);
            if (toastView != null) {
                try { wm.removeView(toastView); } catch (Throwable ignored) {}
                toastView = null;
            }
            if (wm == null) return;
            TextView tv = new TextView(this);
            tv.setText(msg);
            tv.setTextColor(0xFF000000);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            float density = getResources().getDisplayMetrics().density;
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFFBDBDBD);
            bg.setCornerRadius(density * 20);
            tv.setBackground(bg);
            int padH = (int) (density * 24);
            int padV = (int) (density * 14);
            tv.setPadding(padH, padV, padH, padV);
            tv.setTextSize(18);
            tv.setElevation(density * 8);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            );
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = (int) (getResources().getDisplayMetrics().density * 120);
            try {
                wm.addView(tv, lp);
                toastView = tv;
                uiHandler.postDelayed(removeToast, 3000);
            } catch (Throwable ignored) {}
        });
    }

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

    private boolean screenWasOn = false;
    private int brightnessSetByUs = -1;
    private int savedBrightness = -1;
    private int savedBrightnessMode = -1;
    private boolean disabledByObserver = false;

    private long lastScreenOffElapsed = 0L;
    private long observerSettleUntil = 0L;
    private boolean screenReceiverRegistered = false;

    private SensorManager sensorManager;
    private Sensor lightSensor;
    private boolean lightListenerRegistered = false;
    private long lightSettleUntil = 0L;
    private float lastLux = Float.NaN;

    private final Runnable evaluateLight = new Runnable() {
        @Override public void run() {
            if (!Prefs.screenOn(NightService.this)) return;
            if (!Prefs.autoOffOnLight(NightService.this)) return;
            if (Float.isNaN(lastLux)) return;
            if (lastLux < Prefs.lightThreshold(NightService.this)) return;
            Prefs.setScreenOn(NightService.this, false);
            refresh();
            ScreenTile.refreshIfListening();
            toast("Night screen off — ambient light");
            try {
                TileService.requestListeningState(
                    NightService.this,
                    new ComponentName(NightService.this, ScreenTile.class)
                );
            } catch (Throwable ignored) {}
        }
    };

    private final SensorEventListener lightListener = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent event) {
            lastLux = event.values[0];
            if (SystemClock.elapsedRealtime() < lightSettleUntil) return;
            evaluateLight.run();
        }
        @Override public void onAccuracyChanged(Sensor s, int accuracy) {}
    };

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
                long elapsedMs = SystemClock.elapsedRealtime() - off;
                boolean screenOffNow = false;
                boolean volumeOffNow = false;
                if (Prefs.screenOn(NightService.this)
                    && elapsedMs >= Prefs.autoOffScreenHours(NightService.this) * 3600_000L) {
                    Prefs.setScreenOn(NightService.this, false);
                    screenOffNow = true;
                }
                if (Prefs.volumeOn(NightService.this)
                    && elapsedMs >= Prefs.autoOffVolumeHours(NightService.this) * 3600_000L) {
                    Prefs.setVolumeOn(NightService.this, false);
                    volumeOffNow = true;
                }
                if (screenOffNow || volumeOffNow) {
                    refresh();
                    if (screenOffNow) ScreenTile.refreshIfListening();
                    if (volumeOffNow) VolumeTile.refreshIfListening();
                    String what;
                    if (screenOffNow && volumeOffNow) what = "Night screen + volume";
                    else if (screenOffNow) what = "Night screen";
                    else what = "Night volume";
                    toast(what + " off — display has been off");
                }
            }
        }
    };

    private boolean lastTorchEnabled = false;
    private final CameraManager.TorchCallback torchCallback = new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String cameraId, boolean enabled) {
            boolean transitionedOn = enabled && !lastTorchEnabled;
            lastTorchEnabled = enabled;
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
            if (transitionedOn && Prefs.torchOffWithVolume(NightService.this)) {
                toast("Turn torch off with volume keys");
            }
        }
        @Override public void onTorchModeUnavailable(String cameraId) {
            lastTorchEnabled = false;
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

    private int swallowedKey = -1;

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) {
            if (!Prefs.torchOffWithVolume(this)) return false;
            if (!Prefs.torchOn(this)) return false;
            Prefs.setTorchOn(this, false);
            try { Torch.apply(this); } catch (Throwable ignored) {}
            TorchTile.refreshIfListening();
            try {
                TileService.requestListeningState(
                    this, new ComponentName(this, TorchTile.class)
                );
            } catch (Throwable ignored) {}
            toast("Night torch off — volume key");
            swallowedKey = code;
            return true;
        }
        if (action == KeyEvent.ACTION_UP && code == swallowedKey) {
            swallowedKey = -1;
            return true;
        }
        return false;
    }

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
        updateLightListener();
    }

    private void updateLightListener() {
        boolean needed = Prefs.screenOn(this) && Prefs.autoOffOnLight(this);
        if (needed) registerLightListener();
        else unregisterLightListener();
    }

    private void registerLightListener() {
        if (lightListenerRegistered) return;
        if (sensorManager == null) sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager == null) return;
        if (lightSensor == null) lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (lightSensor == null) return;
        try {
            lastLux = Float.NaN;
            lightSettleUntil = SystemClock.elapsedRealtime() + 1000;
            sensorManager.registerListener(lightListener, lightSensor, SensorManager.SENSOR_DELAY_NORMAL);
            uiHandler.postDelayed(evaluateLight, 1000);
            lightListenerRegistered = true;
        } catch (Throwable ignored) {}
    }

    private void unregisterLightListener() {
        if (!lightListenerRegistered) return;
        try { sensorManager.unregisterListener(lightListener); } catch (Throwable ignored) {}
        uiHandler.removeCallbacks(evaluateLight);
        lightListenerRegistered = false;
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
            int width, height;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Rect bounds = wm.getMaximumWindowMetrics().getBounds();
                width = bounds.width();
                height = bounds.height();
            } else {
                DisplayMetrics dm = new DisplayMetrics();
                wm.getDefaultDisplay().getRealMetrics(dm);
                width = dm.widthPixels;
                height = dm.heightPixels;
            }
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                width,
                height,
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
        uiHandler.removeCallbacks(removeToast);
        if (toastView != null) {
            try { wm.removeView(toastView); } catch (Throwable ignored) {}
            toastView = null;
        }
        try { getContentResolver().unregisterContentObserver(brightnessObserver); } catch (Throwable ignored) {}
        unregisterLightListener();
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
