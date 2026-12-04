package com.newsoftplc.guardfraud247.core

/**
 * Quiet hours: a window in which incoming calls are declined on the phone, while data, SMS and
 * outgoing calls carry on as normal.
 *
 * The decision is made here, from plain numbers, so it can be checked without Android:
 * - [from] and [to] are minutes after midnight (22:00 = 1320). A window may cross midnight.
 * - [days] holds ISO weekday numbers (1 = Monday … 7 = Sunday) on which the window STARTS.
 * - A caller on the owner's "always let through" list is never declined.
 * - A caller who rings again within [REPEAT_WINDOW_MS] is let through (someone with an emergency
 *   rings twice), unless the owner has switched that rule off.
 */
object QuietHours {
    const val REPEAT_WINDOW_MS = 3 * 60 * 1000L
    const val MAX_ALLOWED = 20

    data class Schedule(
        val enabled: Boolean,
        val from: Int,
        val to: Int,
        val days: Set<Int>,
        val allowRepeat: Boolean = true,
        val allowed: Set<String> = emptySet(),
    )

    enum class Decision { ALLOW, DECLINE, OFF }

    /** "22:30" -> 1350, or null if the text is not a time of day. */
    fun parseTime(text: String): Int? {
        val m = Regex("""^\s*(\d{1,2})[:.hH](\d{2})\s*$""").find(text) ?: return null
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        if (h !in 0..23 || min !in 0..59) return null
        return h * 60 + min
    }

    fun formatTime(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)

    /**
     * Whether the window is open at [minuteOfDay] on ISO weekday [isoDay].
     * A window that crosses midnight (22:00–06:00) started the previous day, so the day check uses that day.
     */
    fun isActive(s: Schedule, minuteOfDay: Int, isoDay: Int): Boolean {
        if (!s.enabled || s.days.isEmpty() || s.from == s.to) return false
        val previousDay = if (isoDay == 1) 7 else isoDay - 1
        return if (s.from < s.to) {
            minuteOfDay >= s.from && minuteOfDay < s.to && isoDay in s.days
        } else {
            (minuteOfDay >= s.from && isoDay in s.days) || (minuteOfDay < s.to && previousDay in s.days)
        }
    }

    /**
     * What to do with an incoming call from [number] now.
     * [lastCallFromSameNumberAt] is when that number last rang (epoch ms), or null; [now] is epoch ms.
     */
    fun decide(
        s: Schedule, number: String, minuteOfDay: Int, isoDay: Int,
        now: Long, lastCallFromSameNumberAt: Long?, defaultCountryCode: String = "234",
    ): Decision {
        if (!isActive(s, minuteOfDay, isoDay)) return Decision.OFF
        val n = ScamNumber.normalise(number, defaultCountryCode)
        if (n != null && s.allowed.any { ScamNumber.normalise(it, defaultCountryCode) == n }) return Decision.ALLOW
        if (s.allowRepeat && lastCallFromSameNumberAt != null && now - lastCallFromSameNumberAt in 0..REPEAT_WINDOW_MS) return Decision.ALLOW
        return Decision.DECLINE
    }
}
