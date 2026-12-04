package com.newsoftplc.guardfraud247.shield

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.core.ScamDelay
import com.newsoftplc.guardfraud247.data.AlertType
import com.newsoftplc.guardfraud247.data.Prefs
import com.newsoftplc.guardfraud247.monitor.Alerts
import kotlinx.coroutines.flow.MutableStateFlow

/** Switches the Shield firewall and panic lockdown on and off, and enforces the anti-scam delay. */
object Shield {
    enum class State { OFF, ON, LOCKDOWN, NEEDS_PERMISSION, INTERRUPTED }

    val state = MutableStateFlow(State.OFF)

    /** Packages whose internet connection is being cut right now. */
    val blocking = MutableStateFlow<Set<String>>(emptySet())

    fun lockdownActive(): Boolean = Prefs.lockdownUntil > System.currentTimeMillis()

    private fun wanted(): Boolean = Prefs.shieldWanted || lockdownActive()

    /** Brings the firewall service in line with what the owner has chosen. Safe to call at any time. */
    fun apply(context: Context) {
        val app = context.applicationContext
        val intent = Intent(app, ShieldVpnService::class.java)
        if (wanted()) {
            try {
                ContextCompat.startForegroundService(app, intent)
            } catch (e: IllegalStateException) {
                // Android refused a background start. The Shield resumes when Guard Eye is next opened.
                state.value = State.INTERRUPTED
            }
        } else {
            app.stopService(intent)
            state.value = State.OFF
            blocking.value = emptySet()
        }
    }

    fun turnOn(context: Context) {
        Prefs.shieldWanted = true
        Prefs.shieldOffRequestedAt = 0L
        apply(context)
    }

    /** Starts the 10-minute wait. The caller must have confirmed the owner's fingerprint or PIN first. */
    fun requestOff() {
        if (Prefs.shieldOffRequestedAt == 0L) Prefs.shieldOffRequestedAt = System.currentTimeMillis()
    }

    fun cancelOff() {
        Prefs.shieldOffRequestedAt = 0L
    }

    /** Milliseconds left before the Shield switches off, or null when no request is pending. */
    fun offRemaining(): Long? {
        val at = Prefs.shieldOffRequestedAt
        return if (at == 0L) null else ScamDelay.remaining(at, System.currentTimeMillis())
    }

    fun completeOffIfDue(context: Context): Boolean {
        if (offRemaining() != 0L) return false
        Prefs.shieldWanted = false
        Prefs.shieldOffRequestedAt = 0L
        apply(context)
        Alerts.raise(
            context, AlertType.SHIELD_OFF,
            context.getString(R.string.alert_shield_off_title),
            context.getString(R.string.alert_shield_off_body),
        )
        return true
    }

    /** [minutes] of 0 or less means "until switched off". */
    fun startLockdown(context: Context, minutes: Int) {
        val now = System.currentTimeMillis()
        Prefs.lockdownUntil = if (minutes <= 0) Long.MAX_VALUE else now + minutes * 60_000L
        apply(context)
        Alerts.raise(
            context, AlertType.LOCKDOWN,
            context.getString(R.string.alert_lockdown_title),
            context.getString(R.string.alert_lockdown_body),
            details = mapOf(
                context.getString(R.string.fp_duration) to
                    if (minutes <= 0) context.getString(R.string.lockdown_until_off) else context.getString(R.string.minutes_fmt, minutes),
            ),
            silent = true,
        )
    }

    /** The caller must have confirmed the owner's fingerprint or PIN first. */
    fun endLockdown(context: Context) {
        Prefs.lockdownUntil = 0L
        apply(context)
    }

    // "I use this app": trusting a remote-control app also waits out the anti-scam delay.

    fun requestTrust(pkg: String) {
        val m = Prefs.trustRequests.toMutableMap()
        if (pkg !in m) m[pkg] = System.currentTimeMillis()
        Prefs.trustRequests = m
    }

    fun cancelTrust(pkg: String) {
        Prefs.trustRequests = Prefs.trustRequests - pkg
    }

    fun trustRemaining(pkg: String): Long? =
        Prefs.trustRequests[pkg]?.let { ScamDelay.remaining(it, System.currentTimeMillis()) }

    fun untrust(context: Context, pkg: String) {
        Prefs.trusted = Prefs.trusted - pkg
        apply(context)
    }

    fun completeTrustIfDue(context: Context): Boolean {
        val now = System.currentTimeMillis()
        val due = Prefs.trustRequests.filter { ScamDelay.remaining(it.value, now) == 0L }.keys
        if (due.isEmpty()) return false
        Prefs.trusted = Prefs.trusted + due
        Prefs.trustRequests = Prefs.trustRequests - due
        apply(context)
        return true
    }
}
