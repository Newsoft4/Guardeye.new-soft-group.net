package com.newsoftplc.guardfraud247.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Small settings store. Everything stays on the phone. */
object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        if (!::sp.isInitialized) sp = context.applicationContext.getSharedPreferences("guardfraud247", Context.MODE_PRIVATE)
    }

    /** The owner agreed to the disclosure on the first screen. Nothing is scanned before this is true. */
    var consent: Boolean
        get() = sp.getBoolean("consent", false)
        set(v) = sp.edit().putBoolean("consent", v).apply()

    /** Paid access. Set when an access code or an organisation's join code is accepted by the server. */
    var licenceOrganisation: String?
        get() = sp.getString("licence_org", null)
        set(v) = sp.edit().putString("licence_org", v).apply()
    var licenceExpires: String?
        get() = sp.getString("licence_expires", null)
        set(v) = sp.edit().putString("licence_expires", v).apply()
    val licensed: Boolean get() = (licenceExpires ?: "") >= java.time.LocalDate.now().toString()

    /** Last incoming caller seen by the call screener, so "Report this caller" needs no typing. Kept only on the phone. */
    var lastCaller: String?
        get() = sp.getString("last_caller", null)
        set(v) = sp.edit().putString("last_caller", v).apply()

    // ---- Quiet hours (specification 3.14). All of it stays on the phone. ----
    var quietEnabled: Boolean
        get() = sp.getBoolean("quiet_enabled", false)
        set(v) = sp.edit().putBoolean("quiet_enabled", v).apply()
    var quietFrom: Int
        get() = sp.getInt("quiet_from", 22 * 60)
        set(v) = sp.edit().putInt("quiet_from", v).apply()
    var quietTo: Int
        get() = sp.getInt("quiet_to", 6 * 60)
        set(v) = sp.edit().putInt("quiet_to", v).apply()
    /** ISO weekdays (1 = Monday … 7 = Sunday) on which the window starts. */
    var quietDays: Set<Int>
        get() = sp.getStringSet("quiet_days", null)?.map { it.toInt() }?.toSet() ?: setOf(1, 2, 3, 4, 5, 6, 7)
        set(v) = sp.edit().putStringSet("quiet_days", v.map { it.toString() }.toSet()).apply()
    var quietAllowRepeat: Boolean
        get() = sp.getBoolean("quiet_allow_repeat", true)
        set(v) = sp.edit().putBoolean("quiet_allow_repeat", v).apply()
    /** Numbers the owner always lets through, as typed. */
    var quietAllowed: List<String>
        get() = sp.getString("quiet_allowed", null)?.let { JSONArray(it) }?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        set(v) = sp.edit().putString("quiet_allowed", JSONArray(v).toString()).apply()
    /** When each number last rang (epoch ms), so a repeat caller can be let through. Last 50 numbers only. */
    fun lastRingFrom(number: String): Long? = ringTimes().optLong(number, 0L).takeIf { it > 0L }
    fun noteRing(number: String, at: Long) {
        val o = ringTimes().put(number, at)
        while (o.length() > 50) o.remove(o.keys().next())
        sp.edit().putString("ring_times", o.toString()).apply()
    }
    private fun ringTimes() = sp.getString("ring_times", null)?.let { JSONObject(it) } ?: JSONObject()
    /** Calls declined during quiet hours: "epoch ms|number", newest last, last 100 only. Shown in Settings. */
    var quietDeclined: List<Pair<Long, String>>
        get() = sp.getString("quiet_declined", null)?.let { JSONArray(it) }?.let { a ->
            (0 until a.length()).map { a.getString(it) }.map { it.substringBefore('|').toLong() to it.substringAfter('|') }
        } ?: emptyList()
        set(v) = sp.edit().putString("quiet_declined", JSONArray(v.takeLast(100).map { "${it.first}|${it.second}" }).toString()).apply()

    var shieldWanted: Boolean
        get() = sp.getBoolean("shield_wanted", false)
        set(v) = sp.edit().putBoolean("shield_wanted", v).apply()

    /** When the owner asked to switch the Shield off; 0 when there is no pending request. */
    var shieldOffRequestedAt: Long
        get() = sp.getLong("shield_off_requested", 0L)
        set(v) = sp.edit().putLong("shield_off_requested", v).apply()

    /** Panic lockdown end time in epoch milliseconds; Long.MAX_VALUE means "until switched off"; 0 means off. */
    var lockdownUntil: Long
        get() = sp.getLong("lockdown_until", 0L)
        set(v) = sp.edit().putLong("lockdown_until", v).apply()

    var trusted: Set<String>
        get() = sp.getStringSet("trusted", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("trusted", v).apply()

    /** Pending "I use this app" requests: package name to request time. They take effect after the anti-scam delay. */
    var trustRequests: Map<String, Long>
        get() {
            val o = JSONObject(sp.getString("trust_requests", "{}") ?: "{}")
            return o.keys().asSequence().associateWith { o.getLong(it) }
        }
        set(v) = sp.edit().putString("trust_requests", JSONObject(v as Map<*, *>).toString()).apply()

    var listVersion: Int
        get() = sp.getInt("list_version", 0)
        set(v) = sp.edit().putInt("list_version", v).apply()

    var lastListCheck: Long
        get() = sp.getLong("last_list_check", 0L)
        set(v) = sp.edit().putLong("last_list_check", v).apply()

    /** The monitor remembers what it has already seen, so it alerts only on changes. */
    fun known(key: String): Set<String>? = sp.getStringSet("known_$key", null)?.toSet()
    fun setKnown(key: String, v: Set<String>) = sp.edit().putStringSet("known_$key", v).apply()

    fun knownFlag(key: String): Boolean? = if (sp.contains("flag_$key")) sp.getBoolean("flag_$key", false) else null
    fun setKnownFlag(key: String, v: Boolean) = sp.edit().putBoolean("flag_$key", v).apply()

    fun lastAlertAt(key: String): Long = sp.getLong("alerted_$key", 0L)
    fun setLastAlertAt(key: String, t: Long) = sp.edit().putLong("alerted_$key", t).apply()
}

enum class AlertType {
    RISKY_INSTALL, FAKE_APP, ACCESSIBILITY, DEVICE_ADMIN, OVERLAY, NOTIFICATION_ACCESS,
    DEBUGGING, CASTING, SHIELD_OFF, SHIELD_BLOCK, LOCKDOWN, SCAM_GUARD, CALL_RECORDER, CALL_RECORDING, RECOVERY, QUIET_HOURS,
}

data class AlertRecord(
    val id: String,
    val time: Long,
    val type: AlertType,
    val title: String,
    val body: String,
    val pkg: String?,
    /** Extra facts for the incident footprint, in display order. */
    val details: Map<String, String>,
)

/** The 90-day on-device alert log (spec 3.4). One JSON object per line. */
object AlertLog {
    private const val KEEP_MS = 90L * 24 * 60 * 60 * 1000
    private lateinit var file: File

    fun init(context: Context) {
        if (!::file.isInitialized) file = File(context.applicationContext.filesDir, "alerts.jsonl")
    }

    @Synchronized
    fun add(type: AlertType, title: String, body: String, pkg: String?, details: Map<String, String>): AlertRecord {
        val rec = AlertRecord(UUID.randomUUID().toString(), System.currentTimeMillis(), type, title, body, pkg, details)
        file.appendText(toJson(rec).toString() + "\n")
        return rec
    }

    /** Newest first. Records older than 90 days are dropped from the file as a side effect. */
    @Synchronized
    fun all(): List<AlertRecord> {
        if (!file.exists()) return emptyList()
        val cutoff = System.currentTimeMillis() - KEEP_MS
        val lines = file.readLines().filter { it.isNotBlank() }
        val kept = lines.mapNotNull { runCatching { fromJson(JSONObject(it)) }.getOrNull() }.filter { it.time >= cutoff }
        if (kept.size != lines.size) file.writeText(kept.joinToString("") { toJson(it).toString() + "\n" })
        return kept.sortedByDescending { it.time }
    }

    @Synchronized
    fun find(id: String): AlertRecord? = all().firstOrNull { it.id == id }

    private fun toJson(r: AlertRecord) = JSONObject().apply {
        put("id", r.id); put("time", r.time); put("type", r.type.name); put("title", r.title); put("body", r.body)
        if (r.pkg != null) put("pkg", r.pkg)
        val d = JSONArray()
        for ((k, v) in r.details) d.put(JSONArray().put(k).put(v))
        put("details", d)
    }

    private fun fromJson(o: JSONObject): AlertRecord {
        val details = LinkedHashMap<String, String>()
        val d = o.optJSONArray("details") ?: JSONArray()
        for (i in 0 until d.length()) d.getJSONArray(i).let { details[it.getString(0)] = it.getString(1) }
        return AlertRecord(
            o.getString("id"), o.getLong("time"), AlertType.valueOf(o.getString("type")),
            o.getString("title"), o.getString("body"), if (o.has("pkg")) o.getString("pkg") else null, details,
        )
    }
}

/** One destination a blocked app tried to reach. Only addressing is kept, never content (spec 3.7). */
data class BlockedConnection(
    val pkg: String,
    val destination: String,
    val port: Int,
    val protocol: String,
    val attempts: Int,
    val first: Long,
    val last: Long,
)

object BlockLog {
    private const val KEEP_MS = 90L * 24 * 60 * 60 * 1000
    private const val MAX_ROWS = 500
    private lateinit var file: File
    private val rows = LinkedHashMap<String, BlockedConnection>()
    private var loaded = false
    private var dirty = false

    fun init(context: Context) {
        if (!::file.isInitialized) file = File(context.applicationContext.filesDir, "blocked.json")
    }

    private fun load() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val c = BlockedConnection(
                    o.getString("pkg"), o.getString("dst"), o.getInt("port"), o.getString("proto"),
                    o.getInt("n"), o.getLong("first"), o.getLong("last"),
                )
                rows[key(c.pkg, c.destination, c.port, c.protocol)] = c
            }
        }
    }

    private fun key(pkg: String, dst: String, port: Int, proto: String) = "$pkg|$dst|$port|$proto"

    /** Returns true the first time this app is seen reaching this destination. */
    @Synchronized
    fun record(pkg: String, dst: String, port: Int, proto: String): Boolean {
        load()
        val now = System.currentTimeMillis()
        val k = key(pkg, dst, port, proto)
        val old = rows[k]
        rows[k] = old?.copy(attempts = old.attempts + 1, last = now) ?: BlockedConnection(pkg, dst, port, proto, 1, now, now)
        dirty = true
        return old == null
    }

    @Synchronized
    fun forPackage(pkg: String): List<BlockedConnection> {
        load()
        return rows.values.filter { it.pkg == pkg }.sortedByDescending { it.last }
    }

    @Synchronized
    fun totalAttempts(): Int { load(); return rows.values.sumOf { it.attempts } }

    /** Called every few seconds by the Shield, not for every packet. */
    @Synchronized
    fun flush() {
        if (!dirty) return
        val cutoff = System.currentTimeMillis() - KEEP_MS
        val keep = rows.values.filter { it.last >= cutoff }.sortedByDescending { it.last }.take(MAX_ROWS)
        rows.clear()
        for (c in keep) rows[key(c.pkg, c.destination, c.port, c.protocol)] = c
        val arr = JSONArray()
        for (c in keep) arr.put(JSONObject().apply {
            put("pkg", c.pkg); put("dst", c.destination); put("port", c.port); put("proto", c.protocol)
            put("n", c.attempts); put("first", c.first); put("last", c.last)
        })
        file.writeText(arr.toString())
        dirty = false
    }
}
