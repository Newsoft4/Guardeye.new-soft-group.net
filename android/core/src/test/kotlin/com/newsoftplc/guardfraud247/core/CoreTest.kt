package com.newsoftplc.guardfraud247.core

import java.io.File
import kotlin.test.Test

/** JUnit entry points. Run with: ./gradlew :core:test */
class CoreTest {
    // Gradle runs tests with the module directory (android/core) as the working directory.
    private val assets = File("../app/src/main/assets")

    @Test fun json() = Checks.json()
    @Test fun riskListParsing() = Checks.riskListParsing()
    @Test fun shippedListSignature() = Checks.shippedListSignature(assets)
    @Test fun riskyMatching() = Checks.riskyMatching()
    @Test fun fakeAppDetection() = Checks.fakeAppDetection()
    @Test fun packetParsing() = Checks.packetParsing()
    @Test fun dnsQueryName() = Checks.dnsQueryName()
    @Test fun geoLookup() = Checks.geoLookup()
    @Test fun healthScore() = Checks.healthScore()
    @Test fun scamDelay() = Checks.scamDelay()
}
