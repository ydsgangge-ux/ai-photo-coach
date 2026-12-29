package com.customcamera.app

import android.app.Application
import com.customcamera.app.settings.AppLanguage

/** Applies the saved in-app language before any activity is created. */
class CustomCameraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLanguage.apply(this)
    }
}
