package com.newsoftplc.guardfraud247.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.data.AlertLog
import com.newsoftplc.guardfraud247.data.AlertRecord
import com.newsoftplc.guardfraud247.footprint.Footprint
import com.newsoftplc.guardfraud247.footprint.FootprintRow
import com.newsoftplc.guardfraud247.monitor.Alerts
import com.newsoftplc.guardfraud247.shield.ShieldVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The 90-day alert log and, for each alert, its incident footprint (spec 3.4 and 3.7). */
@Composable
fun AlertsScreen(activity: MainActivity, openId: String?, onOpened: () -> Unit) {
    val changes by Alerts.changes.collectAsState()
    var alerts by remember { mutableStateOf<List<AlertRecord>>(emptyList()) }
    var selected by remember { mutableStateOf<AlertRecord?>(null) }

    LaunchedEffect(changes) {
        alerts = withContext(Dispatchers.IO) { AlertLog.all() }
    }
    LaunchedEffect(openId, alerts) {
        if (openId != null) {
            alerts.firstOrNull { it.id == openId }?.let {
                selected = it
                onOpened()
            }
        }
    }

    val current = selected
    if (current != null) {
        AlertDetail(activity, current) { selected = null }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Column(Modifier.padding(top = 16.dp)) { ScreenTitle(stringResource(R.string.tab_alerts)) } }
        if (alerts.isEmpty()) {
            item { Panel { Text(stringResource(R.string.alerts_none)) } }
        }
        items(alerts, key = { it.id }) { a ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().clickable { selected = a },
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(Footprint.time(a.time), fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
                    Text(a.title, fontWeight = FontWeight.SemiBold)
                    Text(a.body, fontSize = 13.sp, maxLines = 2)
                }
            }
        }
        item { Text(stringResource(R.string.alerts_kept_90), fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(bottom = 16.dp)) }
    }
}

@Composable
private fun AlertDetail(activity: MainActivity, alert: AlertRecord, onBack: () -> Unit) {
    val context = LocalContext.current
    var rows by remember(alert.id) { mutableStateOf<List<FootprintRow>?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var exportNow by remember { mutableStateOf(false) }

    LaunchedEffect(alert.id) {
        rows = withContext(Dispatchers.IO) { alert.pkg?.let { Footprint.rows(context, it) } ?: emptyList() }
    }
    LaunchedEffect(exportNow) {
        if (!exportNow) return@LaunchedEffect
        exporting = true
        val file = withContext(Dispatchers.IO) { runCatching { Footprint.writePdf(context, alert) }.getOrNull() }
        exporting = false
        exportNow = false
        if (file != null) runCatching { activity.startActivity(Footprint.shareIntent(context, file)) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedButton(onClick = onBack) { Text(stringResource(R.string.back)) }
        ScreenTitle(alert.title)
        Text(alert.body)

        SectionTitle(stringResource(R.string.footprint_title))
        Panel {
            Fact(stringResource(R.string.fp_time), Footprint.time(alert.time))
            for ((k, v) in alert.details) Fact(k, v)
        }

        val list = rows
        if (list != null && list.isNotEmpty()) {
            SectionTitle(stringResource(R.string.footprint_connections))
            for (r in list) {
                Panel {
                    Text(
                        if (r.protocol == ShieldVpnService.PROTO_LOOKUP) stringResource(R.string.report_lookup, r.target)
                        else stringResource(R.string.report_connect, r.target, r.port, r.protocol),
                        fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                    )
                    if (r.protocol == ShieldVpnService.PROTO_LOOKUP && r.address != null) {
                        Text(stringResource(R.string.report_resolves, r.address), fontSize = 12.sp)
                    }
                    Text(stringResource(R.string.report_location, r.location ?: stringResource(R.string.location_unknown)), fontSize = 12.sp)
                    Text(
                        stringResource(R.string.report_attempts, r.attempts, Footprint.time(r.first), Footprint.time(r.last)),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }
        for (note in Footprint.notesFor(context, alert, list != null && list.isNotEmpty())) {
            Text(note, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
        }

        Button(onClick = { exportNow = true }, enabled = !exporting, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (exporting) R.string.report_exporting else R.string.report_export))
        }
        if (alert.pkg != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { uninstall(context, alert.pkg) }) { Text(stringResource(R.string.action_remove)) }
                OutlinedButton(onClick = { appSettings(context, alert.pkg) }) { Text(stringResource(R.string.action_open_settings)) }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Column {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
        Text(value, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
    }
}
