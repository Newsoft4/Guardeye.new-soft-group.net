package com.newsoftplc.guardfraud247.core

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The checks themselves, as plain functions, so they run two ways:
 * from Gradle through CoreTest (JUnit), and from the command line through RunChecks.kt.
 */
object Checks {
    const val DEV_KEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEfYjcnlIqXWxrD6gi70WKtS7U2dBn47kv4GZqFMYWWAU2i5OoBR14Q0MqBSdKeFOq50NeLP3jpRLZSvEtffGQWQ=="

    private const val CERT_A = "AA11AA11AA11AA11AA11AA11AA11AA11AA11AA11AA11AA11AA11AA11AA11AA11"
    private const val CERT_B = "BB22BB22BB22BB22BB22BB22BB22BB22BB22BB22BB22BB22BB22BB22BB22BB22"

    private val sampleJson = """
        {"version": 7, "issued": "2026-10-11",
         "risky": [
           {"package": "com.anydesk.anydeskandroid", "name": "AnyDesk", "category": "remote_control",
            "severity": "high", "block": true, "cert_sha256": null,
            "reason": {"en": "Lets another person control your phone.", "fr": "Contrôle à distance."}},
           {"package": "com.example.viewer", "name": "Viewer", "category": "remote_control",
            "severity": "medium", "block": false, "cert_sha256": "$CERT_B", "reason": {"en": "Controls other devices."}}
         ],
         "genuine": [
           {"package": "com.example.samplebank", "name": "Sample Bank", "cert_sha256": ["$CERT_A"]}
         ]}
    """.trimIndent()

    private fun app(pkg: String, label: String = pkg, cert: String = CERT_A, installer: String? = "com.android.vending", system: Boolean = false) =
        InstalledApp(pkg, label, listOf(cert), installer, system)

    fun json() {
        val v = MiniJson.parse("""{"a":[1,2.5,-3e2,true,false,null],"b":{"c":"x\"y\nA"},"d":""}""") as Map<*, *>
        assertEquals(listOf(1.0, 2.5, -300.0, true, false, null), v["a"])
        assertEquals("x\"y\nA", (v["b"] as Map<*, *>)["c"])
        assertEquals("", v["d"])
        assertFailsWith<MiniJson.JsonError> { MiniJson.parse("""{"a":1,}""") }
        assertFailsWith<MiniJson.JsonError> { MiniJson.parse("""{"a":1} x""") }
        assertFailsWith<MiniJson.JsonError> { MiniJson.parse("""["unterminated""") }
    }

    fun riskListParsing() {
        val list = RiskListCodec.parse(sampleJson)
        assertEquals(7, list.version)
        assertEquals(2, list.risky.size)
        assertEquals("Contrôle à distance.", list.risky[0].reasonFor("fr"))
        assertEquals("Lets another person control your phone.", list.risky[0].reasonFor("ha"), "falls back to English")
        assertNull(list.risky[0].certSha256)
        assertEquals(CERT_A, list.genuine[0].certSha256[0])
        assertFailsWith<RiskListCodec.InvalidList> { RiskListCodec.parse("""{"risky":[]}""") }
    }

    /** Verifies the list that ships inside the app against the signature made by tools/risklist_tool.py. */
    fun shippedListSignature(assetsDir: File) {
        val data = File(assetsDir, "risklist.json").readBytes()
        val sig = File(assetsDir, "risklist.json.sig").readText()
        assertTrue(RiskListCodec.verify(data, sig, DEV_KEY), "shipped list must verify with the development key")
        val list = RiskListCodec.accept(data, sig, DEV_KEY, currentVersion = 1)
        assertTrue(list.risky.any { it.pkg == "com.anydesk.anydeskandroid" && it.block })

        val tampered = data.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        assertFalse(RiskListCodec.verify(tampered, sig, DEV_KEY), "a changed list must not verify")
        assertFalse(RiskListCodec.verify(data, "not-base64!", DEV_KEY))
        assertFalse(RiskListCodec.verify(data, sig, "AAAA"))
        assertFailsWith<RiskListCodec.InvalidList>("older list is refused") {
            RiskListCodec.accept(data, sig, DEV_KEY, currentVersion = list.version + 1)
        }
    }

    fun riskyMatching() {
        val list = RiskListCodec.parse(sampleJson)
        val apps = listOf(
            app("com.anydesk.anydeskandroid", "AnyDesk"),
            app("com.renamed.viewer", "Totally Fine", cert = CERT_B), // listed signer, new package name
            app("com.whatsapp", "WhatsApp"),
        )
        val found = Matcher.findRisky(apps, list)
        assertEquals(setOf("com.anydesk.anydeskandroid", "com.renamed.viewer"), found.map { it.app.pkg }.toSet())
        assertEquals(setOf("com.anydesk.anydeskandroid"), Matcher.packagesToBlock(apps, list, emptySet()), "only block:true entries")
        assertEquals(emptySet(), Matcher.packagesToBlock(apps, list, setOf("com.anydesk.anydeskandroid")), "trusted apps are not blocked")
    }

    fun fakeAppDetection() {
        val list = RiskListCodec.parse(sampleJson)
        fun kinds(a: InstalledApp) = Matcher.findFakes(listOf(a), list).map { it.kind }
        assertEquals(emptyList(), kinds(app("com.example.samplebank", "Sample Bank")), "genuine app from Play is clean")
        assertEquals(listOf(FakeKind.WRONG_SIGNATURE), kinds(app("com.example.samplebank", "Sample Bank", cert = CERT_B)))
        assertEquals(listOf(FakeKind.SIDELOADED), kinds(app("com.example.samplebank", "Sample Bank", installer = null)))
        assertEquals(listOf(FakeKind.IMITATES_NAME), kinds(app("com.evil.bank", "Sample  BANK")))
        assertEquals(emptyList(), kinds(app("com.vendor.preload", "Sample Bank", system = true)), "system apps are not name-matched")
        assertEquals(emptyList(), kinds(app("com.other", "Other")))
    }

    private fun ipv4(proto: Int, src: IntArray, dst: IntArray, sport: Int, dport: Int, options: Int = 0): ByteArray {
        val ihl = 5 + options
        val b = ByteArray(ihl * 4 + 8)
        b[0] = (0x40 or ihl).toByte()
        b[9] = proto.toByte()
        for (i in 0..3) { b[12 + i] = src[i].toByte(); b[16 + i] = dst[i].toByte() }
        val t = ihl * 4
        b[t] = (sport shr 8).toByte(); b[t + 1] = sport.toByte()
        b[t + 2] = (dport shr 8).toByte(); b[t + 3] = dport.toByte()
        return b
    }

    fun packetParsing() {
        val tcp = ipv4(6, intArrayOf(10, 111, 0, 2), intArrayOf(203, 0, 113, 48), 51000, 443)
        val p = assertNotNull(PacketParser.parse(tcp, tcp.size))
        assertEquals("203.0.113.48", p.destination)
        assertEquals("10.111.0.2", p.source)
        assertEquals(443, p.destinationPort)
        assertEquals(51000, p.sourcePort)
        assertEquals("TCP", p.protocolName)

        val udpOpts = ipv4(17, intArrayOf(10, 111, 0, 2), intArrayOf(198, 51, 100, 7), 5353, 21116, options = 2)
        val u = assertNotNull(PacketParser.parse(udpOpts, udpOpts.size))
        assertEquals(21116, u.destinationPort, "ports are read after IP options")
        assertEquals("UDP", u.protocolName)

        val v6 = ByteArray(48)
        v6[0] = 0x60
        v6[6] = 6 // next header TCP
        v6[8] = 0xfd.toByte(); v6[23] = 2
        v6[24] = 0x20; v6[25] = 0x01; v6[26] = 0x0d; v6[27] = 0xb8.toByte(); v6[39] = 9
        v6[42] = 0x01; v6[43] = 0xbb.toByte() // dport 443
        val s = assertNotNull(PacketParser.parse(v6, v6.size))
        assertEquals(6, s.ipVersion)
        assertEquals(443, s.destinationPort)
        assertTrue(s.destination.startsWith("2001:db8"))

        assertNull(PacketParser.parse(ByteArray(10), 10), "too short")
        assertNull(PacketParser.parse(byteArrayOf(0x10, 0, 0, 0), 4), "unknown IP version")
        assertNull(PacketParser.parse(tcp, 0))
        val truncated = assertNotNull(PacketParser.parse(tcp, 20))
        assertEquals(0, truncated.destinationPort, "no ports when the transport header is missing")
    }

    fun dnsQueryName() {
        fun query(name: String, response: Boolean = false, dport: Int = 53): ByteArray {
            val labels = name.split('.')
            val q = ByteArray(12 + labels.sumOf { it.length + 1 } + 1 + 4)
            if (response) q[2] = 0x80.toByte()
            q[5] = 1
            var i = 12
            for (l in labels) { q[i++] = l.length.toByte(); for (c in l) q[i++] = c.code.toByte() }
            val head = ipv4(17, intArrayOf(10, 111, 0, 2), intArrayOf(8, 8, 8, 8), 40000, dport)
            return head + q
        }
        fun nameOf(b: ByteArray, len: Int = b.size) = PacketParser.parse(b, len)?.let { DnsQuery.name(b, len, it) }
        assertEquals("relay.example.net", nameOf(query("Relay.Example.net")))
        assertNull(nameOf(query("relay.example.net", response = true)), "responses are ignored")
        assertNull(nameOf(query("relay.example.net", dport = 443)), "only port 53")
        val q = query("relay.example.net")
        assertNull(nameOf(q, q.size - 8), "truncated name")
        val tcp = ipv4(6, intArrayOf(10, 111, 0, 2), intArrayOf(8, 8, 8, 8), 40000, 53)
        assertNull(nameOf(tcp), "TCP is not parsed as DNS")
        assertNull(nameOf(query("bad name.example")), "invalid characters")
    }

    fun geoLookup() {
        val table = GeoTable.parse(sequenceOf(
            "# start,end,country,city,operator",
            "203.0.113.0,203.0.113.255,ZZ,Test City,Example Hosting",
            "198.51.100.0,198.51.100.255,ZZ,,Example Net",
            "bad line", "9.9.9.9,1.1.1.1,XX,,",
        ))
        assertEquals(2, table.size)
        assertEquals(GeoResult("ZZ", "Test City", "Example Hosting"), table.lookup("203.0.113.48"))
        assertEquals("Example Net", table.lookup("198.51.100.0")?.operator)
        assertNull(table.lookup("203.0.114.0"))
        assertNull(table.lookup("2001:db8::1"))
        assertTrue(GeoTable.isPrivate("192.168.1.4"))
        assertTrue(GeoTable.isPrivate("10.111.0.2"))
        assertTrue(GeoTable.isPrivate("100.64.0.1"))
        assertFalse(GeoTable.isPrivate("203.0.113.48"))
    }

    private val clean = HealthFacts(
        screenLock = true, patchAgeDays = 30, rootSigns = false, developerOptions = false, usbDebugging = false,
        wirelessDebugging = false, unknownSourceApps = 0, shieldOn = true, riskyUnblocked = 0, riskyBlocked = 0,
        fakeApps = 0, powerfulAccessApps = 0,
    )

    fun healthScore() {
        val ok = HealthScore.evaluate(clean)
        assertEquals(100, ok.score); assertEquals(Level.SAFE, ok.level); assertTrue(ok.issues.isEmpty())

        val blocked = HealthScore.evaluate(clean.copy(riskyBlocked = 1))
        assertEquals(Level.SAFE, blocked.level, "a blocked remote-control app keeps the phone safe")
        assertEquals(98, blocked.score)

        val debug = HealthScore.evaluate(clean.copy(developerOptions = true, usbDebugging = true))
        assertEquals(Level.NEEDS_ATTENTION, debug.level); assertEquals(90, debug.score)

        val fake = HealthScore.evaluate(clean.copy(fakeApps = 1, screenLock = false))
        assertEquals(Level.AT_RISK, fake.level)
        assertEquals(IssueCode.FAKE_APP, fake.issues.first().code, "most serious issue first")
        assertEquals(40, fake.score)

        val worst = HealthScore.evaluate(HealthFacts(false, 900, true, true, true, true, 3, false, 2, 0, 2, 2))
        assertEquals(0, worst.score, "score never goes below zero")
        assertEquals(Level.SAFE, HealthScore.evaluate(clean.copy(patchAgeDays = null)).level, "unknown patch date is not penalised")
    }

    fun scamDelay() {
        val t0 = 1_000_000L
        assertEquals(ScamDelay.DELAY_MS, ScamDelay.remaining(0, t0), "no request made")
        assertEquals(ScamDelay.DELAY_MS, ScamDelay.remaining(t0, t0))
        assertEquals(1L, ScamDelay.remaining(t0, t0 + ScamDelay.DELAY_MS - 1))
        assertEquals(0L, ScamDelay.remaining(t0, t0 + ScamDelay.DELAY_MS))
        assertEquals(ScamDelay.DELAY_MS, ScamDelay.remaining(t0, t0 - 5_000), "clock moved back does not shorten the wait")
        assertEquals("10:00", ScamDelay.format(ScamDelay.DELAY_MS))
        assertEquals("00:01", ScamDelay.format(1))
        assertEquals("00:00", ScamDelay.format(0))
    }

    fun scamNumber() {
        assertEquals("+2348031234567", ScamNumber.normalise("0803 123 4567"))
        assertEquals("+2348031234567", ScamNumber.normalise("+234 (803) 123-4567"))
        assertEquals("+2348031234567", ScamNumber.normalise("00234 803 1234567"))
        assertEquals("+447700900123", ScamNumber.normalise("+44 7700 900123"))
        assertNull(ScamNumber.normalise("12345"))
        assertNull(ScamNumber.normalise("not a number"))
        val h = ScamNumber.hash("0803 123 4567")
        assertNotNull(h); assertEquals(64, h!!.length)
        assertEquals(h, ScamNumber.hash("+2348031234567"))  // same number, same hash, however it was typed
        assertFalse(h.contains("803"))
        assertEquals(ScamNumber.Level.NONE, ScamNumber.level(0))
        assertEquals(ScamNumber.Level.MEDIUM, ScamNumber.level(3))
        assertEquals(ScamNumber.Level.HIGH, ScamNumber.level(37))
    }

    fun quietHours() {
        val night = QuietHours.Schedule(enabled = true, from = 22 * 60, to = 6 * 60, days = setOf(1, 2, 3, 4, 5, 6, 7),
            allowed = setOf("0803 123 4567"))
        assertEquals(1350, QuietHours.parseTime("22:30")); assertEquals(330, QuietHours.parseTime("5.30")); assertNull(QuietHours.parseTime("25:00"))
        assertEquals("06:05", QuietHours.formatTime(365))
        assertTrue(QuietHours.isActive(night, 23 * 60, 3))          // 23:00 Wednesday
        assertTrue(QuietHours.isActive(night, 2 * 60, 4))           // 02:00 Thursday, window started Wednesday
        assertFalse(QuietHours.isActive(night, 12 * 60, 3))         // midday
        assertFalse(QuietHours.isActive(night, 6 * 60, 4))          // the end minute is open again
        assertFalse(QuietHours.isActive(night.copy(enabled = false), 23 * 60, 3))
        val weeknights = night.copy(days = setOf(1, 2, 3, 4, 5))
        assertTrue(QuietHours.isActive(weeknights, 2 * 60, 6))      // early Saturday belongs to Friday night
        assertFalse(QuietHours.isActive(weeknights, 23 * 60, 6))    // Saturday night is open
        val day = QuietHours.Schedule(enabled = true, from = 9 * 60, to = 17 * 60, days = setOf(1))
        assertTrue(QuietHours.isActive(day, 10 * 60, 1)); assertFalse(QuietHours.isActive(day, 10 * 60, 2))
        val t = 1_700_000_000_000L
        assertEquals(QuietHours.Decision.OFF, QuietHours.decide(night, "+2347001112222", 12 * 60, 3, t, null))
        assertEquals(QuietHours.Decision.DECLINE, QuietHours.decide(night, "+2347001112222", 23 * 60, 3, t, null))
        assertEquals(QuietHours.Decision.ALLOW, QuietHours.decide(night, "+2348031234567", 23 * 60, 3, t, null))   // on the list, however typed
        assertEquals(QuietHours.Decision.ALLOW, QuietHours.decide(night, "+2347001112222", 23 * 60, 3, t, t - 60_000))  // rang a minute ago
        assertEquals(QuietHours.Decision.DECLINE, QuietHours.decide(night, "+2347001112222", 23 * 60, 3, t, t - 10 * 60_000))
        assertEquals(QuietHours.Decision.DECLINE, QuietHours.decide(night.copy(allowRepeat = false), "+2347001112222", 23 * 60, 3, t, t - 60_000))
    }

    fun all(assetsDir: File): List<Pair<String, () -> Unit>> = listOf(
        "json" to ::json,
        "risk list parsing" to ::riskListParsing,
        "shipped list signature" to { shippedListSignature(assetsDir) },
        "risky app matching" to ::riskyMatching,
        "fake app detection" to ::fakeAppDetection,
        "packet parsing" to ::packetParsing,
        "dns query name" to ::dnsQueryName,
        "geo lookup" to ::geoLookup,
        "health score" to ::healthScore,
        "scam delay" to ::scamDelay,
        "scam number hashing" to ::scamNumber,
        "quiet hours" to ::quietHours,
    )
}
