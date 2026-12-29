package com.floatingemail.app.data

import android.content.Context
import android.content.SharedPreferences

object AppPrefs {
    private const val PREF_NAME = "floating_email_prefs"
    private lateinit var prefs: SharedPreferences
    const val ALIGN_LEFT = "LEFT"
    const val ALIGN_CENTER = "CENTER"
    const val ALIGN_RIGHT = "RIGHT"

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    var soundEnabled: Boolean
        get() = prefs.getBoolean("sound_enabled", true)
        set(v) = prefs.edit().putBoolean("sound_enabled", v).apply()

    var barAlignment: String
        get() = prefs.getString("bar_alignment", ALIGN_LEFT) ?: ALIGN_LEFT
        set(v) = prefs.edit().putString("bar_alignment", v).apply()

    var licenseKey: String?
        get() = prefs.getString("license_key", null)
        set(v) = prefs.edit().putString("license_key", v).apply()

    var licenseExpiryMillis: Long
        get() = prefs.getLong("license_expiry", 0L)
        set(v) = prefs.edit().putLong("license_expiry", v).apply()

    fun saveMailSession(address: String?, password: String?, token: String?, accountId: String?) {
        prefs.edit()
            .putString("mail_address", address)
            .putString("mail_password", password)
            .putString("mail_token", token)
            .putString("mail_account_id", accountId)
            .apply()
    }

    val mailAddress: String? get() = prefs.getString("mail_address", null)
    val mailPassword: String? get() = prefs.getString("mail_password", null)
    val mailToken: String? get() = prefs.getString("mail_token", null)
    val mailAccountId: String? get() = prefs.getString("mail_account_id", null)

    fun isLicenseActive(): Boolean = !licenseKey.isNullOrBlank() && System.currentTimeMillis() < licenseExpiryMillis

    fun maskedLicense(): String {
        val k = licenseKey ?: return "License Not Active"
        return "License KEY-******-${if (k.length >= 4) k.takeLast(4) else k}"
    }

    fun clearLicense() = prefs.edit().remove("license_key").remove("license_expiry").apply()

    var customMailBaseUrl: String
        get() = prefs.getString("custom_mail_base_url", "https://api.mail.tm") ?: "https://api.mail.tm"
        set(v) = prefs.edit().putString("custom_mail_base_url", v.trim().trimEnd('/')).apply()

    var customMailApiKey: String
        get() = prefs.getString("custom_mail_api_key", "") ?: ""
        set(v) = prefs.edit().putString("custom_mail_api_key", v.trim()).apply()

    var darkMode: Boolean
        get() = prefs.getBoolean("dark_mode", true)
        set(v) = prefs.edit().putBoolean("dark_mode", v).apply()
}
