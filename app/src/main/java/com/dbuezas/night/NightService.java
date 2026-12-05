package com.dbuezas.night;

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
import android.util.Log;
import android.service.quicksettings.TileService;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

public class NightService extends AccessibilityService {


    private static volatile NightService sInstance;

    private View overlay;
    private LoudnessEnhancer enhancer;
    private WindowManager wm;
    private CameraManager cameraManager;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private ViewGroup toastRoot;
    private TextView toastText;
    private ProgressBar toastBar;
    private final Runnable removeToast = () -> {
        if (toastRoot != null) {
            try { wm.removeView(toastRoot); } catch (Throwable ignored) {}
            toastRoot = null;
            toastText = null;
            toastBar = null;
        }
    };

    private void toast(String msg) {
        showToast(msg, -1, 0);
    }

    private void toastWithBar(String msg, int progress, int max) {
        showToast(msg, progress, max);
    }

    private void showToast(String msg, int progress, int max) {
        uiHandler.post(() -> {
            uiHandler.removeCallbacks(removeToast);
            // Reuse the existing toast if one is showing — avoids the
            // add/remove flicker when we update rapidly (e.g. torch ramp).
            if (toastRoot != null) {
                toastText.setText(msg);
                if (progress >= 0 && max > 0) {
                    toastBar.setMax(max);
                    toastBar.setProgress(progress);
                    toastBar.setVisibility(View.VISIBLE);
                } else {
                    toastBar.setVisibility(View.GONE);
                }
                uiHandler.postDelayed(removeToast, 3000);
                return;
            }
            if (wm == null) return;
            float density = getResources().getDisplayMetrics().density;

            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFFBDBDBD);
            bg.setCornerRadius(density * 20);
            root.setBackground(bg);
            int padH = (int) (density * 24);
            int padV = (int) (density * 14);
            root.setPadding(padH, padV, padH, padV);
            root.setElevation(density * 8);

            TextView tv = new TextView(this);
            tv.setText(msg);
            tv.setTextColor(0xFF000000);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setTextSize(18);
            root.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ));

            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(false);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                (int) (density * 220),
                (int) (density * 8)
            );
            barLp.topMargin = (int) (density * 10);
            root.addView(bar, barLp);
            if (progress >= 0 && max > 0) {
                bar.setMax(max);
                bar.setProgress(progress);
                bar.setVisibility(View.VISIBLE);
            } else {
                bar.setVisibility(View.GONE);
            }

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            );
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = (int) (density * 120);
            try {
                wm.addView(root, lp);
                toastRoot = root;
                toastText = tv;
                toastBar = bar;
                uiHandler.postDelayed(removeToast, 3000);
            } catch (Throwable ignored) {}
        });
    }

    private static final String TAG = "NightSvc";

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

    private void disableForLight() {
        int threshold = Prefs.lightThreshold(NightService.this);
        Prefs.setScreenOn(NightService.this, false);
        refresh();
        ScreenTile.refreshIfListening();
        toast("Night screen off — ambient light (" + (int) lastLux + " > " + threshold + ")");
        try {
            TileService.requestListeningState(
                NightService.this,
                new ComponentName(NightService.this, ScreenTile.class)
            );
        } catch (Throwable ignored) {}
    }

    private final Runnable settleExpiryCheck = new Runnable() {
        @Override public void run() {
            if (!Prefs.screenOn(NightService.this)
                || !Prefs.autoOffOnLight(NightService.this)) return;
            if (Float.isNaN(lastLux)) return;
            if (lastLux < Prefs.lightThreshold(NightService.this)) return;
            disableForLight();
        }
    };

    private final SensorEventListener lightListener = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent event) {
            lastLux = event.values[0];
            if (SystemClock.elapsedRealtime() < lightSettleUntil) return;
            if (!Prefs.screenOn(NightService.this)
                || !Prefs.autoOffOnLight(NightService.this)) return;
            if (lastLux < Prefs.lightThreshold(NightService.this)) return;
            disableForLight();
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
                unregisterLightListener();
                // Drop any in-flight brightness verification: while the screen
                // is off, OEM AOD / sensors may nudge brightness — that's
                // never a user override.
                uiHandler.removeCallbacks(verifyBrightnessChange);
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                if (Prefs.screenOn(NightService.this)) {
                    observerSettleUntil = SystemClock.elapsedRealtime() + 4000;
                }
                // Drop any pending verification scheduled before this SCREEN_ON
                // (would otherwise race past the new settle window).
                uiHandler.removeCallbacks(verifyBrightnessChange);
                updateLightListener();
                long off = lastScreenOffElapsed;
                lastScreenOffElapsed = 0L;
                if (off <= 0L) return;
                long elapsedMs = SystemClock.elapsedRealtime() - off;
                boolean screenOffNow = false;
                boolean volumeOffNow = false;
                Log.i(TAG, "elapsedMs=" + elapsedMs + " thrScreen=" + (Prefs.autoOffScreenHours(NightService.this) * 3600_000L) + " thrVolume=" + (Prefs.autoOffVolumeHours(NightService.this) * 3600_000L));
                if (Prefs.screenOn(NightService.this)
                    && elapsedMs >= Prefs.autoOffScreenHours(NightService.this) * 3600_000L) {
                    Log.i(TAG, "autoOff disabling screen");
                    Prefs.setScreenOn(NightService.this, false);
                    screenOffNow = true;
                }
                if (Prefs.volumeOn(NightService.this)
                    && elapsedMs >= Prefs.autoOffVolumeHours(NightService.this) * 3600_000L) {
                    Log.i(TAG, "autoOff disabling volume");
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

    private final Runnable verifyBrightnessChange = new Runnable() {
        @Override public void run() {
            if (!Prefs.screenOn(NightService.this)) return;
            // Honor the settle window: if it was re-armed (e.g. by SCREEN_ON
            // after this verify was scheduled), adopt the current value as the
            // new baseline rather than treating it as a user override.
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

    private final ContentObserver brightnessObserver =
        new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override public void onChange(boolean selfChange) {
                if (!Prefs.screenOn(NightService.this)) return;
                int cur = currentBrightness();
                if (SystemClock.elapsedRealtime() < observerSettleUntil) {
                    brightnessSetByUs = cur;
                    uiHandler.removeCallbacks(verifyBrightnessChange);
                    return;
                }
                if (cur == brightnessSetByUs) {
                    // Returned to baseline → cancel any pending disable. Brief
                    // pulses from the fingerprint scanner, wake animations, etc.
                    // self-cancel this way.
                    uiHandler.removeCallbacks(verifyBrightnessChange);
                    return;
                }
                // Only disable if the change persists 1 s later.
                uiHandler.removeCallbacks(verifyBrightnessChange);
                uiHandler.postDelayed(verifyBrightnessChange, 1000);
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

    private boolean volUpHeld = false;
    private boolean volDownHeld = false;
    private long volUpFirstDownAt = 0L;
    private long volDownFirstDownAt = 0L;
    private boolean swallowVolUpUp = false;
    private boolean swallowVolDownUp = false;
    private static final long CHORD_WINDOW_MS = 150L;
    private static final long RAMP_INITIAL_DELAY_MS = 300L;
    private static final long RAMP_INTERVAL_MS = 100L;

    private final Runnable volUpRamp = new Runnable() {
        @Override public void run() {
            if (!volUpHeld) return;
            if (!Prefs.torchOn(NightService.this)
                || !Prefs.torchVolumeBrightness(NightService.this)) return;
            adjustTorchLevel(true);
            toastTorchLevel();
            uiHandler.postDelayed(this, RAMP_INTERVAL_MS);
        }
    };
    private final Runnable volDownRamp = new Runnable() {
        @Override public void run() {
            if (!volDownHeld) return;
            if (!Prefs.torchOn(NightService.this)
                || !Prefs.torchVolumeBrightness(NightService.this)) return;
            adjustTorchLevel(false);
            toastTorchLevel();
            uiHandler.postDelayed(this, RAMP_INTERVAL_MS);
        }
    };

    private void toastTorchLevel() {
        int max = Math.max(1, Torch.maxLevel(this));
        int lvl = Math.max(1, Math.min(max, Prefs.torchLevel(this)));
        toastWithBar("Night App: torch " + lvl + "/" + max, lvl, max);
    }

    private final Runnable applyVolUpBrightness = new Runnable() {
        @Override public void run() {
            if (!Prefs.torchOn(NightService.this)
                || !Prefs.torchVolumeBrightness(NightService.this)) return;
            adjustTorchLevel(true);
            toastTorchLevel();
            if (volUpHeld) uiHandler.postDelayed(volUpRamp, RAMP_INITIAL_DELAY_MS);
        }
    };
    private final Runnable applyVolDownBrightness = new Runnable() {
        @Override public void run() {
            if (!Prefs.torchOn(NightService.this)
                || !Prefs.torchVolumeBrightness(NightService.this)) return;
            adjustTorchLevel(false);
            toastTorchLevel();
            if (volDownHeld) uiHandler.postDelayed(volDownRamp, RAMP_INITIAL_DELAY_MS);
        }
    };

    private void adjustTorchLevel(boolean up) {
        int max = Math.max(1, Torch.maxLevel(this));
        int lvl = Math.max(1, Math.min(max, Prefs.torchLevel(this)));
        int newLvl = up ? Math.min(max, lvl + 1) : Math.max(1, lvl - 1);
        if (newLvl != lvl) {
            Prefs.setTorchLevel(this, newLvl);
            try { Torch.apply(this); } catch (Throwable ignored) {}
            TorchTile.refreshIfListening();
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean isUp = code == KeyEvent.KEYCODE_VOLUME_UP;
        boolean isDown = code == KeyEvent.KEYCODE_VOLUME_DOWN;
        if (!isUp && !isDown) return false;
        int action = event.getAction();

        long now = SystemClock.elapsedRealtime();

        if (action == KeyEvent.ACTION_DOWN) {
            boolean firstDown = event.getRepeatCount() == 0;
            if (firstDown) {
                if (isUp) { volUpHeld = true; volUpFirstDownAt = now; }
                else { volDownHeld = true; volDownFirstDownAt = now; }

                // Chord: both keys currently held AND both pressed within
                // CHORD_WINDOW_MS of each other.
                if (Prefs.torchOnVolumeChord(this) && volUpHeld && volDownHeld) {
                    long otherFirst = isUp ? volDownFirstDownAt : volUpFirstDownAt;
                    if (otherFirst > 0 && now - otherFirst <= CHORD_WINDOW_MS) {
                        // Cancel any pending brightness adjustments / ramps so a
                        // chord-off doesn't drift the torch level.
                        uiHandler.removeCallbacks(applyVolUpBrightness);
                        uiHandler.removeCallbacks(applyVolDownBrightness);
                        uiHandler.removeCallbacks(volUpRamp);
                        uiHandler.removeCallbacks(volDownRamp);
                        boolean wasOn = Prefs.torchOn(this);
                        Prefs.setTorchOn(this, !wasOn);
                        try { Torch.apply(this); } catch (Throwable ignored) {}
                        TorchTile.refreshIfListening();
                        try {
                            TileService.requestListeningState(
                                this, new ComponentName(this, TorchTile.class)
                            );
                        } catch (Throwable ignored) {}
                        if (wasOn) {
                            toastWithBar("Night App: torch off", 0, Math.max(1, Torch.maxLevel(this)));
                        } else {
                            toastTorchLevel();
                        }
                        if (wasOn) {
                            if (isUp) swallowVolUpUp = true; else swallowVolDownUp = true;
                            return true;
                        }
                        return false;
                    }
                }

                // Brightness adjust when torch is on. If chord pref is also on,
                // defer the adjust so a chord arriving within CHORD_WINDOW_MS
                // can cancel it.
                if (Prefs.torchOn(this) && Prefs.torchVolumeBrightness(this)) {
                    if (Prefs.torchOnVolumeChord(this)) {
                        Runnable apply = isUp ? applyVolUpBrightness : applyVolDownBrightness;
                        uiHandler.removeCallbacks(apply);
                        uiHandler.postDelayed(apply, CHORD_WINDOW_MS);
                    } else {
                        adjustTorchLevel(isUp);
                        toastTorchLevel();
                        Runnable ramp = isUp ? volUpRamp : volDownRamp;
                        uiHandler.removeCallbacks(ramp);
                        uiHandler.postDelayed(ramp, RAMP_INITIAL_DELAY_MS);
                    }
                    if (isUp) swallowVolUpUp = true; else swallowVolDownUp = true;
                    return true;
                }

                return false;
            }

            // Repeat DOWN: consume only when torch is on (so the system doesn't
            // also ramp volume while brightness is being ramped).
            if (Prefs.torchOn(this) && Prefs.torchVolumeBrightness(this)) {
                return true;
            }
            return false;
        }

        if (action == KeyEvent.ACTION_UP) {
            if (isUp) {
                volUpHeld = false;
                volUpFirstDownAt = 0L;
                uiHandler.removeCallbacks(volUpRamp);
            } else {
                volDownHeld = false;
                volDownFirstDownAt = 0L;
                uiHandler.removeCallbacks(volDownRamp);
            }
            if (isUp && swallowVolUpUp) { swallowVolUpUp = false; return true; }
            if (isDown && swallowVolDownUp) { swallowVolDownUp = false; return true; }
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
            uiHandler.removeCallbacks(settleExpiryCheck);
            uiHandler.postDelayed(settleExpiryCheck, 1000);
            lightListenerRegistered = true;
        } catch (Throwable ignored) {}
    }

    private void unregisterLightListener() {
        if (!lightListenerRegistered) return;
        try { sensorManager.unregisterListener(lightListener); } catch (Throwable ignored) {}
        uiHandler.removeCallbacks(settleExpiryCheck);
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
        Log.i(TAG, "onScreenEnabled");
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
        // Some OEM services nudge SCREEN_BRIGHTNESS shortly after we set it
        // to 0 (e.g., enforcing a "minimum visible" value of 1). Keep this
        // window wide enough to absorb that initial bounce.
        observerSettleUntil = SystemClock.elapsedRealtime() + 4000;
        try {
            getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
                false,
                brightnessObserver
            );
        } catch (Throwable ignored) {}
    }

    private void onScreenDisabled() {
        Log.i(TAG, "onScreenDisabled disabledByObserver=" + disabledByObserver);
        uiHandler.removeCallbacks(verifyBrightnessChange);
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
        if (toastRoot != null) {
            try { wm.removeView(toastRoot); } catch (Throwable ignored) {}
            toastRoot = null;
            toastText = null;
            toastBar = null;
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
