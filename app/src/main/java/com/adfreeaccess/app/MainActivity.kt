package com.adfreeaccess.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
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
import java.io.IOException
import java.util.Locale

/** The settings screen. Big text, big buttons, plain words. */
class MainActivity : BaseActivity() {

    private lateinit var prefs: Prefs
    private lateinit var stats: Stats

    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var btnTurnOn: Button
    private lateinit var setupHelp: View
    private lateinit var keepHelp: View
    private lateinit var reportStatus: TextView
    private val handler = Handler(Looper.getMainLooper())
    /** The service needs a moment to start after the app opens; do not call it "stopped" before this. */
    private var graceUntil = 0L
    private val refresh = Runnable { updateStatus() }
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

        keepHelp = findViewById(R.id.keep_help)
        reportStatus = findViewById(R.id.report_status)

        btnTurnOn.setOnClickListener { openAccessibilitySettings() }
        findViewById<Button>(R.id.btn_app_info).setOnClickListener { openAppInfo() }
        findViewById<Button>(R.id.btn_app_info_keep).setOnClickListener { openAppInfo() }
        findViewById<Button>(R.id.btn_keep_running).setOnClickListener { askToKeepRunning() }
        findViewById<Button>(R.id.btn_demo_reels).setOnClickListener {
            startActivity(Intent(this, DemoReelsActivity::class.java))
        }
        findViewById<Button>(R.id.btn_report_start).setOnClickListener { startReport() }
        findViewById<Button>(R.id.btn_report_share).setOnClickListener { shareReport() }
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
        bindSwitch(R.id.switch_video_hide, prefs.hideVideoAds) { prefs.hideVideoAds = it }
        bindSwitch(R.id.switch_premium, prefs.closePremiumPopups) { prefs.closePremiumPopups = it }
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
        graceUntil = SystemClock.uptimeMillis() + START_GRACE_MS
        updateStatus()
        updateStats()
        refreshAppLabels()
        updateReportStatus()
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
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
        val starting = serviceOn && !ServiceState.running && SystemClock.uptimeMillis() < graceUntil
        handler.removeCallbacks(refresh)
        if (starting) handler.postDelayed(refresh, START_GRACE_MS + 100)
        btnTurnOn.setText(R.string.btn_turn_on)
        val stopped = serviceOn && !ServiceState.running && !starting
        // Android's "may this app keep running?" question, until the user has said yes.
        val askBattery = serviceOn && !ignoresBatterySaving()
        // Phones known to stop background apps unless "Autostart" is switched on for them.
        val askAutostart = serviceOn && (askBattery || stopped) &&
            Build.MANUFACTURER.lowercase(Locale.ROOT) in STRICT_MAKERS
        keepHelp.visibility = if (askBattery || askAutostart) View.VISIBLE else View.GONE
        for (id in intArrayOf(R.id.keep_text, R.id.btn_keep_running)) {
            findViewById<View>(id).visibility = if (askBattery) View.VISIBLE else View.GONE
        }
        for (id in intArrayOf(R.id.autostart_text, R.id.btn_app_info_keep)) {
            findViewById<View>(id).visibility = if (askAutostart) View.VISIBLE else View.GONE
        }
        when {
            !serviceOn -> {
                statusTitle.setText(R.string.status_off_title)
                statusTitle.setTextColor(getColor(R.color.status_off))
                statusDetail.setText(R.string.status_off_detail)
                btnTurnOn.visibility = View.VISIBLE
                setupHelp.visibility = View.VISIBLE
                switchEnabled.visibility = View.GONE
            }
            stopped -> {
                // Switched on in Android's settings, but the phone has shut it down.
                statusTitle.setText(R.string.status_stopped_title)
                statusTitle.setTextColor(getColor(R.color.status_off))
                statusDetail.setText(R.string.status_stopped_detail)
                btnTurnOn.setText(R.string.btn_restart)
                btnTurnOn.visibility = View.VISIBLE
                setupHelp.visibility = View.GONE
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

    /** Goes straight to Android's switch for this app. What the permission is for is explained on the card. */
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

    private fun ignoresBatterySaving(): Boolean =
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true

    /**
     * Shows Android's own question "Let this app always run in the background?". An ad remover
     * that the phone stops after a few minutes is of no use to the people it is made for.
     */
    @SuppressLint("BatteryLife")
    private fun askToKeepRunning() {
        val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        for (intent in listOf(ask, list)) {
            try {
                startActivity(intent)
                return
            } catch (e: ActivityNotFoundException) {
                // try the next one
            } catch (e: SecurityException) {
                // try the next one
            }
        }
        openAppInfo()
    }

    // ---- Problem report ----

    private fun startReport() {
        if (!AccessUtils.isServiceEnabled(this) || !ServiceState.running) {
            reportStatus.setText(R.string.report_needs_service)
            return
        }
        Diagnostics.start()
        updateReportStatus()
        Toast.makeText(this, R.string.report_recording, Toast.LENGTH_LONG).show()
    }

    private fun updateReportStatus() {
        val count = Diagnostics.screenCount
        reportStatus.text = when {
            count > 0 -> getString(R.string.report_ready, count)
            Diagnostics.isRecording -> getString(R.string.report_recording)
            else -> ""
        }
        reportStatus.visibility = if (reportStatus.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun shareReport() {
        if (Diagnostics.screenCount == 0) {
            reportStatus.setText(R.string.report_empty)
            reportStatus.visibility = View.VISIBLE
            return
        }
        try {
            ReportProvider.file(this).writeText(Diagnostics.report(this, prefs.snapshot(), stats))
            val uri = ReportProvider.uri(this)
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.app_name))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri(ReportProvider.FILE_NAME, uri)
            startActivity(Intent.createChooser(send, getString(R.string.btn_report_share)))
        } catch (e: IOException) {
            Toast.makeText(this, R.string.report_failed, Toast.LENGTH_LONG).show()
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.report_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val START_GRACE_MS = 2500L
        val STRICT_MAKERS = setOf(
            "xiaomi", "redmi", "poco", "huawei", "honor", "oppo", "realme", "vivo", "oneplus",
            "meizu", "asus", "tecno", "infinix", "itel", "letv", "lenovo"
        )
    }
}
