package com.newsoftplc.guardfraud247.core

/** One app Guard Eye treats as risky (remote control, stalkerware, screen mirroring). */
data class RiskEntry(
    val pkg: String,
    val name: String,
    val category: String,
    val severity: String,
    /** True when the Shield firewall must cut this app's internet connection. */
    val block: Boolean,
    /** Upper-case hex SHA-256 of the signing certificate, when known. */
    val certSha256: String?,
    /** Plain-language reason, keyed by language code ("en", "fr", ...). */
    val reason: Map<String, String>,
) {
    fun reasonFor(lang: String): String = reason[lang] ?: reason["en"] ?: ""
}

/** A genuine app (bank, payment, government) and the certificates its real publisher signs with. */
data class GenuineApp(
    val pkg: String,
    val name: String,
    val certSha256: List<String>,
)

data class RiskList(
    val version: Int,
    val issued: String,
    val risky: List<RiskEntry>,
    val genuine: List<GenuineApp>,
)

/** What the scanner knows about one installed app. No Android types, so this is testable on a desktop JVM. */
data class InstalledApp(
    val pkg: String,
    val label: String,
    val certSha256: List<String>,
    val installer: String?,
    val system: Boolean,
    val firstInstall: Long = 0L,
)

data class RiskFinding(val app: InstalledApp, val entry: RiskEntry)

enum class FakeKind { WRONG_SIGNATURE, SIDELOADED, IMITATES_NAME }

data class FakeFinding(val app: InstalledApp, val genuine: GenuineApp, val kind: FakeKind)

fun normaliseHex(s: String): String = s.filter { it.isLetterOrDigit() }.uppercase()
