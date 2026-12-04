package com.newsoftplc.guardfraud247.community

import android.content.Context
import com.newsoftplc.guardfraud247.BuildConfig
import com.newsoftplc.guardfraud247.core.ScamNumber
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Community scam-call intelligence (specification 3.13).
 *
 * Privacy rule: the phone number never leaves the phone. The app hashes it (core ScamNumber) and sends
 * or looks up the hash only. The shared warning list is downloaded daily as hashes, so most lookups
 * happen offline and the server never learns which numbers a user receives calls from.
 */
object ScamReports {
    private val base = BuildConfig.LIST_URL.substringBefore("/v1/")
    private const val LIST_FILE = "scamlist.json"
    private const val LIST_MAX_AGE_MS = 24L * 60 * 60 * 1000

    @Volatile private var warned: Map<String, Int>? = null

    private fun country(): String = Locale.getDefault().country.uppercase().take(2)

    /** Sends one report for a caller. Returns the community count, or null if the server was unreachable. */
    fun report(number: String): Int? {
        val h = ScamNumber.hash(number) ?: return null
        return runCatching {
            val c = URL("$base/v1/scam/report").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.connectTimeout = 15_000; c.readTimeout = 15_000
            c.setRequestProperty("Content-Type", "application/json"); c.doOutput = true
            c.outputStream.use { it.write(JSONObject().put("number_hash", h).put("country", country()).toString().toByteArray()) }
            JSONObject(c.inputStream.bufferedReader().readText()).optInt("reports", 0)
        }.getOrNull()
    }

    /** Community reports for a caller: the offline list first, then the server when online. */
    fun reportsFor(context: Context, number: String, online: Boolean = true): Int {
        val h = ScamNumber.hash(number) ?: return 0
        val cached = list(context)[h]
        if (cached != null || !online) return cached ?: 0
        return runCatching {
            val c = URL("$base/v1/scam/check?h=$h").openConnection() as HttpURLConnection
            c.connectTimeout = 8_000; c.readTimeout = 8_000
            JSONObject(c.inputStream.bufferedReader().readText()).optInt("reports", 0)
        }.getOrDefault(0)
    }

    fun level(reports: Int): ScamNumber.Level = ScamNumber.level(reports)

    /** Refreshes the shared warning list when it is older than a day. Call from a background thread. */
    fun refreshIfStale(context: Context) {
        val f = File(context.filesDir, LIST_FILE)
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < LIST_MAX_AGE_MS) return
        runCatching {
            val c = URL("$base/v1/scamlist.json").openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            val text = c.inputStream.bufferedReader().readText()
            JSONObject(text)  // must parse before it replaces the old file
            f.writeText(text); warned = null
        }
    }

    private fun list(context: Context): Map<String, Int> {
        warned?.let { return it }
        val f = File(context.filesDir, LIST_FILE)
        val m = HashMap<String, Int>()
        if (f.exists()) runCatching {
            val arr = JSONObject(f.readText()).getJSONArray("entries")
            for (i in 0 until arr.length()) { val e = arr.getJSONObject(i); m[e.getString("h")] = e.getInt("n") }
        }
        warned = m
        return m
    }
}
