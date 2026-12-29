package com.floatingemail.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

class MailTmApi {
    companion object {
        const val BASE_URL = "https://api.mail.tm"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"
        private val random = SecureRandom()
        fun qrCodeUrlFor(email: String) = "https://api.qrserver.com/v1/create-qr-code/?size=150x150&data=${URLEncoder.encode(email, "UTF-8")}"
    }

    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).writeTimeout(15, TimeUnit.SECONDS).build()
    private fun randomString(len: Int) = buildString(len) { repeat(len) { append(CHARS[random.nextInt(CHARS.length)]) } }

    private suspend fun executeJson(endpoint: String, method: String, body: JSONObject? = null, token: String? = null): Pair<Int, String> = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(BASE_URL + endpoint).header("Accept", "application/ld+json, application/json").header("Content-Type", "application/json")
        if (!token.isNullOrBlank()) b.header("Authorization", "Bearer $token")
        val reqBody = body?.toString()?.toRequestBody(JSON_MEDIA)
        when (method.uppercase()) {
            "POST" -> b.post(reqBody ?: "{}".toRequestBody(JSON_MEDIA))
            "DELETE" -> b.delete()
            else -> b.get()
        }
        client.newCall(b.build()).execute().use { Pair(it.code, it.body?.string().orEmpty()) }
    }

    private fun extractHydraMembers(raw: String): JSONArray {
        val t = raw.trim()
        return if (t.startsWith("[")) JSONArray(t) else JSONObject(t).optJSONArray("hydra:member") ?: JSONArray()
    }

    suspend fun getFirstDomain(): String {
        val (code, raw) = executeJson("/domains", "GET")
        if (code !in 200..299) throw IOException("Failed to fetch domains (HTTP $code)")
        val members = extractHydraMembers(raw)
        if (members.length() == 0) throw IOException("No Mail.tm domains available")
        for (i in 0 until members.length()) {
            val obj = members.getJSONObject(i)
            if (obj.optBoolean("isActive", true)) return obj.getString("domain")
        }
        return members.getJSONObject(0).getString("domain")
    }

    suspend fun createAccount(): TempAccount {
        val domain = getFirstDomain()
        val address = "ar${randomString(8)}@$domain"
        val password = "${randomString(10)}A1!"
        val payload = JSONObject().apply { put("address", address); put("password", password) }
        val (cCode, cRaw) = executeJson("/accounts", "POST", payload)
        if (cCode !in 200..299) throw IOException("Account creation failed (HTTP $cCode)")
        var accountId = runCatching { JSONObject(cRaw).optString("id", "") }.getOrDefault("")
        val (tCode, tRaw) = executeJson("/token", "POST", payload)
        if (tCode !in 200..299) throw IOException("Token login failed (HTTP $tCode)")
        val tJson = JSONObject(tRaw)
        val token = tJson.getString("token")
        if (accountId.isBlank()) accountId = tJson.optString("id", "")
        return TempAccount(address, password, token, accountId)
    }

    suspend fun getMessages(token: String): List<MailSummary> {
        val (code, raw) = executeJson("/messages", "GET", token = token)
        if (code == 401) throw IOException("UNAUTHORIZED")
        if (code !in 200..299) throw IOException("Inbox check failed (HTTP $code)")
        val members = extractHydraMembers(raw)
        return List(members.length()) { i ->
            val item = members.getJSONObject(i)
            val from = item.optJSONObject("from")
            MailSummary(item.optString("id", ""), from?.optString("name", "").orEmpty(), from?.optString("address", "unknown").orEmpty(), item.optString("subject", "(No Subject)"), item.optString("intro", ""), item.optString("createdAt", ""))
        }
    }

    suspend fun getMessageContent(token: String, messageId: String): MailDetail {
        val (code, raw) = executeJson("/messages/$messageId", "GET", token = token)
        if (code == 401) throw IOException("UNAUTHORIZED")
        if (code !in 200..299) throw IOException("Message load failed (HTTP $code)")
        val item = JSONObject(raw)
        val from = item.optJSONObject("from")
        val subject = item.optString("subject", "(No Subject)")
        val textBody = item.optString("text", "")
        val htmlAny = item.opt("html")
        val htmlBody = when (htmlAny) {
            is JSONArray -> buildString { for (i in 0 until htmlAny.length()) append(htmlAny.optString(i, "")) }
            is String -> htmlAny
            else -> ""
        }
        return MailDetail(item.optString("id", messageId), from?.optString("name", "").orEmpty(), from?.optString("address", "unknown").orEmpty(), subject, item.optString("createdAt", ""), textBody, htmlBody, OtpExtractor.extract(subject, textBody, htmlBody))
    }

    suspend fun deleteAccount(token: String, accountId: String): Boolean {
        if (token.isBlank() || accountId.isBlank()) return false
        val (code, _) = executeJson("/accounts/$accountId", "DELETE", token = token)
        return code in 200..299 || code == 204
    }
}
