package com.dbuezas.night;

import android.graphics.drawable.Icon;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class AutoBrightnessTile extends TileService {
    private static volatile AutoBrightnessTile instance;

    private Icon icon;

    public static void refreshIfListening() {
        AutoBrightnessTile i = instance;
        if (i != null) i.update();
    }

    @Override
    public void onStartListening() {
        instance = this;
        update();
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
        boolean newAuto = !effectiveAuto();
        if (!Settings.System.canWrite(this)) { update(); return; }
        Boolean pending = NightService.pendingAutoBrightness();
        if (pending != null) {
            NightService.onAutoBrightnessChanged(newAuto);
        } else {
            Settings.System.putInt(
                getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                newAuto
                    ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                    : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            );
        }
        update();
    }

    private boolean systemAuto() {
        try {
            return Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE)
                == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean effectiveAuto() {
        Boolean pending = NightService.pendingAutoBrightness();
        return pending != null ? pending : systemAuto();
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        if (icon == null) icon = Icon.createWithResource(this, R.drawable.ic_tile_autobrightness);
        t.setState(effectiveAuto() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel(getString(R.string.auto_brightness));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            t.setSubtitle(NightService.pendingAutoBrightness() != null ? getString(R.string.subtitle_deferred) : null);
        }
        t.setIcon(icon);
        t.updateTile();
    }
}
