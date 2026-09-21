package com.ecosort.app

import android.app.Application
import com.ecosort.app.di.AppContainer
import com.ecosort.app.di.DefaultAppContainer

class EcoSortApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(this)
        // The periodic catch-up sync is registered here rather than from an
        // activity, so a device that is only ever opened once still drains a
        // backlog. WorkManager's androidx.startup initializer has already run by
        // the time an Application is created, so the instance is available.
        // enqueueUniquePeriodicWork(..., KEEP) makes repeat starts a no-op.
        container.syncScheduler.ensurePeriodicSync()
    }
}
