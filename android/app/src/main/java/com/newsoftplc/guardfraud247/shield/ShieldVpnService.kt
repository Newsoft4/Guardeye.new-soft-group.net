package com.newsoftplc.guardfraud247.shield

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.core.DnsQuery
import com.newsoftplc.guardfraud247.core.GeoTable
import com.newsoftplc.guardfraud247.core.Matcher
import com.newsoftplc.guardfraud247.core.PacketInfo
import com.newsoftplc.guardfraud247.core.PacketParser
import com.newsoftplc.guardfraud247.data.AlertType
import com.newsoftplc.guardfraud247.data.BlockLog
import com.newsoftplc.guardfraud247.data.Prefs
import com.newsoftplc.guardfraud247.data.RiskRepository
import com.newsoftplc.guardfraud247.monitor.Alerts
import com.newsoftplc.guardfraud247.scan.Scanner
import java.io.FileInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The Shield firewall (spec 3.1) and panic lockdown (spec 3.9).
 *
 * Android routes the chosen apps' traffic into this local tunnel and Guard Eye drops every packet,
 * so those apps have no internet connection. Nothing is forwarded and no payload is read.
 *  - Shield mode: only installed apps on the risk list are routed in. All other apps are untouched.
 *  - Lockdown mode: every app except Guard Eye is routed in. Phone calls and SMS do not use this path.
 */
class ShieldVpnService : VpnService() {

    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var tunnel: ParcelFileDescriptor? = null
    @Volatile private var reader: TunnelReader? = null

    private val flushTask = object : Runnable {
        override fun run() {
            worker.execute { runCatching { BlockLog.flush() } }
            handler.postDelayed(this, FLUSH_MS)
        }
    }
    private val reconfigure = Runnable { worker.execute { runCatching { configure() } } }

    override fun onCreate() {
        super.onCreate()
        handler.postDelayed(flushTask, FLUSH_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground(getString(R.string.shield_starting))
        worker.execute { runCatching { configure() } }
        return START_STICKY
    }

    /** Android calls this when the owner removes the VPN permission or another VPN takes over. */
    override fun onRevoke() {
        closeTunnel()
        Shield.state.value = Shield.State.INTERRUPTED
        Shield.blocking.value = emptySet()
        Alerts.raise(
            this, AlertType.SHIELD_OFF,
            getString(R.string.alert_shield_interrupted_title),
            getString(R.string.alert_shield_interrupted_body),
        )
        super.onRevoke()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        closeTunnel()
        worker.execute { runCatching { BlockLog.flush() } }
        worker.shutdown()
        if (Shield.state.value == Shield.State.ON || Shield.state.value == Shield.State.LOCKDOWN) {
            Shield.state.value = Shield.State.OFF
        }
        Shield.blocking.value = emptySet()
        super.onDestroy()
    }

    private fun goForeground(text: String) {
        val n = Alerts.statusNotification(this, getString(R.string.shield_notification_title), text)
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIFICATION_ID, n)
        } catch (e: Exception) {
            // Android refused a background start. The Shield resumes when Guard Eye is next opened.
            Shield.state.value = Shield.State.INTERRUPTED
            stopSelf()
        }
    }

    private fun configure() {
        handler.removeCallbacks(reconfigure)
        val now = System.currentTimeMillis()
        val lockdown = Prefs.lockdownUntil > now
        if (!lockdown && Prefs.lockdownUntil != 0L) Prefs.lockdownUntil = 0L // lockdown period has ended

        if (!lockdown && !Prefs.shieldWanted) {
            Shield.state.value = Shield.State.OFF
            stopSelf()
            return
        }
        if (VpnService.prepare(this) != null) {
            // The owner has not approved the VPN prompt, or approval was withdrawn.
            closeTunnel()
            Shield.state.value = Shield.State.NEEDS_PERMISSION
            stopSelf()
            return
        }

        val targets: Set<String>? = if (lockdown) null else
            Matcher.packagesToBlock(Scanner.installedApps(this), RiskRepository.current(this), Prefs.trusted)

        if (targets != null && targets.isEmpty()) {
            // Shield is on but nothing on the list is installed: no tunnel is needed.
            closeTunnel()
            Shield.blocking.value = emptySet()
            Shield.state.value = Shield.State.ON
            goForeground(getString(R.string.shield_on_idle))
            return
        }

        val builder = Builder()
            .setSession(getString(R.string.shield_notification_title))
            .addAddress("10.111.0.2", 32)
            .addRoute("0.0.0.0", 0)
            .addAddress("fd6e:6577:736f::2", 128)
            .addRoute("::", 0)
            .setMtu(1500)
            .setBlocking(true)
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)

        val routed = HashSet<String>()
        if (targets == null) {
            builder.addDisallowedApplication(packageName) // Guard Eye itself stays online for list updates
        } else {
            for (pkg in targets) {
                try {
                    builder.addAllowedApplication(pkg)
                    routed.add(pkg)
                } catch (e: PackageManager.NameNotFoundException) {
                    // Removed since the scan.
                }
            }
            // With no allowed application Android would route EVERY app into the tunnel. Never do that here.
            if (routed.isEmpty()) {
                closeTunnel()
                Shield.blocking.value = emptySet()
                Shield.state.value = Shield.State.ON
                goForeground(getString(R.string.shield_on_idle))
                return
            }
        }

        val pfd = try { builder.establish() } catch (e: Exception) { null }
        if (pfd == null) {
            closeTunnel()
            Shield.state.value = Shield.State.NEEDS_PERMISSION
            stopSelf()
            return
        }

        // The new tunnel replaces the old one without a gap; then the old one is closed.
        val oldTunnel = tunnel
        val oldReader = reader
        tunnel = pfd
        reader = TunnelReader(pfd, if (targets == null) null else routed).also { it.start() }
        oldReader?.stop()
        runCatching { oldTunnel?.close() }

        if (targets == null) {
            Shield.blocking.value = emptySet()
            Shield.state.value = Shield.State.LOCKDOWN
            goForeground(getString(R.string.lockdown_notification))
            val until = Prefs.lockdownUntil
            if (until != Long.MAX_VALUE) handler.postDelayed(reconfigure, (until - now).coerceAtLeast(0L) + 500L)
        } else {
            Shield.blocking.value = routed
            Shield.state.value = Shield.State.ON
            goForeground(resources.getQuantityString(R.plurals.shield_on_blocking, routed.size, routed.size))
        }
    }

    private fun closeTunnel() {
        reader?.stop()
        reader = null
        runCatching { tunnel?.close() }
        tunnel = null
    }

    /** Reads packets the routed apps try to send, notes where they were going, and drops them. */
    private inner class TunnelReader(
        private val pfd: ParcelFileDescriptor,
        /** Null in lockdown, where nothing is recorded about any app's traffic. */
        private val targets: Set<String>?,
    ) {
        @Volatile private var running = true
        private val thread = Thread({ loop() }, "guardfraud247-shield")

        fun start() = thread.start()
        fun stop() { running = false; thread.interrupt() }

        private fun loop() {
            val input = FileInputStream(pfd.fileDescriptor)
            val buf = ByteArray(32767)
            try {
                while (running) {
                    val n = input.read(buf)
                    if (n < 0) break
                    val t = targets
                    if (n == 0 || t == null) continue
                    val p = PacketParser.parse(buf, n) ?: continue
                    runCatching { record(buf, n, p, t) }
                }
            } catch (e: IOException) {
                // Tunnel closed.
            }
        }

        private fun record(buf: ByteArray, n: Int, p: PacketInfo, targets: Set<String>) {
            val pkg = owner(p, targets) ?: targets.singleOrNull() ?: UNKNOWN_APP
            val host = DnsQuery.name(buf, n, p)
            when {
                host != null -> BlockLog.record(pkg, host, DnsQuery.DNS_PORT, PROTO_LOOKUP)
                p.destinationPort == DnsQuery.DNS_PORT -> return
                GeoTable.isPrivate(p.destination) -> return
                else -> BlockLog.record(pkg, p.destination, p.destinationPort, p.protocolName)
            }
            val now = System.currentTimeMillis()
            val key = "block_$pkg"
            if (now - Prefs.lastAlertAt(key) > ALERT_EVERY_MS) {
                Prefs.setLastAlertAt(key, now)
                val label = if (pkg == UNKNOWN_APP) getString(R.string.a_blocked_app) else appLabel(pkg)
                Alerts.raise(
                    this@ShieldVpnService, AlertType.SHIELD_BLOCK,
                    getString(R.string.alert_blocked_title, label),
                    getString(R.string.alert_blocked_body),
                    pkg = if (pkg == UNKNOWN_APP) null else pkg,
                    details = mapOf(getString(R.string.fp_app) to label),
                )
            }
        }

        /** Which routed app sent this packet. Android offers the lookup from version 10. */
        private fun owner(p: PacketInfo, targets: Set<String>): String? {
            if (Build.VERSION.SDK_INT < 29) return null
            if (p.protocol != PacketParser.TCP && p.protocol != PacketParser.UDP) return null
            return try {
                val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
                val uid = cm.getConnectionOwnerUid(
                    p.protocol,
                    InetSocketAddress(InetAddress.getByName(p.source), p.sourcePort),
                    InetSocketAddress(InetAddress.getByName(p.destination), p.destinationPort),
                )
                if (uid == Process.INVALID_UID) null
                else packageManager.getPackagesForUid(uid)?.firstOrNull { it in targets }
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    companion object {
        const val NOTIFICATION_ID = 41
        const val UNKNOWN_APP = "blocked-app"
        /** Marks a log row as a host name the app tried to look up, as opposed to an address it tried to reach. */
        const val PROTO_LOOKUP = "DNS"
        private const val FLUSH_MS = 10_000L
        private const val ALERT_EVERY_MS = 60L * 60 * 1000
    }
}
