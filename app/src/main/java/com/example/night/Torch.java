package com.example.night;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;

public final class Torch {
    private static volatile String cachedId = null;
    private static volatile int cachedMax = -1;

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
                int level = Math.max(1, Math.min(Prefs.torchLevel(c), resolveMax(cm, id)));
                cm.turnOnTorchWithStrengthLevel(id, level);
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

    public static int maxLevel(Context c) {
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) return 1;
        String id = resolveId(cm);
        if (id == null) return 1;
        return resolveMax(cm, id);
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
