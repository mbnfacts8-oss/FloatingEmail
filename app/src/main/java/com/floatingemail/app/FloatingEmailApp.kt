package com.floatingemail.app

import android.app.Application
import com.floatingemail.app.data.AppPrefs
import com.floatingemail.app.data.MailTmRepository

class FloatingEmailApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppPrefs.init(this)
        MailTmRepository.restoreSession()
    }
}
