package com.dbuezas.night;

import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import java.util.Locale;

public class VolumeTile extends TileService {
    private static volatile VolumeTile instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Icon icon;

    public static void refreshIfListening() {
        VolumeTile i = instance;
        if (i != null) i.update(Prefs.volumeOn(i));
    }

    @Override
    public void onStartListening() {
        instance = this;
        update(Prefs.volumeOn(this));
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
        boolean on = !Prefs.volumeOn(this);
        Prefs.setVolumeOn(this, on);
        update(on);
        main.post(() -> {
            NightService.refreshIfRunning();
            TileWarmup.pokeAll(this);
        });
    }

    private void update(boolean on) {
        Tile t = getQsTile();
        if (t == null) return;
        if (icon == null) icon = Icon.createWithResource(this, R.drawable.ic_tile_volume);
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel("Night volume");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            t.setSubtitle(on ? String.format(Locale.US, "%.1f dB", Prefs.volumeDb(this)) : null);
        }
        t.setIcon(icon);
        t.updateTile();
    }
}
