package com.dbuezas.night;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String NAME = "night";
    private static final String SCREEN_ALPHA = "dim_alpha";
    private static final String SCREEN_ON = "dim_on";
    private static final String VOLUME_DB = "gain_db";
    private static final String VOLUME_ON = "gain_on";
    private static final String TORCH_LEVEL = "torch_level"; // old: 1..3 stops
    private static final String TORCH_STRENGTH = "torch_strength"; // device strength level
    private static final String TORCH_ON = "torch_on";
    private static final String TILES_PROMPTED = "tiles_prompted";
    private static final String AUTO_OFF_ON_LIGHT = "auto_off_on_light";
    private static final String LIGHT_THRESHOLD = "light_threshold_lux";
    private static final String AUTO_OFF_HOURS = "auto_off_hours";
    private static final String AUTO_OFF_SCREEN_HOURS = "auto_off_screen_hours";
    private static final String AUTO_OFF_VOLUME_HOURS = "auto_off_volume_hours";
    private static final String TORCH_ON_VOLUME_CHORD = "torch_on_volume_chord";
    private static final String TORCH_VOLUME_BRIGHTNESS = "torch_volume_brightness";
    private static final String TORCH_KEYS_SCREEN_OFF = "torch_keys_screen_off";

    private Prefs() {}

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static float screenAlpha(Context c) { return p(c).getFloat(SCREEN_ALPHA, 0.47f); }
    public static boolean screenOn(Context c) { return p(c).getBoolean(SCREEN_ON, false); }
    public static float volumeDb(Context c) { return p(c).getFloat(VOLUME_DB, -10f); }
    public static boolean volumeOn(Context c) { return p(c).getBoolean(VOLUME_ON, false); }
    /** Torch strength in the device's own levels (1..Torch.maxLevel). */
    public static int torchLevel(Context c) {
        SharedPreferences sp = p(c);
        if (sp.contains(TORCH_STRENGTH)) return sp.getInt(TORCH_STRENGTH, 1);
        if (sp.contains(TORCH_LEVEL)) { // settings from the 3-level versions
            int v = Torch.stopLevel(c, sp.getInt(TORCH_LEVEL, 1));
            sp.edit().putInt(TORCH_STRENGTH, v).remove(TORCH_LEVEL).apply();
            return v;
        }
        return 1;
    }
    public static boolean torchOn(Context c) { return p(c).getBoolean(TORCH_ON, false); }
    public static boolean tilesPrompted(Context c) { return p(c).getBoolean(TILES_PROMPTED, false); }
    public static boolean autoOffOnLight(Context c) { return p(c).getBoolean(AUTO_OFF_ON_LIGHT, true); }
    public static int lightThreshold(Context c) { return p(c).getInt(LIGHT_THRESHOLD, 100); }
    public static int autoOffHours(Context c) { return p(c).getInt(AUTO_OFF_HOURS, 5); }
    public static int autoOffScreenHours(Context c) {
        return p(c).getInt(AUTO_OFF_SCREEN_HOURS, autoOffHours(c));
    }
    public static int autoOffVolumeHours(Context c) {
        return p(c).getInt(AUTO_OFF_VOLUME_HOURS, autoOffHours(c));
    }
    public static boolean torchOnVolumeChord(Context c) { return p(c).getBoolean(TORCH_ON_VOLUME_CHORD, false); }
    public static boolean torchVolumeBrightness(Context c) { return p(c).getBoolean(TORCH_VOLUME_BRIGHTNESS, false); }

    public static void setScreenAlpha(Context c, float v) { p(c).edit().putFloat(SCREEN_ALPHA, v).apply(); }
    public static void setScreenOn(Context c, boolean v) { p(c).edit().putBoolean(SCREEN_ON, v).apply(); }
    public static void setVolumeDb(Context c, float v) { p(c).edit().putFloat(VOLUME_DB, v).apply(); }
    public static void setVolumeOn(Context c, boolean v) { p(c).edit().putBoolean(VOLUME_ON, v).apply(); }
    public static void setTorchLevel(Context c, int v) { p(c).edit().putInt(TORCH_STRENGTH, v).apply(); }
    public static void setTorchOn(Context c, boolean v) { p(c).edit().putBoolean(TORCH_ON, v).apply(); }
    public static void setTilesPrompted(Context c, boolean v) { p(c).edit().putBoolean(TILES_PROMPTED, v).apply(); }
    public static void setAutoOffOnLight(Context c, boolean v) { p(c).edit().putBoolean(AUTO_OFF_ON_LIGHT, v).apply(); }
    public static void setLightThreshold(Context c, int v) { p(c).edit().putInt(LIGHT_THRESHOLD, v).apply(); }
    public static void setAutoOffHours(Context c, int v) { p(c).edit().putInt(AUTO_OFF_HOURS, v).apply(); }
    public static void setAutoOffScreenHours(Context c, int v) { p(c).edit().putInt(AUTO_OFF_SCREEN_HOURS, v).apply(); }
    public static void setAutoOffVolumeHours(Context c, int v) { p(c).edit().putInt(AUTO_OFF_VOLUME_HOURS, v).apply(); }
    public static void setTorchOnVolumeChord(Context c, boolean v) { p(c).edit().putBoolean(TORCH_ON_VOLUME_CHORD, v).apply(); }
    public static boolean torchKeysScreenOff(Context c) { return p(c).getBoolean(TORCH_KEYS_SCREEN_OFF, true); }
    public static void setTorchKeysScreenOff(Context c, boolean v) { p(c).edit().putBoolean(TORCH_KEYS_SCREEN_OFF, v).apply(); }
    public static void setTorchVolumeBrightness(Context c, boolean v) { p(c).edit().putBoolean(TORCH_VOLUME_BRIGHTNESS, v).apply(); }
}
