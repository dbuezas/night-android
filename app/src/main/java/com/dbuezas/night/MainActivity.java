package com.dbuezas.night;

import android.app.Activity;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.graphics.drawable.Icon;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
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
    private Button addDisplayTilesButton;
    private Button addVolumeTileButton;
    private Button addTorchTileButton;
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
    private CheckBox autoOffOnLightCheck;
    private CheckBox torchOnChordCheck;
    private CheckBox torchBrightnessVolumeCheck;
    private CheckBox torchKeysScreenOffCheck;
    private TextView tabDisplay;
    private TextView tabVolume;
    private TextView tabTorch;
    private TextView tabAbout;
    private View sectionDisplay;
    private View sectionVolume;
    private View sectionTorch;
    private View sectionAbout;
    private static final String GITHUB_URL = "https://github.com/dbuezas/night-android";
    private static final String DONATE_URL = "https://www.buymeacoffee.com/dbuezas";
    private TextView lightLabel;
    private SeekBar lightSlider;
    private TextView autoOffScreenLabel;
    private SeekBar autoOffScreenSlider;
    private TextView autoOffVolumeLabel;
    private SeekBar autoOffVolumeSlider;

    private SensorManager sensorManager;
    private Sensor lightSensor;
    private float lastLux = Float.NaN;
    private final SensorEventListener uiLightListener = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent event) {
            lastLux = event.values[0];
            updateLightLabel();
        }
        @Override public void onAccuracyChanged(Sensor s, int accuracy) {}
    };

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
        addDisplayTilesButton = findViewById(R.id.addDisplayTilesButton);
        addVolumeTileButton = findViewById(R.id.addVolumeTileButton);
        addTorchTileButton = findViewById(R.id.addTorchTileButton);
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
        autoOffOnLightCheck = findViewById(R.id.autoOffOnLightCheck);
        torchOnChordCheck = findViewById(R.id.torchOnChordCheck);
        torchOnChordCheck.setChecked(Prefs.torchOnVolumeChord(this));
        torchOnChordCheck.setOnCheckedChangeListener((bv, on) -> {
            if (Prefs.torchOnVolumeChord(this) == on) return;
            Prefs.setTorchOnVolumeChord(this, on);
        });
        torchBrightnessVolumeCheck = findViewById(R.id.torchBrightnessVolumeCheck);
        torchBrightnessVolumeCheck.setChecked(Prefs.torchVolumeBrightness(this));
        torchBrightnessVolumeCheck.setOnCheckedChangeListener((bv, on) -> {
            if (Prefs.torchVolumeBrightness(this) == on) return;
            Prefs.setTorchVolumeBrightness(this, on);
        });
        torchKeysScreenOffCheck = findViewById(R.id.torchKeysScreenOffCheck);
        torchKeysScreenOffCheck.setChecked(Prefs.torchKeysScreenOff(this));
        torchKeysScreenOffCheck.setOnCheckedChangeListener((bv, on) -> {
            if (Prefs.torchKeysScreenOff(this) == on) return;
            Prefs.setTorchKeysScreenOff(this, on);
        });
        tabDisplay = findViewById(R.id.tabDisplay);
        tabVolume = findViewById(R.id.tabVolume);
        tabTorch = findViewById(R.id.tabTorch);
        tabAbout = findViewById(R.id.tabAbout);
        sectionAbout = findViewById(R.id.sectionAbout);
        try {
            String version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            ((TextView) findViewById(R.id.aboutVersion)).setText(getString(R.string.about_version, version));
        } catch (Exception ignored) {}
        findViewById(R.id.githubButton).setOnClickListener(v -> openUrl(GITHUB_URL));
        findViewById(R.id.donateButton).setOnClickListener(v -> openUrl(DONATE_URL));
        sectionDisplay = findViewById(R.id.sectionDisplay);
        sectionVolume = findViewById(R.id.sectionVolume);
        sectionTorch = findViewById(R.id.sectionTorch);

        tabDisplay.setOnClickListener(v -> showTab(0));
        tabVolume.setOnClickListener(v -> showTab(1));
        tabTorch.setOnClickListener(v -> showTab(2));
        tabAbout.setOnClickListener(v -> showTab(3));
        showTab(tabFromIntent(getIntent()));

        lightLabel = findViewById(R.id.lightLabel);
        lightSlider = findViewById(R.id.lightSlider);
        autoOffScreenLabel = findViewById(R.id.autoOffScreenLabel);
        autoOffScreenSlider = findViewById(R.id.autoOffScreenSlider);
        autoOffVolumeLabel = findViewById(R.id.autoOffVolumeLabel);
        autoOffVolumeSlider = findViewById(R.id.autoOffVolumeSlider);

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager != null) lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);

        autoOffOnLightCheck.setChecked(Prefs.autoOffOnLight(this));
        lightSlider.setProgress(Math.max(0, Math.min(199, Prefs.lightThreshold(this) - 1)));
        applyLightControlsEnabled();
        updateLightLabel();

        autoOffOnLightCheck.setOnCheckedChangeListener((bv, on) -> {
            if (Prefs.autoOffOnLight(this) == on) return;
            Prefs.setAutoOffOnLight(this, on);
            applyLightControlsEnabled();
            NightService.refreshIfRunning();
        });
        lightSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                int lux = progress + 1;
                if (Prefs.lightThreshold(MainActivity.this) == lux) { updateLightLabel(); return; }
                Prefs.setLightThreshold(MainActivity.this, lux);
                updateLightLabel();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        autoOffScreenSlider.setProgress(Math.max(0, Math.min(11, Prefs.autoOffScreenHours(this) - 1)));
        autoOffVolumeSlider.setProgress(Math.max(0, Math.min(11, Prefs.autoOffVolumeHours(this) - 1)));
        updateAutoOffLabels();
        autoOffScreenSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                int hours = progress + 1;
                if (Prefs.autoOffScreenHours(MainActivity.this) == hours) { updateAutoOffLabels(); return; }
                Prefs.setAutoOffScreenHours(MainActivity.this, hours);
                updateAutoOffLabels();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        autoOffVolumeSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                int hours = progress + 1;
                if (Prefs.autoOffVolumeHours(MainActivity.this) == hours) { updateAutoOffLabels(); return; }
                Prefs.setAutoOffVolumeHours(MainActivity.this, hours);
                updateAutoOffLabels();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        torchSlider.setMax(Math.max(0, Math.max(1, Torch.maxLevel(this)) - 1));

        syncFromPrefs();

        volumeSwitch.setOnCheckedChangeListener((bv, on) -> {
            volumeSlider.setEnabled(on);
            if (Prefs.volumeOn(this) == on) return;
            Prefs.setVolumeOn(this, on);
            NightService.refreshIfRunning();
            VolumeTile.refreshIfListening();
        });
        screenSwitch.setOnCheckedChangeListener((bv, on) -> {
            screenSlider.setEnabled(on);
            if (Prefs.screenOn(this) == on) return;
            Prefs.setScreenOn(this, on);
            NightService.refreshIfRunning();
            ScreenTile.refreshIfListening();
        });
        torchSwitch.setOnCheckedChangeListener((bv, on) -> {
            torchSlider.setEnabled(on && TorchTile.available);
            if (Prefs.torchOn(this) == on) return;
            Prefs.setTorchOn(this, on);
            Torch.apply(this);
            TorchTile.refreshIfListening();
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

        addDisplayTilesButton.setOnClickListener(v -> promptForTiles(displayTiles(), true));
        addVolumeTileButton.setOnClickListener(v -> promptForTiles(volumeTiles(), true));
        addTorchTileButton.setOnClickListener(v -> promptForTiles(torchTiles(), true));

        if (!Prefs.tilesPrompted(this)) {
            Prefs.setTilesPrompted(this, true);
            List<TileEntry> all = new ArrayList<>();
            all.addAll(displayTiles());
            all.addAll(volumeTiles());
            all.addAll(torchTiles());
            promptForTiles(all, false);
        }

        int tileBtnVisibility =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ? View.VISIBLE : View.GONE;
        addDisplayTilesButton.setVisibility(tileBtnVisibility);
        addVolumeTileButton.setVisibility(tileBtnVisibility);
        addTorchTileButton.setVisibility(tileBtnVisibility);
    }

    private List<TileEntry> displayTiles() {
        List<TileEntry> t = new ArrayList<>();
        t.add(new TileEntry(ScreenTile.class, getString(R.string.night_screen), R.drawable.ic_tile_screen));
        t.add(new TileEntry(AutoBrightnessTile.class, getString(R.string.auto_brightness), R.drawable.ic_tile_autobrightness));
        return t;
    }

    private List<TileEntry> volumeTiles() {
        List<TileEntry> t = new ArrayList<>();
        t.add(new TileEntry(VolumeTile.class, getString(R.string.night_volume), R.drawable.ic_tile_volume));
        return t;
    }

    private List<TileEntry> torchTiles() {
        List<TileEntry> t = new ArrayList<>();
        t.add(new TileEntry(TorchTile.class, getString(R.string.night_torch), R.drawable.ic_tile_torch));
        return t;
    }

    private void promptForTiles(List<TileEntry> tiles, boolean reportResults) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        StatusBarManager sbm = getSystemService(StatusBarManager.class);
        if (sbm == null) return;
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
        if (added == total) msg = getString(R.string.tiles_all_added);
        else if (alreadyAdded == total) msg = getString(R.string.tiles_all_present);
        else if (notAdded == total) msg = getString(R.string.tiles_none_added);
        else msg = getString(R.string.tiles_mixed, added, alreadyAdded, notAdded);
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        showTab(tabFromIntent(intent));
    }

    private int tabFromIntent(Intent intent) {
        if (intent == null) return 0;
        if (!TileService.ACTION_QS_TILE_PREFERENCES.equals(intent.getAction())) return 0;
        Parcelable comp = intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME);
        if (!(comp instanceof ComponentName)) return 0;
        String cls = ((ComponentName) comp).getClassName();
        if (cls.equals(VolumeTile.class.getName())) return 1;
        if (cls.equals(TorchTile.class.getName())) return 2;
        return 0;
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ignored) {}
    }

    private void showTab(int which) {
        sectionDisplay.setVisibility(which == 0 ? View.VISIBLE : View.GONE);
        sectionVolume.setVisibility(which == 1 ? View.VISIBLE : View.GONE);
        sectionTorch.setVisibility(which == 2 ? View.VISIBLE : View.GONE);
        sectionAbout.setVisibility(which == 3 ? View.VISIBLE : View.GONE);
        int accent = 0xFF4CAF50;
        int dim = getColor(android.R.color.tertiary_text_dark);
        // Use theme-aware secondary text color (resolves correctly in light/dark).
        android.util.TypedValue tv = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.textColorSecondary, tv, true)) {
            dim = (tv.resourceId != 0) ? getColor(tv.resourceId) : tv.data;
        }
        tabDisplay.setTextColor(which == 0 ? accent : dim);
        tabVolume.setTextColor(which == 1 ? accent : dim);
        tabTorch.setTextColor(which == 2 ? accent : dim);
        tabAbout.setTextColor(which == 3 ? accent : dim);
    }

    private void applyLightControlsEnabled() {
        boolean on = autoOffOnLightCheck.isChecked();
        lightSlider.setEnabled(on);
        lightLabel.setEnabled(on);
    }

    private void updateLightLabel() {
        int threshold = Prefs.lightThreshold(this);
        String cur = Float.isNaN(lastLux) ? "—" : String.format(Locale.US, "%.0f", lastLux);
        lightLabel.setText(getString(R.string.light_label, threshold, cur));
    }

    private void updateAutoOffLabels() {
        autoOffScreenLabel.setText(getString(R.string.auto_off_screen_label, Prefs.autoOffScreenHours(this)));
        autoOffVolumeLabel.setText(getString(R.string.auto_off_volume_label, Prefs.autoOffVolumeHours(this)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sensorManager != null && lightSensor != null) {
            sensorManager.registerListener(uiLightListener, lightSensor, SensorManager.SENSOR_DELAY_UI);
        }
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
        if (sensorManager != null) sensorManager.unregisterListener(uiLightListener);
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
        screenLabel.setText(getString(R.string.dim_percent, 95 - screenSlider.getProgress()));
        torchLabel.setText(getString(R.string.torch_level, torchSlider.getProgress() + 1, torchSlider.getMax() + 1));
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
