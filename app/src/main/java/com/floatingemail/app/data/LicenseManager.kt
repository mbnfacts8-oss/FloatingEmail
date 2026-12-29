package com.floatingemail.app.data

import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class LicenseResult(val success: Boolean, val message: String)
data class UpdateInfo(
    val latestVersionCode: Int,
    val latestVersionName: String,
    val apkUrl: String,
    val message: String,
    val forceUpdate: Boolean
)

object LicenseManager {
    private const val DB_URL = "https://miafloatin-default-rtdb.firebaseio.com"
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private fun getDeviceId(context: Context): String {
        return Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
    }

    suspend fun activateKey(context: Context, rawKey: String): LicenseResult = withContext(Dispatchers.IO) {
        val key = rawKey.trim().uppercase()
        if (key.isBlank()) return@withContext LicenseResult(false, "Please enter a license key")

        try {
            val req = Request.Builder().url("$DB_URL/licenses/$key.json").get().build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext LicenseResult(false, "Server error (HTTP ${resp.code})")
                resp.body?.string().orEmpty()
            }

            if (body.isBlank() || body == "null") {
                return@withContext LicenseResult(false, "Invalid license key")
            }

            val obj = JSONObject(body)
            if (!obj.optBoolean("active", false)) {
                return@withContext LicenseResult(false, "This license key has been disabled")
            }

            val deviceId = getDeviceId(context)
            val savedDeviceId = obj.optString("deviceId", "")
            val days = obj.optLong("days", 1L).coerceAtLeast(1L)
            val now = System.currentTimeMillis()
            var activatedAt = obj.optLong("activatedAt", 0L)
            var expiresAt = obj.optLong("expiresAt", 0L)

            if (savedDeviceId.isNotBlank() && savedDeviceId != deviceId) {
                return@withContext LicenseResult(false, "Key already used on another device")
            }

            if (activatedAt == 0L || expiresAt == 0L) {
                activatedAt = now
                expiresAt = now + (days * 86_400_000L)
                val patch = JSONObject().apply {
                    put("deviceId", deviceId)
                    put("activatedAt", activatedAt)
                    put("expiresAt", expiresAt)
                }
                val patchReq = Request.Builder()
                    .url("$DB_URL/licenses/$key.json")
                    .patch(patch.toString().toRequestBody(jsonType))
                    .build()
                client.newCall(patchReq).execute().use { }
            }

            if (now >= expiresAt) {
                return@withContext LicenseResult(false, "This license key has expired")
            }

            AppPrefs.licenseKey = key
            AppPrefs.licenseExpiryMillis = expiresAt
            LicenseResult(true, "Activated for $days day(s)")
        } catch (e: Exception) {
            LicenseResult(false, "Network error: ${e.localizedMessage ?: "check internet"}")
        }
    }

    suspend fun verifyActiveSession(context: Context): Boolean = withContext(Dispatchers.IO) {
        val key = AppPrefs.licenseKey ?: return@withContext false
        if (System.currentTimeMillis() >= AppPrefs.licenseExpiryMillis) {
            AppPrefs.clearLicense()
            return@withContext false
        }
        return@withContext try {
            val req = Request.Builder().url("$DB_URL/licenses/$key.json").get().build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext true
                resp.body?.string().orEmpty()
            }
            if (body.isBlank() || body == "null") {
                AppPrefs.clearLicense()
                return@withContext false
            }
            val obj = JSONObject(body)
            val active = obj.optBoolean("active", false)
            val savedDeviceId = obj.optString("deviceId", "")
            val expiresAt = obj.optLong("expiresAt", 0L)
            val now = System.currentTimeMillis()

            if (!active || (savedDeviceId.isNotBlank() && savedDeviceId != getDeviceId(context)) || (expiresAt > 0L && now >= expiresAt)) {
                AppPrefs.clearLicense()
                false
            } else {
                AppPrefs.licenseExpiryMillis = expiresAt
                true
            }
        } catch (_: Exception) {
            true
        }
    }

    suspend fun fetchUpdateInfo(): UpdateInfo? = withContext(Dispatchers.IO) {
        return@withContext try {
            val req = Request.Builder().url("$DB_URL/app_update.json").get().build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                resp.body?.string().orEmpty()
            }
            if (body.isBlank() || body == "null") return@withContext null
            val obj = JSONObject(body)
            UpdateInfo(
                latestVersionCode = obj.optInt("latestVersionCode", 1),
                latestVersionName = obj.optString("latestVersionName", "1.0"),
                apkUrl = obj.optString("apkUrl", ""),
                message = obj.optString("message", "New update available!"),
                forceUpdate = obj.optBoolean("forceUpdate", false)
            )
        } catch (_: Exception) {
            null
        }
    }
}
