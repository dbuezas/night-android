package com.example.night;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;

public final class Torch {
    private static volatile String cachedId = null;
    private static volatile int cachedMax = -1;

    // UI exposes at most this many levels; each maps to an actual device
    // strength via a power curve so low levels have finer resolution than
    // high ones. Level 1 always maps to actual 1 and level UI_MAX always to
    // the device's actual max.
    private static final int UI_MAX = 10;
    private static final double CURVE_EXPONENT = 2.0;

    private static volatile int[] cachedMapping = null;
    private static volatile int cachedMappingDevMax = -1;

    private Torch() {}

    public static void apply(Context c) {
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) return;
        String id = resolveId(cm);
        if (id == null) return;
        boolean on = Prefs.torchOn(c);
        try {
            if (!on) {
                cm.setTorchMode(id, false);
            } else if (Build.VERSION.SDK_INT >= 33) {
                cm.turnOnTorchWithStrengthLevel(id, actualLevel(cm, id, Prefs.torchLevel(c)));
            } else {
                cm.setTorchMode(id, true);
            }
        } catch (Throwable ignored) {}
    }

    public static void preWarm(Context c) {
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) return;
        String id = resolveId(cm);
        if (id == null) return;
        if (Build.VERSION.SDK_INT >= 33) resolveMax(cm, id);
        try { cm.setTorchMode(id, Prefs.torchOn(c)); } catch (Throwable ignored) {}
    }

    /** Number of UI levels — capped by the device's actual strength range. */
    public static int maxLevel(Context c) {
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) return 1;
        String id = resolveId(cm);
        if (id == null) return 1;
        int devMax = resolveMax(cm, id);
        return Math.min(UI_MAX, devMax);
    }

    private static int actualLevel(CameraManager cm, String id, int uiLevel) {
        int devMax = resolveMax(cm, id);
        int[] mapping = mapping(devMax);
        int uiMax = mapping.length - 1;
        int lvl = Math.max(1, Math.min(uiMax, uiLevel));
        return mapping[lvl];
    }

    private static int[] mapping(int devMax) {
        int[] cached = cachedMapping;
        if (cached != null && cachedMappingDevMax == devMax) return cached;
        int uiMax = Math.max(1, Math.min(UI_MAX, devMax));
        int[] m = new int[uiMax + 1];
        m[1] = 1;
        if (uiMax > 1) m[uiMax] = devMax;
        for (int i = 2; i < uiMax; i++) {
            double t = (double) (i - 1) / (uiMax - 1);
            m[i] = 1 + (int) Math.round((devMax - 1) * Math.pow(t, CURVE_EXPONENT));
        }
        // Enforce strictly increasing (curve rounding can collapse steps at
        // the low end on moderate-max devices).
        for (int i = 2; i <= uiMax; i++) {
            if (m[i] <= m[i - 1]) m[i] = m[i - 1] + 1;
        }
        // If the forward pass pushed the top past devMax, cap it and slide
        // earlier levels back down to preserve monotonicity.
        if (m[uiMax] > devMax) m[uiMax] = devMax;
        for (int i = uiMax - 1; i >= 1; i--) {
            if (m[i] >= m[i + 1]) m[i] = m[i + 1] - 1;
        }
        cachedMapping = m;
        cachedMappingDevMax = devMax;
        return m;
    }

    private static String resolveId(CameraManager cm) {
        String cached = cachedId;
        if (cached != null) return cached;
        try {
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                Boolean hasFlash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (facing != null
                    && facing == CameraCharacteristics.LENS_FACING_BACK
                    && Boolean.TRUE.equals(hasFlash)) {
                    cachedId = id;
                    return id;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static int resolveMax(CameraManager cm, String id) {
        if (Build.VERSION.SDK_INT < 33) return 1;
        if (cachedMax > 0) return cachedMax;
        try {
            Integer m = cm.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL);
            int v = (m != null) ? m : 1;
            cachedMax = v;
            return v;
        } catch (Throwable ignored) {
            return 1;
        }
    }
}
