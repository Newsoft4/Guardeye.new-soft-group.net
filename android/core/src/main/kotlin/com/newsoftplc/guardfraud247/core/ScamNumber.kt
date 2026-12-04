package com.newsoftplc.guardfraud247.core

import java.security.MessageDigest

/**
 * Community scam-call reports, designed so that Newsoft never holds a phone number.
 *
 * The app normalises the caller's number to international form, hashes it with SHA-256 and sends only
 * the hash. The server counts hashes. When the next person receives a call from the same number, the app
 * hashes it the same way and asks the server how many reports that hash has. Nobody, Newsoft included,
 * can turn the hash back into a number, and the server never learns who reported or who asked.
 */
object ScamNumber {
    /** "+234 (0)803-123 4567" with default country 234 -> "+2348031234567". Returns null if not a number. */
    fun normalise(raw: String, defaultCountryCode: String = "234"): String? {
        var digits = raw.filter { it.isDigit() || it == '+' }
        if (digits.startsWith("00")) digits = "+" + digits.drop(2)
        val plus = digits.startsWith("+")
        digits = digits.filter { it.isDigit() }
        if (digits.length < 7 || digits.length > 15) return null
        val international = when {
            plus -> digits
            digits.startsWith("0") -> defaultCountryCode + digits.drop(1)
            digits.startsWith(defaultCountryCode) && digits.length >= 12 -> digits
            else -> defaultCountryCode + digits
        }
        if (international.length < 9 || international.length > 15) return null
        return "+$international"
    }

    /** Lower-case hex SHA-256 of the normalised number, or null if the input is not a number. */
    fun hash(raw: String, defaultCountryCode: String = "234"): String? {
        val n = normalise(raw, defaultCountryCode) ?: return null
        return MessageDigest.getInstance("SHA-256").digest(n.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** How strongly to warn, given the number of community reports. */
    fun level(reports: Int): Level = when {
        reports >= 10 -> Level.HIGH
        reports >= 3 -> Level.MEDIUM
        reports >= 1 -> Level.LOW
        else -> Level.NONE
    }

    enum class Level { NONE, LOW, MEDIUM, HIGH }
}
