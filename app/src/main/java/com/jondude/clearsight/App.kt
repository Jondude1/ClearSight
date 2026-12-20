package com.jondude.clearsight

import android.app.Application
import com.jondude.clearsight.data.Store
import com.jondude.clearsight.link.LinkServer
import com.jondude.clearsight.service.CalendarReader

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        LinkServer.start(this)
        CalendarReader.refresh(this, force = true)
    }
}
