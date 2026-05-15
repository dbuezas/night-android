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
import android.widget.Button
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var permissionCard: View
    private lateinit var writeSettingsCard: View
    private lateinit var enableButton: Button
    private lateinit var appInfoButton: Button
    private lateinit var writeSettingsButton: Button
    private lateinit var addTilesButton: Button
    private lateinit var volumeSwitch: Switch
    private lateinit var screenSwitch: Switch
    private lateinit var torchSwitch: Switch
    private lateinit var autoBrightnessSwitch: Switch
    private lateinit var volumeSlider: SeekBar
    private lateinit var screenSlider: SeekBar
    private lateinit var torchSlider: SeekBar
    private lateinit var volumeLabel: TextView
    private lateinit var screenLabel: TextView
    private lateinit var torchLabel: TextView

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
        setContentView(R.layout.activity_main)

        permissionCard = findViewById(R.id.permissionCard)
        writeSettingsCard = findViewById(R.id.writeSettingsCard)
        enableButton = findViewById(R.id.enableButton)
        appInfoButton = findViewById(R.id.appInfoButton)
        writeSettingsButton = findViewById(R.id.writeSettingsButton)
        addTilesButton = findViewById(R.id.addTilesButton)
        volumeSwitch = findViewById(R.id.volumeSwitch)
        screenSwitch = findViewById(R.id.screenSwitch)
        torchSwitch = findViewById(R.id.torchSwitch)
        autoBrightnessSwitch = findViewById(R.id.autoBrightnessSwitch)
        volumeSlider = findViewById(R.id.volumeSlider)
        screenSlider = findViewById(R.id.screenSlider)
        torchSlider = findViewById(R.id.torchSlider)
        volumeLabel = findViewById(R.id.volumeLabel)
        screenLabel = findViewById(R.id.screenLabel)
        torchLabel = findViewById(R.id.torchLabel)

        torchSlider.max = (Torch.maxLevel(this).coerceAtLeast(1) - 1).coerceAtLeast(0)

        syncFromPrefs()

        volumeSwitch.setOnCheckedChangeListener { _, on ->
            volumeSlider.isEnabled = on
            if (Prefs.volumeOn(this) == on) return@setOnCheckedChangeListener
            Prefs.setVolumeOn(this, on)
            NightService.refreshIfRunning()
        }
        screenSwitch.setOnCheckedChangeListener { _, on ->
            screenSlider.isEnabled = on
            if (Prefs.screenOn(this) == on) return@setOnCheckedChangeListener
            Prefs.setScreenOn(this, on)
            NightService.refreshIfRunning()
        }
        torchSwitch.setOnCheckedChangeListener { _, on ->
            torchSlider.isEnabled = on && TorchTile.available
            if (Prefs.torchOn(this) == on) return@setOnCheckedChangeListener
            Prefs.setTorchOn(this, on)
            Torch.apply(this)
            TorchTile.refreshIfListening()
        }
        autoBrightnessSwitch.setOnCheckedChangeListener { _, on ->
            if (effectiveAutoBrightness() == on) return@setOnCheckedChangeListener
            if (!Settings.System.canWrite(this)) {
                autoBrightnessSwitch.isChecked = !on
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

        volumeSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                val v = progress * 0.5f - 20f
                if (Prefs.volumeDb(this@MainActivity) == v) { updateLabels(); return }
                Prefs.setVolumeDb(this@MainActivity, v)
                if (v != 0f && !Prefs.volumeOn(this@MainActivity)) {
                    Prefs.setVolumeOn(this@MainActivity, true)
                    volumeSwitch.isChecked = true
                }
                NightService.refreshIfRunning()
                updateLabels()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        screenSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                val alpha = (95 - progress) / 100f
                if (Prefs.screenAlpha(this@MainActivity) == alpha) { updateLabels(); return }
                Prefs.setScreenAlpha(this@MainActivity, alpha)
                if (progress < 95 && !Prefs.screenOn(this@MainActivity)) {
                    Prefs.setScreenOn(this@MainActivity, true)
                    screenSwitch.isChecked = true
                }
                NightService.refreshIfRunning()
                updateLabels()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        torchSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                val level = (progress + 1).coerceAtLeast(1)
                if (Prefs.torchLevel(this@MainActivity) == level) { updateLabels(); return }
                Prefs.setTorchLevel(this@MainActivity, level)
                Prefs.setTorchOn(this@MainActivity, true)
                if (!torchSwitch.isChecked) torchSwitch.isChecked = true
                Torch.apply(this@MainActivity)
                TorchTile.refreshIfListening()
                updateLabels()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })

        enableButton.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        appInfoButton.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }
        writeSettingsButton.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }

        addTilesButton.setOnClickListener { promptForTiles(reportResults = true) }

        if (!Prefs.tilesPrompted(this)) {
            Prefs.setTilesPrompted(this, true)
            promptForTiles()
        }

        addTilesButton.visibility =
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
        permissionCard.visibility =
            if (isAccessibilityEnabled()) View.GONE else View.VISIBLE
        writeSettingsCard.visibility =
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
        if (autoBrightnessSwitch.isChecked != auto) autoBrightnessSwitch.isChecked = auto
    }

    private fun syncFromPrefs() {
        volumeSwitch.isChecked = Prefs.volumeOn(this)
        screenSwitch.isChecked = Prefs.screenOn(this)
        torchSwitch.isChecked = Prefs.torchOn(this)
        syncAutoBrightness()
        val torchAvailable = TorchTile.available
        torchSwitch.isEnabled = torchAvailable
        volumeSlider.isEnabled = Prefs.volumeOn(this)
        screenSlider.isEnabled = Prefs.screenOn(this)
        torchSlider.isEnabled = torchAvailable && Prefs.torchOn(this)

        val volumeProgress = ((Prefs.volumeDb(this).coerceIn(-20f, 0f) + 20f) * 2f).toInt()
        if (volumeSlider.progress != volumeProgress) volumeSlider.progress = volumeProgress

        val screenProgress = kotlin.math.round(
            (95f - Prefs.screenAlpha(this) * 100f).coerceIn(0f, 95f)
        ).toInt()
        if (screenSlider.progress != screenProgress) screenSlider.progress = screenProgress

        val torchProgress = (Prefs.torchLevel(this) - 1).coerceIn(0, torchSlider.max)
        if (torchSlider.progress != torchProgress) torchSlider.progress = torchProgress

        updateLabels()
    }

    private fun updateLabels() {
        val volumeDb = volumeSlider.progress * 0.5f - 20f
        volumeLabel.text = "%.1f dB".format(volumeDb)
        screenLabel.text = "${95 - screenSlider.progress}% dim"
        torchLabel.text = "level ${torchSlider.progress + 1} / ${torchSlider.max + 1}"
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = "$packageName/${NightService::class.java.name}"
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(":").any { it.equals(expected, ignoreCase = true) }
    }
}
