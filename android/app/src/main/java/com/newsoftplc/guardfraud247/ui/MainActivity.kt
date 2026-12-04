package com.newsoftplc.guardfraud247.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.core.IssueCode
import com.newsoftplc.guardfraud247.core.Level
import com.newsoftplc.guardfraud247.core.ScamDelay
import com.newsoftplc.guardfraud247.data.Prefs
import com.newsoftplc.guardfraud247.monitor.Alerts
import com.newsoftplc.guardfraud247.monitor.MonitorService
import com.newsoftplc.guardfraud247.shield.Shield
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.DateFormat
import java.util.Date

class MainActivity : FragmentActivity() {
    /** Set when the owner taps an alert notification, so the alert opens directly. */
    val openAlert = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openAlert.value = intent?.getStringExtra(Alerts.EXTRA_ALERT_ID)
        setContent { GuardFraud247Theme { Root(this) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(Alerts.EXTRA_ALERT_ID)?.let { openAlert.value = it }
    }

    override fun onStart() {
        super.onStart()
        if (Prefs.consent) {
            MonitorService.start(this)
            Shield.apply(this)
            AppModel.refresh(this)
        }
    }

    override fun onStop() {
        // The vault locks as soon as Guard Eye leaves the screen.
        if (!AppModel.pickerOpen) AppModel.vaultUnlocked.value = false
        super.onStop()
    }
}

enum class Tab(val label: Int, val icon: ImageVector) {
    HOME(R.string.tab_home, Icons.Filled.Home),
    ALERTS(R.string.tab_alerts, Icons.Filled.Notifications),
    APPS(R.string.tab_apps, Icons.Filled.Warning),
    VAULT(R.string.tab_vault, Icons.Filled.Lock),
    SETTINGS(R.string.tab_settings, Icons.Filled.Settings),
}

/** A value that changes once a second, for countdowns. */
@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

@Composable
fun Panel(
    color: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(shape = RoundedCornerShape(14.dp), color = color, contentColor = contentColor, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun ScreenTitle(text: String) {
    Text(text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
}

@Composable
fun SectionTitle(text: String) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.secondary)
}

/** Ink used on the fixed light status colours, so text stays readable in dark theme too. */
val OnTint = Color(0xFF12202F)

fun openSettings(context: Context, action: String) {
    runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}

@Composable
fun Root(activity: MainActivity) {
    var consent by remember { mutableStateOf(Prefs.consent) }
    if (!consent) {
        Onboarding(activity) {
            Prefs.consent = true
            consent = true
            MonitorService.start(activity)
            AppModel.refresh(activity)
        }
        return
    }
    var tab by remember { mutableStateOf(Tab.HOME) }
    val snapshot by AppModel.snapshot.collectAsState()
    val alertId by activity.openAlert.collectAsState()
    LaunchedEffect(alertId) { if (alertId != null) tab = Tab.ALERTS }

    Scaffold(
        bottomBar = {
            NavigationBar {
                for (t in Tab.entries) {
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(stringResource(t.label), maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                Tab.HOME -> HomeScreen(activity, snapshot) { tab = it }
                Tab.ALERTS -> AlertsScreen(activity, alertId) { activity.openAlert.value = null }
                Tab.APPS -> AppsScreen(activity, snapshot)
                Tab.VAULT -> VaultScreen(activity)
                Tab.SETTINGS -> SettingsScreen(activity, snapshot)
            }
        }
    }
}

@Composable
fun Onboarding(activity: MainActivity, onAgree: () -> Unit) {
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onAgree() }
    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenTitle(stringResource(R.string.onb_title))
        Panel { SectionTitle(stringResource(R.string.onb_blocks_h)); Text(stringResource(R.string.onb_blocks)) }
        Panel { SectionTitle(stringResource(R.string.onb_alerts_h)); Text(stringResource(R.string.onb_alerts)) }
        Panel { SectionTitle(stringResource(R.string.onb_limits_h)); Text(stringResource(R.string.onb_limits)) }
        Panel(color = MaterialTheme.colorScheme.surfaceVariant) {
            SectionTitle(stringResource(R.string.onb_consent_h))
            Text(stringResource(R.string.onb_consent))
        }
        Button(
            onClick = {
                if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else onAgree()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.onb_agree)) }
        Text(stringResource(R.string.onb_privacy_link), fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
fun HomeScreen(activity: MainActivity, snap: Snapshot?, onTab: (Tab) -> Unit) {
    val context = LocalContext.current
    val state by Shield.state.collectAsState()
    val blocking by Shield.blocking.collectAsState()
    val scanning by AppModel.scanning.collectAsState()
    val now = rememberNow()
    var bump by remember { mutableIntStateOf(0) }
    var askLockdown by remember { mutableStateOf(false) }
    var noLockNote by remember { mutableStateOf(false) }

    val shieldWanted = remember(now, bump, state) { Prefs.shieldWanted }
    val offRemaining = remember(now, bump) { Shield.offRemaining() }
    val lockdownUntil = remember(now, bump, state) { Prefs.lockdownUntil }
    val lockdown = lockdownUntil > now

    LaunchedEffect(offRemaining) {
        if (offRemaining == 0L) {
            Shield.completeOffIfDue(context)
            AppModel.refresh(context)
            bump++
        }
    }
    LaunchedEffect(state) { AppModel.refresh(context) }

    var afterVpnConsent by remember { mutableStateOf<(() -> Unit)?>(null) }
    val vpnConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) afterVpnConsent?.invoke()
        afterVpnConsent = null
        bump++
    }
    // Android shows its own "allow VPN" prompt the first time. Guard Eye's tunnel is local and forwards nothing.
    fun withVpnConsent(action: () -> Unit) {
        val prompt = VpnService.prepare(activity)
        if (prompt == null) {
            action()
            bump++
        } else {
            afterVpnConsent = action
            vpnConsent.launch(prompt)
        }
    }
    fun turnShieldOn() = withVpnConsent { Shield.turnOn(activity); AppModel.refresh(activity) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle(stringResource(R.string.app_name))

        // Overall status and score (spec 3.6).
        if (snap == null) {
            Panel { Text(stringResource(R.string.home_checking)) }
        } else {
            val (bg, fg, label) = when (snap.health.level) {
                Level.SAFE -> Triple(Palette.SafeBg, Palette.Safe, R.string.level_safe)
                Level.NEEDS_ATTENTION -> Triple(Palette.WarnBg, Palette.Warn, R.string.level_attention)
                Level.AT_RISK -> Triple(Palette.RiskBg, Palette.Risk, R.string.level_risk)
            }
            Panel(color = bg, contentColor = OnTint) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(snap.health.score.toString(), fontSize = 40.sp, fontWeight = FontWeight.Bold, color = fg)
                    Column {
                        Text(stringResource(label), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = fg)
                        Text(stringResource(R.string.home_score_of_100), fontSize = 13.sp)
                    }
                }
            }
            if (!snap.listTrusted) {
                Panel(color = Palette.RiskBg, contentColor = OnTint) { Text(stringResource(R.string.home_list_untrusted)) }
            }
        }

        // Shield switch, with the anti-scam delay on the way off (spec 3.1).
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.shield_title), fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            state == Shield.State.NEEDS_PERMISSION -> stringResource(R.string.shield_needs_permission)
                            state == Shield.State.INTERRUPTED -> stringResource(R.string.shield_interrupted)
                            !shieldWanted -> stringResource(R.string.shield_off)
                            blocking.isEmpty() -> stringResource(R.string.shield_on_idle)
                            else -> context.resources.getQuantityString(R.plurals.shield_on_blocking, blocking.size, blocking.size)
                        },
                        fontSize = 13.sp,
                    )
                }
                Switch(
                    checked = shieldWanted,
                    onCheckedChange = { on ->
                        if (on) {
                            Shield.cancelOff()
                            turnShieldOn()
                        } else {
                            authenticate(
                                activity, context.getString(R.string.auth_shield_off),
                                onSuccess = { Shield.requestOff(); bump++ },
                                onUnavailable = { Shield.requestOff(); noLockNote = true; bump++ },
                            )
                        }
                    },
                )
            }
            if (shieldWanted && (state == Shield.State.NEEDS_PERMISSION || state == Shield.State.INTERRUPTED)) {
                Button(onClick = { turnShieldOn() }) { Text(stringResource(R.string.shield_turn_on_again)) }
            }
            if (offRemaining != null && offRemaining > 0L) {
                Surface(color = Palette.RiskBg, contentColor = OnTint, shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.shield_off_wait, ScamDelay.format(offRemaining)), fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.scam_line), color = Palette.Risk, fontWeight = FontWeight.SemiBold)
                        if (noLockNote) Text(stringResource(R.string.no_screen_lock_note), fontSize = 12.sp)
                        OutlinedButton(onClick = { Shield.cancelOff(); bump++ }) { Text(stringResource(R.string.shield_keep_on)) }
                    }
                }
            }
        }

        // Recovery mode (spec 3.14): the button for the worst moment.
        OutlinedButton(
            onClick = { context.startActivity(Intent(context, com.newsoftplc.guardfraud247.recovery.RecoveryActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.recovery_button)) }

        // Panic lockdown (spec 3.9).
        if (lockdown) {
            Panel(color = Palette.RiskBg, contentColor = OnTint) {
                Text(stringResource(R.string.lockdown_on), fontWeight = FontWeight.Bold, color = Palette.Risk, fontSize = 18.sp)
                Text(
                    if (lockdownUntil == Long.MAX_VALUE) stringResource(R.string.lockdown_until_off)
                    else stringResource(R.string.lockdown_ends_in, ScamDelay.format(lockdownUntil - now))
                )
                Text(stringResource(R.string.lockdown_step1))
                Text(stringResource(R.string.lockdown_step2))
                Text(stringResource(R.string.lockdown_step3))
                OutlinedButton(onClick = {
                    authenticate(
                        activity, context.getString(R.string.auth_lockdown_end),
                        onSuccess = { Shield.endLockdown(activity); bump++ },
                        onUnavailable = { Shield.endLockdown(activity); bump++ },
                    )
                }) { Text(stringResource(R.string.lockdown_end)) }
            }
        } else {
            Button(
                onClick = { askLockdown = true },
                colors = ButtonDefaults.buttonColors(containerColor = Palette.Risk, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.lockdown_button)) }
        }

        // Open issues, most serious first, each with one action.
        if (snap != null && snap.health.issues.isNotEmpty()) {
            SectionTitle(stringResource(R.string.home_issues))
            for (issue in snap.health.issues) {
                val (textRes, actionRes, action) = issueAction(issue.code, context, onTab) { turnShieldOn() }
                Panel {
                    Text(stringResource(textRes))
                    if (actionRes != null && action != null) {
                        OutlinedButton(onClick = action) { Text(stringResource(actionRes)) }
                    }
                }
            }
        }

        OutlinedButton(onClick = { AppModel.refresh(context) }, enabled = !scanning, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (scanning) R.string.home_scanning else R.string.home_scan_now))
        }
        if (snap != null) {
            Text(
                stringResource(R.string.home_last_checked, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(snap.scannedAt))),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary,
            )
        }
    }

    if (askLockdown) {
        AlertDialog(
            onDismissRequest = { askLockdown = false },
            title = { Text(stringResource(R.string.lockdown_ask_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.lockdown_ask_text))
                    for ((label, minutes) in listOf(R.string.lockdown_15 to 15, R.string.lockdown_60 to 60, R.string.lockdown_until_off_choice to 0)) {
                        Button(
                            onClick = {
                                askLockdown = false
                                withVpnConsent { Shield.startLockdown(activity, minutes) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(label)) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { askLockdown = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Text, button label and action for one open issue. */
private fun issueAction(
    code: IssueCode,
    context: Context,
    onTab: (Tab) -> Unit,
    turnShieldOn: () -> Unit,
): Triple<Int, Int?, (() -> Unit)?> {
    val toApps: () -> Unit = { onTab(Tab.APPS) }
    val developer: () -> Unit = { openSettings(context, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }
    val security: () -> Unit = { openSettings(context, Settings.ACTION_SECURITY_SETTINGS) }
    val systemUpdate: () -> Unit = { openSettings(context, "android.settings.SYSTEM_UPDATE_SETTINGS") }
    return when (code) {
        IssueCode.FAKE_APP -> Triple(R.string.issue_fake, R.string.action_review, toApps)
        IssueCode.RISKY_APP_UNBLOCKED -> Triple(R.string.issue_risky_unblocked, R.string.action_review, toApps)
        IssueCode.ROOT -> Triple(R.string.issue_root, null, null)
        IssueCode.POWERFUL_ACCESS -> Triple(R.string.issue_powerful, R.string.action_review, toApps)
        IssueCode.NO_SCREEN_LOCK -> Triple(R.string.issue_no_lock, R.string.action_open_settings, security)
        IssueCode.SHIELD_OFF -> Triple(R.string.issue_shield_off, R.string.action_turn_on, turnShieldOn)
        IssueCode.USB_DEBUGGING -> Triple(R.string.issue_usb_debug, R.string.action_open_settings, developer)
        IssueCode.WIRELESS_DEBUGGING -> Triple(R.string.issue_wifi_debug, R.string.action_open_settings, developer)
        IssueCode.OLD_PATCH -> Triple(R.string.issue_old_patch, R.string.action_open_settings, systemUpdate)
        IssueCode.UNKNOWN_SOURCES -> Triple(R.string.issue_sideloaded, R.string.action_review, toApps)
        IssueCode.DEVELOPER_OPTIONS -> Triple(R.string.issue_dev_options, R.string.action_open_settings, developer)
        IssueCode.RISKY_APP_BLOCKED -> Triple(R.string.issue_risky_blocked, R.string.action_review, toApps)
    }
}
