package com.newsoftplc.guardfraud247.recovery

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.data.AlertLog
import com.newsoftplc.guardfraud247.data.AlertType
import com.newsoftplc.guardfraud247.data.RiskRepository
import com.newsoftplc.guardfraud247.footprint.Footprint
import com.newsoftplc.guardfraud247.shield.Shield
import com.newsoftplc.guardfraud247.ui.GuardFraud247Theme
import com.newsoftplc.guardfraud247.ui.Palette
import com.newsoftplc.guardfraud247.ui.Panel
import com.newsoftplc.guardfraud247.ui.ScreenTitle
import com.newsoftplc.guardfraud247.ui.SectionTitle
import org.json.JSONObject
import java.io.File

/**
 * Recovery mode (specification 3.14): "I think I have been scammed."
 * Everything here works offline. In order: cut every app's internet, show what was installed in the
 * last 48 hours, write the incident report, and show the numbers to call.
 */
class RecoveryActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GuardFraud247Theme { Recovery(this) } }
    }
}

data class RecentApp(val pkg: String, val label: String, val installedAt: Long, val installer: String?)

fun recentApps(activity: FragmentActivity, hours: Int = 48): List<RecentApp> {
    val pm = activity.packageManager
    val since = System.currentTimeMillis() - hours * 60L * 60 * 1000
    return pm.getInstalledPackages(0)
        .filter { it.firstInstallTime >= since && it.applicationInfo != null && (it.applicationInfo!!.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 }
        .map { p ->
            val installer = runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(p.packageName).installingPackageName
                else @Suppress("DEPRECATION") pm.getInstallerPackageName(p.packageName)
            }.getOrNull()
            RecentApp(p.packageName, pm.getApplicationLabel(p.applicationInfo!!).toString(), p.firstInstallTime, installer)
        }
        .sortedByDescending { it.installedAt }
}

/** Helplines travel inside the signed risk list, so Newsoft can update them without an app release. */
fun helplines(activity: FragmentActivity): Pair<List<Pair<String, String>>, List<Pair<String, String>>> {
    val raw = runCatching { File(activity.filesDir, "risklist.json").readText() }
        .recoverCatching { activity.assets.open("risklist.json").bufferedReader().readText() }.getOrNull() ?: return Pair(emptyList(), emptyList())
    val h = runCatching { JSONObject(raw).optJSONObject("helplines") }.getOrNull() ?: return Pair(emptyList(), emptyList())
    fun read(key: String): List<Pair<String, String>> {
        val arr = h.optJSONArray(key) ?: return emptyList()
        return (0 until arr.length()).map { i -> val o = arr.getJSONObject(i); o.getString("name") to o.getString("number") }
    }
    return Pair(read("emergency"), read("banks"))
}

@Composable
fun Recovery(activity: FragmentActivity) {
    var step by remember { mutableStateOf(if (Shield.lockdownActive()) 2 else 1) }
    val recent = remember { recentApps(activity) }
    val (emergency, banks) = remember { helplines(activity) }
    var reportFile by remember { mutableStateOf<File?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenTitle(stringResource(R.string.recovery_title))
        Text(stringResource(R.string.recovery_intro))

        SectionTitle(stringResource(R.string.recovery_step1_h))
        Panel(color = Palette.RiskBg) {
            if (step >= 2) Text(stringResource(R.string.recovery_step1_done), fontWeight = FontWeight.Bold)
            else {
                Text(stringResource(R.string.recovery_step1_text))
                Button(
                    onClick = { Shield.startLockdown(activity, 30); step = 2 },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Risk, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.recovery_step1_button)) }
            }
        }

        SectionTitle(stringResource(R.string.recovery_step2_h))
        Panel {
            if (recent.isEmpty()) Text(stringResource(R.string.recovery_step2_none))
            else {
                Text(stringResource(R.string.recovery_step2_text, recent.size))
                recent.forEach { a ->
                    Text("${a.label}  ·  ${Footprint.time(a.installedAt)}" +
                        (if (a.installer == "com.android.vending") "" else "  ·  " + stringResource(R.string.recovery_outside_play)),
                        fontSize = 14.sp)
                    OutlinedButton(onClick = {
                        activity.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}")))
                    }) { Text(stringResource(R.string.recovery_remove, a.label)) }
                }
            }
        }

        SectionTitle(stringResource(R.string.recovery_step3_h))
        Panel {
            Text(stringResource(R.string.recovery_step3_text))
            OutlinedButton(onClick = {
                val rec = AlertLog.add(
                    AlertType.RECOVERY, activity.getString(R.string.recovery_report_title),
                    activity.getString(R.string.recovery_report_body, recent.size), null,
                    recent.associate { it.label to (Footprint.time(it.installedAt) + " " + (it.installer ?: "?")) },
                )
                val f = Footprint.writePdf(activity, rec)
                reportFile = f
                activity.startActivity(Intent.createChooser(Footprint.shareIntent(activity, f), activity.getString(R.string.recovery_share)))
            }) { Text(stringResource(if (reportFile == null) R.string.recovery_step3_button else R.string.recovery_step3_again)) }
        }

        SectionTitle(stringResource(R.string.recovery_step4_h))
        Panel {
            Text(stringResource(R.string.recovery_step4_text))
            (emergency + banks).forEach { (name, number) ->
                OutlinedButton(onClick = { activity.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number"))) }) {
                    Text("$name: $number")
                }
            }
            if (banks.isEmpty()) Text(stringResource(R.string.recovery_banks_pending), fontSize = 13.sp)
            Text(stringResource(R.string.recovery_step4_note), fontSize = 13.sp)
        }
    }
}
