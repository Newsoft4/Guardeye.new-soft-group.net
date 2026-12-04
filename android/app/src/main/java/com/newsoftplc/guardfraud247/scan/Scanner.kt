package com.newsoftplc.guardfraud247.scan

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.newsoftplc.guardfraud247.core.InstalledApp
import com.newsoftplc.guardfraud247.core.Matcher
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Reads the installed apps. Results never leave the phone. */
object Scanner {

    @Suppress("DEPRECATION")
    fun installedApps(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        return pm.getInstalledPackages(flags).mapNotNull { info ->
            if (info.packageName == context.packageName) return@mapNotNull null
            toInstalledApp(pm, info)
        }
    }

    @Suppress("DEPRECATION")
    fun installedApp(context: Context, pkg: String): InstalledApp? {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        return try {
            toInstalledApp(pm, pm.getPackageInfo(pkg, flags))
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    private fun toInstalledApp(pm: PackageManager, info: PackageInfo): InstalledApp {
        val ai: ApplicationInfo? = info.applicationInfo
        val system = ai != null && (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val label = ai?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() } ?: info.packageName
        return InstalledApp(
            pkg = info.packageName,
            label = label,
            certSha256 = certificates(info),
            installer = installer(pm, info.packageName),
            system = system,
            firstInstall = info.firstInstallTime,
        )
    }

    @Suppress("DEPRECATION")
    private fun certificates(info: PackageInfo): List<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo
            when {
                si == null -> null
                si.hasMultipleSigners() -> si.apkContentsSigners
                else -> si.signingCertificateHistory
            }
        } else {
            info.signatures
        }
        val md = MessageDigest.getInstance("SHA-256")
        return sigs?.map { s -> md.digest(s.toByteArray()).joinToString("") { "%02X".format(it) } } ?: emptyList()
    }

    @Suppress("DEPRECATION")
    fun installer(pm: PackageManager, pkg: String): String? = try {
        if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName
        else pm.getInstallerPackageName(pkg)
    } catch (e: Exception) {
        null
    }

    fun installerName(installer: String?): String = when (installer) {
        "com.android.vending" -> "Google Play"
        "com.sec.android.app.samsungapps" -> "Samsung Galaxy Store"
        "com.huawei.appmarket" -> "Huawei AppGallery"
        "com.xiaomi.mipicks" -> "Xiaomi GetApps"
        "com.amazon.venezia" -> "Amazon Appstore"
        null -> "Outside an app store"
        else -> installer
    }
}

enum class Access { ACCESSIBILITY, DEVICE_ADMIN, NOTIFICATIONS, OVERLAY }

data class PowerfulApp(val app: InstalledApp, val access: Set<Access>)

/** Finds apps holding the kinds of access that spyware and remote-control tools rely on (spec 3.2). */
object PermissionAudit {

    fun accessibilityPackages(context: Context): Set<String> =
        componentPackages(Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES))

    fun notificationListenerPackages(context: Context): Set<String> =
        componentPackages(Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners"))

    fun deviceAdminPackages(context: Context): Set<String> {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        return dpm.activeAdmins?.map { it.packageName }?.toSet() ?: emptySet()
    }

    /** Apps that may draw over other apps. Checked for user-installed apps only. */
    @Suppress("DEPRECATION")
    fun overlayPackages(context: Context): Set<String> {
        val pm = context.packageManager
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val out = HashSet<String>()
        for (info in pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)) {
            val ai = info.applicationInfo ?: continue
            if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 || info.packageName == context.packageName) continue
            val requested = info.requestedPermissions ?: continue
            val idx = requested.indexOf("android.permission.SYSTEM_ALERT_WINDOW")
            if (idx < 0) continue
            val mode = try {
                appOps.checkOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, ai.uid, info.packageName)
            } catch (e: Exception) {
                AppOpsManager.MODE_DEFAULT
            }
            val grantedFlag = info.requestedPermissionsFlags?.getOrNull(idx)
                ?.let { (it and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0 } ?: false
            if (mode == AppOpsManager.MODE_ALLOWED || (mode == AppOpsManager.MODE_DEFAULT && grantedFlag)) out.add(info.packageName)
        }
        return out
    }

    fun audit(context: Context, apps: List<InstalledApp>): List<PowerfulApp> {
        val acc = accessibilityPackages(context)
        val adm = deviceAdminPackages(context)
        val notif = notificationListenerPackages(context)
        val over = runCatching { overlayPackages(context) }.getOrDefault(emptySet())
        return apps.mapNotNull { app ->
            val set = HashSet<Access>()
            if (app.pkg in acc) set.add(Access.ACCESSIBILITY)
            if (app.pkg in adm) set.add(Access.DEVICE_ADMIN)
            if (app.pkg in notif) set.add(Access.NOTIFICATIONS)
            if (app.pkg in over) set.add(Access.OVERLAY)
            // System apps commonly hold notification access; list them only for the two strongest kinds.
            val relevant = if (app.system) set.filter { it == Access.ACCESSIBILITY || it == Access.DEVICE_ADMIN }.toSet() else set
            if (relevant.isEmpty()) null else PowerfulApp(app, relevant)
        }.sortedByDescending { it.access.size }
    }

    /**
     * Apps that could record a phone call without the owner's consent (spec 3.12): user-installed apps granted the
     * microphone that also hold a way to know a call is in progress (phone-state or call-log permission, or an
     * accessibility service). Android gives no app a way to see who is actually recording, so this lists capability.
     */
    fun callRecorderCapable(context: Context): Set<String> {
        val pm = context.packageManager
        val acc = accessibilityPackages(context)
        val out = HashSet<String>()
        for (info in pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)) {
            val ai = info.applicationInfo ?: continue
            if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 || info.packageName == context.packageName) continue
            val requested = info.requestedPermissions ?: continue
            val flags = info.requestedPermissionsFlags
            fun granted(perm: String): Boolean {
                val i = requested.indexOf(perm)
                return i >= 0 && ((flags?.getOrNull(i) ?: 0) and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
            }
            if (!granted("android.permission.RECORD_AUDIO")) continue
            val knowsCalls = granted("android.permission.READ_PHONE_STATE") || granted("android.permission.READ_CALL_LOG") ||
                granted("android.permission.ANSWER_PHONE_CALLS") || info.packageName in acc
            if (knowsCalls) out.add(info.packageName)
        }
        return out
    }

    fun sideloaded(apps: List<InstalledApp>): List<InstalledApp> =
        apps.filter { !it.system && it.installer !in Matcher.OFFICIAL_INSTALLERS }

    private fun componentPackages(setting: String?): Set<String> =
        setting.orEmpty().split(':').mapNotNull { it.substringBefore('/').trim().ifEmpty { null } }.toSet()
}

/** Phone settings that affect safety (spec 3.3). */
object DeviceHealth {
    fun screenLock(context: Context): Boolean =
        (context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

    fun patchDate(): String = Build.VERSION.SECURITY_PATCH.orEmpty()

    fun patchAgeDays(): Int? = try {
        val d = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(Build.VERSION.SECURITY_PATCH) ?: return null
        TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - d.time).toInt().coerceAtLeast(0)
    } catch (e: Exception) {
        null
    }

    fun developerOptions(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0

    fun usbDebugging(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) != 0

    fun wirelessDebugging(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) != 0

    /** Common signs of a rooted phone. A clean result does not prove the phone is untouched. */
    fun rootSigns(context: Context): Boolean {
        if (Build.TAGS?.contains("test-keys") == true) return true
        val paths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/system/app/Superuser.apk",
            "/data/local/xbin/su", "/data/local/bin/su", "/system/sd/xbin/su", "/data/adb/magisk",
        )
        if (paths.any { runCatching { File(it).exists() }.getOrDefault(false) }) return true
        val rootApps = listOf("com.topjohnwu.magisk", "eu.chainfire.supersu", "com.koushikdutta.superuser", "me.weishu.kernelsu")
        return rootApps.any { pkg ->
            try { context.packageManager.getPackageInfo(pkg, 0); true } catch (e: PackageManager.NameNotFoundException) { false }
        }
    }
}
