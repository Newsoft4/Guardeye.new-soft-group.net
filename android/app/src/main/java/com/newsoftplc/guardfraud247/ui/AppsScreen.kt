package com.newsoftplc.guardfraud247.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.core.FakeKind
import com.newsoftplc.guardfraud247.core.ScamDelay
import com.newsoftplc.guardfraud247.data.Prefs
import com.newsoftplc.guardfraud247.scan.Access
import com.newsoftplc.guardfraud247.scan.Scanner
import com.newsoftplc.guardfraud247.shield.Shield

fun uninstall(context: Context, pkg: String) {
    // Opens Android's own confirmation. Guard Eye cannot remove another app by itself.
    runCatching { context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))) }
}

fun appSettings(context: Context, pkg: String) {
    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }
}

/** Remote-access scan results, fake apps, and the dangerous-permission audit (spec 3.1, 3.2, 3.10). */
@Composable
fun AppsScreen(activity: MainActivity, snap: Snapshot?) {
    val context = LocalContext.current
    val now = rememberNow()
    var bump by remember { mutableIntStateOf(0) }
    val lang = remember { context.resources.configuration.locales[0].language }
    val trustRequests = remember(now, bump) { Prefs.trustRequests }
    val trusted = remember(now, bump) { Prefs.trusted }

    LaunchedEffect(now) {
        if (Shield.completeTrustIfDue(context)) {
            AppModel.refresh(context)
            bump++
        }
    }

    if (snap == null) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ScreenTitle(stringResource(R.string.tab_apps))
            Panel { Text(stringResource(R.string.home_checking)) }
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle(stringResource(R.string.tab_apps))

        SectionTitle(stringResource(R.string.apps_fake_h))
        if (snap.fakes.isEmpty()) {
            Panel { Text(stringResource(R.string.apps_fake_none)) }
        }
        for (f in snap.fakes) {
            Panel(color = Palette.RiskBg, contentColor = OnTint) {
                Text(f.app.label, fontWeight = FontWeight.Bold)
                Text(
                    when (f.kind) {
                        FakeKind.WRONG_SIGNATURE -> stringResource(R.string.alert_fake_signature, f.genuine.name)
                        FakeKind.SIDELOADED -> stringResource(R.string.alert_fake_sideloaded, f.genuine.name)
                        FakeKind.IMITATES_NAME -> stringResource(R.string.alert_fake_name, f.genuine.name)
                    }
                )
                Text(f.app.pkg, fontSize = 12.sp)
                Button(onClick = { uninstall(context, f.app.pkg) }) { Text(stringResource(R.string.action_remove)) }
            }
        }
        Text(stringResource(R.string.apps_fake_coverage, snap.listVersion), fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)

        SectionTitle(stringResource(R.string.apps_risky_h))
        if (snap.risky.isEmpty()) {
            Panel { Text(stringResource(R.string.apps_risky_none)) }
        }
        for (r in snap.risky) {
            val pkg = r.app.pkg
            val isTrusted = pkg in trusted
            val pending = trustRequests[pkg]?.let { ScamDelay.remaining(it, now) }
            Panel {
                Text(r.app.label, fontWeight = FontWeight.Bold)
                Text(r.entry.reasonFor(lang))
                Text(stringResource(R.string.apps_remove_advice), fontSize = 13.sp)
                Text(
                    stringResource(R.string.apps_installed_from, Scanner.installerName(r.app.installer)),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    when {
                        isTrusted -> stringResource(R.string.apps_status_trusted)
                        !r.entry.block -> stringResource(R.string.apps_status_listed)
                        Prefs.shieldWanted -> stringResource(R.string.apps_status_blocked)
                        else -> stringResource(R.string.apps_status_not_blocked)
                    },
                    fontWeight = FontWeight.SemiBold,
                    color = if (isTrusted || !r.entry.block || Prefs.shieldWanted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                if (pending != null && pending > 0L) {
                    Text(stringResource(R.string.apps_trust_wait, ScamDelay.format(pending)), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.scam_line), color = MaterialTheme.colorScheme.error)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { uninstall(context, pkg) }) { Text(stringResource(R.string.action_remove)) }
                    when {
                        isTrusted -> OutlinedButton(onClick = {
                            Shield.untrust(context, pkg); AppModel.refresh(context); bump++
                        }) { Text(stringResource(R.string.apps_stop_trusting)) }
                        pending != null -> OutlinedButton(onClick = { Shield.cancelTrust(pkg); bump++ }) {
                            Text(stringResource(R.string.cancel))
                        }
                        r.entry.block -> OutlinedButton(onClick = {
                            authenticate(
                                activity, context.getString(R.string.auth_trust),
                                onSuccess = { Shield.requestTrust(pkg); bump++ },
                                onUnavailable = { Shield.requestTrust(pkg); bump++ },
                            )
                        }) { Text(stringResource(R.string.apps_i_use_this)) }
                    }
                }
            }
        }

        SectionTitle(stringResource(R.string.apps_access_h))
        if (snap.powerful.isEmpty()) {
            Panel { Text(stringResource(R.string.apps_access_none)) }
        }
        for (p in snap.powerful) {
            Panel {
                Text(p.app.label, fontWeight = FontWeight.Bold)
                for (a in p.access) {
                    Text(
                        stringResource(
                            when (a) {
                                Access.ACCESSIBILITY -> R.string.access_accessibility
                                Access.DEVICE_ADMIN -> R.string.access_admin
                                Access.NOTIFICATIONS -> R.string.access_notifications
                                Access.OVERLAY -> R.string.access_overlay
                            }
                        ),
                        fontSize = 13.sp,
                    )
                }
                if (p.app.system) Text(stringResource(R.string.apps_system_app), fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
                OutlinedButton(onClick = {
                    val first = p.access.first()
                    when (first) {
                        Access.ACCESSIBILITY -> openSettings(context, Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        Access.DEVICE_ADMIN -> openSettings(context, Settings.ACTION_SECURITY_SETTINGS)
                        Access.NOTIFICATIONS -> openSettings(context, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        Access.OVERLAY -> appSettings(context, p.app.pkg)
                    }
                }) { Text(stringResource(R.string.action_open_settings)) }
            }
        }

        SectionTitle(stringResource(R.string.apps_sideloaded_h))
        Panel {
            if (snap.sideloaded.isEmpty()) {
                Text(stringResource(R.string.apps_sideloaded_none))
            } else {
                Text(stringResource(R.string.apps_sideloaded_text))
                for (a in snap.sideloaded.take(30)) Text("• " + a.label, fontSize = 13.sp)
            }
        }
    }
}
