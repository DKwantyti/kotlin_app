package com.university.messenger

import android.app.Application
import android.content.Intent
import android.widget.Toast
import com.university.messenger.data.SessionStore
import com.university.messenger.ui.login.LoginActivity

class MessengerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SessionStore.init(this)
        SessionStore.onExpired = {
            Toast.makeText(this, R.string.session_expired, Toast.LENGTH_LONG).show()
            startActivity(
                Intent(this, LoginActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
        }
    }
}
