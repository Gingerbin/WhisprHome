package com.whisprhome.app

import android.app.Application

class WhisprApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: WhisprApp
            private set
    }
}
