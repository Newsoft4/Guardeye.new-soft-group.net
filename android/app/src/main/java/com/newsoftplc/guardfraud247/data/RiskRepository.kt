package com.newsoftplc.guardfraud247.data

import android.content.Context
import com.newsoftplc.guardfraud247.BuildConfig
import com.newsoftplc.guardfraud247.core.GeoResult
import com.newsoftplc.guardfraud247.core.GeoTable
import com.newsoftplc.guardfraud247.core.RiskList
import com.newsoftplc.guardfraud247.core.RiskListCodec
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Holds the signed risk list: the copy shipped in the app, replaced by newer signed downloads. */
object RiskRepository {
    private val EMPTY = RiskList(0, "", emptyList(), emptyList())
    private const val DAY_MS = 24L * 60 * 60 * 1000

    @Volatile private var cached: RiskList? = null

    /** False when neither the downloaded nor the shipped list verified. The app then shows a warning. */
    @Volatile var listTrusted: Boolean = true
        private set

    fun current(context: Context): RiskList {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val app = context.applicationContext
            val shipped = runCatching {
                val data = app.assets.open("risklist.json").use { it.readBytes() }
                val sig = app.assets.open("risklist.json.sig").use { it.readBytes() }.toString(Charsets.UTF_8)
                RiskListCodec.accept(data, sig, BuildConfig.LIST_PUBLIC_KEY, 0)
            }.getOrNull()
            val downloaded = runCatching {
                val data = File(app.filesDir, "risklist.json").readBytes()
                val sig = File(app.filesDir, "risklist.json.sig").readText()
                RiskListCodec.accept(data, sig, BuildConfig.LIST_PUBLIC_KEY, shipped?.version ?: 0)
            }.getOrNull()
            val best = downloaded ?: shipped
            listTrusted = best != null
            return (best ?: EMPTY).also { cached = it; if (it.version > 0) Prefs.listVersion = it.version }
        }
    }

    /**
     * Downloads the list and its signature. The request carries no identifier of the phone or its owner.
     * Returns true when a newer signed list was installed. Call from a background thread.
     */
    fun update(context: Context, force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        if (!force && now - Prefs.lastListCheck < DAY_MS) return false
        Prefs.lastListCheck = now
        return try {
            val have = current(context).version
            val data = fetch(BuildConfig.LIST_URL)
            val sig = fetch(BuildConfig.LIST_URL + ".sig").toString(Charsets.UTF_8)
            val list = RiskListCodec.accept(data, sig, BuildConfig.LIST_PUBLIC_KEY, have)
            if (list.version <= have) return false
            val dir = context.applicationContext.filesDir
            File(dir, "risklist.json").writeBytes(data)
            File(dir, "risklist.json.sig").writeText(sig)
            cached = list
            listTrusted = true
            Prefs.listVersion = list.version
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun fetch(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", "Guard Eye")
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.use { input ->
                val bytes = input.readBytes()
                if (bytes.size > 2_000_000) throw IllegalStateException("List too large")
                bytes
            }
        } finally {
            c.disconnect()
        }
    }
}

/** On-device IP location lookup. The table ships inside the app; no lookup leaves the phone. */
object GeoRepository {
    @Volatile private var table: GeoTable? = null

    fun lookup(context: Context, ip: String): GeoResult? {
        val t = table ?: synchronized(this) {
            table ?: runCatching {
                context.applicationContext.assets.open("geo/ipv4.csv").bufferedReader().useLines { GeoTable.parse(it) }
            }.getOrElse { GeoTable.parse(emptySequence()) }.also { table = it }
        }
        return t.lookup(ip)
    }
}
