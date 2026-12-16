package com.dbuezas.night;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;

public final class Torch {
    private static volatile String cachedId = null;
    private static volatile int cachedMax = -1;

    // The torch level is the device's own strength level (1..device max).
    // A short volume-key press jumps between STOPS stops spread on a power
    // curve (finer at the low end); holding the key steps finely, by
    // FINE_FACTOR per step so the ramp feels even.
    private static final int STOPS = 3;
    private static final double FINE_FACTOR = 1.15;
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
                int max = resolveMax(cm, id);
                cm.turnOnTorchWithStrengthLevel(id, Math.max(1, Math.min(max, Prefs.torchLevel(c))));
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

    /** The device's highest torch strength level (1 if it can't be dimmed). */
    public static int maxLevel(Context c) {
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) return 1;
        String id = resolveId(cm);
        if (id == null) return 1;
        return resolveMax(cm, id);
    }

    /** Strength of stop {@code stop} (1..STOPS), for converting old 3-level settings. */
    public static int stopLevel(Context c, int stop) {
        int[] m = mapping(maxLevel(c));
        return m[Math.max(1, Math.min(m.length - 1, stop))];
    }

    /** Next stop above (or below) {@code level}: a short volume-key press. */
    public static int stepStop(Context c, int level, boolean up) {
        int[] m = mapping(maxLevel(c));
        if (up) {
            for (int i = 1; i < m.length; i++) if (m[i] > level) return m[i];
            return m[m.length - 1];
        }
        for (int i = m.length - 1; i >= 1; i--) if (m[i] < level) return m[i];
        return m[1];
    }

    /** One fine step up or down from {@code level}: holding a volume key. */
    public static int stepFine(Context c, int level, boolean up) {
        int max = maxLevel(c);
        int next = up
            ? Math.max(level + 1, (int) Math.round(level * FINE_FACTOR))
            : Math.min(level - 1, (int) Math.round(level / FINE_FACTOR));
        return Math.max(1, Math.min(max, next));
    }

    private static int[] mapping(int devMax) {
        int[] cached = cachedMapping;
        if (cached != null && cachedMappingDevMax == devMax) return cached;
        int uiMax = Math.max(1, Math.min(STOPS, devMax));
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
