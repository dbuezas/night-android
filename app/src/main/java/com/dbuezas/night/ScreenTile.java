package com.dbuezas.night;

import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class ScreenTile extends TileService {
    private static volatile ScreenTile instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Icon icon;

    public static void refreshIfListening() {
        ScreenTile i = instance;
        if (i != null) i.update(Prefs.screenOn(i));
    }

    @Override
    public void onStartListening() {
        instance = this;
        update(Prefs.screenOn(this));
    }

    @Override
    public void onStopListening() {
        if (instance == this) instance = null;
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onClick() {
        boolean on = !Prefs.screenOn(this);
        Prefs.setScreenOn(this, on);
        update(on);
        main.post(() -> {
            NightService.refreshIfRunning();
        });
    }

    private void update(boolean on) {
        Tile t = getQsTile();
        if (t == null) return;
        if (icon == null) icon = Icon.createWithResource(this, R.drawable.ic_tile_screen);
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel(getString(R.string.night_screen));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int dim = Math.round(Prefs.screenAlpha(this) * 100);
            t.setSubtitle(on ? getString(R.string.dim_percent, dim) : null);
        }
        t.setIcon(icon);
        t.updateTile();
    }
}
