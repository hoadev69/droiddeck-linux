package com.droiddeck.launcher

import android.app.Application
import com.droiddeck.launcher.core.AppLanguage
import com.droiddeck.launcher.input.UsbMouse

class App : Application() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(AppLanguage.wrap(base))
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLanguage.systemChanged(newConfig)
    }

    override fun onCreate() {
        super.onCreate()
        UsbMouse.returnLeftover(this)
    }
}
