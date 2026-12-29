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
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class LicenseResult(val success: Boolean, val message: String, val isOwner: Boolean = false)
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

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    suspend fun verifyOwnerKey(rawKey: String, pin: String): Boolean = withContext(Dispatchers.IO) {
        val key = rawKey.trim().uppercase()
        if (!key.equals("MIA-OWNER", ignoreCase = true) || rawKey.trim().uppercase().startsWith("MIA-OWNER-")) return@withContext false
        return@withContext try {
            val req = Request.Builder().url("$DB_URL/owner_access.json").get().build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext false
                resp.body?.string().orEmpty()
            }
            if (body.isBlank() || body == "null") return@withContext false
            val obj = JSONObject(body)
            val active = obj.optBoolean("active", false)
            val savedKey = obj.optString("key", "").uppercase()
            val savedPinHash = obj.optString("pinHash", "")
            active && key == savedKey && savedPinHash.isNotBlank() && sha256(pin) == savedPinHash
        } catch (_: Exception) {
            false
        }
    }


    suspend fun verifyAndActivateSuspend(context: Context, rawKey: String, deviceId: String): LicenseResult {
        val key = rawKey.trim().uppercase()
        if (key.isBlank() || key.startsWith("DEMO-")) {
            return LicenseResult(false, "Invalid license key")
        }
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url("$DB_URL/licenses/$key.json").get().build()
                val body = client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext LicenseResult(false, "Server error (HTTP ${resp.code})")
                    resp.body?.string().orEmpty()
                }
                if (body.isBlank() || body == "null") {
                    return@withContext LicenseResult(false, "Key not issued by owner")
                }
                val obj = JSONObject(body)
                if (!obj.optBoolean("active", false) || !obj.optBoolean("ownerApproved", true)) {
                    return@withContext LicenseResult(false, "Key is not active yet")
                }
                val days = obj.optLong("days", 0L)
                if (days <= 0L) return@withContext LicenseResult(false, "Invalid key validity")
                val savedDeviceId = obj.optString("deviceId", "")
                val now = System.currentTimeMillis()
                var activatedAt = obj.optLong("activatedAt", 0L)
                var expiresAt = obj.optLong("expiresAt", 0L)
                if (savedDeviceId.isNotBlank() && savedDeviceId != deviceId) {
                    return@withContext LicenseResult(false, "This key is already used by another user")
                }
                if (expiresAt > 0L && now >= expiresAt) {
                    AppPrefs.clearLicense()
                    return@withContext LicenseResult(false, "License expired")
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
                    client.newCall(patchReq).execute().use { resp ->
                        if (!resp.isSuccessful) return@withContext LicenseResult(false, "Failed to bind key")
                    }
                }
                AppPrefs.licenseKey = key
                AppPrefs.licenseExpiryMillis = expiresAt
                LicenseResult(true, "Activated for $days day(s)")
            } catch (e: Exception) {
                LicenseResult(false, "Network error: ${e.localizedMessage ?: "check internet"}")
            }
        }
    }

    suspend fun activateKey(context: Context, rawKey: String): LicenseResult = withContext(Dispatchers.IO) {
        val key = rawKey.trim().uppercase()
        if (key.isBlank() || key.startsWith("DEMO-")) {
            return@withContext LicenseResult(false, "Invalid license key")
        }

        try {
            val req = Request.Builder().url("$DB_URL/licenses/$key.json").get().build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext LicenseResult(false, "Server error (HTTP ${resp.code})")
                resp.body?.string().orEmpty()
            }

            if (body.isBlank() || body == "null") {
                return@withContext LicenseResult(false, "Key not issued by owner")
            }

            val obj = JSONObject(body)
            val active = obj.optBoolean("active", false)
            val ownerApproved = obj.optBoolean("ownerApproved", true)
            if (!active || !ownerApproved) {
                return@withContext LicenseResult(false, "Key is not active yet")
            }

            val deviceId = getDeviceId(context)
            val savedDeviceId = obj.optString("deviceId", "")
            val days = obj.optLong("days", 0L)
            if (days <= 0L) {
                return@withContext LicenseResult(false, "Invalid key validity")
            }

            val now = System.currentTimeMillis()
            var activatedAt = obj.optLong("activatedAt", 0L)
            var expiresAt = obj.optLong("expiresAt", 0L)

            if (savedDeviceId.isNotBlank() && savedDeviceId != deviceId) {
                return@withContext LicenseResult(false, "This key is already used by another user")
            }

            if (expiresAt > 0L && now >= expiresAt) {
                AppPrefs.clearLicense()
                return@withContext LicenseResult(false, "License expired")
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
                client.newCall(patchReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext LicenseResult(false, "Failed to bind key")
                    }
                }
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
                if (!resp.isSuccessful) return@withContext false
                resp.body?.string().orEmpty()
            }
            if (body.isBlank() || body == "null") {
                AppPrefs.clearLicense()
                return@withContext false
            }
            val obj = JSONObject(body)
            val active = obj.optBoolean("active", false)
            val ownerApproved = obj.optBoolean("ownerApproved", true)
            val savedDeviceId = obj.optString("deviceId", "")
            val expiresAt = obj.optLong("expiresAt", 0L)
            val now = System.currentTimeMillis()

            if (!active || !ownerApproved || savedDeviceId != getDeviceId(context) || expiresAt <= 0L || now >= expiresAt) {
                AppPrefs.clearLicense()
                false
            } else {
                AppPrefs.licenseExpiryMillis = expiresAt
                true
            }
        } catch (_: Exception) {
            false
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

    data class LicenseRecord(
        val key: String,
        val days: Long,
        val active: Boolean,
        val ownerApproved: Boolean,
        val deviceId: String,
        val expiresAt: Long
    )

    suspend fun getAllLicenses(): List<LicenseRecord> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("$DB_URL/licenses.json").get().build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                resp.body?.string().orEmpty()
            }
            if (body.isBlank() || body == "null") return@withContext emptyList()
            val root = JSONObject(body)
            val list = mutableListOf<LicenseRecord>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val obj = root.optJSONObject(k) ?: continue
                list.add(
                    LicenseRecord(
                        key = k,
                        days = obj.optLong("days", 0L),
                        active = obj.optBoolean("active", false),
                        ownerApproved = obj.optBoolean("ownerApproved", true),
                        deviceId = obj.optString("deviceId", ""),
                        expiresAt = obj.optLong("expiresAt", 0L)
                    )
                )
            }
            list.sortedBy { it.key }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun createLicenseKey(key: String, days: Long): Boolean = withContext(Dispatchers.IO) {
        try {
            val cleanKey = key.trim().uppercase()
            val now = System.currentTimeMillis()
            val payload = JSONObject().apply {
                put("days", days)
                put("ownerApproved", true)
                put("active", true)
                put("createdAt", now)
                put("activatedAt", 0L)
                put("expiresAt", 0L)
                put("deviceId", "")
            }
            val req = Request.Builder()
                .url("$DB_URL/licenses/$cleanKey.json")
                .put(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun setLicenseActive(key: String, active: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply { put("active", active) }
            val req = Request.Builder()
                .url("$DB_URL/licenses/$key.json")
                .patch(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun resetLicenseDevice(key: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("deviceId", "")
                put("activatedAt", 0L)
                put("expiresAt", 0L)
            }
            val req = Request.Builder()
                .url("$DB_URL/licenses/$key.json")
                .patch(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun pushUpdateInfo(versionCode: Int, versionName: String, apkUrl: String, message: String, forceUpdate: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("latestVersionCode", versionCode)
                put("latestVersionName", versionName)
                put("apkUrl", apkUrl)
                put("message", message)
                put("forceUpdate", forceUpdate)
            }
            val req = Request.Builder()
                .url("$DB_URL/app_update.json")
                .put(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    data class MailConfig(val baseUrl: String, val apiKey: String)

    suspend fun saveMailConfig(baseUrl: String, apiKey: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val cleanUrl = baseUrl.trim().trimEnd('/')
            val cleanKey = apiKey.trim()
            val payload = JSONObject().apply {
                put("baseUrl", cleanUrl)
                put("apiKey", cleanKey)
                put("updatedAt", System.currentTimeMillis())
            }
            val req = Request.Builder()
                .url("$DB_URL/mail_config.json")
                .put(payload.toString().toRequestBody(jsonType))
                .build()
            val ok = client.newCall(req).execute().use { it.isSuccessful }
            if (ok) {
                AppPrefs.customMailBaseUrl = cleanUrl
                AppPrefs.customMailApiKey = cleanKey
            }
            ok
        } catch (_: Exception) {
            false
        }
    }

    suspend fun fetchMailConfig(): MailConfig? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("$DB_URL/mail_config.json").get().build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                resp.body?.string().orEmpty()
            }
            if (body.isBlank() || body == "null") return@withContext null
            val obj = JSONObject(body)
            val url = obj.optString("baseUrl", "").trim().trimEnd('/')
            val key = obj.optString("apiKey", "").trim()
            if (url.isBlank()) return@withContext null
            AppPrefs.customMailBaseUrl = url
            AppPrefs.customMailApiKey = key
            MailConfig(url, key)
        } catch (_: Exception) {
            null
        }
    }
}
