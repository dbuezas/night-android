package com.example.night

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
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.night.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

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

        b.torchSlider.valueTo = Torch.maxLevel(this).coerceAtLeast(1).toFloat()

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

        b.volumeSlider.addOnChangeListener { _, v, _ ->
            if (Prefs.volumeDb(this) == v) return@addOnChangeListener
            Prefs.setVolumeDb(this, v)
            if (v != 0f && !Prefs.volumeOn(this)) {
                Prefs.setVolumeOn(this, true)
                b.volumeSwitch.isChecked = true
            }
            NightService.refreshIfRunning()
            updateLabels()
        }
        b.screenSlider.addOnChangeListener { _, v, _ ->
            val alpha = (95f - v) / 100f
            if (Prefs.screenAlpha(this) == alpha) return@addOnChangeListener
            Prefs.setScreenAlpha(this, alpha)
            if (v < 95f && !Prefs.screenOn(this)) {
                Prefs.setScreenOn(this, true)
                b.screenSwitch.isChecked = true
            }
            NightService.refreshIfRunning()
            updateLabels()
        }
        b.torchSlider.addOnChangeListener { _, v, _ ->
            val level = v.toInt().coerceAtLeast(1)
            if (Prefs.torchLevel(this) == level) return@addOnChangeListener
            Prefs.setTorchLevel(this, level)
            Prefs.setTorchOn(this, true)
            if (!b.torchSwitch.isChecked) b.torchSwitch.isChecked = true
            Torch.apply(this)
            TorchTile.refreshIfListening()
            updateLabels()
        }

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
        val volume = Prefs.volumeDb(this).coerceIn(-20f, 0f)
        if (b.volumeSlider.value != volume) b.volumeSlider.value = volume
        val screen = (95f - Prefs.screenAlpha(this) * 100f).coerceIn(0f, 95f)
            .let { kotlin.math.round(it) }
        if (b.screenSlider.value != screen) b.screenSlider.value = screen
        val torch = Prefs.torchLevel(this).toFloat().coerceIn(1f, b.torchSlider.valueTo)
        if (b.torchSlider.value != torch) b.torchSlider.value = torch
        updateLabels()
    }

    private fun updateLabels() {
        b.volumeLabel.text = "%.1f dB".format(b.volumeSlider.value)
        b.screenLabel.text = "${(95 - b.screenSlider.value.toInt())}% dim"
        b.torchLabel.text = "level ${b.torchSlider.value.toInt()} / ${b.torchSlider.valueTo.toInt()}"
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = "$packageName/${NightService::class.java.name}"
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(":").any { it.equals(expected, ignoreCase = true) }
    }
}
