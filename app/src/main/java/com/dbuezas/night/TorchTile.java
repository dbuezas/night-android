package com.dbuezas.night;

import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class TorchTile extends TileService {
    private static volatile TorchTile instance;
    public static volatile boolean available = true;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Icon icon;

    public static void refreshIfListening() {
        TorchTile i = instance;
        if (i != null) i.update(Prefs.torchOn(i));
    }

    @Override
    public void onStartListening() {
        instance = this;
        update(Prefs.torchOn(this));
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
        boolean on = !Prefs.torchOn(this);
        Prefs.setTorchOn(this, on);
        update(on);
        main.post(() -> {
            Torch.apply(this);
            TileWarmup.pokeAll(this);
        });
    }

    private void update(boolean on) {
        Tile t = getQsTile();
        if (t == null) return;
        if (icon == null) icon = Icon.createWithResource(this, R.drawable.ic_tile_torch);
        int state;
        if (!available) state = Tile.STATE_UNAVAILABLE;
        else if (on) state = Tile.STATE_ACTIVE;
        else state = Tile.STATE_INACTIVE;
        t.setState(state);
        t.setLabel("Night torch");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int max = Math.max(1, Torch.maxLevel(this));
            int lvl = Math.max(1, Math.min(max, Prefs.torchLevel(this)));
            t.setSubtitle(on ? ("L" + lvl + "/" + max) : null);
        }
        t.setIcon(icon);
        t.updateTile();
    }
}
