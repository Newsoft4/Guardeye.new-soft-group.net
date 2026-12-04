package com.newsoftplc.guardfraud247.community

import android.telecom.Call
import android.telecom.CallScreeningService
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.core.QuietHours
import com.newsoftplc.guardfraud247.core.ScamNumber
import com.newsoftplc.guardfraud247.data.AlertType
import com.newsoftplc.guardfraud247.data.Prefs
import com.newsoftplc.guardfraud247.monitor.Alerts
import java.time.LocalDateTime

/**
 * Screens incoming calls while the owner has chosen Guard Eye as the call-screening app
 * (Settings, "Warn me about reported callers"; an Android role, no call-log permission).
 *
 * Two jobs, both decided on the phone:
 * 1. Quiet hours (specification 3.14): inside the owner's window the call is declined before it rings.
 *    Data, SMS and outgoing calls are untouched; the phone simply does not ring. Numbers on the
 *    "always let through" list and repeat callers (two calls within three minutes) get through.
 *    The declined number is kept on the phone only, so the owner can see who rang.
 * 2. Community reports (3.12): a caller reported by other users is labelled before the call is
 *    answered; such a call is never blocked, so a wrongly reported caller still gets through.
 */
class CallScreener : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        val number = callDetails.handle?.schemeSpecificPart.orEmpty()
        val response = CallResponse.Builder().setDisallowCall(false).setRejectCall(false).setSkipNotification(false)
        if (callDetails.callDirection == Call.Details.DIRECTION_INCOMING && number.isNotEmpty()) {
            Prefs.init(applicationContext)
            Prefs.lastCaller = number
            val now = System.currentTimeMillis()
            val decision = quietDecision(number, now)
            Prefs.noteRing(number, now)
            if (decision == QuietHours.Decision.DECLINE) {
                Prefs.quietDeclined = Prefs.quietDeclined + (now to number)
                // Declined silently: no ring, no missed-call notification from the phone. The call still
                // appears in the phone's call log, and in the app's own list in Settings.
                response.setDisallowCall(true).setRejectCall(true).setSkipCallLog(false).setSkipNotification(true)
                Alerts.raise(applicationContext, AlertType.QUIET_HOURS, getString(R.string.quiet_alert_title),
                    getString(R.string.quiet_alert_body), null, emptyMap(), silent = true)
                respondToCall(callDetails, response.build())
                return
            }
            val reports = ScamReports.reportsFor(applicationContext, number, online = false)
            if (ScamNumber.level(reports) != ScamNumber.Level.NONE) {
                val title = getString(R.string.community_warn_title)
                val body = getString(R.string.community_warn_body, reports)
                Alerts.raise(applicationContext, AlertType.SCAM_GUARD, title, body, null,
                    mapOf("reports" to reports.toString()), scamWarning = reports >= 10)
            }
        }
        respondToCall(callDetails, response.build())
    }

    private fun quietDecision(number: String, now: Long): QuietHours.Decision {
        val t = LocalDateTime.now()
        val schedule = QuietHours.Schedule(
            enabled = Prefs.quietEnabled, from = Prefs.quietFrom, to = Prefs.quietTo, days = Prefs.quietDays,
            allowRepeat = Prefs.quietAllowRepeat, allowed = Prefs.quietAllowed.toSet(),
        )
        return QuietHours.decide(schedule, number, t.hour * 60 + t.minute, t.dayOfWeek.value, now, Prefs.lastRingFrom(number))
    }
}
