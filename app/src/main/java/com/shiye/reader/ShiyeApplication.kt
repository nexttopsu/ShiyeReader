package com.shiye.reader

import android.app.Application
import com.shiye.reader.data.AppDatabase
import com.shiye.reader.data.Prefs

class ShiyeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        AppDatabase.attach(this)
    }
}
