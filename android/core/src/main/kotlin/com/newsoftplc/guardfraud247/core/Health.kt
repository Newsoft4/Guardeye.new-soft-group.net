package com.newsoftplc.guardfraud247.core

/** Everything the safety score depends on. Collected by the Android layer, scored here. */
data class HealthFacts(
    val screenLock: Boolean,
    /** Days since the Android security patch date; null when the phone does not report one. */
    val patchAgeDays: Int?,
    val rootSigns: Boolean,
    val developerOptions: Boolean,
    val usbDebugging: Boolean,
    val wirelessDebugging: Boolean,
    /** User apps that were installed from outside an official app store. */
    val unknownSourceApps: Int,
    val shieldOn: Boolean,
    /** Risky apps installed and not blocked by the Shield (Shield off, or the owner marked them trusted). */
    val riskyUnblocked: Int,
    /** Risky apps installed and currently blocked. */
    val riskyBlocked: Int,
    val fakeApps: Int,
    /** Untrusted apps holding accessibility or device-admin access. */
    val powerfulAccessApps: Int,
)

enum class Level { SAFE, NEEDS_ATTENTION, AT_RISK }

enum class IssueCode {
    FAKE_APP, RISKY_APP_UNBLOCKED, ROOT, POWERFUL_ACCESS, NO_SCREEN_LOCK, SHIELD_OFF,
    USB_DEBUGGING, WIRELESS_DEBUGGING, OLD_PATCH, UNKNOWN_SOURCES, DEVELOPER_OPTIONS, RISKY_APP_BLOCKED,
}

data class Issue(val code: IssueCode, val penalty: Int, val count: Int = 1)

data class HealthResult(val score: Int, val level: Level, val issues: List<Issue>)

object HealthScore {
    const val OLD_PATCH_DAYS = 365

    /** Score from 0 to 100, with issues ordered most serious first (spec 3.3 and 3.6). */
    fun evaluate(f: HealthFacts): HealthResult {
        val issues = ArrayList<Issue>()
        if (f.fakeApps > 0) issues.add(Issue(IssueCode.FAKE_APP, 40, f.fakeApps))
        if (f.riskyUnblocked > 0) issues.add(Issue(IssueCode.RISKY_APP_UNBLOCKED, 30, f.riskyUnblocked))
        if (f.rootSigns) issues.add(Issue(IssueCode.ROOT, 30))
        if (f.powerfulAccessApps > 0) issues.add(Issue(IssueCode.POWERFUL_ACCESS, 20, f.powerfulAccessApps))
        if (!f.screenLock) issues.add(Issue(IssueCode.NO_SCREEN_LOCK, 20))
        if (!f.shieldOn) issues.add(Issue(IssueCode.SHIELD_OFF, 15))
        if (f.usbDebugging) issues.add(Issue(IssueCode.USB_DEBUGGING, 10))
        if (f.wirelessDebugging) issues.add(Issue(IssueCode.WIRELESS_DEBUGGING, 10))
        if (f.patchAgeDays != null && f.patchAgeDays > OLD_PATCH_DAYS) issues.add(Issue(IssueCode.OLD_PATCH, 10))
        if (f.unknownSourceApps > 0) issues.add(Issue(IssueCode.UNKNOWN_SOURCES, 5, f.unknownSourceApps))
        if (f.developerOptions && !f.usbDebugging && !f.wirelessDebugging) issues.add(Issue(IssueCode.DEVELOPER_OPTIONS, 3))
        if (f.riskyBlocked > 0) issues.add(Issue(IssueCode.RISKY_APP_BLOCKED, 2, f.riskyBlocked))

        val score = (100 - issues.sumOf { it.penalty }).coerceIn(0, 100)
        val worst = issues.maxOfOrNull { it.penalty } ?: 0
        val level = when {
            worst >= 30 -> Level.AT_RISK
            worst >= 10 -> Level.NEEDS_ATTENTION
            else -> Level.SAFE
        }
        return HealthResult(score, level, issues.sortedByDescending { it.penalty })
    }
}

/** The anti-scam delay before the Shield can be switched off or an app trusted (spec 3.1). */
object ScamDelay {
    const val DELAY_MS = 10 * 60 * 1000L

    /** Milliseconds still to wait; 0 when the action may go ahead. A request time of 0 means no request. */
    fun remaining(requestedAt: Long, now: Long, delayMs: Long = DELAY_MS): Long {
        if (requestedAt <= 0L) return delayMs
        // A clock set backwards must not shorten the wait.
        if (now < requestedAt) return delayMs
        return (requestedAt + delayMs - now).coerceAtLeast(0L)
    }

    fun format(ms: Long): String {
        val total = (ms + 999) / 1000
        return "%02d:%02d".format(total / 60, total % 60)
    }
}
