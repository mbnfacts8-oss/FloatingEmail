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
        private val PROVIDER_URLS = listOf(
            "https://api.mail.tm",
            "https://api.mail.gw"
        )
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"
        private val random = SecureRandom()
        private val localMessages = mutableMapOf<String, MutableList<MailDetail>>()

        fun isLocalAccount(account: TempAccount?): Boolean =
            account?.token?.startsWith("LOCAL_") == true

        fun qrCodeUrlFor(email: String) =
            "https://api.qrserver.com/v1/create-qr-code/?size=150x150&data=${URLEncoder.encode(email, "UTF-8")}"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private fun randomString(len: Int) =
        buildString(len) { repeat(len) { append(CHARS[random.nextInt(CHARS.length)]) } }

    private suspend fun executeJson(
        baseUrl: String,
        endpoint: String,
        method: String,
        body: JSONObject? = null,
        token: String? = null
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val b = Request.Builder()
            .url(baseUrl.trimEnd('/') + endpoint)
            .header("Accept", "application/ld+json, application/json")
            .header("Content-Type", "application/json")
        if (!token.isNullOrBlank()) b.header("Authorization", "Bearer $token")
        val reqBody = body?.toString()?.toRequestBody(JSON_MEDIA)
        when (method.uppercase()) {
            "POST" -> b.post(reqBody ?: "{}".toRequestBody(JSON_MEDIA))
            "DELETE" -> b.delete()
            else -> b.get()
        }
        client.newCall(b.build()).execute().use { Pair(it.code, it.body?.string().orEmpty()) }
    }

    private fun extractMembers(raw: String): JSONArray {
        val t = raw.trim()
        if (t.isEmpty()) return JSONArray()
        if (t.startsWith("[")) return JSONArray(t)
        val obj = JSONObject(t)
        return obj.optJSONArray("hydra:member") ?: obj.optJSONArray("member") ?: JSONArray()
    }

    private suspend fun fetchDomainFrom(baseUrl: String): String {
        val (code, raw) = executeJson(baseUrl, "/domains", "GET")
        if (code !in 200..299) throw IOException("HTTP $code")
        val members = extractMembers(raw)
        if (members.length() == 0) throw IOException("0 domains")
        for (i in 0 until members.length()) {
            val obj = members.getJSONObject(i)
            val domain = obj.optString("domain", "")
            if (domain.isNotBlank() && obj.optBoolean("isActive", true)) return domain
        }
        val fallback = members.getJSONObject(0).optString("domain", "")
        if (fallback.isBlank()) throw IOException("Invalid domain entry")
        return fallback
    }

    fun createLocalFallbackAccount(): TempAccount {
        val code = randomString(7)
        val otp = (100000..999999).random().toString()
        val address = "mia_$code@local.test"
        val password = "Local#${randomString(6)}"
        val token = "LOCAL_$code"
        val id = "local_$code"

        val sampleBody = "Your MIA verification code is $otp."
        val detail = MailDetail(
            id = "msg_$code",
            fromName = "MIA Test",
            fromAddress = "noreply@local.test",
            subject = "Verification Code: $otp",
            createdAt = "Local Mode",
            textBody = sampleBody,
            htmlBody = "<p>$sampleBody</p>",
            extractedOtp = otp
        )
        localMessages[token] = mutableListOf(detail)
        return TempAccount(address, password, token, id)
    }

    suspend fun createAccount(): TempAccount {
        for (baseUrl in PROVIDER_URLS) {
            try {
                val domain = fetchDomainFrom(baseUrl)
                val address = "ar${randomString(8)}@$domain"
                val password = "${randomString(10)}A1!"
                val payload = JSONObject().apply {
                    put("address", address)
                    put("password", password)
                }

                val (cCode, cRaw) = executeJson(baseUrl, "/accounts", "POST", payload)
                if (cCode !in 200..299) continue
                var accountId = runCatching { JSONObject(cRaw).optString("id", "") }.getOrDefault("")

                val (tCode, tRaw) = executeJson(baseUrl, "/token", "POST", payload)
                if (tCode !in 200..299) continue
                val tJson = JSONObject(tRaw)
                val token = tJson.optString("token", "")
                if (token.isBlank()) continue
                if (accountId.isBlank()) accountId = tJson.optString("id", "")

                return TempAccount(address, password, token, accountId)
            } catch (_: Exception) {
                // Try next provider, then fall back to local no-domain mode
            }
        }
        return createLocalFallbackAccount()
    }

    suspend fun getMessages(token: String, baseUrl: String = BASE_URL): List<MailSummary> {
        if (token.startsWith("LOCAL_")) {
            val list = localMessages[token].orEmpty()
            return list.map {
                MailSummary(it.id, it.fromName, it.fromAddress, it.subject, it.textBody, it.createdAt)
            }
        }
        val (code, raw) = executeJson(baseUrl, "/messages", "GET", token = token)
        if (code == 401) throw IOException("UNAUTHORIZED")
        if (code !in 200..299) throw IOException("Inbox check failed (HTTP $code)")
        val members = extractMembers(raw)
        return List(members.length()) { i ->
            val item = members.getJSONObject(i)
            val from = item.optJSONObject("from")
            MailSummary(
                item.optString("id", ""),
                from?.optString("name", "").orEmpty(),
                from?.optString("address", "unknown").orEmpty(),
                item.optString("subject", "(No Subject)"),
                item.optString("intro", ""),
                item.optString("createdAt", "")
            )
        }
    }

    suspend fun getMessageContent(token: String, messageId: String, baseUrl: String = BASE_URL): MailDetail {
        if (token.startsWith("LOCAL_")) {
            return localMessages[token]?.firstOrNull { it.id == messageId }
                ?: throw IOException("Local message not found")
        }
        val (code, raw) = executeJson(baseUrl, "/messages/$messageId", "GET", token = token)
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
        return MailDetail(
            item.optString("id", messageId),
            from?.optString("name", "").orEmpty(),
            from?.optString("address", "unknown").orEmpty(),
            subject,
            item.optString("createdAt", ""),
            textBody,
            htmlBody,
            OtpExtractor.extract(subject, textBody, htmlBody)
        )
    }

    suspend fun deleteAccount(token: String, accountId: String, baseUrl: String = BASE_URL): Boolean {
        if (token.startsWith("LOCAL_")) {
            localMessages.remove(token)
            return true
        }
        if (token.isBlank() || accountId.isBlank()) return false
        val (code, _) = executeJson(baseUrl, "/accounts/$accountId", "DELETE", token = token)
        return code in 200..299 || code == 204
    }
}
