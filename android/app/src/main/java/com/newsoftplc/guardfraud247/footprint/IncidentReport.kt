package com.newsoftplc.guardfraud247.footprint

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import androidx.core.content.FileProvider
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.core.GeoTable
import com.newsoftplc.guardfraud247.data.AlertRecord
import com.newsoftplc.guardfraud247.data.AlertType
import com.newsoftplc.guardfraud247.data.BlockLog
import com.newsoftplc.guardfraud247.data.BlockedConnection
import com.newsoftplc.guardfraud247.data.GeoRepository
import com.newsoftplc.guardfraud247.shield.ShieldVpnService
import java.io.File
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One line of the incident footprint: where a blocked app tried to connect (spec 3.7). */
data class FootprintRow(
    val target: String,
    val address: String?,
    val port: Int,
    val protocol: String,
    val attempts: Int,
    val first: Long,
    val last: Long,
    /** Country code, city and network operator of the server, when the on-device table knows the address. */
    val location: String?,
)

object Footprint {
    private fun stamp(t: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(t))

    fun time(t: Long): String = stamp(t)

    /**
     * Builds the rows for one app. Call from a background thread: a host name the app looked up is
     * resolved here by Guard Eye so its server can be located. The location lookup itself is on-device.
     */
    fun rows(context: Context, pkg: String): List<FootprintRow> = BlockLog.forPackage(pkg).map { c -> row(context, c) }

    private fun row(context: Context, c: BlockedConnection): FootprintRow {
        val isLookup = c.protocol == ShieldVpnService.PROTO_LOOKUP
        val address = if (isLookup) {
            runCatching { InetAddress.getAllByName(c.destination).firstOrNull { it.address.size == 4 }?.hostAddress }.getOrNull()
        } else c.destination
        val geo = address?.takeIf { !GeoTable.isPrivate(it) }?.let { GeoRepository.lookup(context, it) }
        val location = geo?.let { g -> listOf(g.country, g.city, g.operator).filter { it.isNotBlank() }.joinToString(", ") }
        return FootprintRow(c.destination, address, c.port, c.protocol, c.attempts, c.first, c.last, location)
    }

    /** Writes the incident as a PDF in the app's cache and returns the file. Call from a background thread. */
    fun writePdf(context: Context, alert: AlertRecord): File {
        val rows = alert.pkg?.let { rows(context, it) } ?: emptyList()
        val doc = PdfDocument()
        val pageW = 595
        val pageH = 842 // A4 in points
        val margin = 48f
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val head = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10.5f }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = 0xFF555555.toInt() }

        var pageNo = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
        var y = margin + 10f

        fun newPageIfNeeded(need: Float) {
            if (y + need <= pageH - margin) return
            doc.finishPage(page)
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
            y = margin + 10f
        }

        fun line(text: String, paint: Paint, gap: Float = 15f) {
            for (part in wrap(text, paint, pageW - 2 * margin)) {
                newPageIfNeeded(gap)
                page.canvas.drawText(part, margin, y, paint)
                y += gap
            }
        }

        line(context.getString(R.string.report_title), title, 24f)
        line(context.getString(R.string.report_generated, stamp(System.currentTimeMillis())), small, 13f)
        line(context.getString(R.string.report_device, Build.MANUFACTURER + " " + Build.MODEL, Build.VERSION.RELEASE), small, 20f)

        line(context.getString(R.string.report_event), head, 18f)
        line(context.getString(R.string.fp_time) + ": " + stamp(alert.time), body)
        line(context.getString(R.string.fp_event) + ": " + alert.title, body)
        line(alert.body, body)
        for ((k, v) in alert.details) line("$k: $v", body)
        y += 10f

        if (rows.isNotEmpty()) {
            line(context.getString(R.string.report_connections), head, 18f)
            for (r in rows) {
                val what = if (r.protocol == ShieldVpnService.PROTO_LOOKUP)
                    context.getString(R.string.report_lookup, r.target)
                else context.getString(R.string.report_connect, r.target, r.port, r.protocol)
                line(what, body)
                if (r.protocol == ShieldVpnService.PROTO_LOOKUP && r.address != null) {
                    line("   " + context.getString(R.string.report_resolves, r.address), small, 13f)
                }
                line("   " + context.getString(R.string.report_location, r.location ?: context.getString(R.string.location_unknown)), small, 13f)
                line("   " + context.getString(R.string.report_attempts, r.attempts, stamp(r.first), stamp(r.last)), small, 16f)
            }
            y += 8f
        }

        line(context.getString(R.string.report_notes), head, 18f)
        for (note in notesFor(context, alert, rows.isNotEmpty())) line(note, small, 13f)
        doc.finishPage(page)

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // keep only the latest export on disk
        val file = File(dir, "guardfraud247-incident-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(alert.time)) + ".pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }

    /** Explanatory notes that fit the kind of alert, so a bank or police reader is not told about servers and relays for an event that has none. */
    fun notesFor(context: Context, alert: AlertRecord, hasConnections: Boolean): List<String> {
        val notes = mutableListOf<String>()
        when (alert.type) {
            AlertType.CASTING -> notes += context.getString(R.string.report_note_casting)
            AlertType.DEBUGGING -> notes += context.getString(R.string.report_note_debugging)
            AlertType.ACCESSIBILITY, AlertType.DEVICE_ADMIN, AlertType.OVERLAY, AlertType.NOTIFICATION_ACCESS ->
                notes += context.getString(R.string.report_note_access)
            AlertType.RISKY_INSTALL -> notes += context.getString(R.string.report_note_risky)
            AlertType.FAKE_APP -> notes += context.getString(R.string.report_note_fake)
            AlertType.CALL_RECORDER, AlertType.CALL_RECORDING -> notes += context.getString(R.string.report_note_recording)
            AlertType.SCAM_GUARD -> notes += context.getString(R.string.report_note_scam)
            AlertType.SHIELD_OFF -> notes += context.getString(R.string.report_note_shield_off)
            AlertType.LOCKDOWN, AlertType.RECOVERY -> notes += context.getString(R.string.report_note_owner_action)
            AlertType.SHIELD_BLOCK, AlertType.QUIET_HOURS -> {}
        }
        if (hasConnections) {
            notes += context.getString(R.string.report_note_location)
            notes += context.getString(R.string.report_note_vendor)
            notes += context.getString(R.string.report_note_content)
        }
        notes += context.getString(R.string.report_note_evidence)
        return notes
    }

    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, context.getString(R.string.report_share))
    }

    private fun wrap(text: String, paint: Paint, width: Float): List<String> {
        val out = ArrayList<String>()
        for (paragraph in text.split('\n')) {
            var current = StringBuilder()
            for (word in paragraph.split(' ')) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= width) {
                    current = StringBuilder(candidate)
                } else {
                    if (current.isNotEmpty()) out.add(current.toString())
                    // A single very long token (a certificate fingerprint) is cut to fit.
                    var rest = word
                    while (paint.measureText(rest) > width) {
                        val n = paint.breakText(rest, true, width, null).coerceAtLeast(1)
                        out.add(rest.substring(0, n))
                        rest = rest.substring(n)
                    }
                    current = StringBuilder(rest)
                }
            }
            out.add(current.toString())
        }
        return out
    }
}
