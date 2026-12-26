package com.airscroll.app

import android.app.Application
import com.airscroll.app.data.SettingsRepository

class AirScrollApp : Application() {

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(applicationContext)
    }
}
