package com.nikhil.foldr

import android.app.Application

class FoldrApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Saf.init(this)
        ShizukuHub.init(this)
    }
}
