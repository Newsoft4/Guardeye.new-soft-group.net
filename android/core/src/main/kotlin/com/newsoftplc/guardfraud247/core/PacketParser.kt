package com.newsoftplc.guardfraud247.core

import java.net.InetAddress

/** The addressing fields of one IP packet read from the Shield tunnel. Payload is never inspected. */
data class PacketInfo(
    val ipVersion: Int,
    /** 6 = TCP, 17 = UDP, others as carried in the IP header. */
    val protocol: Int,
    val source: String,
    val destination: String,
    val sourcePort: Int,
    val destinationPort: Int,
    /** Byte offset of the TCP or UDP header inside the packet; -1 when there is none. */
    val transportOffset: Int = -1,
) {
    val protocolName: String
        get() = when (protocol) { 6 -> "TCP"; 17 -> "UDP"; 1, 58 -> "ICMP"; else -> "IP/$protocol" }
}

object PacketParser {
    const val TCP = 6
    const val UDP = 17

    /** Returns null for anything that is not a well-formed IPv4 or IPv6 packet. */
    fun parse(buf: ByteArray, length: Int): PacketInfo? {
        if (length < 1 || length > buf.size) return null
        return when ((buf[0].toInt() and 0xF0) shr 4) {
            4 -> parseV4(buf, length)
            6 -> parseV6(buf, length)
            else -> null
        }
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)

    private fun parseV4(b: ByteArray, len: Int): PacketInfo? {
        if (len < 20) return null
        val headerLen = (u8(b, 0) and 0x0F) * 4
        if (headerLen < 20 || len < headerLen) return null
        val proto = u8(b, 9)
        val src = InetAddress.getByAddress(b.copyOfRange(12, 16)).hostAddress ?: return null
        val dst = InetAddress.getByAddress(b.copyOfRange(16, 20)).hostAddress ?: return null
        // Ports sit in the first 4 bytes of both TCP and UDP headers. Only the first fragment carries them.
        val fragmentOffset = u16(b, 6) and 0x1FFF
        val hasPorts = (proto == TCP || proto == UDP) && fragmentOffset == 0 && len >= headerLen + 4
        return PacketInfo(
            4, proto, src, dst,
            if (hasPorts) u16(b, headerLen) else 0,
            if (hasPorts) u16(b, headerLen + 2) else 0,
            if (hasPorts) headerLen else -1,
        )
    }

    private fun parseV6(b: ByteArray, len: Int): PacketInfo? {
        if (len < 40) return null
        val src = InetAddress.getByAddress(b.copyOfRange(8, 24)).hostAddress ?: return null
        val dst = InetAddress.getByAddress(b.copyOfRange(24, 40)).hostAddress ?: return null
        var next = u8(b, 6)
        var offset = 40
        // Walk the common extension headers (hop-by-hop 0, routing 43, destination options 60).
        var guard = 0
        while ((next == 0 || next == 43 || next == 60) && offset + 8 <= len && guard++ < 8) {
            val extLen = (u8(b, offset + 1) + 1) * 8
            next = u8(b, offset)
            offset += extLen
        }
        val hasPorts = (next == TCP || next == UDP) && len >= offset + 4
        return PacketInfo(
            6, next, src, dst,
            if (hasPorts) u16(b, offset) else 0,
            if (hasPorts) u16(b, offset + 2) else 0,
            if (hasPorts) offset else -1,
        )
    }
}

/**
 * Reads the host name out of a DNS query that a blocked app sent into the tunnel.
 * The Shield drops the query, so the app never learns an address; the name it asked for
 * is what the incident footprint records.
 */
object DnsQuery {
    const val DNS_PORT = 53

    /** Returns the queried name (for example "relay.example.net"), or null if this is not a plain DNS query. */
    fun name(buf: ByteArray, length: Int, p: PacketInfo): String? {
        if (p.protocol != PacketParser.UDP || p.destinationPort != DNS_PORT || p.transportOffset < 0) return null
        val dns = p.transportOffset + 8 // UDP header is 8 bytes
        if (length < dns + 12 + 2) return null
        val flags = buf[dns + 2].toInt() and 0xFF
        if (flags and 0x80 != 0) return null // a response, not a query
        val questions = ((buf[dns + 4].toInt() and 0xFF) shl 8) or (buf[dns + 5].toInt() and 0xFF)
        if (questions < 1) return null
        val sb = StringBuilder()
        var i = dns + 12
        while (true) {
            if (i >= length) return null
            val len = buf[i].toInt() and 0xFF
            if (len == 0) break
            if (len > 63 || i + 1 + len > length) return null // compression pointers are not valid in a question
            if (sb.isNotEmpty()) sb.append('.')
            for (j in 1..len) {
                val c = (buf[i + j].toInt() and 0xFF).toChar()
                if (!(c.isLetterOrDigit() || c == '-' || c == '_') || c.code > 127) return null
                sb.append(c.lowercaseChar())
            }
            i += 1 + len
            if (sb.length > 253) return null
        }
        return sb.toString().ifEmpty { null }
    }
}
