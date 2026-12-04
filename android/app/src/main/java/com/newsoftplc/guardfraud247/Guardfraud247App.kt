package com.newsoftplc.guardfraud247

import android.app.Application
import com.newsoftplc.guardfraud247.data.AlertLog
import com.newsoftplc.guardfraud247.data.BlockLog
import com.newsoftplc.guardfraud247.data.Prefs
import com.newsoftplc.guardfraud247.monitor.Alerts

class GuardFraud247App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        AlertLog.init(this)
        BlockLog.init(this)
        Alerts.createChannels(this)
    }
}
