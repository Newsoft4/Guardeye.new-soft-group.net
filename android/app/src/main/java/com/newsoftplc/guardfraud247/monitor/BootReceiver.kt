package com.newsoftplc.guardfraud247.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.newsoftplc.guardfraud247.data.Prefs
import com.newsoftplc.guardfraud247.shield.Shield

/** Restarts the watch and the Shield after a reboot or an app update (spec 3.1). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Prefs.init(context)
        if (!Prefs.consent) return
        MonitorService.start(context)
        Shield.apply(context)
    }
}
