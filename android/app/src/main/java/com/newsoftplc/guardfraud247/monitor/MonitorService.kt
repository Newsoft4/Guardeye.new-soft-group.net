package com.newsoftplc.guardfraud247.monitor

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Display
import androidx.core.content.ContextCompat
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.core.FakeKind
import com.newsoftplc.guardfraud247.core.Matcher
import com.newsoftplc.guardfraud247.data.AlertType
import com.newsoftplc.guardfraud247.data.Prefs
import com.newsoftplc.guardfraud247.data.RiskRepository
import com.newsoftplc.guardfraud247.scan.DeviceHealth
import com.newsoftplc.guardfraud247.scan.PermissionAudit
import com.newsoftplc.guardfraud247.scan.Scanner
import com.newsoftplc.guardfraud247.shield.Shield
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Background watch (spec 3.4). Alerts the owner when:
 *  - an app on the risk list or a fake app is installed,
 *  - an app gains accessibility, device-admin, notification-reading or overlay access,
 *  - developer options or USB / wireless debugging is switched on,
 *  - casting or an external display starts.
 * It also completes the anti-scam delays and fetches the daily risk-list update.
 */
class MonitorService : Service() {

    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var ticks = 0
    private var started = false

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pkg = intent.data?.schemeSpecificPart ?: return
            when (intent.action) {
                Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REPLACED -> worker.execute { runCatching { onPackageInstalled(pkg) } }
                Intent.ACTION_PACKAGE_REMOVED ->
                    if (!intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) worker.execute { runCatching { Shield.apply(this@MonitorService) } }
            }
        }
    }

    private val settingsCheck = Runnable { worker.execute { runCatching { checkSettings(includeSlowChecks = false) } } }

    private val settingsObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            handler.removeCallbacks(settingsCheck)
            handler.postDelayed(settingsCheck, 1_000L) // several settings often change together
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) return
            val now = System.currentTimeMillis()
            if (now - Prefs.lastAlertAt("casting") < 60_000L) return
            Prefs.setLastAlertAt("casting", now)
            val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val display = dm.getDisplay(displayId)
            val rawName = display?.name?.trim().orEmpty()
            // A display with no name is almost always one created by software (screen capture, mirroring,
            // remote-control tools); a TV or monitor announces its name.
            val name = if (rawName.isEmpty()) getString(R.string.fp_display_unnamed) else rawName
            val kind = when {
                display == null -> getString(R.string.unknown)
                display.flags and Display.FLAG_PRESENTATION != 0 && display.flags and Display.FLAG_PRIVATE != 0 -> getString(R.string.fp_display_kind_private)
                display.flags and Display.FLAG_PRESENTATION != 0 -> getString(R.string.fp_display_kind_presentation)
                else -> getString(R.string.fp_display_kind_other)
            }
            val size = display?.mode?.let { "${it.physicalWidth} x ${it.physicalHeight}" } ?: getString(R.string.unknown)
            val inCall = Alerts.inCall(this@MonitorService)
            worker.execute {
                runCatching { Alerts.raise(
                    this@MonitorService, AlertType.CASTING,
                    getString(R.string.alert_casting_title), getString(R.string.alert_casting_body),
                    details = mapOf(
                        getString(R.string.fp_display) to name,
                        getString(R.string.fp_display_kind) to kind,
                        getString(R.string.fp_display_size) to size,
                        getString(R.string.fp_on_call) to getString(if (inCall) R.string.yes else R.string.no),
                    ),
                    scamWarning = inCall,
                ) }
            }
        }
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {}
    }

    private val tick = object : Runnable {
        override fun run() {
            ticks++
            val slow = ticks % SLOW_EVERY_TICKS == 0
            worker.execute {
                runCatching {
                    Shield.completeOffIfDue(this@MonitorService)
                    Shield.completeTrustIfDue(this@MonitorService)
                    checkSettings(includeSlowChecks = slow)
                    if (slow && RiskRepository.update(this@MonitorService)) rescanAfterListUpdate()
                    if (slow) runCatching { com.newsoftplc.guardfraud247.community.ScamReports.refreshIfStale(this@MonitorService) }
                }
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val n = Alerts.statusNotification(this, getString(R.string.monitor_title), getString(R.string.monitor_text))
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIFICATION_ID, n)
        } catch (e: Exception) {
            // Android refused a background start. The watch resumes when Guard Eye is next opened.
            stopSelf()
            return
        }
        started = true

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(this, packageReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        val cr = contentResolver
        cr.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, settingsObserver)
        cr.registerContentObserver(Settings.Secure.getUriFor("enabled_notification_listeners"), false, settingsObserver)
        cr.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ADB_ENABLED), false, settingsObserver)
        cr.registerContentObserver(Settings.Global.getUriFor(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED), false, settingsObserver)
        cr.registerContentObserver(Settings.Global.getUriFor("adb_wifi_enabled"), false, settingsObserver)

        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(displayListener, handler)
        (getSystemService(Context.AUDIO_SERVICE) as AudioManager).registerAudioRecordingCallback(recordingCallback, handler)

        worker.execute { runCatching { checkSettings(includeSlowChecks = true) } }
        handler.postDelayed(tick, TICK_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (started) {
            runCatching { unregisterReceiver(packageReceiver) }
            contentResolver.unregisterContentObserver(settingsObserver)
            runCatching { (getSystemService(Context.AUDIO_SERVICE) as AudioManager).unregisterAudioRecordingCallback(recordingCallback) }
            (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displayListener)
        }
        worker.shutdown()
        super.onDestroy()
    }

    private fun onPackageInstalled(pkg: String) {
        if (pkg == packageName) return
        val app = Scanner.installedApp(this, pkg) ?: return
        val list = RiskRepository.current(this)
        val inCall = Alerts.inCall(this)
        val version = runCatching { packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull() ?: ""
        val base = linkedMapOf(
            getString(R.string.fp_app) to app.label,
            getString(R.string.fp_package) to app.pkg,
            getString(R.string.fp_version) to version,
            getString(R.string.fp_installed_from) to Scanner.installerName(app.installer),
            getString(R.string.fp_signature) to (app.certSha256.firstOrNull() ?: getString(R.string.unknown)),
            getString(R.string.fp_during_call) to getString(if (inCall) R.string.yes else R.string.no),
        )

        Matcher.findRisky(listOf(app), list).firstOrNull()?.let { f ->
            if (pkg in Prefs.trusted) return@let
            val lang = resources.configuration.locales[0].language
            Alerts.raise(
                this, AlertType.RISKY_INSTALL,
                getString(R.string.alert_risky_title, app.label),
                f.entry.reasonFor(lang) + " " + getString(R.string.alert_risky_advice),
                pkg = pkg,
                details = base + (getString(R.string.fp_action) to
                    getString(if (f.entry.block && Prefs.shieldWanted) R.string.fp_action_blocked else R.string.fp_action_alerted)),
                scamWarning = inCall,
            )
        }

        Matcher.findFakes(listOf(app), list).firstOrNull()?.let { f ->
            val body = when (f.kind) {
                FakeKind.WRONG_SIGNATURE -> getString(R.string.alert_fake_signature, f.genuine.name)
                FakeKind.SIDELOADED -> getString(R.string.alert_fake_sideloaded, f.genuine.name)
                FakeKind.IMITATES_NAME -> getString(R.string.alert_fake_name, f.genuine.name)
            }
            Alerts.raise(
                this, AlertType.FAKE_APP, getString(R.string.alert_fake_title, app.label), body, pkg = pkg,
                details = base + (getString(R.string.fp_expected_signature) to (f.genuine.certSha256.firstOrNull() ?: "")),
                scamWarning = inCall,
            )
        }
        Shield.apply(this)
    }

    private fun rescanAfterListUpdate() {
        val list = RiskRepository.current(this)
        val apps = Scanner.installedApps(this)
        val known = Prefs.known("risky") ?: emptySet()
        val found = Matcher.findRisky(apps, list).map { it.app.pkg }.toSet()
        for (pkg in found - known) onPackageInstalled(pkg)
        Prefs.setKnown("risky", found)
        Shield.apply(this)
    }

    /**
     * Call-recording guard (spec 3.12). Android reports when any app starts recording audio; it does not say which app.
     * Guard Eye never records, so a recording that starts while a call is in progress is someone else's, and the
     * owner is told at once. Recordings outside calls are ignored (voice notes, video, voice assistants).
     */
    private var recordingAlertedForThisCall = false
    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            val inCall = Alerts.inCall(this@MonitorService)
            if (!inCall) { recordingAlertedForThisCall = false; return }
            if (configs.isNullOrEmpty() || recordingAlertedForThisCall) return
            recordingAlertedForThisCall = true
            worker.execute {
                runCatching {
                    val suspects = PermissionAudit.callRecorderCapable(this@MonitorService)
                        .filter { it !in Prefs.trusted }
                        .map { Scanner.installedApp(this@MonitorService, it)?.label ?: it }
                    Alerts.raise(
                        this@MonitorService, AlertType.CALL_RECORDING,
                        getString(R.string.alert_recording_title),
                        if (suspects.isEmpty()) getString(R.string.alert_recording_body_unknown)
                        else getString(R.string.alert_recording_body, suspects.joinToString(", ")),
                        details = linkedMapOf(
                            getString(R.string.fp_during_call) to getString(R.string.yes),
                            getString(R.string.fp_recorders) to (suspects.joinToString(", ").ifEmpty { getString(R.string.fp_recorders_none) }),
                        ),
                        scamWarning = false,
                    )
                }
            }
        }
    }

    /** Compares the phone's settings with what was seen last time and alerts on anything new. */
    private fun checkSettings(includeSlowChecks: Boolean) {
        val inCall = Alerts.inCall(this)
        if (includeSlowChecks) {
            newPackages("call_recorders", PermissionAudit.callRecorderCapable(this)).forEach {
                accessAlert(AlertType.CALL_RECORDER, it, R.string.alert_callrec_title, R.string.alert_callrec_body, inCall)
            }
        }
        newPackages("accessibility", PermissionAudit.accessibilityPackages(this)).forEach {
            accessAlert(AlertType.ACCESSIBILITY, it, R.string.alert_accessibility_title, R.string.alert_accessibility_body, inCall)
        }
        newPackages("notifications", PermissionAudit.notificationListenerPackages(this)).forEach {
            accessAlert(AlertType.NOTIFICATION_ACCESS, it, R.string.alert_notif_title, R.string.alert_notif_body, false)
        }
        newPackages("admin", PermissionAudit.deviceAdminPackages(this)).forEach {
            accessAlert(AlertType.DEVICE_ADMIN, it, R.string.alert_admin_title, R.string.alert_admin_body, inCall)
        }
        if (includeSlowChecks) {
            runCatching { PermissionAudit.overlayPackages(this) }.getOrNull()?.let { now ->
                newPackages("overlay", now).forEach {
                    accessAlert(AlertType.OVERLAY, it, R.string.alert_overlay_title, R.string.alert_overlay_body, false)
                }
            }
        }
        if (turnedOn("usb_debug", DeviceHealth.usbDebugging(this))) debugAlert(R.string.alert_usb_debug_title)
        if (turnedOn("wifi_debug", DeviceHealth.wirelessDebugging(this))) debugAlert(R.string.alert_wifi_debug_title)
        if (turnedOn("dev_options", DeviceHealth.developerOptions(this)) &&
            !DeviceHealth.usbDebugging(this) && !DeviceHealth.wirelessDebugging(this)
        ) debugAlert(R.string.alert_dev_options_title)
    }

    /** Packages present now that were not present at the last check. The first check only records. */
    private fun newPackages(key: String, now: Set<String>): Set<String> {
        val before = Prefs.known(key)
        Prefs.setKnown(key, now)
        if (before == null) return emptySet()
        return (now - before).filter { it != packageName && it !in Prefs.trusted }.toSet()
    }

    private fun turnedOn(key: String, now: Boolean): Boolean {
        val before = Prefs.knownFlag(key)
        Prefs.setKnownFlag(key, now)
        return before == false && now
    }

    private fun accessAlert(type: AlertType, pkg: String, titleRes: Int, bodyRes: Int, scamWarning: Boolean) {
        val app = Scanner.installedApp(this, pkg)
        val label = app?.label ?: pkg
        Alerts.raise(
            this, type, getString(titleRes, label), getString(bodyRes), pkg = pkg,
            details = linkedMapOf(
                getString(R.string.fp_app) to label,
                getString(R.string.fp_package) to pkg,
                getString(R.string.fp_installed_from) to Scanner.installerName(app?.installer),
            ),
            scamWarning = scamWarning,
        )
    }

    private fun debugAlert(titleRes: Int) {
        Alerts.raise(this, AlertType.DEBUGGING, getString(titleRes), getString(R.string.alert_debug_body))
    }

    companion object {
        const val NOTIFICATION_ID = 42
        private const val TICK_MS = 60_000L
        private const val SLOW_EVERY_TICKS = 5

        fun start(context: Context) {
            if (!Prefs.consent) return
            try {
                ContextCompat.startForegroundService(context.applicationContext, Intent(context.applicationContext, MonitorService::class.java))
            } catch (e: IllegalStateException) {
                // Android refused a background start; the watch resumes when Guard Eye is next opened.
            }
        }

        fun stop(context: Context) {
            context.applicationContext.stopService(Intent(context.applicationContext, MonitorService::class.java))
        }
    }
}
