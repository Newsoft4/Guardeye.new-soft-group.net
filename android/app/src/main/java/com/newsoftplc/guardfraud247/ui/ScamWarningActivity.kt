package com.newsoftplc.guardfraud247.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.newsoftplc.guardfraud247.R

/** The full-screen call-time scam warning (spec 3.8). */
class ScamWarningActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val body = intent.getStringExtra(EXTRA_BODY).orEmpty()
        setContent {
            Column(
                modifier = Modifier.fillMaxSize().background(Palette.Risk).systemBarsPadding().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.scam_question), color = Color.White, fontSize = 28.sp, lineHeight = 34.sp,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text(stringResource(R.string.scam_never), color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center)
                if (title.isNotEmpty()) Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                if (body.isNotEmpty()) Text(body, color = Color.White, textAlign = TextAlign.Center)
                Button(
                    onClick = { finish() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Palette.Risk),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.scam_understood)) }
                ReportCaller()
                Text(stringResource(R.string.scam_delay_note), color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
    }

    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_BODY = "body"
    }
}

/** "Report this caller": sends only a hash of the number (specification 3.13). */
@androidx.compose.runtime.Composable
private fun ReportCaller() {
    var number by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.newsoftplc.guardfraud247.data.Prefs.lastCaller ?: "") }
    var result by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var send by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.OutlinedTextField(
        value = number, onValueChange = { number = it }, singleLine = true,
        label = { Text(stringResource(R.string.report_caller_field), color = Color.White) },
        modifier = Modifier.fillMaxWidth(),
    )
    androidx.compose.material3.OutlinedButton(onClick = { send = true }, enabled = number.length >= 7, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.report_caller_button), color = Color.White)
    }
    result?.let { Text(it, color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center) }
    androidx.compose.runtime.LaunchedEffect(send) {
        if (!send) return@LaunchedEffect
        val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.newsoftplc.guardfraud247.community.ScamReports.report(number) }
        result = if (n == null) context.getString(R.string.report_caller_failed) else context.getString(R.string.report_caller_done, n)
        send = false
    }
}
