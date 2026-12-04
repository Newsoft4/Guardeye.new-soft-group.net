package com.newsoftplc.guardfraud247.core

object Matcher {

    /** App stores Guard Eye accepts as official sources for a genuine app. */
    val OFFICIAL_INSTALLERS = setOf(
        "com.android.vending",              // Google Play
        "com.sec.android.app.samsungapps",  // Samsung Galaxy Store
        "com.huawei.appmarket",             // Huawei AppGallery
        "com.xiaomi.mipicks",               // Xiaomi GetApps
        "com.amazon.venezia",               // Amazon Appstore
    )

    /** Installed apps that are on the risk list, matched by package name or by signing certificate. */
    fun findRisky(apps: List<InstalledApp>, list: RiskList): List<RiskFinding> {
        val byPkg = list.risky.associateBy { it.pkg }
        val byCert = list.risky.filter { it.certSha256 != null }.associateBy { it.certSha256!! }
        return apps.mapNotNull { app ->
            val entry = byPkg[app.pkg] ?: app.certSha256.firstNotNullOfOrNull { byCert[it] }
            entry?.let { RiskFinding(app, it) }
        }
    }

    /** Package names the Shield must cut off: listed, installed, marked block, and not trusted by the owner. */
    fun packagesToBlock(apps: List<InstalledApp>, list: RiskList, trusted: Set<String>): Set<String> =
        findRisky(apps, list).filter { it.entry.block && it.app.pkg !in trusted }.map { it.app.pkg }.toSet()

    /**
     * Fake app detector (spec 3.10).
     * WRONG_SIGNATURE: carries a genuine app's package name but is signed by someone else.
     * SIDELOADED: the genuine package, correctly signed, but installed from outside an official store.
     * IMITATES_NAME: a different package using a genuine app's display name.
     */
    fun findFakes(apps: List<InstalledApp>, list: RiskList): List<FakeFinding> {
        val out = ArrayList<FakeFinding>()
        val byPkg = list.genuine.associateBy { it.pkg }
        val byName = list.genuine.associateBy { cleanName(it.name) }
        for (app in apps) {
            val g = byPkg[app.pkg]
            if (g != null) {
                val signedByPublisher = g.certSha256.isEmpty() || app.certSha256.any { it in g.certSha256 }
                when {
                    !signedByPublisher -> out.add(FakeFinding(app, g, FakeKind.WRONG_SIGNATURE))
                    !app.system && app.installer !in OFFICIAL_INSTALLERS -> out.add(FakeFinding(app, g, FakeKind.SIDELOADED))
                }
                continue
            }
            if (app.system) continue
            val imitated = byName[cleanName(app.label)]
            if (imitated != null) out.add(FakeFinding(app, imitated, FakeKind.IMITATES_NAME))
        }
        return out
    }

    private fun cleanName(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }
}
