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
    }
}
