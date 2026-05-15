package com.example.night

import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import com.example.night.databinding.ActivityMainBinding

class MainActivity : Activity() {

    private lateinit var b: ActivityMainBinding
    private val mainHandler = Handler(Looper.getMainLooper())

    private val prefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> syncFromPrefs() }

    private val brightnessModeObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            syncAutoBrightness()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.torchSlider.max = (Torch.maxLevel(this).coerceAtLeast(1) - 1).coerceAtLeast(0)

        syncFromPrefs()

        b.volumeSwitch.setOnCheckedChangeListener { _, on ->
            b.volumeSlider.isEnabled = on
            if (Prefs.volumeOn(this) == on) return@setOnCheckedChangeListener
            Prefs.setVolumeOn(this, on)
            NightService.refreshIfRunning()
        }
        b.screenSwitch.setOnCheckedChangeListener { _, on ->
            b.screenSlider.isEnabled = on
            if (Prefs.screenOn(this) == on) return@setOnCheckedChangeListener
            Prefs.setScreenOn(this, on)
            NightService.refreshIfRunning()
        }
        b.torchSwitch.setOnCheckedChangeListener { _, on ->
            b.torchSlider.isEnabled = on && TorchTile.available
            if (Prefs.torchOn(this) == on) return@setOnCheckedChangeListener
            Prefs.setTorchOn(this, on)
            Torch.apply(this)
            TorchTile.refreshIfListening()
        }
        b.autoBrightnessSwitch.setOnCheckedChangeListener { _, on ->
            if (effectiveAutoBrightness() == on) return@setOnCheckedChangeListener
            if (!Settings.System.canWrite(this)) {
                b.autoBrightnessSwitch.isChecked = !on
                return@setOnCheckedChangeListener
            }
            if (NightService.pendingAutoBrightness() != null) {
                NightService.onAutoBrightnessChanged(on)
            } else {
                Settings.System.putInt(
                    contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    if (on) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                    else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
            }
            AutoBrightnessTile.refreshIfListening()
        }

        b.volumeSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                val v = progress * 0.5f - 20f
                if (Prefs.volumeDb(this@MainActivity) == v) {
                    updateLabels(); return
                }
                Prefs.setVolumeDb(this@MainActivity, v)
                if (v != 0f && !Prefs.volumeOn(this@MainActivity)) {
                    Prefs.setVolumeOn(this@MainActivity, true)
                    b.volumeSwitch.isChecked = true
                }
                NightService.refreshIfRunning()
                updateLabels()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        b.screenSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                val alpha = (95 - progress) / 100f
                if (Prefs.screenAlpha(this@MainActivity) == alpha) {
                    updateLabels(); return
                }
                Prefs.setScreenAlpha(this@MainActivity, alpha)
                if (progress < 95 && !Prefs.screenOn(this@MainActivity)) {
                    Prefs.setScreenOn(this@MainActivity, true)
                    b.screenSwitch.isChecked = true
                }
                NightService.refreshIfRunning()
                updateLabels()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        b.torchSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                val level = (progress + 1).coerceAtLeast(1)
                if (Prefs.torchLevel(this@MainActivity) == level) {
                    updateLabels(); return
                }
                Prefs.setTorchLevel(this@MainActivity, level)
                Prefs.setTorchOn(this@MainActivity, true)
                if (!b.torchSwitch.isChecked) b.torchSwitch.isChecked = true
                Torch.apply(this@MainActivity)
                TorchTile.refreshIfListening()
                updateLabels()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })

        b.enableButton.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        b.appInfoButton.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }
        b.writeSettingsButton.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }

        b.addTilesButton.setOnClickListener { promptForTiles(reportResults = true) }

        if (!Prefs.tilesPrompted(this)) {
            Prefs.setTilesPrompted(this, true)
            promptForTiles()
        }

        b.addTilesButton.visibility =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) View.VISIBLE else View.GONE
    }

    private fun promptForTiles(reportResults: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val sbm = getSystemService(StatusBarManager::class.java) ?: return
        val tiles = listOf(
            Triple(VolumeTile::class.java, "Night volume", R.drawable.ic_tile_volume),
            Triple(ScreenTile::class.java, "Night screen", R.drawable.ic_tile_screen),
            Triple(AutoBrightnessTile::class.java, "Auto brightness", R.drawable.ic_tile_autobrightness),
            Triple(TorchTile::class.java, "Night torch", R.drawable.ic_tile_torch),
        )
        requestTilesSequentially(sbm, tiles, 0, mutableListOf(), reportResults)
    }

    private fun requestTilesSequentially(
        sbm: StatusBarManager,
        tiles: List<Triple<Class<*>, String, Int>>,
        i: Int,
        results: MutableList<Pair<String, Int>>,
        reportResults: Boolean
    ) {
        if (i >= tiles.size) {
            if (reportResults) showTileResults(results)
            return
        }
        val (cls, label, iconRes) = tiles[i]
        sbm.requestAddTileService(
            ComponentName(this, cls),
            label,
            Icon.createWithResource(this, iconRes),
            { r -> mainHandler.post(r) },
            { result ->
                results.add(label to result)
                requestTilesSequentially(sbm, tiles, i + 1, results, reportResults)
            }
        )
    }

    private fun showTileResults(results: List<Pair<String, Int>>) {
        val added = results.count { it.second == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED }
        val alreadyAdded = results.count { it.second == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED }
        val notAdded = results.count { it.second == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED }
        val msg = when {
            added == results.size -> "All tiles added"
            alreadyAdded == results.size -> "All tiles already in Quick Settings"
            notAdded == results.size -> "No tiles added"
            else -> "Added $added, already present $alreadyAdded, skipped $notAdded"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        TileWarmup.pokeAll(this)
        b.permissionCard.visibility =
            if (isAccessibilityEnabled()) View.GONE else View.VISIBLE
        b.writeSettingsCard.visibility =
            if (Settings.System.canWrite(this)) View.GONE else View.VISIBLE
        getSharedPreferences("night", MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(prefsListener)
        contentResolver.registerContentObserver(
            Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE),
            false,
            brightnessModeObserver
        )
        syncFromPrefs()
    }

    override fun onPause() {
        super.onPause()
        getSharedPreferences("night", MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(prefsListener)
        contentResolver.unregisterContentObserver(brightnessModeObserver)
    }

    private fun systemAutoBrightness(): Boolean = runCatching {
        Settings.System.getInt(
            contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }.getOrDefault(false)

    private fun effectiveAutoBrightness(): Boolean =
        NightService.pendingAutoBrightness() ?: systemAutoBrightness()

    private fun syncAutoBrightness() {
        val auto = effectiveAutoBrightness()
        if (b.autoBrightnessSwitch.isChecked != auto) b.autoBrightnessSwitch.isChecked = auto
    }

    private fun syncFromPrefs() {
        b.volumeSwitch.isChecked = Prefs.volumeOn(this)
        b.screenSwitch.isChecked = Prefs.screenOn(this)
        b.torchSwitch.isChecked = Prefs.torchOn(this)
        syncAutoBrightness()
        val torchAvailable = TorchTile.available
        b.torchSwitch.isEnabled = torchAvailable
        b.volumeSlider.isEnabled = Prefs.volumeOn(this)
        b.screenSlider.isEnabled = Prefs.screenOn(this)
        b.torchSlider.isEnabled = torchAvailable && Prefs.torchOn(this)

        val volumeProgress = ((Prefs.volumeDb(this).coerceIn(-20f, 0f) + 20f) * 2f).toInt()
        if (b.volumeSlider.progress != volumeProgress) b.volumeSlider.progress = volumeProgress

        val screenProgress = kotlin.math.round(
            (95f - Prefs.screenAlpha(this) * 100f).coerceIn(0f, 95f)
        ).toInt()
        if (b.screenSlider.progress != screenProgress) b.screenSlider.progress = screenProgress

        val torchProgress = (Prefs.torchLevel(this) - 1).coerceIn(0, b.torchSlider.max)
        if (b.torchSlider.progress != torchProgress) b.torchSlider.progress = torchProgress

        updateLabels()
    }

    private fun updateLabels() {
        val volumeDb = b.volumeSlider.progress * 0.5f - 20f
        b.volumeLabel.text = "%.1f dB".format(volumeDb)
        b.screenLabel.text = "${95 - b.screenSlider.progress}% dim"
        b.torchLabel.text = "level ${b.torchSlider.progress + 1} / ${b.torchSlider.max + 1}"
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = "$packageName/${NightService::class.java.name}"
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(":").any { it.equals(expected, ignoreCase = true) }
    }
}
