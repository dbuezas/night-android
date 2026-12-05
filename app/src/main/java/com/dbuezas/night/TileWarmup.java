package com.dbuezas.night;

import android.content.ComponentName;
import android.content.Context;
import android.service.quicksettings.TileService;

public final class TileWarmup {
    private static final Class<?>[] ALL = {
        ScreenTile.class, VolumeTile.class, TorchTile.class, AutoBrightnessTile.class
    };

    private TileWarmup() {}

    public static void pokeAll(Context ctx) {
        for (Class<?> cls : ALL) {
            poke(ctx, cls);
        }
    }

    public static void poke(Context ctx, Class<?> cls) {
        try {
            TileService.requestListeningState(ctx, new ComponentName(ctx, cls));
        } catch (Throwable ignored) {}
    }
}
