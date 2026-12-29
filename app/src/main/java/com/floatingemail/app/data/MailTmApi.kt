package com.floatingemail.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

class MailTmApi {
    companion object {
        const val BASE_URL = "https://grabmail.io/api/v1"
        private val FALLBACK_PUBLIC_DOMAINS = listOf(
            "grabmail.io",
            "mixozia.com",
            "linqmail.com"
        )
        private const val CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"
        private val random = SecureRandom()

        fun isLocalAccount(account: TempAccount?): Boolean = false

        fun qrCodeUrlFor(email: String) =
            "https://api.qrserver.com/v1/create-qr-code/?size=150x150&data=${URLEncoder.encode(email, "UTF-8")}"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private fun randomString(len: Int) =
        buildString(len) { repeat(len) { append(CHARS[random.nextInt(CHARS.length)]) } }

    private suspend fun executeGet(url: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(req).execute().use { Pair(it.code, it.body?.string().orEmpty()) }
    }

    private suspend fun executeDelete(url: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .delete()
            .build()
        client.newCall(req).execute().use { Pair(it.code, it.body?.string().orEmpty()) }
    }

    private suspend fun fetchPublicDomains(): List<String> {
        return try {
            val (code, raw) = executeGet("$BASE_URL/domains")
            if (code !in 200..299) return FALLBACK_PUBLIC_DOMAINS
            val pub = JSONObject(raw).optJSONArray("public") ?: return FALLBACK_PUBLIC_DOMAINS
            val list = mutableListOf<String>()
            for (i in 0 until pub.length()) {
                val d = pub.optString(i, "").trim()
                if (d.isNotBlank()) list.add(d)
            }
            if (list.isEmpty()) FALLBACK_PUBLIC_DOMAINS else list
        } catch (_: Exception) {
            FALLBACK_PUBLIC_DOMAINS
        }
    }

    suspend fun getFirstDomain(): String {
        return fetchPublicDomains().first()
    }

    suspend fun createAccount(): TempAccount {
        val domains = fetchPublicDomains()
        val domain = domains[random.nextInt(domains.size)]
        val address = "ar${randomString(8)}@$domain"
        // GrabMail needs no registration or token; store address in token so existing repository calls work cleanly
        return TempAccount(
            address = address,
            password = "",
            token = address,
            accountId = address
        )
    }

    suspend fun getMessages(token: String, baseUrl: String = BASE_URL): List<MailSummary> {
        val encodedAddress = URLEncoder.encode(token, "UTF-8")
        val (code, raw) = executeGet("$BASE_URL/mailbox?address=$encodedAddress")
        if (code == 429) throw IOException("Rate limit hit (retry shortly)")
        if (code !in 200..299) throw IOException("Inbox check failed (HTTP $code)")
        val obj = JSONObject(raw)
        val messages = obj.optJSONArray("messages") ?: JSONArray()
        return List(messages.length()) { i ->
            val item = messages.getJSONObject(i)
            val from = item.optString("from", "unknown")
            MailSummary(
                id = item.optString("id", ""),
                fromName = from,
                fromAddress = from,
                subject = item.optString("subject", "(No Subject)"),
                intro = item.optString("subject", ""),
                createdAt = item.optString("date", "")
            )
        }
    }

    suspend fun getMessageContent(token: String, messageId: String, baseUrl: String = BASE_URL): MailDetail {
        val encodedAddress = URLEncoder.encode(token, "UTF-8")
        val (code, raw) = executeGet("$BASE_URL/message/$messageId?mailbox=$encodedAddress")
        if (code == 429) throw IOException("Rate limit hit (retry shortly)")
        if (code !in 200..299) throw IOException("Message load failed (HTTP $code)")
        val item = JSONObject(raw)
        val from = item.optString("from", "unknown")
        val subject = item.optString("subject", "(No Subject)")
        val textBody = item.optString("text", "")
        val htmlBody = if (item.isNull("html")) "" else item.optString("html", "")
        return MailDetail(
            id = item.optString("id", messageId),
            fromName = from,
            fromAddress = from,
            subject = subject,
            createdAt = item.optString("date", ""),
            textBody = textBody,
            htmlBody = htmlBody,
            extractedOtp = OtpExtractor.extract(subject, textBody, htmlBody)
        )
    }

    suspend fun deleteAccount(token: String, accountId: String, baseUrl: String = BASE_URL): Boolean {
        // GrabMail auto-deletes messages after 30 days; nothing to delete for the mailbox itself
        return true
    }
}
