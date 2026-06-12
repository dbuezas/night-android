package com.example.night;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.quicksettings.TileService;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;

public class SliderActivity extends Activity {

    private enum Feature { SCREEN, VOLUME, TORCH }

    private Feature feature;
    private SeekBar slider;
    private TextView title;
    private TextView value;
    private Switch toggle;

    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
        (sp, key) -> syncFromPrefs();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        feature = featureFromIntent(getIntent());
        if (feature == null) {
            openFullApp();
            finish();
            return;
        }

        setContentView(R.layout.slider_dialog);
        if (getWindow() != null) {
            getWindow().setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            );
        }

        title = findViewById(R.id.dialogTitle);
        value = findViewById(R.id.dialogValue);
        slider = findViewById(R.id.dialogSlider);
        toggle = findViewById(R.id.dialogSwitch);
        Button openAppButton = findViewById(R.id.dialogOpenApp);
        Button closeButton = findViewById(R.id.dialogClose);

        configureForFeature();
        toggle.setOnCheckedChangeListener((bv, on) -> onToggleChange(on));

        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                onSliderChange(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        openAppButton.setOnClickListener(v -> { openFullApp(); finish(); });
        closeButton.setOnClickListener(v -> finish());
    }

    @Override
    protected void onResume() {
        super.onResume();
        getSharedPreferences("night", MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(prefsListener);
        syncFromPrefs();
    }

    @Override
    protected void onPause() {
        super.onPause();
        getSharedPreferences("night", MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(prefsListener);
    }

    private void syncFromPrefs() {
        if (feature == null) return;
        switch (feature) {
            case SCREEN: {
                int p = Math.round(Math.max(0f, Math.min(95f, 95f - Prefs.screenAlpha(this) * 100f)));
                if (slider.getProgress() != p) slider.setProgress(p);
                if (toggle.isChecked() != Prefs.screenOn(this)) toggle.setChecked(Prefs.screenOn(this));
                break;
            }
            case VOLUME: {
                int p = (int) ((Math.max(-20f, Math.min(0f, Prefs.volumeDb(this))) + 20f) * 2f);
                if (slider.getProgress() != p) slider.setProgress(p);
                if (toggle.isChecked() != Prefs.volumeOn(this)) toggle.setChecked(Prefs.volumeOn(this));
                break;
            }
            case TORCH: {
                int p = Math.max(0, Math.min(slider.getMax(), Prefs.torchLevel(this) - 1));
                if (slider.getProgress() != p) slider.setProgress(p);
                if (toggle.isChecked() != Prefs.torchOn(this)) toggle.setChecked(Prefs.torchOn(this));
                break;
            }
        }
        updateValueLabel();
    }

    private Feature featureFromIntent(Intent intent) {
        if (intent == null) return null;
        if (!TileService.ACTION_QS_TILE_PREFERENCES.equals(intent.getAction())) return null;
        Parcelable comp = intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME);
        if (!(comp instanceof ComponentName)) return null;
        String cls = ((ComponentName) comp).getClassName();
        if (cls.equals(ScreenTile.class.getName())) return Feature.SCREEN;
        if (cls.equals(VolumeTile.class.getName())) return Feature.VOLUME;
        if (cls.equals(TorchTile.class.getName())) return Feature.TORCH;
        return null;
    }

    private void configureForFeature() {
        boolean on;
        switch (feature) {
            case SCREEN:
                title.setText("Night screen");
                slider.setMax(95);
                slider.setProgress(Math.round(Math.max(0f, Math.min(95f, 95f - Prefs.screenAlpha(this) * 100f))));
                on = Prefs.screenOn(this);
                break;
            case VOLUME:
                title.setText("Night volume");
                slider.setMax(40);
                int volProgress = (int) ((Math.max(-20f, Math.min(0f, Prefs.volumeDb(this))) + 20f) * 2f);
                slider.setProgress(volProgress);
                on = Prefs.volumeOn(this);
                break;
            case TORCH:
                title.setText("Night torch");
                int max = Math.max(1, Torch.maxLevel(this));
                slider.setMax(Math.max(0, max - 1));
                slider.setProgress(Math.max(0, Math.min(max - 1, Prefs.torchLevel(this) - 1)));
                on = Prefs.torchOn(this);
                break;
            default: on = false;
        }
        toggle.setChecked(on);
        slider.setEnabled(on);
        updateValueLabel();
    }

    private void onToggleChange(boolean on) {
        slider.setEnabled(on);
        switch (feature) {
            case SCREEN:
                if (Prefs.screenOn(this) == on) return;
                Prefs.setScreenOn(this, on);
                NightService.refreshIfRunning();
                ScreenTile.refreshIfListening();
                TileWarmup.poke(this, ScreenTile.class);
                break;
            case VOLUME:
                if (Prefs.volumeOn(this) == on) return;
                Prefs.setVolumeOn(this, on);
                NightService.refreshIfRunning();
                VolumeTile.refreshIfListening();
                TileWarmup.poke(this, VolumeTile.class);
                break;
            case TORCH:
                if (Prefs.torchOn(this) == on) return;
                Prefs.setTorchOn(this, on);
                Torch.apply(this);
                TorchTile.refreshIfListening();
                TileWarmup.poke(this, TorchTile.class);
                break;
        }
    }

    private void onSliderChange(int progress) {
        switch (feature) {
            case SCREEN: {
                float alpha = (95 - progress) / 100f;
                if (Prefs.screenAlpha(this) != alpha) {
                    Prefs.setScreenAlpha(this, alpha);
                    if (progress < 95 && !Prefs.screenOn(this)) {
                        Prefs.setScreenOn(this, true);
                        toggle.setChecked(true);
                    }
                    NightService.refreshIfRunning();
                    ScreenTile.refreshIfListening();
                    TileWarmup.poke(this, ScreenTile.class);
                }
                break;
            }
            case VOLUME: {
                float db = progress * 0.5f - 20f;
                if (Prefs.volumeDb(this) != db) {
                    Prefs.setVolumeDb(this, db);
                    if (db != 0f && !Prefs.volumeOn(this)) {
                        Prefs.setVolumeOn(this, true);
                        toggle.setChecked(true);
                    }
                    NightService.refreshIfRunning();
                    VolumeTile.refreshIfListening();
                    TileWarmup.poke(this, VolumeTile.class);
                }
                break;
            }
            case TORCH: {
                int level = progress + 1;
                if (Prefs.torchLevel(this) != level) {
                    Prefs.setTorchLevel(this, level);
                    if (!Prefs.torchOn(this)) {
                        Prefs.setTorchOn(this, true);
                        toggle.setChecked(true);
                    }
                    Torch.apply(this);
                    TorchTile.refreshIfListening();
                    TileWarmup.poke(this, TorchTile.class);
                }
                break;
            }
        }
        updateValueLabel();
    }

    private void updateValueLabel() {
        switch (feature) {
            case SCREEN:
                value.setText((95 - slider.getProgress()) + "% dim");
                break;
            case VOLUME:
                value.setText(String.format(Locale.US, "%.1f dB", slider.getProgress() * 0.5f - 20f));
                break;
            case TORCH:
                value.setText("level " + (slider.getProgress() + 1) + " / " + (slider.getMax() + 1));
                break;
        }
    }

    private void openFullApp() {
        Intent i = new Intent(this, MainActivity.class);
        i.setAction(getIntent().getAction());
        Parcelable comp = getIntent().getParcelableExtra(Intent.EXTRA_COMPONENT_NAME);
        if (comp != null) i.putExtra(Intent.EXTRA_COMPONENT_NAME, comp);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }
}
