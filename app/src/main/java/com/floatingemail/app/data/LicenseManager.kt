package com.floatingemail.app.data

import com.floatingemail.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class LicenseResult(val success: Boolean, val message: String, val expiryMillis: Long = 0L)

object LicenseManager {
    private val client = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
    private val demoKeys = mapOf("DEMO-3D-1234" to 3L, "DEMO-7D-1234" to 7L, "DEMO-15D-1234" to 15L)

    suspend fun verifyAndActivate(rawKey: String, deviceId: String): LicenseResult {
        val key = rawKey.trim().uppercase()
        if (key.isBlank()) return LicenseResult(false, "Please enter a license key")
        val serverUrl = BuildConfig.LICENSE_VERIFY_URL.trim()
        if (serverUrl.isNotEmpty()) return verifyWithServer(serverUrl, key, deviceId)
        val days = demoKeys[key] ?: return LicenseResult(false, "Invalid key. Try DEMO-3D-1234, DEMO-7D-1234, or DEMO-15D-1234")
        val expiry = System.currentTimeMillis() + days * 24L * 60L * 60L * 1000L
        AppPrefs.licenseKey = key
        AppPrefs.licenseExpiryMillis = expiry
        return LicenseResult(true, "Activated for $days days", expiry)
    }

    private suspend fun verifyWithServer(url: String, key: String, deviceId: String): LicenseResult = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply { put("key", key); put("deviceId", deviceId) }
            val req = Request.Builder().url(url).post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            client.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) return@withContext LicenseResult(false, "Server rejected key (${res.code})")
                val json = JSONObject(raw)
                val valid = json.optBoolean("valid", false)
                val expiry = json.optLong("expiryMillis", 0L)
                val msg = json.optString("message", if (valid) "Activated" else "Invalid key")
                if (valid && expiry > System.currentTimeMillis()) {
                    AppPrefs.licenseKey = key; AppPrefs.licenseExpiryMillis = expiry
                    LicenseResult(true, msg, expiry)
                } else LicenseResult(false, msg)
            }
        } catch (e: Exception) {
            LicenseResult(false, "Network error: ${e.message ?: "check connection"}")
        }
    }
}
