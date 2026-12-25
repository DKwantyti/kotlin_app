package com.university.messenger.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.university.messenger.BuildConfig

object SessionStore {
    private const val FILE = "session"
    private const val TOKEN = "token"
    private const val ROLE = "role"
    private const val NAME = "name"
    private const val BASE_URL = "base_url"

    private lateinit var prefs: android.content.SharedPreferences

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val saved = prefs.getString(BASE_URL, null)
        if ((!saved.isNullOrBlank() && normalizeServerUrl(saved, BuildConfig.DEBUG) == null) || baseUrl.isEmpty()) {
            clearSession()
        }
    }

    var token: String?
        get() = prefs.getString(TOKEN, null)?.takeIf { it.isNotBlank() }
        set(value) {
            prefs.edit().putString(TOKEN, value).apply()
        }

    var role: String?
        get() = prefs.getString(ROLE, null)
        set(value) {
            prefs.edit().putString(ROLE, value).apply()
        }

    var displayName: String?
        get() = prefs.getString(NAME, null)
        set(value) {
            prefs.edit().putString(NAME, value).apply()
        }

    var userId: String?
        get() = prefs.getString("user_id", null) ?: token?.let { value ->
            runCatching {
                val payload = android.util.Base64.decode(value.split('.')[1], android.util.Base64.URL_SAFE)
                org.json.JSONObject(String(payload, Charsets.UTF_8)).getString("sub")
            }.getOrNull()
        }
        private set(value) { prefs.edit().putString("user_id", value).apply() }

    val defaultBaseUrl: String
        get() = if (BuildConfig.DEBUG) "http://10.0.2.2:8080" else ""

    val baseUrl: String
        get() = prefs.getString(BASE_URL, null)?.let { normalizeServerUrl(it, BuildConfig.DEBUG) } ?: defaultBaseUrl

    fun changeServer(validatedUrl: String): Boolean {
        if (validatedUrl == baseUrl) return false
        sessionClearedEditor().putString(BASE_URL, validatedUrl).apply()
        return true
    }

    fun saveLogin(token: String, role: String, displayName: String, userId: String) {
        this.token = token
        this.role = role
        this.displayName = displayName
        this.userId = userId
    }

    fun clearSession() {
        sessionClearedEditor().apply()
    }

    /** Called on the main thread after the server rejected the saved token. */
    var onExpired: (() -> Unit)? = null

    /** Ignores tokens from older sessions so a fresh login is not cleared. */
    fun expire(rejectedToken: String) {
        if (token != rejectedToken) return
        clearSession()
        Handler(Looper.getMainLooper()).post { onExpired?.invoke() }
    }

    private fun sessionClearedEditor() = prefs.edit().remove(TOKEN).remove(ROLE).remove(NAME).remove("user_id")
}
