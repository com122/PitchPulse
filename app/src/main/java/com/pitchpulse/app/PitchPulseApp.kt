package com.pitchpulse.app

import android.app.Application
import com.pitchpulse.app.data.diagnostics.FieldDiagnostics
import com.pitchpulse.app.di.AppContainer

class PitchPulseApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        FieldDiagnostics.record(this) { "app_started version=${BuildConfig.VERSION_NAME} sdk=${android.os.Build.VERSION.SDK_INT}" }
        container = AppContainer(this)
    }
}
