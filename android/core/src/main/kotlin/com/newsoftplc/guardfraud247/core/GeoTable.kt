package com.newsoftplc.guardfraud247.core

data class GeoResult(val country: String, val city: String, val operator: String)

/**
 * On-device IPv4 location table (spec 3.7). Nothing is sent to a lookup service.
 *
 * File format, one range per line, sorted or unsorted:
 *   startIp,endIp,countryCode,city,operator
 * Lines starting with # are comments. tools/build_geo_table.py produces this file from a
 * licensed IP-to-location database.
 */
class GeoTable private constructor(
    private val starts: LongArray,
    private val ends: LongArray,
    private val results: Array<GeoResult>,
) {
    val size: Int get() = starts.size

    fun lookup(ip: String): GeoResult? {
        val v = ipv4ToLong(ip) ?: return null
        var lo = 0
        var hi = starts.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            when {
                v < starts[mid] -> hi = mid - 1
                v > ends[mid] -> lo = mid + 1
                else -> return results[mid]
            }
        }
        return null
    }

    companion object {
        fun parse(lines: Sequence<String>): GeoTable {
            val rows = lines.map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .mapNotNull { line ->
                    val p = line.split(',')
                    if (p.size < 3) return@mapNotNull null
                    val s = ipv4ToLong(p[0].trim()) ?: return@mapNotNull null
                    val e = ipv4ToLong(p[1].trim()) ?: return@mapNotNull null
                    if (e < s) return@mapNotNull null
                    Triple(s, e, GeoResult(p[2].trim(), p.getOrElse(3) { "" }.trim(), p.getOrElse(4) { "" }.trim()))
                }
                .sortedBy { it.first }
                .toList()
            return GeoTable(
                LongArray(rows.size) { rows[it].first },
                LongArray(rows.size) { rows[it].second },
                Array(rows.size) { rows[it].third },
            )
        }

        fun ipv4ToLong(ip: String): Long? {
            val parts = ip.split('.')
            if (parts.size != 4) return null
            var v = 0L
            for (p in parts) {
                val n = p.toIntOrNull() ?: return null
                if (n !in 0..255) return null
                v = (v shl 8) or n.toLong()
            }
            return v
        }

        /** Private, loopback and link-local addresses never have a public location. */
        fun isPrivate(ip: String): Boolean {
            val v = ipv4ToLong(ip) ?: return ip.startsWith("fe80") || ip.startsWith("fd") || ip.startsWith("fc") || ip == "::1"
            val a = (v shr 24).toInt()
            val b = ((v shr 16) and 0xFF).toInt()
            return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                (a == 169 && b == 254) || (a == 100 && b in 64..127)
        }
    }
}
