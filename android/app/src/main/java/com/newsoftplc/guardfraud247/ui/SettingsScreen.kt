package com.newsoftplc.guardfraud247.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newsoftplc.guardfraud247.BuildConfig
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.data.Licence
import com.newsoftplc.guardfraud247.data.Prefs
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import com.newsoftplc.guardfraud247.core.QuietHours
import com.newsoftplc.guardfraud247.data.RiskRepository
import com.newsoftplc.guardfraud247.shield.Shield
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(activity: MainActivity, snap: Snapshot?) {
    val context = LocalContext.current
    var bump by remember { mutableIntStateOf(0) }
    var updating by remember { mutableStateOf(false) }
    var updateNow by remember { mutableStateOf(false) }
    var updateMessage by remember { mutableStateOf<String?>(null) }
    val trusted = remember(bump, snap) { Prefs.trusted }
    val listVersion = remember(bump, snap) { Prefs.listVersion }

    LaunchedEffect(updateNow) {
        if (!updateNow) return@LaunchedEffect
        updating = true
        val newer = withContext(Dispatchers.IO) { RiskRepository.update(context, force = true) }
        updateMessage = context.getString(if (newer) R.string.settings_list_updated else R.string.settings_list_current)
        if (newer) {
            Shield.apply(context)
            AppModel.refresh(context)
        }
        updating = false
        updateNow = false
        bump++
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle(stringResource(R.string.tab_settings))

        SectionTitle(stringResource(R.string.settings_watch_h))
        Panel {
            Text(stringResource(R.string.settings_watch_text))
            OutlinedButton(onClick = { openSettings(context, Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }) {
                Text(stringResource(R.string.settings_battery))
            }
            OutlinedButton(onClick = {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    )
                }
            }) { Text(stringResource(R.string.settings_notifications)) }
        }

        SectionTitle(stringResource(R.string.settings_list_h))
        Panel {
            Text(stringResource(R.string.settings_list_version, listVersion))
            updateMessage?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) }
            OutlinedButton(onClick = { updateNow = true }, enabled = !updating) {
                Text(stringResource(if (updating) R.string.settings_list_updating else R.string.settings_list_update))
            }
        }

        SectionTitle(stringResource(R.string.settings_trusted_h))
        Panel {
            if (trusted.isEmpty()) Text(stringResource(R.string.settings_trusted_none))
            for (pkg in trusted) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(snap?.risky?.firstOrNull { it.app.pkg == pkg }?.app?.label ?: pkg)
                    }
                    OutlinedButton(onClick = { Shield.untrust(context, pkg); AppModel.refresh(context); bump++ }) {
                        Text(stringResource(R.string.apps_stop_trusting))
                    }
                }
            }
        }

        SectionTitle(stringResource(R.string.settings_community_h))
        Panel {
            Text(stringResource(R.string.settings_community_text))
            OutlinedButton(onClick = {
                val rm = context.getSystemService(android.app.role.RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_CALL_SCREENING) && !rm.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING)) {
                    activity.startActivity(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING))
                }
            }) { Text(stringResource(R.string.settings_community_button)) }
            Text(stringResource(R.string.settings_community_privacy), fontSize = 13.sp)
        }

        SectionTitle(stringResource(R.string.settings_quiet_h))
        Panel { QuietHoursPanel(activity) }

        SectionTitle(stringResource(R.string.settings_licence_h))
        Panel {
            var code by remember { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            var message by remember { mutableStateOf<String?>(null) }
            var submit by remember { mutableStateOf(false) }
            if (Prefs.licensed) {
                val org = Prefs.licenceOrganisation
                Text(if (org != null) stringResource(R.string.settings_licence_org, org, Prefs.licenceExpires ?: "")
                     else stringResource(R.string.settings_licence_own, Prefs.licenceExpires ?: ""))
            } else {
                Text(stringResource(R.string.settings_licence_text))
            }
            OutlinedTextField(value = code, onValueChange = { code = it }, singleLine = true,
                label = { Text(stringResource(R.string.settings_licence_field)) }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { submit = true }, enabled = !busy && code.length >= 12) { Text(stringResource(R.string.settings_licence_button)) }
            message?.let { Text(it, fontSize = 13.sp) }
            LaunchedEffect(submit) {
                if (!submit) return@LaunchedEffect
                busy = true
                val r = withContext(Dispatchers.IO) { Licence.redeem(code) }
                message = when (r) {
                    is Licence.Result.Ok -> context.getString(R.string.settings_licence_ok, r.expires)
                    is Licence.Result.Refused -> context.getString(when (r.reason) {
                        "already_used" -> R.string.settings_licence_used
                        "unknown_code", "bad_format" -> R.string.settings_licence_unknown
                        "organisation_not_active" -> R.string.settings_licence_org_inactive
                        "network" -> R.string.settings_licence_network
                        else -> R.string.settings_licence_unknown
                    })
                }
                busy = false; submit = false
                if (r is Licence.Result.Ok) code = ""
            }
        }

        SectionTitle(stringResource(R.string.settings_limits_h))
        Panel { Text(stringResource(R.string.onb_limits)) }

        SectionTitle(stringResource(R.string.settings_privacy_h))
        Panel { Text(stringResource(R.string.settings_privacy_text)) }

        SectionTitle(stringResource(R.string.settings_about_h))
        Panel {
            Text(stringResource(R.string.settings_about_version, BuildConfig.VERSION_NAME))
            Text(stringResource(R.string.settings_about_company))
            Text(stringResource(R.string.settings_about_contact), fontSize = 13.sp)
        }
    }
}

/** Quiet hours (specification 3.14): decline incoming calls in a window; data, SMS and outgoing calls carry on. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun QuietHoursPanel(activity: MainActivity) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(Prefs.quietEnabled) }
    var from by remember { mutableStateOf(QuietHours.formatTime(Prefs.quietFrom)) }
    var to by remember { mutableStateOf(QuietHours.formatTime(Prefs.quietTo)) }
    var days by remember { mutableStateOf(Prefs.quietDays) }
    var allowRepeat by remember { mutableStateOf(Prefs.quietAllowRepeat) }
    var allowed by remember { mutableStateOf(Prefs.quietAllowed) }
    var newNumber by remember { mutableStateOf("") }
    var declined by remember { mutableStateOf(Prefs.quietDeclined) }
    val rm = context.getSystemService(android.app.role.RoleManager::class.java)
    val roleHeld = rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_CALL_SCREENING) &&
        rm.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING)
    val fromOk = QuietHours.parseTime(from) != null
    val toOk = QuietHours.parseTime(to) != null

    Text(stringResource(R.string.settings_quiet_text))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.settings_quiet_switch), Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = { enabled = it; Prefs.quietEnabled = it })
    }
    if (!roleHeld) {
        Text(stringResource(R.string.settings_quiet_role), fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = {
            if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_CALL_SCREENING)) {
                activity.startActivity(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING))
            }
        }) { Text(stringResource(R.string.settings_quiet_role_button)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = from, onValueChange = { from = it; QuietHours.parseTime(it)?.let { m -> Prefs.quietFrom = m } },
            singleLine = true, isError = !fromOk, label = { Text(stringResource(R.string.settings_quiet_from)) }, modifier = Modifier.weight(1f))
        OutlinedTextField(value = to, onValueChange = { to = it; QuietHours.parseTime(it)?.let { m -> Prefs.quietTo = m } },
            singleLine = true, isError = !toOk, label = { Text(stringResource(R.string.settings_quiet_to)) }, modifier = Modifier.weight(1f))
    }
    Text(stringResource(R.string.settings_quiet_days), fontSize = 13.sp)
    val dayNames = stringResource(R.string.settings_quiet_day_names).split(",")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (d in 1..7) {
            FilterChip(selected = d in days, onClick = {
                days = if (d in days) days - d else days + d
                Prefs.quietDays = days
            }, label = { Text(dayNames.getOrElse(d - 1) { d.toString() }) })
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.settings_quiet_repeat), Modifier.weight(1f), fontSize = 13.sp)
        Switch(checked = allowRepeat, onCheckedChange = { allowRepeat = it; Prefs.quietAllowRepeat = it })
    }
    Text(stringResource(R.string.settings_quiet_allowed_h), fontSize = 13.sp)
    for (n in allowed) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(n, Modifier.weight(1f))
            OutlinedButton(onClick = { allowed = allowed - n; Prefs.quietAllowed = allowed }) { Text(stringResource(R.string.settings_quiet_remove)) }
        }
    }
    if (allowed.size < QuietHours.MAX_ALLOWED) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = newNumber, onValueChange = { newNumber = it }, singleLine = true,
                label = { Text(stringResource(R.string.settings_quiet_allowed_field)) }, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = {
                if (QuietHours.parseTime(newNumber) == null && com.newsoftplc.guardfraud247.core.ScamNumber.normalise(newNumber) != null) {
                    allowed = allowed + newNumber.trim(); Prefs.quietAllowed = allowed; newNumber = ""
                }
            }, enabled = newNumber.isNotBlank()) { Text(stringResource(R.string.settings_quiet_add)) }
        }
    }
    if (declined.isNotEmpty()) {
        Text(stringResource(R.string.settings_quiet_declined_h, declined.size), fontSize = 13.sp)
        val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
        for ((at, n) in declined.takeLast(10).reversed()) {
            Text("${fmt.format(java.util.Date(at))}  ·  $n", fontSize = 13.sp)
        }
        OutlinedButton(onClick = { Prefs.quietDeclined = emptyList(); declined = emptyList() }) { Text(stringResource(R.string.settings_quiet_clear)) }
    }
    Text(stringResource(R.string.settings_quiet_note), fontSize = 13.sp)
}
