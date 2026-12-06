package com.adfreeaccess.app

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.adfreeaccess.app.core.Mode

/** The settings screen. Big text, big buttons, plain words. */
class MainActivity : BaseActivity() {

    private lateinit var prefs: Prefs
    private lateinit var stats: Stats

    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var btnTurnOn: Button
    private lateinit var setupHelp: View
    private lateinit var switchEnabled: Switch
    private lateinit var statsToday: TextView
    private lateinit var statsTotal: TextView
    private lateinit var appsContainer: LinearLayout
    private val appSwitches = ArrayList<Pair<SupportedApp, Switch>>()

    private val statsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        runOnUiThread { updateStats() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        fitSystemBars(findViewById(R.id.scroll))
        prefs = Prefs(this)
        stats = Stats(this)

        statusTitle = findViewById(R.id.status_title)
        statusDetail = findViewById(R.id.status_detail)
        btnTurnOn = findViewById(R.id.btn_turn_on)
        setupHelp = findViewById(R.id.setup_help)
        switchEnabled = findViewById(R.id.switch_enabled)
        statsToday = findViewById(R.id.stats_today)
        statsTotal = findViewById(R.id.stats_total)
        appsContainer = findViewById(R.id.apps_container)

        btnTurnOn.setOnClickListener { showDisclosure() }
        findViewById<Button>(R.id.btn_app_info).setOnClickListener { openAppInfo() }
        findViewById<TextView>(R.id.restricted_help).visibility =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btn_demo).setOnClickListener {
            startActivity(Intent(this, DemoFeedActivity::class.java))
        }

        switchEnabled.isChecked = prefs.enabled
        switchEnabled.setOnCheckedChangeListener { _, checked ->
            prefs.enabled = checked
            updateStatus()
        }

        val radioSkip = findViewById<RadioButton>(R.id.radio_skip)
        val radioCover = findViewById<RadioButton>(R.id.radio_cover)
        if (prefs.mode == Mode.COVER) radioCover.isChecked = true else radioSkip.isChecked = true
        radioSkip.setOnCheckedChangeListener { _, checked -> if (checked) prefs.mode = Mode.SKIP }
        radioCover.setOnCheckedChangeListener { _, checked -> if (checked) prefs.mode = Mode.COVER }

        bindSwitch(R.id.switch_announce, prefs.announce) { prefs.announce = it }
        bindSwitch(R.id.switch_vibrate, prefs.vibrate) { prefs.vibrate = it }
        bindSwitch(R.id.switch_video, prefs.autoSkipVideoAds) { prefs.autoSkipVideoAds = it }
        bindSwitch(R.id.switch_paid, prefs.includePaidPartnership) { prefs.includePaidPartnership = it }
        bindSwitch(R.id.switch_large_text, prefs.extraLargeText) {
            prefs.extraLargeText = it
            recreate()
        }

        buildAppSwitches()

        val editWords = findViewById<EditText>(R.id.edit_words)
        editWords.setText(prefs.customWordsRaw)
        findViewById<Button>(R.id.btn_save_words).setOnClickListener {
            prefs.customWordsRaw = editWords.text.toString()
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(editWords.windowToken, 0)
            Toast.makeText(this, R.string.words_saved, Toast.LENGTH_SHORT).show()
        }

        findViewById<TextView>(R.id.version).text = getString(R.string.version, BuildConfig.VERSION_NAME)
    }

    override fun onResume() {
        super.onResume()
        stats.sp.registerOnSharedPreferenceChangeListener(statsListener)
        switchEnabled.isChecked = prefs.enabled
        updateStatus()
        updateStats()
        refreshAppLabels()
    }

    override fun onPause() {
        stats.sp.unregisterOnSharedPreferenceChangeListener(statsListener)
        super.onPause()
    }

    private fun bindSwitch(id: Int, initial: Boolean, onChange: (Boolean) -> Unit) {
        val view = findViewById<Switch>(id)
        view.isChecked = initial
        view.setOnCheckedChangeListener { _, checked -> onChange(checked) }
    }

    private fun buildAppSwitches() {
        appsContainer.removeAllViews()
        appSwitches.clear()
        for (app in SupportedApps.ALL) {
            val switch = Switch(this).apply {
                setTextAppearance(R.style.BigSwitchText)
                minHeight = dp(64)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                isChecked = prefs.isAppEnabled(app)
                setOnCheckedChangeListener { _, checked -> prefs.setAppEnabled(app, checked) }
            }
            appsContainer.addView(
                switch,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            )
            appSwitches += app to switch
        }
        refreshAppLabels()
    }

    private fun refreshAppLabels() {
        for ((app, switch) in appSwitches) {
            switch.text = if (app.packages.any(::isInstalled)) app.name else getString(R.string.app_not_installed, app.name)
        }
    }

    private fun isInstalled(packageName: String): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private fun updateStatus() {
        val serviceOn = AccessUtils.isServiceEnabled(this)
        when {
            !serviceOn -> {
                statusTitle.setText(R.string.status_off_title)
                statusTitle.setTextColor(getColor(R.color.status_off))
                statusDetail.setText(R.string.status_off_detail)
                btnTurnOn.visibility = View.VISIBLE
                setupHelp.visibility = View.VISIBLE
                switchEnabled.visibility = View.GONE
            }
            !prefs.enabled -> {
                statusTitle.setText(R.string.status_paused_title)
                statusTitle.setTextColor(getColor(R.color.status_paused))
                statusDetail.setText(R.string.status_paused_detail)
                btnTurnOn.visibility = View.GONE
                setupHelp.visibility = View.GONE
                switchEnabled.visibility = View.VISIBLE
            }
            else -> {
                statusTitle.setText(R.string.status_on_title)
                statusTitle.setTextColor(getColor(R.color.status_on))
                statusDetail.setText(R.string.status_on_detail)
                btnTurnOn.visibility = View.GONE
                setupHelp.visibility = View.GONE
                switchEnabled.visibility = View.VISIBLE
            }
        }
    }

    private fun updateStats() {
        statsToday.text = getString(R.string.stats_today, stats.today())
        statsTotal.text = getString(R.string.stats_total, stats.total())
    }

    /** Explains clearly what the permission is for before sending the user to Android's settings. */
    private fun showDisclosure() {
        AlertDialog.Builder(this)
            .setTitle(R.string.disclosure_title)
            .setMessage(R.string.disclosure_body)
            .setPositiveButton(R.string.disclosure_ok) { _, _ -> openAccessibilitySettings() }
            .setNegativeButton(R.string.disclosure_cancel, null)
            .show()
    }

    private fun openAccessibilitySettings() {
        // Try to open our own entry directly; fall back to the general accessibility list.
        val details = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            .putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(this, AdBlockService::class.java).flattenToString())
        val general = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        for (intent in listOf(details, general)) {
            try {
                startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: ActivityNotFoundException) {
                // try the next one
            } catch (e: SecurityException) {
                // try the next one
            }
        }
        Toast.makeText(this, R.string.open_settings_failed, Toast.LENGTH_LONG).show()
    }

    private fun openAppInfo() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            )
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.open_settings_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
