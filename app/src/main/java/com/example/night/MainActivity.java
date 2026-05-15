package com.example.night;

import android.app.Activity;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private View permissionCard;
    private View writeSettingsCard;
    private Button enableButton;
    private Button appInfoButton;
    private Button writeSettingsButton;
    private Button addTilesButton;
    private Switch volumeSwitch;
    private Switch screenSwitch;
    private Switch torchSwitch;
    private Switch autoBrightnessSwitch;
    private SeekBar volumeSlider;
    private SeekBar screenSlider;
    private SeekBar torchSlider;
    private TextView volumeLabel;
    private TextView screenLabel;
    private TextView torchLabel;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
        (sp, key) -> syncFromPrefs();

    private final ContentObserver brightnessModeObserver = new ContentObserver(mainHandler) {
        @Override public void onChange(boolean selfChange) { syncAutoBrightness(); }
    };

    private static final class TileEntry {
        final Class<?> cls;
        final String label;
        final int iconRes;
        TileEntry(Class<?> cls, String label, int iconRes) {
            this.cls = cls; this.label = label; this.iconRes = iconRes;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        permissionCard = findViewById(R.id.permissionCard);
        writeSettingsCard = findViewById(R.id.writeSettingsCard);
        enableButton = findViewById(R.id.enableButton);
        appInfoButton = findViewById(R.id.appInfoButton);
        writeSettingsButton = findViewById(R.id.writeSettingsButton);
        addTilesButton = findViewById(R.id.addTilesButton);
        volumeSwitch = findViewById(R.id.volumeSwitch);
        screenSwitch = findViewById(R.id.screenSwitch);
        torchSwitch = findViewById(R.id.torchSwitch);
        autoBrightnessSwitch = findViewById(R.id.autoBrightnessSwitch);
        volumeSlider = findViewById(R.id.volumeSlider);
        screenSlider = findViewById(R.id.screenSlider);
        torchSlider = findViewById(R.id.torchSlider);
        volumeLabel = findViewById(R.id.volumeLabel);
        screenLabel = findViewById(R.id.screenLabel);
        torchLabel = findViewById(R.id.torchLabel);

        torchSlider.setMax(Math.max(0, Math.max(1, Torch.maxLevel(this)) - 1));

        syncFromPrefs();

        volumeSwitch.setOnCheckedChangeListener((bv, on) -> {
            volumeSlider.setEnabled(on);
            if (Prefs.volumeOn(this) == on) return;
            Prefs.setVolumeOn(this, on);
            NightService.refreshIfRunning();
            VolumeTile.refreshIfListening();
            TileWarmup.poke(this, VolumeTile.class);
        });
        screenSwitch.setOnCheckedChangeListener((bv, on) -> {
            screenSlider.setEnabled(on);
            if (Prefs.screenOn(this) == on) return;
            Prefs.setScreenOn(this, on);
            NightService.refreshIfRunning();
            ScreenTile.refreshIfListening();
            TileWarmup.poke(this, ScreenTile.class);
        });
        torchSwitch.setOnCheckedChangeListener((bv, on) -> {
            torchSlider.setEnabled(on && TorchTile.available);
            if (Prefs.torchOn(this) == on) return;
            Prefs.setTorchOn(this, on);
            Torch.apply(this);
            TorchTile.refreshIfListening();
            TileWarmup.poke(this, TorchTile.class);
        });
        autoBrightnessSwitch.setOnCheckedChangeListener((bv, on) -> {
            if (effectiveAutoBrightness() == on) return;
            if (!Settings.System.canWrite(this)) {
                autoBrightnessSwitch.setChecked(!on);
                return;
            }
            if (NightService.pendingAutoBrightness() != null) {
                NightService.onAutoBrightnessChanged(on);
            } else {
                Settings.System.putInt(
                    getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    on
                        ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                        : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                );
            }
            AutoBrightnessTile.refreshIfListening();
            TileWarmup.poke(this, AutoBrightnessTile.class);
        });

        volumeSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                float v = progress * 0.5f - 20f;
                if (Prefs.volumeDb(MainActivity.this) == v) { updateLabels(); return; }
                Prefs.setVolumeDb(MainActivity.this, v);
                if (v != 0f && !Prefs.volumeOn(MainActivity.this)) {
                    Prefs.setVolumeOn(MainActivity.this, true);
                    volumeSwitch.setChecked(true);
                }
                NightService.refreshIfRunning();
                updateLabels();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        screenSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                float alpha = (95 - progress) / 100f;
                if (Prefs.screenAlpha(MainActivity.this) == alpha) { updateLabels(); return; }
                Prefs.setScreenAlpha(MainActivity.this, alpha);
                if (progress < 95 && !Prefs.screenOn(MainActivity.this)) {
                    Prefs.setScreenOn(MainActivity.this, true);
                    screenSwitch.setChecked(true);
                }
                NightService.refreshIfRunning();
                updateLabels();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        torchSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                int level = Math.max(1, progress + 1);
                if (Prefs.torchLevel(MainActivity.this) == level) { updateLabels(); return; }
                Prefs.setTorchLevel(MainActivity.this, level);
                Prefs.setTorchOn(MainActivity.this, true);
                if (!torchSwitch.isChecked()) torchSwitch.setChecked(true);
                Torch.apply(MainActivity.this);
                TorchTile.refreshIfListening();
                updateLabels();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        enableButton.setOnClickListener(v ->
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        appInfoButton.setOnClickListener(v ->
            startActivity(new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())
            )));
        writeSettingsButton.setOnClickListener(v ->
            startActivity(new Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:" + getPackageName())
            )));

        addTilesButton.setOnClickListener(v -> promptForTiles(true));

        if (!Prefs.tilesPrompted(this)) {
            Prefs.setTilesPrompted(this, true);
            promptForTiles(false);
        }

        addTilesButton.setVisibility(
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ? View.VISIBLE : View.GONE
        );
    }

    private void promptForTiles(boolean reportResults) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        StatusBarManager sbm = getSystemService(StatusBarManager.class);
        if (sbm == null) return;
        List<TileEntry> tiles = new ArrayList<>();
        tiles.add(new TileEntry(VolumeTile.class, "Night volume", R.drawable.ic_tile_volume));
        tiles.add(new TileEntry(ScreenTile.class, "Night screen", R.drawable.ic_tile_screen));
        tiles.add(new TileEntry(AutoBrightnessTile.class, "Auto brightness", R.drawable.ic_tile_autobrightness));
        tiles.add(new TileEntry(TorchTile.class, "Night torch", R.drawable.ic_tile_torch));
        requestTilesSequentially(sbm, tiles, 0, new int[tiles.size()], reportResults);
    }

    private void requestTilesSequentially(
        StatusBarManager sbm,
        List<TileEntry> tiles,
        int i,
        int[] results,
        boolean reportResults
    ) {
        if (i >= tiles.size()) {
            if (reportResults) showTileResults(results);
            return;
        }
        TileEntry e = tiles.get(i);
        sbm.requestAddTileService(
            new ComponentName(this, e.cls),
            e.label,
            Icon.createWithResource(this, e.iconRes),
            mainHandler::post,
            result -> {
                results[i] = result;
                requestTilesSequentially(sbm, tiles, i + 1, results, reportResults);
            }
        );
    }

    private void showTileResults(int[] results) {
        int added = 0, alreadyAdded = 0, notAdded = 0;
        for (int r : results) {
            if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) added++;
            else if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) alreadyAdded++;
            else if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) notAdded++;
        }
        String msg;
        int total = results.length;
        if (added == total) msg = "All tiles added";
        else if (alreadyAdded == total) msg = "All tiles already in Quick Settings";
        else if (notAdded == total) msg = "No tiles added";
        else msg = "Added " + added + ", already present " + alreadyAdded + ", skipped " + notAdded;
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        TileWarmup.pokeAll(this);
        permissionCard.setVisibility(isAccessibilityEnabled() ? View.GONE : View.VISIBLE);
        writeSettingsCard.setVisibility(Settings.System.canWrite(this) ? View.GONE : View.VISIBLE);
        getSharedPreferences("night", MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(prefsListener);
        getContentResolver().registerContentObserver(
            Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE),
            false,
            brightnessModeObserver
        );
        syncFromPrefs();
    }

    @Override
    protected void onPause() {
        super.onPause();
        getSharedPreferences("night", MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(prefsListener);
        getContentResolver().unregisterContentObserver(brightnessModeObserver);
    }

    private boolean systemAutoBrightness() {
        try {
            return Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE)
                == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean effectiveAutoBrightness() {
        Boolean pending = NightService.pendingAutoBrightness();
        return pending != null ? pending : systemAutoBrightness();
    }

    private void syncAutoBrightness() {
        boolean auto = effectiveAutoBrightness();
        if (autoBrightnessSwitch.isChecked() != auto) autoBrightnessSwitch.setChecked(auto);
    }

    private void syncFromPrefs() {
        volumeSwitch.setChecked(Prefs.volumeOn(this));
        screenSwitch.setChecked(Prefs.screenOn(this));
        torchSwitch.setChecked(Prefs.torchOn(this));
        syncAutoBrightness();
        boolean torchAvailable = TorchTile.available;
        torchSwitch.setEnabled(torchAvailable);
        volumeSlider.setEnabled(Prefs.volumeOn(this));
        screenSlider.setEnabled(Prefs.screenOn(this));
        torchSlider.setEnabled(torchAvailable && Prefs.torchOn(this));

        int volumeProgress = (int) ((Math.max(-20f, Math.min(0f, Prefs.volumeDb(this))) + 20f) * 2f);
        if (volumeSlider.getProgress() != volumeProgress) volumeSlider.setProgress(volumeProgress);

        int screenProgress = Math.round(
            Math.max(0f, Math.min(95f, 95f - Prefs.screenAlpha(this) * 100f))
        );
        if (screenSlider.getProgress() != screenProgress) screenSlider.setProgress(screenProgress);

        int torchProgress = Math.max(0, Math.min(torchSlider.getMax(), Prefs.torchLevel(this) - 1));
        if (torchSlider.getProgress() != torchProgress) torchSlider.setProgress(torchProgress);

        updateLabels();
    }

    private void updateLabels() {
        float volumeDb = volumeSlider.getProgress() * 0.5f - 20f;
        volumeLabel.setText(String.format(Locale.US, "%.1f dB", volumeDb));
        screenLabel.setText((95 - screenSlider.getProgress()) + "% dim");
        torchLabel.setText("level " + (torchSlider.getProgress() + 1) + " / " + (torchSlider.getMax() + 1));
    }

    private boolean isAccessibilityEnabled() {
        String expected = getPackageName() + "/" + NightService.class.getName();
        String enabled = Settings.Secure.getString(
            getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        );
        if (enabled == null) return false;
        for (String s : enabled.split(":")) {
            if (s.equalsIgnoreCase(expected)) return true;
        }
        return false;
    }
}
