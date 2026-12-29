package com.floatingemail.app.data

data class MailSummary(val id: String, val fromName: String, val fromAddress: String, val subject: String, val intro: String, val createdAt: String)
data class MailDetail(val id: String, val fromName: String, val fromAddress: String, val subject: String, val createdAt: String, val textBody: String, val htmlBody: String, val extractedOtp: String?)
data class TempAccount(val address: String, val password: String, val token: String, val accountId: String)
data class MailState(val account: TempAccount? = null, val messages: List<MailSummary> = emptyList(), val latestOtp: String? = null, val isLoading: Boolean = false, val statusText: String = "OTP: Not Found", val isError: Boolean = false)
